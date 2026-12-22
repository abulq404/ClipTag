package com.forgegrid.cliptag

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.forgegrid.cliptag.data.AppScreen
import com.forgegrid.cliptag.data.BottomTab
import com.forgegrid.cliptag.ui.components.ClipTagBottomNavBar
import com.forgegrid.cliptag.ui.components.MetadataInspectorSheet
import com.forgegrid.cliptag.ui.screens.ChooseActionsScreen
import com.forgegrid.cliptag.ui.screens.EditMetadataScreen
import com.forgegrid.cliptag.ui.screens.FinishedScreen
import com.forgegrid.cliptag.ui.screens.HistoryScreen
import com.forgegrid.cliptag.ui.screens.HomeScreen
import com.forgegrid.cliptag.ui.screens.ProcessingScreen
import com.forgegrid.cliptag.ui.screens.QueueScreen
import com.forgegrid.cliptag.ui.screens.RenameScreen
import com.forgegrid.cliptag.ui.screens.SelectVideosScreen
import com.forgegrid.cliptag.ui.screens.SettingsScreen
import com.forgegrid.cliptag.ui.screens.SplashScreen
import com.forgegrid.cliptag.ui.screens.SplitFoldersScreen
import com.forgegrid.cliptag.ui.theme.ClipTagIndigo
import com.forgegrid.cliptag.ui.theme.ClipTagSplashBg
import com.forgegrid.cliptag.ui.theme.ClipTagTheme
import com.forgegrid.cliptag.viewmodel.ClipTagViewModel

