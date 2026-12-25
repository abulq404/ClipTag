package com.forgegrid.cliptag.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.forgegrid.cliptag.engine.mp4.Mp4MetadataReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Fast single-pass SAF scanner optimized for 3,000+ videos.
 * - Uses `ContentResolver.query()` ONCE with a slim projection (never `DocumentFile.listFiles()`!).
 * - Skips subdirectories, 0-byte files, `.nomedia`, `.pending-*`, and `.trashed-*` system temp files.
 * - Builds an O(1) `HashSet<String>` of existing names for collision checks.
 */
class ClipTagRepository(private val context: Context) {

    data class FolderScanResult(
        val videos: List<VideoItem>,
        val existingNames: HashSet<String>,
        val skippedJunkCount: Int
    )

    private val videoExtensions = setOf(
        "mp4", "mov", "m4v", "mkv", "webm", "avi", "3gp", "flv", "ts", "wmv", "mpg", "mpeg", "m2ts"
    )

    private fun isJunkFileName(name: String): Boolean {
        val lower = name.lowercase()
        return lower == ".nomedia" ||
            lower.startsWith(".pending-") ||
            lower.startsWith(".trashed-") ||
            lower.startsWith(".cliptag_tmp_")
    }

    fun takePersistablePermission(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            context.contentResolver.takePersistableUriPermission(uri, flags)
        } catch (_: SecurityException) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
        } catch (_: Exception) {
        }
    }

    suspend fun loadVideosFromTree(treeUri: Uri): FolderScanResult =
        withContext(Dispatchers.IO) {
            val items = ArrayList<VideoItem>(512)
            val allNames = HashSet<String>(512)
            var skippedJunk = 0
            try {
                val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootDocId)
                val projection = arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED
                )
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    var index = 0
                    while (cursor.moveToNext()) {
                        val docId = cursor.getString(0) ?: continue
                        val name = cursor.getString(1) ?: continue
                        val mime = cursor.getString(2) ?: ""
                        val size = if (!cursor.isNull(3)) cursor.getLong(3) else 0L
                        val modified = if (!cursor.isNull(4)) cursor.getLong(4) else 0L

                        // Never recurse into or move output subfolders
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue

                        // Skip junk / system temp / zero-byte files cleanly
                        if (isJunkFileName(name) || size <= 0L) {
                            skippedJunk++
                            continue
                        }

                        allNames.add(name)

                        val ext = name.substringAfterLast('.', "").lowercase()
                        val isVideo = mime.startsWith("video/", ignoreCase = true) ||
                            mime == "application/octet-stream" && ext in videoExtensions ||
                            mime.isBlank() && ext in videoExtensions ||
                            ext in videoExtensions
                        if (!isVideo) continue

                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        items.add(
                            VideoItem(
                                uri = docUri,
                                displayName = name,
                                sizeBytes = size,
                                lastModifiedMs = modified,
                                mimeType = if (mime.isNotBlank()) mime else "video/$ext",
                                parentTreeUri = treeUri,
                                documentId = docId,
                                parentDocumentId = rootDocId,
                                isSelected = true,
                                splitEnabled = false,
                                renameEnabled = true,
                                metadataEnabled = true,
                                swatchIndex = index % 6
                            )
                        )
                        index++
                    }
                }
            } catch (_: Exception) {
                // Safe empty return on revoked/inaccessible folder
            }
            items.sortBy { it.displayName.lowercase() }
            FolderScanResult(items, allNames, skippedJunk)
        }

    suspend fun loadVideosFromUris(uris: List<Uri>): Pair<List<VideoItem>, Int> = withContext(Dispatchers.IO) {
        val items = ArrayList<VideoItem>(uris.size)
        var skippedJunk = 0
        uris.forEachIndexed { index, uri ->
            takePersistablePermission(uri)
            var name = "video_${index + 1}.mp4"
            var size = 0L
            var modified = 0L
            val mime = context.contentResolver.getType(uri) ?: "video/mp4"
            try {
                context.contentResolver.query(
                    uri,
                    arrayOf(
                        OpenableColumns.DISPLAY_NAME,
                        OpenableColumns.SIZE,
                        DocumentsContract.Document.COLUMN_LAST_MODIFIED
                    ),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        if (!cursor.isNull(0)) name = cursor.getString(0)
                        if (!cursor.isNull(1)) size = cursor.getLong(1)
                        if (!cursor.isNull(2)) modified = cursor.getLong(2)
                    }
                }
            } catch (_: Exception) {
                try {
                    context.contentResolver.query(
                        uri,
                        arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            if (!cursor.isNull(0)) name = cursor.getString(0)
                            if (!cursor.isNull(1)) size = cursor.getLong(1)
                        }
                    }
                } catch (_: Exception) {
                }
            }

            if (isJunkFileName(name) || size <= 0L && uri.scheme != "content") {
                skippedJunk++
                return@forEachIndexed
            }

            val docId = try {
                if (DocumentsContract.isDocumentUri(context, uri)) DocumentsContract.getDocumentId(uri) else ""
            } catch (_: Exception) {
                ""
            }

            items.add(
                VideoItem(
                    uri = uri,
                    displayName = name,
                    sizeBytes = size,
                    lastModifiedMs = modified,
                    mimeType = mime,
                    parentTreeUri = null,
                    documentId = docId,
                    parentDocumentId = "",
                    isSelected = true,
                    splitEnabled = false,
                    renameEnabled = true,
                    metadataEnabled = true,
                    swatchIndex = index % 6
                )
            )
        }
        Pair(items, skippedJunk)
    }

    suspend fun inspectVideo(item: VideoItem): VideoTechnicalInfo = withContext(Dispatchers.IO) {
        Mp4MetadataReader.readTechnicalInfo(
            context = context,
            uri = item.uri,
            displayName = item.displayName,
            sizeBytes = item.sizeBytes,
            mimeType = item.mimeType,
            isEditableContainer = item.isMp4Family
        )
    }

    fun resolveFolderLabel(treeUri: Uri?): String {
        if (treeUri == null) return "Selected Videos"
        return try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val tail = docId.substringAfterLast(':').substringAfterLast('/')
            if (tail.isBlank()) "Folder" else tail
        } catch (_: Exception) {
            "Folder"
        }
    }

    fun resolveReadableTargetLabel(treeUri: Uri?): String {
        if (treeUri == null) return "Same as source folder"
        return try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val parts = docId.split(":", limit = 2)
            val volume = parts.firstOrNull().orEmpty()
            val subPath = parts.getOrNull(1).orEmpty().trim('/')
            val drivePrefix = when {
                volume.equals("primary", ignoreCase = true) -> "Internal Storage"
                volume.isNotBlank() -> "USB / SD Drive"
                else -> "External Folder"
            }
            if (subPath.isBlank()) drivePrefix
            else "$drivePrefix / ${subPath.replace("/", " / ")}"
        } catch (_: Exception) {
            resolveFolderLabel(treeUri)
        }
    }

    companion object {
        fun isRemovableDriveUri(uri: Uri?): Boolean {
            if (uri == null) return false
            return try {
                if (uri.authority != "com.android.externalstorage.documents") return false
                val docId = if (DocumentsContract.isTreeUri(uri)) {
                    DocumentsContract.getTreeDocumentId(uri)
                } else {
                    DocumentsContract.getDocumentId(uri)
                }
                val volume = docId.substringBefore(':', "")
                volume.isNotBlank() && !volume.equals("primary", ignoreCase = true)
            } catch (_: Exception) {
                false
            }
        }
    }

    fun isRemovableDriveUri(uri: Uri?): Boolean = Companion.isRemovableDriveUri(uri)

    fun validateTargetLocation(savedUriString: String?, savedLabel: String?): TargetLocationStatus {
        if (savedUriString.isNullOrBlank()) return TargetLocationStatus.SameAsSource
        val label = savedLabel?.ifBlank { "Saved Folder" } ?: "Saved Folder"
        val uri = try { Uri.parse(savedUriString) } catch (_: Exception) {
            return TargetLocationStatus.Disconnected(label, "Saved drive not connected — reconnect or choose another folder")
        }

        // Check persisted read/write URI permission
        val hasPerm = try {
            context.contentResolver.persistedUriPermissions.any {
                it.uri == uri && it.isReadPermission && it.isWritePermission
            }
        } catch (_: Exception) {
            false
        }
        if (!hasPerm) {
            return TargetLocationStatus.Disconnected(label, "Permission expired — choose the target folder again")
        }

        // Probe root document accessibility (detects unplugged USB pendrive cleanly without crashing!)
        val accessible = try {
            val rootDocId = DocumentsContract.getTreeDocumentId(uri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(uri, rootDocId)
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                null,
                null,
                null
            )?.use { cursor ->
                cursor.moveToFirst()
            } ?: false
        } catch (_: Exception) {
            false
        }

        return if (accessible) {
            TargetLocationStatus.Connected(
                uri = uri,
                label = resolveReadableTargetLabel(uri),
                isRemovableDrive = isRemovableDriveUri(uri)
            )
        } else {
            TargetLocationStatus.Disconnected(
                label = label,
                reason = "Saved drive not connected — reconnect or choose another folder"
            )
        }
    }
}
