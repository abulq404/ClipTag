package com.forgegrid.cliptag.engine.processor

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import com.forgegrid.cliptag.data.BatchSummary
import com.forgegrid.cliptag.data.ItemStatus
import com.forgegrid.cliptag.data.ProcessingRow
import com.forgegrid.cliptag.data.RenameUndoEntry
import com.forgegrid.cliptag.data.VideoItem
import com.forgegrid.cliptag.data.VideoMetadataInput
import com.forgegrid.cliptag.engine.mp4.Mp4EditResult
import com.forgegrid.cliptag.engine.mp4.Mp4MetadataEditor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.UUID

/**
 * Strictly sequential (concurrency = 1) zero-copy in-place video batch processor.
 * Designed for low-storage Android devices (e.g., Samsung Galaxy M14 4G, Android 14+).
 */
class BatchProcessor(private val context: Context) {

    private companion object {
        const val FALLBACK_STORAGE_BUFFER_BYTES = 16L * 1024L * 1024L // 16 MB
    }

    data class BatchRunOutput(
        val summary: BatchSummary,
        val undoEntries: List<RenameUndoEntry>
    )

    suspend fun processBatch(
        items: List<VideoItem>,
        targetNamesByVideoId: Map<String, String>,
        metadataForVideo: (VideoItem, String) -> VideoMetadataInput,
        shouldCancel: () -> Boolean,
        onRowUpdate: (List<ProcessingRow>) -> Unit
    ): BatchRunOutput = withContext(Dispatchers.IO) {
        val rows = items.map { item ->
            ProcessingRow(
                videoId = item.id,
                originalUri = item.uri,
                currentUri = item.uri,
                originalName = item.displayName,
                displayName = item.displayName,
                status = ItemStatus.PENDING
            )
        }.toMutableList()
        onRowUpdate(rows.toList())

        var renamedCount = 0
        var metadataUpdatedCount = 0
        var skippedCount = 0
        var failedCount = 0
        var cancelled = false
        val undoEntries = mutableListOf<RenameUndoEntry>()

        // Pre-pass: check for rename cycles (e.g., swapping 001.mp4 <-> 002.mp4) and stage via temp names first
        val activeRenames = items.filter { it.renameEnabled && targetNamesByVideoId.containsKey(it.id) }
        val targetLowerSet = activeRenames.mapNotNull { targetNamesByVideoId[it.id]?.lowercase() }.toSet()
        val workingUris = mutableMapOf<String, Uri>()
        val workingNames = mutableMapOf<String, String>()
        items.forEach {
            workingUris[it.id] = it.uri
            workingNames[it.id] = it.displayName
        }

        // Only rename conflicting source names out of the way in-place (0 extra bytes!)
        val itemsNeedingTempHop = activeRenames.filter { item ->
            val targetName = targetNamesByVideoId[item.id] ?: return@filter false
            !item.displayName.equals(targetName, ignoreCase = true) &&
                targetLowerSet.contains(item.displayName.lowercase())
        }
        val tempHopMap = mutableMapOf<String, String>()
        for (item in itemsNeedingTempHop) {
            if (shouldCancel()) {
                cancelled = true
                break
            }
            val currentUri = workingUris[item.id] ?: continue
            val extPart = if (item.extension.isNotEmpty()) ".${item.extension}" else ""
            val tmpName = ".cliptag_tmp_${UUID.randomUUID().toString().take(8)}$extPart"
            val renamedUri = tryRenameInPlace(currentUri, tmpName)
            if (renamedUri != null) {
                workingUris[item.id] = renamedUri
                workingNames[item.id] = tmpName
                tempHopMap[item.id] = tmpName
            }
        }

        // Main sequential loop: strictly 1 video at a time
        for (idx in items.indices) {
            if (shouldCancel()) {
                cancelled = true
                break
            }

            val item = items[idx]
            var currentUri = workingUris[item.id] ?: item.uri
            var currentName = workingNames[item.id] ?: item.displayName
            val desiredName = if (item.renameEnabled) targetNamesByVideoId[item.id] else null

            rows[idx] = rows[idx].copy(status = ItemStatus.WORKING, detailMessage = "Working...")
            onRowUpdate(rows.toList())

            var didRename = false
            var didUpdateMeta = false
            var metaSkipped = false
            var errorMessage: String? = null
            var skipReason: String? = null

            // Step A: In-Place Rename (0 extra bytes)
            if (desiredName != null && !currentName.equals(desiredName, ignoreCase = false)) {
                val renamedUri = tryRenameInPlace(currentUri, desiredName)
                if (renamedUri != null) {
                    currentUri = renamedUri
                    currentName = desiredName
                    workingUris[item.id] = renamedUri
                    workingNames[item.id] = desiredName
                    didRename = true
                    renamedCount++
                    undoEntries.add(
                        RenameUndoEntry(
                            uriString = renamedUri.toString(),
                            currentName = desiredName,
                            previousName = item.displayName
                        )
                    )
                    MediaScannerHelper.notifyUriChanged(context, renamedUri, desiredName)
                } else {
                    errorMessage = "Could not rename file"
                }
            }

            // Step B: In-Place Lossless MP4/MOV/M4V Metadata Surgery
            if (errorMessage == null && item.metadataEnabled) {
                if (!item.isMp4Family) {
                    metaSkipped = true
                    skipReason = "Skipped (MP4/MOV/M4V only)"
                } else {
                    val metadataInput = metadataForVideo(item, currentName)
                    val metaOutcome = applyMetadataInPlace(currentUri, item.sizeBytes, metadataInput)
                    when (metaOutcome) {
                        is MetaOutcome.Success -> {
                            didUpdateMeta = true
                            metadataUpdatedCount++
                            MediaScannerHelper.notifyUriChanged(context, currentUri, currentName)
                        }
                        is MetaOutcome.Skipped -> {
                            metaSkipped = true
                            skipReason = metaOutcome.reason
                        }
                        is MetaOutcome.Failed -> {
                            errorMessage = metaOutcome.reason
                        }
                    }
                }
            }

            // Determine final row status
            val finalRow = when {
                errorMessage != null -> {
                    failedCount++
                    rows[idx].copy(
                        currentUri = currentUri,
                        displayName = currentName,
                        status = ItemStatus.FAILED,
                        detailMessage = errorMessage,
                        didRename = didRename,
                        didUpdateMetadata = didUpdateMeta
                    )
                }
                metaSkipped && !didRename -> {
                    skippedCount++
                    rows[idx].copy(
                        currentUri = currentUri,
                        displayName = currentName,
                        status = ItemStatus.SKIPPED,
                        detailMessage = skipReason ?: "Skipped",
                        metadataSkipped = true
                    )
                }
                else -> {
                    if (metaSkipped) skippedCount++
                    val note = when {
                        didRename && didUpdateMeta -> "Renamed & tagged"
                        didRename && metaSkipped -> skipReason ?: "Renamed (metadata skipped)"
                        didRename -> "Renamed in place"
                        didUpdateMeta -> "Metadata updated"
                        else -> "No changes needed"
                    }
                    rows[idx].copy(
                        currentUri = currentUri,
                        displayName = currentName,
                        status = ItemStatus.DONE,
                        detailMessage = note,
                        didRename = didRename,
                        didUpdateMetadata = didUpdateMeta,
                        metadataSkipped = metaSkipped
                    )
                }
            }
            rows[idx] = finalRow
            onRowUpdate(rows.toList())
        }

        // If cancelled mid-batch, restore any temp-hopped untouched files back to their original names
        if (cancelled && tempHopMap.isNotEmpty()) {
            for (item in itemsNeedingTempHop) {
                val curUri = workingUris[item.id] ?: continue
                val curName = workingNames[item.id] ?: continue
                if (curName.startsWith(".cliptag_tmp_")) {
                    tryRenameInPlace(curUri, item.displayName)
                }
            }
        }

        val folderUri = items.firstOrNull { it.parentTreeUri != null }?.parentTreeUri
        BatchRunOutput(
            summary = BatchSummary(
                totalCount = items.size,
                renamedCount = renamedCount,
                metadataUpdatedCount = metadataUpdatedCount,
                skippedCount = skippedCount,
                failedCount = failedCount,
                cancelled = cancelled,
                folderUri = folderUri,
                rows = rows.toList()
            ),
            undoEntries = undoEntries
        )
    }

