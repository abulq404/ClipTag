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
 * Handles SAF folder listing, multi-video picking, persistable URI permissions,
 * and on-demand metadata inspection.
 */
class ClipTagRepository(private val context: Context) {

    private val videoExtensions = setOf("mp4", "mov", "m4v", "mkv", "webm", "avi", "3gp", "wmv", "flv")

    fun takePersistablePermission(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            context.contentResolver.takePersistableUriPermission(uri, flags)
        } catch (_: SecurityException) {
            // Fallback: try read-only persistable grant if provider doesn't allow write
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

    suspend fun loadVideosFromTree(treeUri: Uri): Pair<List<VideoItem>, Set<String>> =
        withContext(Dispatchers.IO) {
            val items = mutableListOf<VideoItem>()
            val allNames = mutableSetOf<String>()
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

                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                        allNames.add(name)

                        val ext = name.substringAfterLast('.', "").lowercase()
                        val isVideo = mime.startsWith("video/", ignoreCase = true) || ext in videoExtensions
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
                                isSelected = true,
                                renameEnabled = true,
                                metadataEnabled = true,
                                swatchIndex = index % 6
                            )
                        )
                        index++
                    }
                }
            } catch (_: Exception) {
                // Safe empty return on inaccessible tree
            }
            items.sortBy { it.displayName.lowercase() }
            Pair(items, allNames)
        }

    suspend fun loadVideosFromUris(uris: List<Uri>): List<VideoItem> = withContext(Dispatchers.IO) {
        val items = mutableListOf<VideoItem>()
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
                // Try simpler query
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

            items.add(
                VideoItem(
                    uri = uri,
                    displayName = name,
                    sizeBytes = size,
                    lastModifiedMs = modified,
                    mimeType = mime,
                    parentTreeUri = null,
                    isSelected = true,
                    renameEnabled = true,
                    metadataEnabled = true,
                    swatchIndex = index % 6
                )
            )
        }
        items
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
}
