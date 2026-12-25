package com.forgegrid.cliptag.data

import android.net.Uri
import java.util.UUID

enum class AppScreen {
    SPLASH,
    HOME,
    QUEUE,
    HISTORY,
    SETTINGS,
    SELECT_VIDEOS,
    CHOOSE_ACTIONS,
    SPLIT_FOLDERS,
    RENAME,
    EDIT_METADATA,
    PROCESSING,
    FINISHED
}

enum class BottomTab(val screen: AppScreen, val label: String) {
    HOME(AppScreen.HOME, "Home"),
    QUEUE(AppScreen.QUEUE, "Queue"),
    HISTORY(AppScreen.HISTORY, "History"),
    SETTINGS(AppScreen.SETTINGS, "Settings")
}

enum class SortOption(val label: String) {
    CUSTOM("Custom order"),
    NAME_ASC("Name A-Z"),
    DATE_DESC("Newest first"),
    SIZE_DESC("Largest first")
}

enum class SeparatorOption(val label: String, val value: String) {
    UNDERSCORE("Underscore ( _ )", "_"),
    SPACE("Space ( )", " "),
    HYPHEN("Hyphen ( - )", "-"),
    DOT("Dot ( . )", "."),
    NONE("None", "")
}

enum class ItemStatus(val label: String) {
    PENDING("Pending"),
    WORKING("Working"),
    DONE("Done"),
    SKIPPED("Skipped"),
    FAILED("Failed")
}

enum class JobRunStatus {
    IDLE,
    RUNNING,
    PAUSED,
    CANCELLED,
    FINISHED
}

data class VideoItem(
    val id: String = UUID.randomUUID().toString(),
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long = 0L,
    val durationMs: Long = 0L,
    val mimeType: String = "video/mp4",
    val parentTreeUri: Uri? = null,
    val documentId: String = "",
    val parentDocumentId: String = "",
    val isSelected: Boolean = true,
    val splitEnabled: Boolean = false,
    val renameEnabled: Boolean = true,
    val metadataEnabled: Boolean = true,
    val swatchIndex: Int = 0
) {
    val extension: String
        get() {
            val dot = displayName.lastIndexOf('.')
            return if (dot > 0 && dot < displayName.length - 1) {
                displayName.substring(dot + 1)
            } else ""
        }

    val nameWithoutExtension: String
        get() {
            val dot = displayName.lastIndexOf('.')
            return if (dot > 0 && dot < displayName.length - 1) {
                displayName.substring(0, dot)
            } else displayName
        }

    val isMp4Family: Boolean
        get() {
            val ext = extension.lowercase()
            return ext == "mp4" || ext == "mov" || ext == "m4v" ||
                mimeType.equals("video/mp4", ignoreCase = true) ||
                mimeType.equals("video/quicktime", ignoreCase = true) ||
                mimeType.equals("video/x-m4v", ignoreCase = true)
        }
}

data class SplitConfig(
    val filesPerFolder: Int = 100,
    val folderBaseName: String = "",
    val folderStartNumberText: String = "01",
    val folderSeparator: SeparatorOption = SeparatorOption.UNDERSCORE,
    val resetRenamePerFolder: Boolean = true,
    val reuseExistingFolders: Boolean = true
)

data class SplitFolderRange(
    val folderIndex: Int,
    val folderName: String,
    val startPosition: Int,
    val endPosition: Int
)

data class SplitPreviewSummary(
    val totalFiles: Int,
    val filesPerFolder: Int,
    val folderCount: Int,
    val firstRange: SplitFolderRange? = null,
    val lastRange: SplitFolderRange? = null,
    val previewRanges: List<SplitFolderRange> = emptyList()
)

data class RenameConfig(
    val baseName: String = "",
    val startNumberText: String = "001",
    val separator: SeparatorOption = SeparatorOption.UNDERSCORE,
    val syncTitleWithFilename: Boolean = false
)

