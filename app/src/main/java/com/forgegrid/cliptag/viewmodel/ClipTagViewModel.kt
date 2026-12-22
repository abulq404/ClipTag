package com.forgegrid.cliptag.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.forgegrid.cliptag.data.AppPreferences
import com.forgegrid.cliptag.data.AppScreen
import com.forgegrid.cliptag.data.BatchSummary
import com.forgegrid.cliptag.data.BottomTab
import com.forgegrid.cliptag.data.ClipTagRepository
import com.forgegrid.cliptag.data.HistoryStore
import com.forgegrid.cliptag.data.JobHistoryRecord
import com.forgegrid.cliptag.data.PreferencesManager
import com.forgegrid.cliptag.data.ProcessingRow
import com.forgegrid.cliptag.data.RenameConfig
import com.forgegrid.cliptag.data.RenamePreviewItem
import com.forgegrid.cliptag.data.SeparatorOption
import com.forgegrid.cliptag.data.SortOption
import com.forgegrid.cliptag.data.StorageInfo
import com.forgegrid.cliptag.data.VideoItem
import com.forgegrid.cliptag.data.VideoMetadataInput
import com.forgegrid.cliptag.data.VideoTechnicalInfo
import com.forgegrid.cliptag.engine.processor.BatchProcessor
import com.forgegrid.cliptag.engine.processor.StorageHelper
import com.forgegrid.cliptag.engine.rename.RenameEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

data class ClipTagUiState(
    val currentScreen: AppScreen = AppScreen.SPLASH,
    val activeTab: BottomTab = BottomTab.HOME,
    val preferences: AppPreferences = AppPreferences(),
    val allLoadedVideos: List<VideoItem> = emptyList(),
    val existingFolderNames: Set<String> = emptySet(),
    val currentFolderUri: Uri? = null,
    val currentFolderLabel: String = "Selected Videos",
    val sortOption: SortOption = SortOption.CUSTOM,
    val renameConfig: RenameConfig = RenameConfig(),
    val renamePreview: List<RenamePreviewItem> = emptyList(),
    val perVideoMetadataMode: Boolean = false,
    val activeMetadataVideoId: String? = null,
    val batchMetadata: VideoMetadataInput = VideoMetadataInput(
        date = LocalDate.now().toString()
    ),
    val perVideoMetadata: Map<String, VideoMetadataInput> = emptyMap(),
    val processingRows: List<ProcessingRow> = emptyList(),
    val isCancelRequested: Boolean = false,
    val isProcessing: Boolean = false,
    val batchSummary: BatchSummary? = null,
    val history: List<JobHistoryRecord> = emptyList(),
    val storageInfo: StorageInfo = StorageInfo(0L, 0L),
    val inspectedVideo: VideoTechnicalInfo? = null,
    val isInspecting: Boolean = false,
    val showInspectorSheet: Boolean = false,
    val statusMessage: String? = null,
    val isLoadingPicker: Boolean = false
) {
    val selectedVideos: List<VideoItem> get() = allLoadedVideos.filter { it.isSelected }
    val renameCount: Int get() = selectedVideos.count { it.renameEnabled }
    val metadataCount: Int get() = selectedVideos.count { it.metadataEnabled }
    val doneProcessingCount: Int
        get() = processingRows.count {
            it.status == com.forgegrid.cliptag.data.ItemStatus.DONE ||
                it.status == com.forgegrid.cliptag.data.ItemStatus.SKIPPED ||
                it.status == com.forgegrid.cliptag.data.ItemStatus.FAILED
        }
    val progressFraction: Float
        get() = if (processingRows.isEmpty()) 0f
        else doneProcessingCount.toFloat() / processingRows.size.toFloat()
}

class ClipTagViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = ClipTagRepository(application.applicationContext)
    private val preferencesManager = PreferencesManager(application.applicationContext)
    private val historyStore = HistoryStore(application.applicationContext)
    private val batchProcessor = BatchProcessor(application.applicationContext)
    private val cancelFlag = AtomicBoolean(false)

    private val initialPrefs = preferencesManager.load()
    private val _uiState = MutableStateFlow(
        ClipTagUiState(
            currentScreen = if (initialPrefs.onboardingCompleted) AppScreen.HOME else AppScreen.SPLASH,
            activeTab = BottomTab.HOME,
            preferences = initialPrefs,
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
            storageInfo = StorageHelper.getStorageInfo()
        )
    )
    val uiState: StateFlow<ClipTagUiState> = _uiState.asStateFlow()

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
                storageInfo = if (tab == BottomTab.SETTINGS) StorageHelper.getStorageInfo() else it.storageInfo
            )
        }
    }

    fun openSelectVideos() {
        _uiState.update { it.copy(currentScreen = AppScreen.SELECT_VIDEOS) }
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
            AppScreen.RENAME -> AppScreen.CHOOSE_ACTIONS
            AppScreen.EDIT_METADATA -> {
                if (state.renameCount > 0) AppScreen.RENAME else AppScreen.CHOOSE_ACTIONS
            }
            AppScreen.PROCESSING -> {
                // Request safe cancel rather than abandoning mid-file
                requestCancelProcessing()
                AppScreen.PROCESSING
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
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.HOME,
                activeTab = BottomTab.HOME,
                storageInfo = StorageHelper.getStorageInfo()
            )
        }
    }

    fun onFolderPicked(treeUri: Uri) {
        repository.takePersistablePermission(treeUri)
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingPicker = true) }
            val (videos, names) = repository.loadVideosFromTree(treeUri)
            val label = repository.resolveFolderLabel(treeUri)
            _uiState.update { state ->
                val updated = state.copy(
                    isLoadingPicker = false,
                    allLoadedVideos = videos,
                    existingFolderNames = names,
                    currentFolderUri = treeUri,
                    currentFolderLabel = label,
                    currentScreen = AppScreen.SELECT_VIDEOS,
                    statusMessage = if (videos.isEmpty()) "No videos found in this folder." else "Loaded ${videos.size} videos from $label"
                )
                updated.copy(renamePreview = computePreview(updated))
            }
        }
    }

    fun onVideosPicked(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingPicker = true) }
            val loaded = repository.loadVideosFromUris(uris)
            _uiState.update { state ->
                // Merge without duplicating identical URI strings
                val existingUris = state.allLoadedVideos.map { it.uri.toString() }.toSet()
                val merged = state.allLoadedVideos + loaded.filter { it.uri.toString() !in existingUris }
                val updated = state.copy(
                    isLoadingPicker = false,
                    allLoadedVideos = merged,
                    currentFolderLabel = if (state.currentFolderUri != null) state.currentFolderLabel else "Selected Videos",
                    currentScreen = AppScreen.SELECT_VIDEOS,
                    statusMessage = "Added ${loaded.size} ${if (loaded.size == 1) "video" else "videos"}"
                )
                updated.copy(renamePreview = computePreview(updated))
            }
        }
    }

    fun toggleVideoSelected(videoId: String) {
        _uiState.update { state ->
            val list = state.allLoadedVideos.map {
                if (it.id == videoId) it.copy(isSelected = !it.isSelected) else it
            }
            val updated = state.copy(allLoadedVideos = list)
            updated.copy(renamePreview = computePreview(updated))
        }
    }

    fun selectAllVideos() {
        _uiState.update { state ->
            val allSelected = state.allLoadedVideos.isNotEmpty() && state.allLoadedVideos.all { it.isSelected }
            val list = state.allLoadedVideos.map { it.copy(isSelected = !allSelected) }
            val updated = state.copy(allLoadedVideos = list)
            updated.copy(renamePreview = computePreview(updated))
        }
    }

    fun removeVideoFromQueue(videoId: String) {
        _uiState.update { state ->
            val list = state.allLoadedVideos.filterNot { it.id == videoId }
            val updated = state.copy(allLoadedVideos = list)
            updated.copy(renamePreview = computePreview(updated))
        }
    }

    fun clearQueue() {
        _uiState.update {
            it.copy(
                allLoadedVideos = emptyList(),
                existingFolderNames = emptySet(),
                currentFolderUri = null,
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

    fun toggleRenameAction(videoId: String) {
        _uiState.update { state ->
            val list = state.allLoadedVideos.map {
                if (it.id == videoId) it.copy(renameEnabled = !it.renameEnabled) else it
            }
            val updated = state.copy(allLoadedVideos = list)
            updated.copy(renamePreview = computePreview(updated))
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
            updated.copy(renamePreview = computePreview(updated))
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
            updated.copy(renamePreview = computePreview(updated))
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
            updated.copy(renamePreview = computePreview(updated))
        }
    }

    fun continueFromChooseActions() {
        val state = _uiState.value
        val active = state.selectedVideos.filter { it.renameEnabled || it.metadataEnabled }
        if (active.isEmpty()) {
            _uiState.update { it.copy(statusMessage = "Enable Rename or Metadata on at least 1 video.") }
            return
        }
        when {
            state.renameCount > 0 -> {
                _uiState.update {
                    it.copy(
                        currentScreen = AppScreen.RENAME,
                        renamePreview = computePreview(it)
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

    fun updateBaseName(baseName: String) {
        _uiState.update { state ->
            val updated = state.copy(renameConfig = state.renameConfig.copy(baseName = baseName))
            updated.copy(renamePreview = computePreview(updated))
        }
    }

    fun updateStartNumber(startNumber: String) {
        val digitsOnly = startNumber.filter { it.isDigit() }.take(6)
        _uiState.update { state ->
            val updated = state.copy(renameConfig = state.renameConfig.copy(startNumberText = digitsOnly))
            updated.copy(renamePreview = computePreview(updated))
        }
    }

    fun updateSeparator(separator: SeparatorOption) {
        _uiState.update { state ->
            val updated = state.copy(renameConfig = state.renameConfig.copy(separator = separator))
            updated.copy(renamePreview = computePreview(updated))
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
            updated.copy(renamePreview = computePreview(updated))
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
        val activeItems = state.selectedVideos.filter { it.renameEnabled || it.metadataEnabled }
        if (activeItems.isEmpty() || state.isProcessing) return

        val preview = computePreview(state)
        val targetNameMap = preview.associate { it.videoId to it.targetName }
        val syncTitle = state.renameConfig.syncTitleWithFilename
        val usePerVideo = state.perVideoMetadataMode
        val batchMeta = state.batchMetadata
        val perMetaMap = state.perVideoMetadata
        val folderLabel = state.currentFolderLabel

        cancelFlag.set(false)
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.PROCESSING,
                isProcessing = true,
                isCancelRequested = false,
                batchSummary = null,
                processingRows = emptyList()
            )
        }

        viewModelScope.launch {
            val output = batchProcessor.processBatch(
                items = activeItems,
                targetNamesByVideoId = targetNameMap,
                metadataForVideo = { item, newFileName ->
                    val base = if (usePerVideo) perMetaMap[item.id] ?: batchMeta else batchMeta
                    if (syncTitle && item.renameEnabled) {
                        val dot = newFileName.lastIndexOf('.')
                        val stem = if (dot > 0) newFileName.substring(0, dot) else newFileName
                        base.copy(title = stem)
                    } else {
                        base
                    }
                },
                shouldCancel = { cancelFlag.get() },
                onRowUpdate = { updatedRows ->
                    _uiState.update { it.copy(processingRows = updatedRows) }
                }
            )

            // Save real job history record
            val summary = output.summary
            val record = JobHistoryRecord(
                id = UUID.randomUUID().toString(),
                title = folderLabel,
                timestampMs = System.currentTimeMillis(),
                totalCount = summary.totalCount,
                renamedCount = summary.renamedCount,
                metadataUpdatedCount = summary.metadataUpdatedCount,
                skippedCount = summary.skippedCount,
                failedCount = summary.failedCount,
                folderLabel = folderLabel,
                swatchIndex = (state.history.size) % 6,
                undoEntries = output.undoEntries
            )
            val newHistory = listOf(record) + _uiState.value.history
            historyStore.saveAll(newHistory)

            // Update queue display names/URIs for files that finished so re-inspecting works immediately
            val rowById = summary.rows.associateBy { it.videoId }
            val updatedQueue = _uiState.value.allLoadedVideos.map { item ->
                val row = rowById[item.id]
                if (row != null) {
                    item.copy(uri = row.currentUri, displayName = row.displayName)
                } else {
                    item
                }
            }

            _uiState.update {
                it.copy(
                    allLoadedVideos = updatedQueue,
                    isProcessing = false,
                    isCancelRequested = false,
                    batchSummary = summary,
                    history = newHistory,
                    storageInfo = StorageHelper.getStorageInfo(),
                    currentScreen = AppScreen.FINISHED
                )
            }
        }
    }

    fun requestCancelProcessing() {
        cancelFlag.set(true)
        _uiState.update {
            it.copy(
                isCancelRequested = true,
                statusMessage = "Stopping safely after the current video..."
            )
        }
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
        _uiState.update {
            it.copy(
                history = emptyList(),
                statusMessage = "History cleared"
            )
        }
    }

    fun inspectVideo(item: VideoItem) {
        _uiState.update {
            it.copy(showInspectorSheet = true, isInspecting = true, inspectedVideo = null)
        }
        viewModelScope.launch {
            val info = repository.inspectVideo(item)
            _uiState.update {
                it.copy(isInspecting = false, inspectedVideo = info)
            }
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
            updated.copy(renamePreview = computePreview(updated))
        }
    }

    fun setDefaultPadding(padding: String) {
        preferencesManager.setDefaultPadding(padding)
        _uiState.update { state ->
            val updated = state.copy(
                preferences = state.preferences.copy(defaultPadding = padding),
                renameConfig = state.renameConfig.copy(startNumberText = padding)
            )
            updated.copy(renamePreview = computePreview(updated))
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

    fun refreshStorage() {
        _uiState.update { it.copy(storageInfo = StorageHelper.getStorageInfo()) }
    }

    fun consumeStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private fun computePreview(state: ClipTagUiState): List<RenamePreviewItem> {
        return RenameEngine.buildPreview(
            videos = state.allLoadedVideos,
            config = state.renameConfig,
            existingFolderNames = state.existingFolderNames
        )
    }
}