@Composable
fun ClipTagApp(
    viewModel: ClipTagViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var pendingStartAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    // Android 13+ runtime POST_NOTIFICATIONS permission launcher (still runs gracefully if denied)
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        pendingStartAction?.invoke()
        pendingStartAction = null
    }

    val startWithNotificationPermission: (() -> Unit) -> Unit = { action ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                action()
            } else {
                pendingStartAction = action
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            action()
        }
    }

    // SAF folder picker launcher (persistable read/write URI permission)
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            viewModel.onFolderPicked(treeUri)
        }
    }

    // SAF multi-video document picker launcher
    val videoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            viewModel.onVideosPicked(uris)
        }
    }

    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeStatusMessage()
        }
    }

    val shouldHandleBack = state.currentScreen != AppScreen.HOME && state.currentScreen != AppScreen.SPLASH
    BackHandler(enabled = shouldHandleBack) {
        viewModel.navigateBack()
    }

    val openFolderAction: () -> Unit = {
        val folderUri = state.batchSummary?.folderUri ?: state.currentFolderUri
        val opened = try {
            if (folderUri != null) {
                val rootId = DocumentsContract.getTreeDocumentId(folderUri)
                val docUri = DocumentsContract.buildDocumentUriUsingTree(folderUri, rootId)
                val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(docUri, DocumentsContract.Document.MIME_TYPE_DIR)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(viewIntent)
                true
            } else false
        } catch (_: Exception) {
            false
        }
        if (!opened) {
            try {
                val fallbackIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
                    type = "video/*"
                    addCategory(Intent.CATEGORY_OPENABLE)
                }
                context.startActivity(Intent.createChooser(fallbackIntent, "Open folder"))
            } catch (_: Exception) {
                viewModel.backToHome()
            }
        }
    }

    ClipTagTheme(darkTheme = state.preferences.darkTheme) {
        if (state.currentScreen == AppScreen.SPLASH) {
            SplashScreen(onGetStarted = viewModel::completeSplash)
            return@ClipTagTheme
        }

        val showBottomNav = state.currentScreen in setOf(
            AppScreen.HOME,
            AppScreen.QUEUE,
            AppScreen.HISTORY,
            AppScreen.SETTINGS
        )

        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = {
                SnackbarHost(hostState = snackbarHostState) { data ->
                    Snackbar(
                        snackbarData = data,
                        shape = RoundedCornerShape(14.dp),
                        containerColor = ClipTagSplashBg,
                        contentColor = Color.White,
                        actionColor = ClipTagIndigo
                    )
                }
            },
            bottomBar = {
                if (showBottomNav) {
                    ClipTagBottomNavBar(
                        activeTab = state.activeTab,
                        queueCount = state.allLoadedVideos.size,
                        onTabSelected = viewModel::selectTab
                    )
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(innerPadding)
            ) {
                AnimatedContent(
                    targetState = state.currentScreen,
                    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                    label = "screen_transition"
                ) { screen ->
                    when (screen) {
                        AppScreen.SPLASH -> SplashScreen(onGetStarted = viewModel::completeSplash)
                        AppScreen.HOME -> HomeScreen(
                            recentJobs = state.history,
                            unfinishedJob = state.unfinishedJob,
                            onSelectVideosClick = { viewModel.openSelectVideos(enableSplitPreset = false) },
                            onSplitFoldersClick = {
                                viewModel.openSelectVideos(enableSplitPreset = true)
                                folderPickerLauncher.launch(null)
                            },
                            onResumeJobClick = {
                                startWithNotificationPermission { viewModel.resumeUnfinishedJob() }
                            },
                            onDismissUnfinishedClick = viewModel::dismissUnfinishedJob,
                            onViewAllHistoryClick = { viewModel.selectTab(BottomTab.HISTORY) }
                        )
                        AppScreen.QUEUE -> QueueScreen(
                            videos = state.allLoadedVideos,
                            onSelectVideos = { viewModel.openSelectVideos(enableSplitPreset = false) },
                            onContinueToActions = viewModel::proceedToChooseActions,
                            onMoveUp = viewModel::moveVideoUp,
                            onMoveDown = viewModel::moveVideoDown,
                            onRemove = viewModel::removeVideoFromQueue,
                            onClearAll = viewModel::clearQueue,
                            onInspect = viewModel::inspectVideo
                        )
                        AppScreen.HISTORY -> HistoryScreen(
                            history = state.history,
                            onUndoJob = viewModel::undoJob
                        )
                        AppScreen.SETTINGS -> SettingsScreen(
                            preferences = state.preferences,
                            storageInfo = state.storageInfo,
                            hasCrashLog = state.hasCrashLog,
                            onDarkThemeChange = viewModel::setDarkTheme,
                            onFastListModeChange = { viewModel.toggleFastListMode() },
                            onDefaultSeparatorChange = viewModel::setDefaultSeparator,
                            onDefaultPaddingChange = viewModel::setDefaultPadding,
                            onDefaultStripChange = viewModel::setDefaultStripSourceMetadata,
                            onClearHistory = viewModel::clearHistory,
                            onReadCrashLog = viewModel::readCrashLog,
                            onClearCrashLog = viewModel::clearCrashLog
                        )
                        AppScreen.SELECT_VIDEOS -> SelectVideosScreen(
                            videos = state.allLoadedVideos,
                            skippedJunkCount = state.skippedJunkCount,
                            fastListMode = state.fastListMode,
                            isLoading = state.isLoadingPicker,
                            onBack = viewModel::navigateBack,
                            onPickFolder = { folderPickerLauncher.launch(null) },
                            onPickVideos = { videoPickerLauncher.launch(arrayOf("video/*")) },
                            onToggleFastListMode = viewModel::toggleFastListMode,
                            onToggleSelect = viewModel::toggleVideoSelected,
                            onSelectAllToggle = viewModel::selectAllVideos,
                            onContinue = viewModel::proceedToChooseActions
                        )
                        AppScreen.CHOOSE_ACTIONS -> ChooseActionsScreen(
                            selectedVideos = state.selectedVideos,
                            splitCount = state.splitCount,
                            renameCount = state.renameCount,
                            metadataCount = state.metadataCount,
                            fastListMode = state.fastListMode,
                            currentSort = state.sortOption,
                            onBack = viewModel::navigateBack,
                            onToggleSplit = viewModel::toggleSplitAction,
                            onToggleRename = viewModel::toggleRenameAction,
                            onToggleMetadata = viewModel::toggleMetadataAction,
                            onMoveUp = viewModel::moveVideoUp,
                            onMoveDown = viewModel::moveVideoDown,
                            onSortSelected = viewModel::applySort,
                            onInspectVideo = viewModel::inspectVideo,
                            onContinue = viewModel::continueFromChooseActions
                        )
                        AppScreen.SPLIT_FOLDERS -> SplitFoldersScreen(
                            config = state.splitConfig,
                            preview = state.splitPreview,
                            hasFolderTreeAccess = state.currentFolderUri != null,
                            renameCount = state.renameCount,
                            metadataCount = state.metadataCount,
                            totalActiveCount = state.selectedVideos.count { it.splitEnabled || it.renameEnabled || it.metadataEnabled },
                            onBack = viewModel::navigateBack,
                            onFilesPerFolderChange = viewModel::updateFilesPerFolder,
                            onFolderBaseNameChange = viewModel::updateFolderBaseName,
                            onFolderStartNumberChange = viewModel::updateFolderStartNumber,
                            onFolderSeparatorChange = viewModel::updateFolderSeparator,
                            onResetRenamePerFolderChange = viewModel::updateResetRenamePerFolder,
                            onApplyFolderPreset = viewModel::applyFolderPreset,
                            onPickFolderRequired = { folderPickerLauncher.launch(null) },
                            onContinue = {
                                if (state.renameCount == 0 && state.metadataCount == 0) {
                                    startWithNotificationPermission { viewModel.continueFromSplit() }
                                } else {
                                    viewModel.continueFromSplit()
                                }
                            }
                        )
                        AppScreen.RENAME -> RenameScreen(
                            config = state.renameConfig,
                            previewItems = state.renamePreview,
                            metadataCount = state.metadataCount,
                            totalActiveCount = state.selectedVideos.count { it.splitEnabled || it.renameEnabled || it.metadataEnabled },
                            onBack = viewModel::navigateBack,
                            onBaseNameChange = viewModel::updateBaseName,
                            onStartNumberChange = viewModel::updateStartNumber,
                            onSeparatorChange = viewModel::updateSeparator,
                            onSyncTitleChange = viewModel::updateSyncTitleWithFilename,
                            onApplyPreset = viewModel::applyRenamePreset,
                            onContinue = {
                                if (state.metadataCount == 0) {
                                    startWithNotificationPermission { viewModel.continueFromRename() }
                                } else {
                                    viewModel.continueFromRename()
                                }
                            }
                        )
                        AppScreen.EDIT_METADATA -> EditMetadataScreen(
                            metadataVideos = state.selectedVideos.filter { it.metadataEnabled },
                            totalActiveCount = state.selectedVideos.count { it.splitEnabled || it.renameEnabled || it.metadataEnabled },
                            perVideoMode = state.perVideoMetadataMode,
                            activeVideoId = state.activeMetadataVideoId,
                            metadata = viewModel.currentMetadataInput(),
                            onBack = viewModel::navigateBack,
                            onToggleMode = viewModel::toggleMetadataMode,
                            onSelectVideo = viewModel::selectActiveMetadataVideo,
                            onUpdateMetadata = viewModel::updateMetadataField,
                            onApply = {
                                startWithNotificationPermission { viewModel.startBatchProcessing() }
                            }
                        )
                        AppScreen.PROCESSING -> ProcessingScreen(
                            rows = state.processingRows,
                            totalCount = state.totalProcessingCount,
                            doneCount = state.doneProcessingCount,
                            progressFraction = state.progressFraction,
                            currentActionLabel = state.currentActionLabel,
                            pauseRequested = state.isPauseRequested,
                            cancelRequested = state.isCancelRequested,
                            onBack = viewModel::navigateBack,
                            onPause = viewModel::requestPauseProcessing,
                            onCancel = viewModel::requestCancelProcessing
                        )
                        AppScreen.FINISHED -> {
                            val summary = state.batchSummary
                            if (summary != null) {
                                FinishedScreen(
                                    summary = summary,
                                    onOpenFolder = openFolderAction,
                                    onBackToHome = viewModel::backToHome
                                )
                            } else {
                                HomeScreen(
                                    recentJobs = state.history,
                                    unfinishedJob = state.unfinishedJob,
                                    onSelectVideosClick = { viewModel.openSelectVideos(false) },
                                    onSplitFoldersClick = {
                                        viewModel.openSelectVideos(true)
                                        folderPickerLauncher.launch(null)
                                    },
                                    onResumeJobClick = {
                                        startWithNotificationPermission { viewModel.resumeUnfinishedJob() }
                                    },
                                    onDismissUnfinishedClick = viewModel::dismissUnfinishedJob,
                                    onViewAllHistoryClick = { viewModel.selectTab(BottomTab.HISTORY) }
                                )
                            }
                        }
                    }
                }
            }

            if (state.showInspectorSheet) {
                MetadataInspectorSheet(
                    info = state.inspectedVideo,
                    isLoading = state.isInspecting,
                    onDismiss = viewModel::dismissInspector
                )
            }
        }
    }
}