data class RenamePreviewItem(
    val videoId: String,
    val originalName: String,
    val targetName: String,
    val folderName: String? = null,
    val hasCollisionAdjustment: Boolean = false
)

data class VideoMetadataInput(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val genre: String = "",
    val date: String = "",
    val comment: String = "",
    val copyright: String = "",
    val encoder: String = "",
    val description: String = "",
    val keywords: String = "",
    val stripSourceMetadata: Boolean = true,
    val resetTimestamps: Boolean = false
)

data class VideoTechnicalInfo(
    val displayName: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val bitrateBps: Long,
    val mimeType: String,
    val existingTags: Map<String, String> = emptyMap(),
    val isEditableContainer: Boolean = true
)

data class ProcessingRow(
    val videoId: String,
    val originalUri: Uri,
    val currentUri: Uri,
    val originalName: String,
    val displayName: String,
    val targetFolderName: String? = null,
    val status: ItemStatus = ItemStatus.PENDING,
    val detailMessage: String = "",
    val didMove: Boolean = false,
    val didRename: Boolean = false,
    val didUpdateMetadata: Boolean = false,
    val metadataSkipped: Boolean = false
)

data class BatchSummary(
    val jobId: String = "",
    val totalCount: Int,
    val movedCount: Int = 0,
    val foldersCreatedCount: Int = 0,
    val renamedCount: Int,
    val metadataUpdatedCount: Int,
    val skippedCount: Int,
    val failedCount: Int,
    val cancelled: Boolean,
    val paused: Boolean = false,
    val folderUri: Uri? = null,
    val rows: List<ProcessingRow> = emptyList()
)

data class RenameUndoEntry(
    val uriString: String,
    val currentName: String,
    val previousName: String
)

data class JobHistoryRecord(
    val id: String,
    val title: String,
    val timestampMs: Long,
    val totalCount: Int,
    val movedCount: Int = 0,
    val foldersCreatedCount: Int = 0,
    val renamedCount: Int,
    val metadataUpdatedCount: Int,
    val skippedCount: Int,
    val failedCount: Int,
    val folderLabel: String,
    val swatchIndex: Int,
    val undoEntries: List<RenameUndoEntry> = emptyList(),
    val undone: Boolean = false
) {
    val summaryText: String
        get() {
            val parts = mutableListOf<String>()
            if (movedCount > 0) {
                parts.add("$movedCount split into $foldersCreatedCount ${if (foldersCreatedCount == 1) "folder" else "folders"}")
            }
            if (renamedCount > 0) {
                parts.add("$renamedCount renamed")
            }
            if (metadataUpdatedCount > 0) {
                parts.add("$metadataUpdatedCount tagged")
            }
            return if (parts.isNotEmpty()) parts.joinToString(" • ")
            else "$totalCount ${if (totalCount == 1) "video" else "videos"} finished"
        }
}

data class UnfinishedJobSummary(
    val jobId: String,
    val folderLabel: String,
    val totalCount: Int,
    val completedCount: Int,
    val pendingCount: Int,
    val status: JobRunStatus,
    val updatedAtMs: Long
)

data class AppPreferences(
    val darkTheme: Boolean = false,
    val onboardingCompleted: Boolean = false,
    val defaultSeparator: SeparatorOption = SeparatorOption.UNDERSCORE,
    val defaultPadding: String = "001",
    val defaultStripSourceMetadata: Boolean = true,
    val fastListMode: Boolean = true,
    val deepBinaryScrub: Boolean = false,
    val rememberDefaultTarget: Boolean = true,
    val savedTargetTreeUri: String? = null,
    val savedTargetLabel: String? = null,
    val reduceMotion: Boolean = false
)

sealed class TargetLocationStatus {
    data object SameAsSource : TargetLocationStatus()
    data class Connected(val uri: Uri, val label: String, val isRemovableDrive: Boolean) : TargetLocationStatus()
    data class Disconnected(val label: String, val reason: String) : TargetLocationStatus()
}

data class StorageInfo(
    val availableBytes: Long,
    val totalBytes: Long
)
