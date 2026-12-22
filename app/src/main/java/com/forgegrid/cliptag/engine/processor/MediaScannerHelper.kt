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
