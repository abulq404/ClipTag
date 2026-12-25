package com.forgegrid.cliptag.engine.processor

import android.content.Context
import android.database.Cursor
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import java.io.File

object MediaScannerHelper {

    /**
     * Triggers media store refresh so Samsung Gallery & My Files reflect in-place renames/tags immediately.
     */
    fun notifyUriChanged(context: Context, uri: Uri, displayName: String? = null) {
        try {
            context.contentResolver.notifyChange(uri, null)
        } catch (_: Exception) {
        }

        // Best-effort resolve to filesystem path for MediaScannerConnection (primary storage SAF docs)
        val resolvedPath = resolveDocumentPath(context, uri)
        if (resolvedPath != null) {
            try {
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(resolvedPath),
                    null,
                    null
                )
            } catch (_: Exception) {
            }
        } else if (!displayName.isNullOrBlank()) {
            try {
                // Also probe Movies / DCIM / Download standard folders only if file matches
                val commonDirs = listOf(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                )
                val match = commonDirs.firstNotNullOfOrNull { dir ->
                    val candidate = File(dir, displayName)
                    if (candidate.exists()) candidate.absolutePath else null
                }
                if (match != null) {
                    MediaScannerConnection.scanFile(context, arrayOf(match), null, null)
                }
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Collects modified URIs and flushes `notifyChange` + `MediaScannerConnection.scanFile`
     * in batches (every 25 files, on folder switch, and at job end) instead of per file.
     */
    class BatchMediaNotifier(
        private val context: Context,
        private val batchSize: Int = 25
    ) {
        private val pendingUris = ArrayList<Uri>(batchSize + 4)
        private val pendingPaths = ArrayList<String>(batchSize + 4)

        fun enqueue(uri: Uri, displayName: String? = null) {
            pendingUris.add(uri)
            val resolved = resolveDocumentPath(context, uri)
            if (resolved != null) {
                pendingPaths.add(resolved)
            } else if (!displayName.isNullOrBlank()) {
                val commonDirs = listOf(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                )
                val match = commonDirs.firstNotNullOfOrNull { dir ->
                    val candidate = File(dir, displayName)
                    if (candidate.exists()) candidate.absolutePath else null
                }
                if (match != null) pendingPaths.add(match)
            }
            if (pendingUris.size >= batchSize) {
                flush()
            }
        }

        fun flush() {
            if (pendingUris.isEmpty() && pendingPaths.isEmpty()) return
            val uris = pendingUris.toList()
            val paths = pendingPaths.distinct().toTypedArray()
            pendingUris.clear()
            pendingPaths.clear()

            for (uri in uris) {
                try {
                    context.contentResolver.notifyChange(uri, null)
                } catch (_: Exception) {
                }
            }
            if (paths.isNotEmpty()) {
                try {
                    MediaScannerConnection.scanFile(context, paths, null, null)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun resolveDocumentPath(context: Context, uri: Uri): String? {
        return try {
            if (DocumentsContract.isDocumentUri(context, uri) &&
                uri.authority == "com.android.externalstorage.documents"
            ) {
                val docId = DocumentsContract.getDocumentId(uri)
                val parts = docId.split(":", limit = 2)
                if (parts.size == 2 && parts[0].equals("primary", ignoreCase = true)) {
                    "${Environment.getExternalStorageDirectory().absolutePath}/${parts[1]}"
                } else {
                    null
                }
            } else if (uri.scheme == "file") {
                uri.path
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun queryDisplayName(context: Context, uri: Uri): String? {
        var cursor: Cursor? = null
        return try {
            cursor = context.contentResolver.query(
                uri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )
            if (cursor != null && cursor.moveToFirst()) {
                cursor.getString(0)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            cursor?.close()
        }
    }
}
