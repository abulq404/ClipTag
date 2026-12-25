package com.forgegrid.cliptag.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.forgegrid.cliptag.data.AppPreferences
import com.forgegrid.cliptag.data.AppScreen
import com.forgegrid.cliptag.data.BatchSummary
import com.forgegrid.cliptag.data.BottomTab
import com.forgegrid.cliptag.data.CheckpointDatabase
import com.forgegrid.cliptag.data.ClipTagRepository
import com.forgegrid.cliptag.data.CrashLogManager
import com.forgegrid.cliptag.data.HistoryStore
import com.forgegrid.cliptag.data.ItemStatus
import com.forgegrid.cliptag.data.JobHistoryRecord
import com.forgegrid.cliptag.data.JobRunStatus
import com.forgegrid.cliptag.data.PreferencesManager
import com.forgegrid.cliptag.data.ProcessingRow
import com.forgegrid.cliptag.data.RenameConfig
import com.forgegrid.cliptag.data.RenamePreviewItem
import com.forgegrid.cliptag.data.SeparatorOption
import com.forgegrid.cliptag.data.SortOption
import com.forgegrid.cliptag.data.SplitConfig
import com.forgegrid.cliptag.data.SplitPreviewSummary
import com.forgegrid.cliptag.data.StorageInfo
import com.forgegrid.cliptag.data.TargetLocationStatus
import com.forgegrid.cliptag.data.UnfinishedJobSummary
import com.forgegrid.cliptag.data.VideoItem
import com.forgegrid.cliptag.data.VideoMetadataInput
import com.forgegrid.cliptag.data.VideoTechnicalInfo
import com.forgegrid.cliptag.engine.processor.BatchProcessor
import com.forgegrid.cliptag.engine.processor.StorageHelper
import com.forgegrid.cliptag.engine.rename.RenameEngine
import com.forgegrid.cliptag.engine.split.SplitEngine
import com.forgegrid.cliptag.service.BatchJobBus
import com.forgegrid.cliptag.service.BatchProcessingService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.UUID

data class ClipTagUiState(
    val currentScreen: AppScreen = AppScreen.SPLASH,
    val activeTab: BottomTab = BottomTab.HOME,
    val preferences: AppPreferences = AppPreferences(),
    val allLoadedVideos: List<VideoItem> = emptyList(),
    val existingFolderNames: Set<String> = emptySet(),
    val skippedJunkCount: Int = 0,
    val currentFolderUri: Uri? = null,
    val currentFolderLabel: String = "Selected Videos",
    val sortOption: SortOption = SortOption.CUSTOM,
    val fastListMode: Boolean = false,
    val splitConfig: SplitConfig = SplitConfig(),
    val splitPreview: SplitPreviewSummary = SplitPreviewSummary(0, 100, 0),
    val renameConfig: RenameConfig = RenameConfig(),
    val renamePreview: List<RenamePreviewItem> = emptyList(),
    val perVideoMetadataMode: Boolean = false,
    val activeMetadataVideoId: String? = null,
    val batchMetadata: VideoMetadataInput = VideoMetadataInput(date = LocalDate.now().toString()),
    val perVideoMetadata: Map<String, VideoMetadataInput> = emptyMap(),
    val processingRows: List<ProcessingRow> = emptyList(),
    val totalProcessingCount: Int = 0,
    val doneProcessingCount: Int = 0,
    val currentActionLabel: String = "",
    val speedEtaLabel: String = "",
    val targetLocationStatus: TargetLocationStatus = TargetLocationStatus.SameAsSource,
    val activeTargetUri: Uri? = null,
    val isPauseRequested: Boolean = false,
    val isCancelRequested: Boolean = false,
    val isProcessing: Boolean = false,
    val batchSummary: BatchSummary? = null,
    val unfinishedJob: UnfinishedJobSummary? = null,
    val history: List<JobHistoryRecord> = emptyList(),
    val storageInfo: StorageInfo = StorageInfo(0L, 0L),
    val hasCrashLog: Boolean = false,
    val inspectedVideo: VideoTechnicalInfo? = null,
    val isInspecting: Boolean = false,
    val showInspectorSheet: Boolean = false,
    val statusMessage: String? = null,
    val undoAvailable: Boolean = false,
    val isLoadingPicker: Boolean = false,
    val launchedSplitShortcut: Boolean = false
) {
    val selectedVideos: List<VideoItem> get() = allLoadedVideos.filter { it.isSelected }
    val splitCount: Int get() = selectedVideos.count { it.splitEnabled }
    val renameCount: Int get() = selectedVideos.count { it.renameEnabled }
    val metadataCount: Int get() = selectedVideos.count { it.metadataEnabled }
    val isDirectUsbTagging: Boolean
        get() = metadataCount > 0 &&
            splitCount == 0 &&
            ClipTagRepository.isRemovableDriveUri(currentFolderUri)
    val progressFraction: Float
        get() = if (totalProcessingCount <= 0) 0f
        else (doneProcessingCount.toFloat() / totalProcessingCount.toFloat()).coerceIn(0f, 1f)
}

class ClipTagViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val repository = ClipTagRepository(appContext)
    private val preferencesManager = PreferencesManager(appContext)
    private val historyStore = HistoryStore(appContext)
    private val checkpointDb = CheckpointDatabase(appContext)
    private val batchProcessor = BatchProcessor(appContext)
    private var lastRemovedEntry: Pair<Int, VideoItem>? = null

    private val initialPrefs = preferencesManager.load()
    private val _uiState = MutableStateFlow(
        ClipTagUiState(
            currentScreen = if (initialPrefs.onboardingCompleted) AppScreen.HOME else AppScreen.SPLASH,
            activeTab = BottomTab.HOME,
            preferences = initialPrefs,
            fastListMode = initialPrefs.fastListMode,
            renameConfig = RenameConfig(
                baseName = "",
                startNumberText = initialPrefs.defaultPadding,
                separator = initialPrefs.defaultSeparator
            ),
            batchMetadata = VideoMetadataInput(
                date = LocalDate.now().toString(),
                stripSourceMetadata = initialPrefs.defaultStripSourceMetadata
            ),
            history = historyStore.loadAll(),
            unfinishedJob = checkpointDb.getUnfinishedJobSummary(),
            storageInfo = StorageHelper.getStorageInfo(),
            hasCrashLog = CrashLogManager.hasLog(appContext)
        )
    )
    val uiState: StateFlow<ClipTagUiState> = _uiState.asStateFlow()

    init {
        observeBatchServiceBus()
        refreshTargetLocationStatus()
    }

    private fun observeBatchServiceBus() {
        viewModelScope.launch {
            BatchJobBus.snapshot.collect { snap ->
                if (snap.status == JobRunStatus.IDLE) return@collect
                when (snap.status) {
                    JobRunStatus.RUNNING -> {
                        _uiState.update {
                            it.copy(
                                isProcessing = true,
                                totalProcessingCount = snap.totalCount,
                                doneProcessingCount = snap.doneCount,
                                currentActionLabel = snap.currentActionLabel,
                                speedEtaLabel = snap.formattedSpeedEta,
                                processingRows = snap.visibleRows,
                                isPauseRequested = snap.pauseRequested,
                                isCancelRequested = snap.cancelRequested
                            )
                        }
                    }
                    JobRunStatus.PAUSED -> {
                        _uiState.update {
                            it.copy(
                                isProcessing = false,
                                isPauseRequested = false,
                                isCancelRequested = false,
                                unfinishedJob = checkpointDb.getUnfinishedJobSummary(),
                                currentScreen = AppScreen.HOME,
                                activeTab = BottomTab.HOME,
                                statusMessage = "Job paused — tap Resume anytime"
                            )
                        }
                    }
                    JobRunStatus.CANCELLED, JobRunStatus.FINISHED -> {
                        val refreshedHistory = historyStore.loadAll()
                        val unfinished = checkpointDb.getUnfinishedJobSummary()
                        _uiState.update {
                            it.copy(
                                isProcessing = false,
                                isPauseRequested = false,
                                isCancelRequested = false,
                                totalProcessingCount = snap.totalCount,
                                doneProcessingCount = snap.doneCount,
                                processingRows = snap.visibleRows,
                                batchSummary = snap.summary,
                                history = refreshedHistory,
                                unfinishedJob = unfinished,
                                storageInfo = StorageHelper.getStorageInfo(),
                                currentScreen = if (snap.summary != null) AppScreen.FINISHED else AppScreen.HOME
                            )
                        }
                    }
                    JobRunStatus.IDLE -> Unit
                }
            }
        }
    }

    fun completeSplash() {
        preferencesManager.setOnboardingCompleted(true)
        _uiState.update {
            it.copy(
                preferences = it.preferences.copy(onboardingCompleted = true),
                currentScreen = AppScreen.HOME,
                activeTab = BottomTab.HOME
            )
        }
    }

    fun selectTab(tab: BottomTab) {
        _uiState.update {
            it.copy(
                activeTab = tab,
                currentScreen = tab.screen,
                storageInfo = if (tab == BottomTab.SETTINGS) StorageHelper.getStorageInfo() else it.storageInfo,
                hasCrashLog = if (tab == BottomTab.SETTINGS) CrashLogManager.hasLog(appContext) else it.hasCrashLog,
                unfinishedJob = if (tab == BottomTab.HOME) checkpointDb.getUnfinishedJobSummary() else it.unfinishedJob
            )
        }
    }

    fun openSelectVideos(enableSplitPreset: Boolean = false) {
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.SELECT_VIDEOS,
                launchedSplitShortcut = enableSplitPreset
            )
        }
    }

    fun openProcessingScreen() {
        if (_uiState.value.isProcessing) {
            _uiState.update { it.copy(currentScreen = AppScreen.PROCESSING) }
        }
    }

    fun navigateBack() {
        val state = _uiState.value
        val prev = when (state.currentScreen) {
            AppScreen.SPLASH -> AppScreen.SPLASH
            AppScreen.HOME, AppScreen.QUEUE, AppScreen.HISTORY, AppScreen.SETTINGS -> AppScreen.HOME
            AppScreen.SELECT_VIDEOS -> state.activeTab.screen
            AppScreen.CHOOSE_ACTIONS -> {
                if (state.allLoadedVideos.isNotEmpty()) AppScreen.SELECT_VIDEOS else state.activeTab.screen
            }
            AppScreen.SPLIT_FOLDERS -> AppScreen.CHOOSE_ACTIONS
            AppScreen.RENAME -> if (state.splitCount > 0) AppScreen.SPLIT_FOLDERS else AppScreen.CHOOSE_ACTIONS
            AppScreen.EDIT_METADATA -> when {
                state.renameCount > 0 -> AppScreen.RENAME
                state.splitCount > 0 -> AppScreen.SPLIT_FOLDERS
                else -> AppScreen.CHOOSE_ACTIONS
            }
            AppScreen.PROCESSING -> {
                // Keep foreground job running safely when user navigates back to Home!
                AppScreen.HOME
            }
            AppScreen.FINISHED -> AppScreen.HOME
        }
        _uiState.update {
            it.copy(
                currentScreen = prev,
                activeTab = if (prev == AppScreen.HOME) BottomTab.HOME else it.activeTab
            )
        }
    }

    fun backToHome() {
        BatchJobBus.reset()
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.HOME,
                activeTab = BottomTab.HOME,
                storageInfo = StorageHelper.getStorageInfo(),
                unfinishedJob = checkpointDb.getUnfinishedJobSummary(),
                hasCrashLog = CrashLogManager.hasLog(appContext)
            )
        }
    }

    fun onFolderPicked(treeUri: Uri) {
        repository.takePersistablePermission(treeUri)
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingPicker = true) }
            val scan = repository.loadVideosFromTree(treeUri)
            val label = repository.resolveFolderLabel(treeUri)
            val splitMode = _uiState.value.launchedSplitShortcut
            val prepared = if (splitMode) {
                scan.videos.map { it.copy(splitEnabled = true, renameEnabled = false, metadataEnabled = false) }
            } else {
                scan.videos
            }
            // Auto-enable Fast List Mode for 250+ videos to prevent slow browsing/RAM spikes
            val useFastList = prepared.size >= 250 || _uiState.value.preferences.fastListMode
            val skipNote = if (scan.skippedJunkCount > 0) " • Skipped ${scan.skippedJunkCount} temp/unreadable items" else ""

            _uiState.update { state ->
                val updated = state.copy(
                    isLoadingPicker = false,
                    allLoadedVideos = prepared,
                    existingFolderNames = scan.existingNames,
                    skippedJunkCount = scan.skippedJunkCount,
                    currentFolderUri = treeUri,
                    currentFolderLabel = label,
                    fastListMode = useFastList,
                    launchedSplitShortcut = false,
                    currentScreen = if (splitMode && prepared.isNotEmpty()) AppScreen.SPLIT_FOLDERS else AppScreen.SELECT_VIDEOS,
                    statusMessage = if (prepared.isEmpty()) "No videos found in this folder."
                    else "Loaded ${prepared.size} videos$skipNote"
                )
                updated.copy(
                    splitPreview = computeSplitPreview(updated),
                    renamePreview = computeRenamePreview(updated)
                )
            }
            if (splitMode) refreshTargetLocationStatus()
        }
    }

    fun onVideosPicked(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingPicker = true) }
            val (loaded, skipped) = repository.loadVideosFromUris(uris)
            _uiState.update { state ->
                val existingUris = HashSet<String>(state.allLoadedVideos.size + loaded.size)
                state.allLoadedVideos.forEach { existingUris.add(it.uri.toString()) }
                val merged = state.allLoadedVideos + loaded.filter { existingUris.add(it.uri.toString()) }
                val useFastList = merged.size >= 250 || state.fastListMode
                val skipNote = if (skipped > 0) " • Skipped $skipped temp/unreadable items" else ""
                val updated = state.copy(
                    isLoadingPicker = false,
                    allLoadedVideos = merged,
                    skippedJunkCount = state.skippedJunkCount + skipped,
                    fastListMode = useFastList,
                    currentFolderLabel = if (state.currentFolderUri != null) state.currentFolderLabel else "Selected Videos",
                    currentScreen = AppScreen.SELECT_VIDEOS,
                    statusMessage = "Added ${loaded.size} ${if (loaded.size == 1) "video" else "videos"}$skipNote"
                )
                updated.copy(
                    splitPreview = computeSplitPreview(updated),
                    renamePreview = computeRenamePreview(updated)
                )
            }
        }
    }

    fun toggleFastListMode() {
        _uiState.update {
            val next = !it.fastListMode
            preferencesManager.setFastListMode(next)
            it.copy(
                fastListMode = next,
                preferences = it.preferences.copy(fastListMode = next)
            )
        }
    }

    fun toggleVideoSelected(videoId: String) {
        _uiState.update { state ->
            val list = state.allLoadedVideos.map {
                if (it.id == videoId) it.copy(isSelected = !it.isSelected) else it
            }
            val updated = state.copy(allLoadedVideos = list)
            updated.copy(
                splitPreview = computeSplitPreview(updated),
                renamePreview = computeRenamePreview(updated)
            )
        }
    }

    fun selectAllVideos() {
        _uiState.update { state ->
            val allSelected = state.allLoadedVideos.isNotEmpty() && state.allLoadedVideos.all { it.isSelected }
            val list = state.allLoadedVideos.map { it.copy(isSelected = !allSelected) }
            val updated = state.copy(allLoadedVideos = list)
            updated.copy(
                splitPreview = computeSplitPreview(updated),
                renamePreview = computeRenamePreview(updated)
            )
        }
    }

    fun removeVideoFromQueue(videoId: String) {
        _uiState.update { state ->
            val idx = state.allLoadedVideos.indexOfFirst { it.id == videoId }
            val removed = if (idx >= 0) state.allLoadedVideos[idx] else null
            if (removed != null) {
                lastRemovedEntry = idx to removed
            }
            val list = state.allLoadedVideos.filterNot { it.id == videoId }
            val updated = state.copy(
                allLoadedVideos = list,
                statusMessage = if (removed != null) "Removed ${removed.displayName}" else state.statusMessage,
                undoAvailable = removed != null
            )
            updated.copy(
                splitPreview = computeSplitPreview(updated),
                renamePreview = computeRenamePreview(updated)
            )
        }
    }

    fun undoRemoveFromQueue() {
        val pair = lastRemovedEntry ?: return
        lastRemovedEntry = null
        _uiState.update { state ->
            val list = state.allLoadedVideos.toMutableList()
            val insertAt = pair.first.coerceIn(0, list.size)
            if (list.none { it.id == pair.second.id }) {
                list.add(insertAt, pair.second)
            }
            val updated = state.copy(
                allLoadedVideos = list,
                undoAvailable = false
            )
            updated.copy(
                splitPreview = computeSplitPreview(updated),
                renamePreview = computeRenamePreview(updated)
            )
        }
    }

    fun clearQueue() {
        _uiState.update {
            it.copy(
                allLoadedVideos = emptyList(),
                existingFolderNames = emptySet(),
                skippedJunkCount = 0,
                currentFolderUri = null,
                splitPreview = SplitPreviewSummary(0, it.splitConfig.filesPerFolder, 0),
                renamePreview = emptyList(),
                perVideoMetadata = emptyMap(),
                statusMessage = "Queue cleared"
            )
        }
    }

    fun proceedToChooseActions() {
        if (_uiState.value.selectedVideos.isEmpty()) {
            _uiState.update { it.copy(statusMessage = "Select at least 1 video to continue.") }
            return
        }
        _uiState.update { it.copy(currentScreen = AppScreen.CHOOSE_ACTIONS) }
    }

    fun toggleSplitAction(videoId: String) {
        _uiState.update { state ->
            val list = state.allLoadedVideos.map {
                if (it.id == videoId) it.copy(splitEnabled = !it.splitEnabled) else it
            }
            val updated = state.copy(allLoadedVideos = list)
            updated.copy(
                splitPreview = computeSplitPreview(updated),
                renamePreview = computeRenamePreview(updated)
            )
        }
    }

    fun toggleRenameAction(videoId: String) {
        _uiState.update { state ->
            val list = state.allLoadedVideos.map {
                if (it.id == videoId) it.copy(renameEnabled = !it.renameEnabled) else it
            }
            val updated = state.copy(allLoadedVideos = list)
            updated.copy(renamePreview = computeRenamePreview(updated))
        }
    }

    fun toggleMetadataAction(videoId: String) {
        _uiState.update { state ->
            val list = state.allLoadedVideos.map {
                if (it.id == videoId) it.copy(metadataEnabled = !it.metadataEnabled) else it
            }
            state.copy(allLoadedVideos = list)
        }
    }

    fun moveVideoUp(videoId: String) {
        _uiState.update { state ->
            val list = state.allLoadedVideos.toMutableList()
            val idx = list.indexOfFirst { it.id == videoId }
            if (idx > 0) {
                val target = list.removeAt(idx)
                list.add(idx - 1, target)
            }
            val updated = state.copy(allLoadedVideos = list, sortOption = SortOption.CUSTOM)
            updated.copy(
                splitPreview = computeSplitPreview(updated),
                renamePreview = computeRenamePreview(updated)
            )
        }
    }

    fun moveVideoDown(videoId: String) {
        _uiState.update { state ->
            val list = state.allLoadedVideos.toMutableList()
            val idx = list.indexOfFirst { it.id == videoId }
            if (idx >= 0 && idx < list.lastIndex) {
                val target = list.removeAt(idx)
                list.add(idx + 1, target)
            }
            val updated = state.copy(allLoadedVideos = list, sortOption = SortOption.CUSTOM)
            updated.copy(
                splitPreview = computeSplitPreview(updated),
                renamePreview = computeRenamePreview(updated)
            )
        }
    }

    fun applySort(option: SortOption) {
        _uiState.update { state ->
            val sorted = when (option) {
                SortOption.CUSTOM -> state.allLoadedVideos
                SortOption.NAME_ASC -> state.allLoadedVideos.sortedBy { it.displayName.lowercase() }
                SortOption.DATE_DESC -> state.allLoadedVideos.sortedByDescending { it.lastModifiedMs }
                SortOption.SIZE_DESC -> state.allLoadedVideos.sortedByDescending { it.sizeBytes }
            }
            val updated = state.copy(allLoadedVideos = sorted, sortOption = option)
            updated.copy(
                splitPreview = computeSplitPreview(updated),
                renamePreview = computeRenamePreview(updated)
            )
        }
    }

    fun continueFromChooseActions() {
        val state = _uiState.value
        val active = state.selectedVideos.filter { it.splitEnabled || it.renameEnabled || it.metadataEnabled }
        if (active.isEmpty()) {
            _uiState.update { it.copy(statusMessage = "Enable Split, Rename, or Metadata on at least 1 video.") }
            return
        }
        when {
            state.splitCount > 0 -> {
                refreshTargetLocationStatus()
                _uiState.update {
                    it.copy(
                        currentScreen = AppScreen.SPLIT_FOLDERS,
                        splitPreview = computeSplitPreview(it)
                    )
                }
            }
            state.renameCount > 0 -> {
                _uiState.update {
                    it.copy(
                        currentScreen = AppScreen.RENAME,
                        renamePreview = computeRenamePreview(it)
                    )
                }
            }
            state.metadataCount > 0 -> {
                val firstMetaId = state.selectedVideos.firstOrNull { it.metadataEnabled }?.id
                _uiState.update {
                    it.copy(
                        currentScreen = AppScreen.EDIT_METADATA,
                        activeMetadataVideoId = firstMetaId
                    )
                }
            }
        }
    }

    // Split configuration updaters
    fun updateFilesPerFolder(count: Int) {
        val safe = count.coerceAtLeast(1)
        _uiState.update { state ->
            val updated = state.copy(splitConfig = state.splitConfig.copy(filesPerFolder = safe))
            updated.copy(
                splitPreview = computeSplitPreview(updated),
                renamePreview = computeRenamePreview(updated)
            )
        }
    }

    fun updateFolderBaseName(baseName: String) {
        _uiState.update { state ->
            val updated = state.copy(splitConfig = state.splitConfig.copy(folderBaseName = baseName))
            updated.copy(
                splitPreview = computeSplitPreview(updated),
                renamePreview = computeRenamePreview(updated)
            )
        }
    }

    fun updateFolderStartNumber(startNumber: String) {
        val digitsOnly = startNumber.filter { it.isDigit() }.take(6)
        _uiState.update { state ->
            val updated = state.copy(splitConfig = state.splitConfig.copy(folderStartNumberText = digitsOnly))
            updated.copy(
                splitPreview = computeSplitPreview(updated),
                renamePreview = computeRenamePreview(updated)
            )
        }
    }

    fun updateFolderSeparator(separator: SeparatorOption) {
        _uiState.update { state ->
            val updated = state.copy(splitConfig = state.splitConfig.copy(folderSeparator = separator))
            updated.copy(
                splitPreview = computeSplitPreview(updated),
                renamePreview = computeRenamePreview(updated)
            )
        }
    }

    fun updateResetRenamePerFolder(reset: Boolean) {
        _uiState.update { state ->
            val updated = state.copy(splitConfig = state.splitConfig.copy(resetRenamePerFolder = reset))
            updated.copy(renamePreview = computeRenamePreview(updated))
        }
    }

    fun updateReuseExistingFolders(reuse: Boolean) {
        _uiState.update { state ->
            state.copy(splitConfig = state.splitConfig.copy(reuseExistingFolders = reuse))
        }
    }

    fun refreshTargetLocationStatus() {
        viewModelScope.launch {
            val prefs = _uiState.value.preferences
            val activeUri = _uiState.value.activeTargetUri
            val status = withContext(Dispatchers.IO) {
                when {
                    activeUri != null -> {
                        repository.validateTargetLocation(
                            activeUri.toString(),
                            repository.resolveReadableTargetLabel(activeUri)
                        )
                    }
                    prefs.rememberDefaultTarget && !prefs.savedTargetTreeUri.isNullOrBlank() -> {
                        repository.validateTargetLocation(prefs.savedTargetTreeUri, prefs.savedTargetLabel)
                    }
                    else -> TargetLocationStatus.SameAsSource
                }
            }
            _uiState.update {
                it.copy(
                    targetLocationStatus = status,
                    activeTargetUri = if (status is TargetLocationStatus.Connected) status.uri else it.activeTargetUri
                )
            }
        }
    }

    fun onTargetFolderPicked(treeUri: Uri) {
        repository.takePersistablePermission(treeUri)
        val label = repository.resolveReadableTargetLabel(treeUri)
        val remember = _uiState.value.preferences.rememberDefaultTarget
        if (remember) {
            preferencesManager.saveTargetLocation(treeUri.toString(), label)
        }
        val status = TargetLocationStatus.Connected(
            uri = treeUri,
            label = label,
            isRemovableDrive = ClipTagRepository.isRemovableDriveUri(treeUri)
        )
        _uiState.update { state ->
            state.copy(
                activeTargetUri = treeUri,
                targetLocationStatus = status,
                preferences = if (remember) {
                    state.preferences.copy(savedTargetTreeUri = treeUri.toString(), savedTargetLabel = label)
                } else {
                    state.preferences
                },
                statusMessage = "Target set to $label"
            )
        }
    }

    fun resetTargetLocation() {
        preferencesManager.saveTargetLocation(null, null)
        _uiState.update { state ->
            state.copy(
                activeTargetUri = null,
                targetLocationStatus = TargetLocationStatus.SameAsSource,
                preferences = state.preferences.copy(savedTargetTreeUri = null, savedTargetLabel = null),
                statusMessage = "Target reset to source folder"
            )
        }
    }

    fun toggleRememberDefaultTarget(enabled: Boolean) {
        preferencesManager.setRememberDefaultTarget(enabled)
        val activeUri = _uiState.value.activeTargetUri
        if (enabled && activeUri != null) {
            val label = repository.resolveReadableTargetLabel(activeUri)
            preferencesManager.saveTargetLocation(activeUri.toString(), label)
            _uiState.update {
                it.copy(
                    preferences = it.preferences.copy(
                        rememberDefaultTarget = true,
                        savedTargetTreeUri = activeUri.toString(),
                        savedTargetLabel = label
                    )
                )
            }
        } else if (!enabled) {
            preferencesManager.saveTargetLocation(null, null)
            _uiState.update {
                it.copy(
                    preferences = it.preferences.copy(
                        rememberDefaultTarget = false,
                        savedTargetTreeUri = null,
                        savedTargetLabel = null
                    )
                )
            }
        } else {
            _uiState.update { it.copy(preferences = it.preferences.copy(rememberDefaultTarget = enabled)) }
        }
    }

    fun applyFolderPreset(baseName: String, startNumber: String, separator: SeparatorOption) {
        _uiState.update { state ->
            val updated = state.copy(
                splitConfig = state.splitConfig.copy(
                    folderBaseName = baseName,
                    folderStartNumberText = startNumber,
                    folderSeparator = separator
                )
            )
            updated.copy(
                splitPreview = computeSplitPreview(updated),
                renamePreview = computeRenamePreview(updated)
            )
        }
    }

    fun continueFromSplit() {
        val state = _uiState.value
        if (state.targetLocationStatus is TargetLocationStatus.Disconnected) {
            _uiState.update {
                it.copy(statusMessage = state.targetLocationStatus.reason)
            }
            return
        }
        when {
            state.renameCount > 0 -> {
                _uiState.update {
                    it.copy(
                        currentScreen = AppScreen.RENAME,
                        renamePreview = computeRenamePreview(it)
                    )
                }
            }
            state.metadataCount > 0 -> {
                val firstMetaId = state.selectedVideos.firstOrNull { it.metadataEnabled }?.id
                _uiState.update {
                    it.copy(
                        currentScreen = AppScreen.EDIT_METADATA,
                        activeMetadataVideoId = firstMetaId
                    )
                }
            }
            else -> startBatchProcessing()
        }
    }

    // Rename configuration updaters
    fun updateBaseName(baseName: String) {
        _uiState.update { state ->
            val updated = state.copy(renameConfig = state.renameConfig.copy(baseName = baseName))
            updated.copy(renamePreview = computeRenamePreview(updated))
        }
    }

    fun updateStartNumber(startNumber: String) {
        val digitsOnly = startNumber.filter { it.isDigit() }.take(6)
        _uiState.update { state ->
            val updated = state.copy(renameConfig = state.renameConfig.copy(startNumberText = digitsOnly))
            updated.copy(renamePreview = computeRenamePreview(updated))
        }
    }

    fun updateSeparator(separator: SeparatorOption) {
        _uiState.update { state ->
            val updated = state.copy(renameConfig = state.renameConfig.copy(separator = separator))
            updated.copy(renamePreview = computeRenamePreview(updated))
        }
    }

    fun updateSyncTitleWithFilename(enabled: Boolean) {
        _uiState.update { state ->
            state.copy(renameConfig = state.renameConfig.copy(syncTitleWithFilename = enabled))
        }
    }

    fun applyRenamePreset(baseName: String, startNumber: String, separator: SeparatorOption) {
        _uiState.update { state ->
            val updated = state.copy(
                renameConfig = state.renameConfig.copy(
                    baseName = baseName,
                    startNumberText = startNumber,
                    separator = separator
                )
            )
            updated.copy(renamePreview = computeRenamePreview(updated))
        }
    }

    fun continueFromRename() {
        val state = _uiState.value
        if (state.metadataCount > 0) {
            val firstMetaId = state.selectedVideos.firstOrNull { it.metadataEnabled }?.id
            _uiState.update {
                it.copy(
                    currentScreen = AppScreen.EDIT_METADATA,
                    activeMetadataVideoId = firstMetaId
                )
            }
        } else {
            startBatchProcessing()
        }
    }

    fun toggleMetadataMode() {
        _uiState.update { state ->
            val nextMode = !state.perVideoMetadataMode
            val firstId = state.activeMetadataVideoId
                ?: state.selectedVideos.firstOrNull { it.metadataEnabled }?.id
            val perMap = if (nextMode && state.perVideoMetadata.isEmpty()) {
                state.selectedVideos
                    .filter { it.metadataEnabled }
                    .associate { it.id to state.batchMetadata }
            } else {
                state.perVideoMetadata
            }
            state.copy(
                perVideoMetadataMode = nextMode,
                activeMetadataVideoId = firstId,
                perVideoMetadata = perMap
            )
        }
    }

    fun selectActiveMetadataVideo(videoId: String) {
        _uiState.update { state ->
            val map = if (videoId in state.perVideoMetadata) {
                state.perVideoMetadata
            } else {
                state.perVideoMetadata + (videoId to state.batchMetadata)
            }
            state.copy(activeMetadataVideoId = videoId, perVideoMetadata = map)
        }
    }

    fun currentMetadataInput(): VideoMetadataInput {
        val state = _uiState.value
        return if (state.perVideoMetadataMode) {
            val id = state.activeMetadataVideoId
            state.perVideoMetadata[id] ?: state.batchMetadata
        } else {
            state.batchMetadata
        }
    }

    fun updateMetadataField(transform: (VideoMetadataInput) -> VideoMetadataInput) {
        _uiState.update { state ->
            if (state.perVideoMetadataMode && state.activeMetadataVideoId != null) {
                val id = state.activeMetadataVideoId
                val current = state.perVideoMetadata[id] ?: state.batchMetadata
                state.copy(perVideoMetadata = state.perVideoMetadata + (id to transform(current)))
            } else {
                state.copy(batchMetadata = transform(state.batchMetadata))
            }
        }
    }

    fun startBatchProcessing() {
        val state = _uiState.value
        val activeItems = state.selectedVideos.filter { it.splitEnabled || it.renameEnabled || it.metadataEnabled }
        if (activeItems.isEmpty() || state.isProcessing) return

        val hasSplit = activeItems.any { it.splitEnabled }
        if (hasSplit && state.targetLocationStatus is TargetLocationStatus.Disconnected) {
            _uiState.update { it.copy(statusMessage = state.targetLocationStatus.reason) }
            return
        }

        val jobId = UUID.randomUUID().toString()
        val folderTreeUriStr = state.currentFolderUri?.toString().orEmpty()
        val destTreeUriStr = if (hasSplit) {
            when (val t = state.targetLocationStatus) {
                is TargetLocationStatus.Connected -> t.uri.toString()
                else -> folderTreeUriStr
            }
        } else {
            folderTreeUriStr
        }
        val folderLabel = when {
            hasSplit && state.targetLocationStatus is TargetLocationStatus.Connected -> state.targetLocationStatus.label
            else -> state.currentFolderLabel
        }
        val splitCfg = state.splitConfig
        val renameCfg = state.renameConfig
        val batchMeta = state.batchMetadata
        val perMetaMap = state.perVideoMetadata
        val perVideoMode = state.perVideoMetadataMode
        val deepBinaryScrub = state.preferences.deepBinaryScrub
        val existingNames = state.existingFolderNames

        _uiState.update {
            it.copy(
                currentScreen = AppScreen.PROCESSING,
                isProcessing = true,
                totalProcessingCount = activeItems.size,
                doneProcessingCount = 0,
                currentActionLabel = "Preparing job checkpoint...",
                speedEtaLabel = "",
                isPauseRequested = false,
                isCancelRequested = false,
                batchSummary = null,
                processingRows = emptyList()
            )
        }

        // Write full checkpoint queue to SQLite on IO thread so ONLY jobId crosses Intent boundary!
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val fullRenamePreview = RenameEngine.buildPreview(
                    videos = state.allLoadedVideos,
                    config = renameCfg,
                    existingFolderNames = existingNames,
                    splitConfig = if (activeItems.any { it.splitEnabled }) splitCfg else null,
                    maxPreviewItems = Int.MAX_VALUE
                )
                val renameTargetMap = HashMap<String, String>(fullRenamePreview.size * 2)
                fullRenamePreview.forEach { renameTargetMap[it.videoId] = it.targetName }

                var splitSeq = 0
                val checkpointItems = activeItems.mapIndexed { idx, item ->
                    val folderName = if (item.splitEnabled) {
                        val fIdx = SplitEngine.folderIndexForItem(splitSeq, splitCfg.filesPerFolder)
                        splitSeq++
                        SplitEngine.buildFolderName(splitCfg, fIdx)
                    } else null

                    CheckpointDatabase.CheckpointItemRow(
                        jobId = jobId,
                        seqIndex = idx,
                        videoId = item.id,
                        uriString = item.uri.toString(),
                        documentId = item.documentId,
                        parentDocumentId = item.parentDocumentId,
                        originalName = item.displayName,
                        currentName = item.displayName,
                        sizeBytes = item.sizeBytes,
                        mimeType = item.mimeType,
                        splitEnabled = item.splitEnabled,
                        renameEnabled = item.renameEnabled,
                        metadataEnabled = item.metadataEnabled,
                        targetFolderName = folderName,
                        targetFileName = renameTargetMap[item.id],
                        status = ItemStatus.PENDING,
                        detailMessage = "",
                        didMove = false,
                        didRename = false,
                        didUpdateMeta = false,
                        metaSkipped = false
                    )
                }

                val now = System.currentTimeMillis()
                val jobPayload = CheckpointDatabase.JobConfigPayload(
                    jobId = jobId,
                    folderTreeUriString = folderTreeUriStr,
                    destTreeUriString = destTreeUriStr,
                    folderLabel = folderLabel,
                    status = JobRunStatus.RUNNING,
                    totalCount = checkpointItems.size,
                    splitConfigJson = CheckpointDatabase.Codecs.encodeSplit(splitCfg),
                    renameConfigJson = CheckpointDatabase.Codecs.encodeRename(renameCfg),
                    batchMetaJson = CheckpointDatabase.Codecs.encodeMetadata(batchMeta),
                    perVideoMetaJson = CheckpointDatabase.Codecs.encodePerVideoMeta(perMetaMap),
                    perVideoMode = perVideoMode,
                    deepBinaryScrub = deepBinaryScrub,
                    createdAtMs = now,
                    updatedAtMs = now
                )
                checkpointDb.createJob(jobPayload, checkpointItems)
            }

            BatchProcessingService.startJob(appContext, jobId)
        }
    }

    fun resumeUnfinishedJob() {
        val unfinished = _uiState.value.unfinishedJob ?: return
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.PROCESSING,
                isProcessing = true,
                totalProcessingCount = unfinished.totalCount,
                doneProcessingCount = unfinished.completedCount,
                currentActionLabel = "Resuming from checkpoint...",
                isPauseRequested = false,
                isCancelRequested = false,
                batchSummary = null
            )
        }
        BatchProcessingService.startJob(appContext, unfinished.jobId)
    }

    fun dismissUnfinishedJob() {
        val unfinished = _uiState.value.unfinishedJob ?: return
        checkpointDb.clearCheckpoint(unfinished.jobId)
        _uiState.update { it.copy(unfinishedJob = null, statusMessage = "Unfinished job cleared") }
    }

    fun requestPauseProcessing() {
        BatchProcessingService.pauseJob(appContext)
    }

    fun requestCancelProcessing() {
        BatchProcessingService.cancelJob(appContext)
    }

    fun undoJob(record: JobHistoryRecord) {
        if (record.undone || record.undoEntries.isEmpty()) return
        viewModelScope.launch {
            val restored = batchProcessor.undoRenameEntries(record.undoEntries)
            val updatedHistory = _uiState.value.history.map {
                if (it.id == record.id) it.copy(undone = true) else it
            }
            historyStore.saveAll(updatedHistory)
            _uiState.update {
                it.copy(
                    history = updatedHistory,
                    statusMessage = "Restored $restored ${if (restored == 1) "filename" else "filenames"} in place"
                )
            }
        }
    }

    fun clearHistory() {
        historyStore.clear()
        _uiState.update { it.copy(history = emptyList(), statusMessage = "History cleared") }
    }

    fun inspectVideo(item: VideoItem) {
        _uiState.update {
            it.copy(showInspectorSheet = true, isInspecting = true, inspectedVideo = null)
        }
        viewModelScope.launch {
            val info = repository.inspectVideo(item)
            _uiState.update { it.copy(isInspecting = false, inspectedVideo = info) }
        }
    }

    fun dismissInspector() {
        _uiState.update { it.copy(showInspectorSheet = false, isInspecting = false) }
    }

    fun setDarkTheme(enabled: Boolean) {
        preferencesManager.setDarkTheme(enabled)
        _uiState.update { it.copy(preferences = it.preferences.copy(darkTheme = enabled)) }
    }

    fun setDefaultSeparator(separator: SeparatorOption) {
        preferencesManager.setDefaultSeparator(separator)
        _uiState.update { state ->
            val updated = state.copy(
                preferences = state.preferences.copy(defaultSeparator = separator),
                renameConfig = state.renameConfig.copy(separator = separator)
            )
            updated.copy(renamePreview = computeRenamePreview(updated))
        }
    }

    fun setDefaultPadding(padding: String) {
        preferencesManager.setDefaultPadding(padding)
        _uiState.update { state ->
            val updated = state.copy(
                preferences = state.preferences.copy(defaultPadding = padding),
                renameConfig = state.renameConfig.copy(startNumberText = padding)
            )
            updated.copy(renamePreview = computeRenamePreview(updated))
        }
    }

    fun setDefaultStripSourceMetadata(strip: Boolean) {
        preferencesManager.setDefaultStripSourceMetadata(strip)
        _uiState.update { state ->
            state.copy(
                preferences = state.preferences.copy(defaultStripSourceMetadata = strip),
                batchMetadata = state.batchMetadata.copy(stripSourceMetadata = strip)
            )
        }
    }

    fun setDeepBinaryScrub(enabled: Boolean) {
        preferencesManager.setDeepBinaryScrub(enabled)
        _uiState.update { state ->
            state.copy(preferences = state.preferences.copy(deepBinaryScrub = enabled))
        }
    }

    fun setReduceMotion(enabled: Boolean) {
        preferencesManager.setReduceMotion(enabled)
        _uiState.update { state ->
            state.copy(preferences = state.preferences.copy(reduceMotion = enabled))
        }
    }

    fun readCrashLog(): String? = CrashLogManager.readLog(appContext)

    fun clearCrashLog() {
        CrashLogManager.clearLog(appContext)
        _uiState.update { it.copy(hasCrashLog = false, statusMessage = "Crash log cleared") }
    }

    fun consumeStatusMessage() {
        _uiState.update { it.copy(statusMessage = null, undoAvailable = false) }
    }

    private fun computeSplitPreview(state: ClipTagUiState): SplitPreviewSummary {
        val count = state.selectedVideos.count { it.splitEnabled }
        return SplitEngine.buildPreview(count, state.splitConfig)
    }

    private fun computeRenamePreview(state: ClipTagUiState): List<RenamePreviewItem> {
        val splitActive = state.selectedVideos.any { it.splitEnabled }
        return RenameEngine.buildPreview(
            videos = state.allLoadedVideos,
            config = state.renameConfig,
            existingFolderNames = state.existingFolderNames,
            splitConfig = if (splitActive) state.splitConfig else null,
            maxPreviewItems = 120 // Keep UI preview snappy even with 3,000+ videos!
        )
    }
}