    suspend fun undoRenameEntries(entries: List<RenameUndoEntry>): Int = withContext(Dispatchers.IO) {
        if (entries.isEmpty()) return@withContext 0
        var restored = 0
        // Reverse order avoids collisions naturally
        for (entry in entries.reversed()) {
            val uri = Uri.parse(entry.uriString)
            val newUri = tryRenameInPlace(uri, entry.previousName)
            if (newUri != null) {
                restored++
                MediaScannerHelper.notifyUriChanged(context, newUri, entry.previousName)
            }
        }
        restored
    }

    private fun tryRenameInPlace(uri: Uri, newFileName: String): Uri? {
        return try {
            if (uri.scheme == "file" && uri.path != null) {
                val file = File(uri.path!!)
                val target = File(file.parentFile, newFileName)
                if (file.renameTo(target)) Uri.fromFile(target) else null
            } else {
                DocumentsContract.renameDocument(context.contentResolver, uri, newFileName)
            }
        } catch (_: Exception) {
            null
        }
    }

    private sealed class MetaOutcome {
        data class Success(val detail: String) : MetaOutcome()
        data class Skipped(val reason: String) : MetaOutcome()
        data class Failed(val reason: String) : MetaOutcome()
    }

    private fun applyMetadataInPlace(
        uri: Uri,
        fileSizeBytes: Long,
        metadata: VideoMetadataInput
    ): MetaOutcome {
        // Primary path: direct seekable rw FileChannel (zero copy!)
        var fallbackReason: String? = null
        try {
            context.contentResolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                val fdFile = File("/proc/self/fd/${pfd.fd}")
                if (fdFile.canRead() && fdFile.canWrite()) {
                    RandomAccessFile(fdFile, "rw").use { raf ->
                        val result = Mp4MetadataEditor.editInPlace(
                            channel = raf.channel,
                            metadata = metadata,
                            availableBytesProvider = { StorageHelper.getAvailableBytes() }
                        )
                        when (result) {
                            is Mp4EditResult.Success -> {
                                return if (verifyPlayableVideo(uri)) {
                                    MetaOutcome.Success(result.strategy)
                                } else {
                                    MetaOutcome.Failed("Verification failed after editing")
                                }
                            }
                            is Mp4EditResult.NeedsFallback -> {
                                fallbackReason = result.reason
                            }
                        }
                    }
                } else {
                    // Fallback to direct FileChannel from FileOutputStream (wait: check seekability)
                    fallbackReason = "Read/write channel unavailable"
                }
            } ?: run {
                fallbackReason = "Provider denied read/write access"
            }
        } catch (_: SecurityException) {
            fallbackReason = "Permission denied for in-place write"
        } catch (e: Exception) {
            fallbackReason = e.message ?: "In-place edit failed"
        }

        if (fallbackReason?.contains("Low storage", ignoreCase = true) == true) {
            return MetaOutcome.Skipped("Low storage — skipped safely")
        }

        // Last-resort single-file fallback (checks storage ONLY for THIS 1 video + 16 MB buffer)
        val requiredSpace = fileSizeBytes.coerceAtLeast(0L) + FALLBACK_STORAGE_BUFFER_BYTES
        if (StorageHelper.getAvailableBytes() < requiredSpace) {
            return MetaOutcome.Skipped("Low storage — skipped safely")
        }

        var tempIn: File? = null
        var tempOut: File? = null
        return try {
            val cacheDir = context.cacheDir
            tempIn = File.createTempFile("cliptag_src_", ".mp4", cacheDir)
            tempOut = File.createTempFile("cliptag_out_", ".mp4", cacheDir)

            // Copy 1 video into temp input
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempIn).use { output ->
                    input.copyTo(output, 256 * 1024)
                }
            } ?: return MetaOutcome.Failed("Unable to read source video")

            val ok = RandomAccessFile(tempIn, "r").use { srcRaf ->
                RandomAccessFile(tempOut, "rw").use { dstRaf ->
                    Mp4MetadataEditor.rewriteToTempFile(srcRaf.channel, dstRaf.channel, metadata)
                }
            }
            if (!ok) {
                return MetaOutcome.Skipped(fallbackReason ?: "Unsupported MP4 layout")
            }

            // Verify temp output duration > 0 BEFORE overwriting original
            if (!verifyPlayableFile(tempOut)) {
                return MetaOutcome.Failed("Edited temp file failed verification")
            }

            // Write verified result back to target URI
            context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
                FileInputStream(tempOut).use { input ->
                    input.copyTo(output, 256 * 1024)
                }
            } ?: return MetaOutcome.Failed("Unable to write back to file")

            MetaOutcome.Success("Safe single-file fallback")
        } catch (e: Exception) {
            MetaOutcome.Failed(e.message ?: "Metadata update failed")
        } finally {
            // ALWAYS delete temp files immediately before moving to the next video
            tempIn?.delete()
            tempOut?.delete()
        }
    }

    private fun verifyPlayableVideo(uri: Uri): Boolean {
        return try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(pfd.fileDescriptor)
                    val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L
                    duration > 0L
                } finally {
                    retriever.release()
                }
            } ?: false
        } catch (_: Exception) {
            false
        }
    }

    private fun verifyPlayableFile(file: File): Boolean {
        return try {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
                duration > 0L
            } finally {
                retriever.release()
            }
        } catch (_: Exception) {
            false
        }
    }
}
