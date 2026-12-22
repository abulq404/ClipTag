package com.forgegrid.cliptag.engine.processor

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import com.forgegrid.cliptag.data.BatchSummary
import com.forgegrid.cliptag.data.CheckpointDatabase
import com.forgegrid.cliptag.data.ItemStatus
import com.forgegrid.cliptag.data.JobRunStatus
import com.forgegrid.cliptag.data.ProcessingRow
import com.forgegrid.cliptag.data.RenameUndoEntry
import com.forgegrid.cliptag.data.VideoMetadataInput
import com.forgegrid.cliptag.engine.mp4.Mp4EditResult
import com.forgegrid.cliptag.engine.mp4.Mp4MetadataEditor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.UUID

/**
 * Zero-copy sequential batch processor supporting:
 * - Auto Folder Split (`DocumentsContract.createDocument` + `moveDocument`, HashMap folder cache)
 * - In-place Rename (`DocumentsContract.renameDocument`)
 * - In-place Lossless MP4/MOV/M4V Metadata Surgery (magic-byte verified, 64 MB moov cap)
 * - SQLite checkpointing after every file for instant Pause/Resume/Crash Recovery
 * - Per-file Exception & OutOfMemoryError isolation
 * - Throttled progress callbacks (smooth on 3,000+ files!)
 */
class BatchProcessor(private val context: Context) {

    private companion object {
        const val FALLBACK_STORAGE_BUFFER_BYTES = 16L * 1024L * 1024L // 16 MB
        const val COPY_BUFFER_BYTES = 64 * 1024 // 64 KB buffer for cross-volume move fallback
        const val PROGRESS_THROTTLE_MS = 300L
        const val MAX_VISIBLE_ROWS = 120
    }

    data class CheckpointRunOutput(
        val summary: BatchSummary,
        val undoEntries: List<RenameUndoEntry>
    )

    suspend fun runFromCheckpoint(
        job: CheckpointDatabase.JobConfigPayload,
        checkpointDb: CheckpointDatabase,
        shouldPause: () -> Boolean,
        shouldCancel: () -> Boolean,
        onProgress: (
            total: Int,
            done: Int,
            moved: Int,
            foldersCreated: Int,
            renamed: Int,
            tagged: Int,
            skipped: Int,
            failed: Int,
            currentFile: String,
            currentAction: String,
            visibleRows: List<ProcessingRow>
        ) -> Unit
    ): CheckpointRunOutput = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val treeUri = if (job.folderTreeUriString.isNotBlank()) Uri.parse(job.folderTreeUriString) else null
        val rootDocId = try {
            if (treeUri != null) DocumentsContract.getTreeDocumentId(treeUri) else ""
        } catch (_: Exception) {
            ""
        }

        val renameConfig = CheckpointDatabase.Codecs.decodeRename(job.renameConfigJson)
        val batchMeta = CheckpointDatabase.Codecs.decodeMetadata(job.batchMetaJson)
        val perVideoMeta = CheckpointDatabase.Codecs.decodePerVideoMeta(job.perVideoMetaJson)

        val items = checkpointDb.loadItems(job.jobId)
        val total = items.size

        // Count already completed items (for seamless Resume!)
        var movedCount = items.count { it.didMove }
        var renamedCount = items.count { it.didRename }
        var metaUpdatedCount = items.count { it.didUpdateMeta }
        var skippedCount = items.count { it.status == ItemStatus.SKIPPED || it.metaSkipped }
        var failedCount = items.count { it.status == ItemStatus.FAILED }
        var doneCount = items.count {
            it.status == ItemStatus.DONE || it.status == ItemStatus.SKIPPED || it.status == ItemStatus.FAILED
        }

        // Pre-populate folder-ID cache (HashMap!) using a single-pass SAF query on existing subfolders
        val folderDocIdCache = HashMap<String, String>()
        val createdFoldersSet = HashSet<String>()
        if (treeUri != null && rootDocId.isNotBlank()) {
            preloadExistingSubfolders(treeUri, rootDocId, folderDocIdCache)
        }

        // Keep a bounded window of recent/active rows so 3,000+ videos never lag Compose
        val recentRows = ArrayDeque<ProcessingRow>(MAX_VISIBLE_ROWS + 8)
        items.filter { it.status != ItemStatus.PENDING }.takeLast(40).forEach { itRow ->
            recentRows.addLast(itRow.toProcessingRow())
        }
        if (recentRows.size < 40) {
            items.filter { it.status == ItemStatus.PENDING }.take(40 - recentRows.size).forEach { pRow ->
                recentRows.addLast(pRow.toProcessingRow())
            }
        }

        val undoEntries = mutableListOf<RenameUndoEntry>()
        var paused = false
        var cancelled = false
        var lastEmitTime = 0L

        fun emitMaybe(currentFile: String, currentAction: String, force: Boolean = false) {
            val now = System.currentTimeMillis()
            if (force || total <= 25 || now - lastEmitTime >= PROGRESS_THROTTLE_MS) {
                lastEmitTime = now
                onProgress(
                    total,
                    doneCount,
                    movedCount,
                    createdFoldersSet.size,
                    renamedCount,
                    metaUpdatedCount,
                    skippedCount,
                    failedCount,
                    currentFile,
                    currentAction,
                    recentRows.toList()
                )
            }
        }

        fun upsertVisibleRow(row: ProcessingRow) {
            val idx = recentRows.indexOfFirst { it.videoId == row.videoId }
            if (idx >= 0) {
                val tmp = recentRows.toMutableList()
                tmp[idx] = row
                recentRows.clear()
                recentRows.addAll(tmp)
            } else {
                while (recentRows.size >= MAX_VISIBLE_ROWS) {
                    recentRows.removeFirst()
                }
                recentRows.addLast(row)
            }
        }

        emitMaybe("", "Starting...", force = true)

        for (item in items) {
            // Skip already completed items on Resume
            if (item.status == ItemStatus.DONE || item.status == ItemStatus.SKIPPED || item.status == ItemStatus.FAILED) {
                continue
            }
            if (shouldPause()) {
                paused = true
                break
            }
            if (shouldCancel()) {
                cancelled = true
                break
            }

            var currentUri = Uri.parse(item.uriString)
            var currentDocId = item.documentId
            var currentParentDocId = item.parentDocumentId.ifBlank { rootDocId }
            var currentName = item.currentName
            var didMove = item.didMove
            var didRename = item.didRename
            var didUpdateMeta = item.didUpdateMeta
            var metaSkipped = item.metaSkipped
            var errorMsg: String? = null
            var skipMsg: String? = null

            val actionLabel = when {
                item.splitEnabled && !item.targetFolderName.isNullOrBlank() -> "Moving to ${item.targetFolderName}"
                item.renameEnabled -> "Renaming $currentName"
                item.metadataEnabled -> "Tagging $currentName"
                else -> "Processing $currentName"
            }

            val workingRow = item.toProcessingRow().copy(
                status = ItemStatus.WORKING,
                detailMessage = actionLabel
            )
            upsertVisibleRow(workingRow)
            emitMaybe(currentName, actionLabel)

            try {
                // Step 1: Rename FIRST in-place if requested (0 extra bytes!)
                // Doing rename before move guarantees clean unique target names inside destination folder too.
                val targetName = item.targetFileName
                if (item.renameEnabled && !targetName.isNullOrBlank() && currentName != targetName) {
                    val renameOutcome = tryRenameInPlace(currentUri, targetName)
                    if (renameOutcome.uri != null) {
                        val oldName = currentName
                        currentUri = renameOutcome.uri
                        currentName = targetName
                        currentDocId = safeGetDocId(currentUri, currentDocId)
                        didRename = true
                        renamedCount++
                        if (undoEntries.size < 500) {
                            undoEntries.add(
                                RenameUndoEntry(
                                    uriString = currentUri.toString(),
                                    currentName = targetName,
                                    previousName = oldName
                                )
                            )
                        }
                        MediaScannerHelper.notifyUriChanged(context, currentUri, currentName)
                    } else {
                        errorMsg = renameOutcome.errorReason ?: "Could not rename file"
                    }
                }

                // Step 2: Edit Metadata in-place (ONLY MP4/MOV/M4V verified by ftyp magic bytes!)
                if (errorMsg == null && item.metadataEnabled) {
                    val baseMeta = if (job.perVideoMode) perVideoMeta[item.videoId] ?: batchMeta else batchMeta
                    val finalMeta = if (renameConfig.syncTitleWithFilename && item.renameEnabled) {
                        val dot = currentName.lastIndexOf('.')
                        val stem = if (dot > 0) currentName.substring(0, dot) else currentName
                        baseMeta.copy(title = stem)
                    } else {
                        baseMeta
                    }

                    val metaOutcome = applyMetadataInPlace(currentUri, item.sizeBytes, finalMeta)
                    when (metaOutcome) {
                        is MetaOutcome.Success -> {
                            didUpdateMeta = true
                            metaUpdatedCount++
                            MediaScannerHelper.notifyUriChanged(context, currentUri, currentName)
                        }
                        is MetaOutcome.Skipped -> {
                            metaSkipped = true
                            skipMsg = metaOutcome.reason
                        }
                        is MetaOutcome.Failed -> {
                            errorMsg = metaOutcome.reason
                        }
                    }
                }

                // Step 3: Zero-Copy Move into Auto Split Subfolder (immediately per file!)
                val targetFolder = item.targetFolderName
                if (errorMsg == null && item.splitEnabled && !targetFolder.isNullOrBlank() && treeUri != null && rootDocId.isNotBlank()) {
                    val destFolderDocId = getOrCreateFolderDocId(
                        treeUri = treeUri,
                        rootDocId = rootDocId,
                        folderName = targetFolder,
                        cache = folderDocIdCache,
                        createdTracker = createdFoldersSet
                    )
                    if (destFolderDocId == null) {
                        errorMsg = "Could not create folder $targetFolder"
                    } else if (currentParentDocId != destFolderDocId) {
                        val moveOutcome = tryMoveZeroCopyOrFallback(
                            treeUri = treeUri,
                            sourceDocUri = currentUri,
                            sourceParentDocId = currentParentDocId,
                            destFolderDocId = destFolderDocId,
                            displayName = currentName,
                            sizeBytes = item.sizeBytes,
                            mimeType = item.mimeType
                        )
                        when (moveOutcome) {
                            is MoveOutcome.Success -> {
                                currentUri = moveOutcome.newUri
                                currentDocId = safeGetDocId(currentUri, currentDocId)
                                currentParentDocId = destFolderDocId
                                didMove = true
                                movedCount++
                                MediaScannerHelper.notifyUriChanged(context, currentUri, currentName)
                            }
                            is MoveOutcome.Skipped -> {
                                skipMsg = moveOutcome.reason
                            }
                            is MoveOutcome.Failed -> {
                                errorMsg = moveOutcome.reason
                            }
                        }
                    }
                }
            } catch (oom: OutOfMemoryError) {
                System.gc()
                errorMsg = "Low memory — skipped safely"
            } catch (se: SecurityException) {
                errorMsg = "Permission revoked"
            } catch (fnf: FileNotFoundException) {
                errorMsg = "File missing"
            } catch (e: Exception) {
                errorMsg = conciseErrorReason(e)
            }

            // Determine final status for this single file
            val finalStatus: ItemStatus
            val detail: String
            when {
                errorMsg != null -> {
                    failedCount++
                    finalStatus = ItemStatus.FAILED
                    detail = errorMsg
                }
                skipMsg != null && !didMove && !didRename && !didUpdateMeta -> {
                    skippedCount++
                    finalStatus = ItemStatus.SKIPPED
                    detail = skipMsg
                }
                else -> {
                    if (metaSkipped) skippedCount++
                    finalStatus = ItemStatus.DONE
                    detail = buildList {
                        if (didMove && !item.targetFolderName.isNullOrBlank()) add("Moved to ${item.targetFolderName}")
                        if (didRename) add("Renamed")
                        if (didUpdateMeta) add("Tagged")
                        if (metaSkipped && skipMsg != null) add(skipMsg)
                    }.joinToString(" • ").ifBlank { "Done" }
                }
            }

            // Persist checkpoint immediately after each file finishes
            try {
                checkpointDb.updateItemState(
                    jobId = job.jobId,
                    seqIndex = item.seqIndex,
                    newUri = currentUri,
                    newDocId = currentDocId,
                    newParentDocId = currentParentDocId,
                    currentName = currentName,
                    status = finalStatus,
                    detailMessage = detail,
                    didMove = didMove,
                    didRename = didRename,
                    didUpdateMeta = didUpdateMeta,
                    metaSkipped = metaSkipped
                )
            } catch (_: Exception) {
                // Non-fatal: continue processing safely
            }

            doneCount++
            upsertVisibleRow(
                ProcessingRow(
                    videoId = item.videoId,
                    originalUri = Uri.parse(item.uriString),
                    currentUri = currentUri,
                    originalName = item.originalName,
                    displayName = currentName,
                    targetFolderName = item.targetFolderName,
                    status = finalStatus,
                    detailMessage = detail,
                    didMove = didMove,
                    didRename = didRename,
                    didUpdateMetadata = didUpdateMeta,
                    metadataSkipped = metaSkipped
                )
            )
            emitMaybe(currentName, actionLabel)
        }

        val finalJobStatus = when {
            paused -> JobRunStatus.PAUSED
            cancelled -> JobRunStatus.CANCELLED
            else -> JobRunStatus.FINISHED
        }
        checkpointDb.updateJobStatus(job.jobId, finalJobStatus)
        emitMaybe("", if (paused) "Paused" else if (cancelled) "Cancelled" else "Finished", force = true)

        CheckpointRunOutput(
            summary = BatchSummary(
                jobId = job.jobId,
                totalCount = total,
                movedCount = movedCount,
                foldersCreatedCount = createdFoldersSet.size,
                renamedCount = renamedCount,
                metadataUpdatedCount = metaUpdatedCount,
                skippedCount = skippedCount,
                failedCount = failedCount,
                cancelled = cancelled,
                paused = paused,
                folderUri = treeUri,
                rows = recentRows.toList()
            ),
            undoEntries = undoEntries
        )
    }

    suspend fun undoRenameEntries(entries: List<RenameUndoEntry>): Int = withContext(Dispatchers.IO) {
        if (entries.isEmpty()) return@withContext 0
        var restored = 0
        for (entry in entries.reversed()) {
            val uri = Uri.parse(entry.uriString)
            val outcome = tryRenameInPlace(uri, entry.previousName)
            if (outcome.uri != null) {
                restored++
                MediaScannerHelper.notifyUriChanged(context, outcome.uri, entry.previousName)
            }
        }
        restored
    }

    private fun preloadExistingSubfolders(
        treeUri: Uri,
        rootDocId: String,
        cache: HashMap<String, String>
    ) {
        try {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootDocId)
            context.contentResolver.query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
                ),
                null,
                null,
                null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val mime = cursor.getString(2) ?: continue
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        val docId = cursor.getString(0) ?: continue
                        val name = cursor.getString(1) ?: continue
                        cache[name.lowercase()] = docId
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun getOrCreateFolderDocId(
        treeUri: Uri,
        rootDocId: String,
        folderName: String,
        cache: HashMap<String, String>,
        createdTracker: HashSet<String>
    ): String? {
        val key = folderName.lowercase()
        cache[key]?.let { return it }
        return try {
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
            val createdUri = DocumentsContract.createDocument(
                context.contentResolver,
                parentDocUri,
                DocumentsContract.Document.MIME_TYPE_DIR,
                folderName
            ) ?: return null
            val newDocId = DocumentsContract.getDocumentId(createdUri)
            cache[key] = newDocId
            createdTracker.add(key)
            newDocId
        } catch (_: Exception) {
            null
        }
    }

    private sealed class MoveOutcome {
        data class Success(val newUri: Uri) : MoveOutcome()
        data class Skipped(val reason: String) : MoveOutcome()
        data class Failed(val reason: String) : MoveOutcome()
    }

    private fun tryMoveZeroCopyOrFallback(
        treeUri: Uri,
        sourceDocUri: Uri,
        sourceParentDocId: String,
        destFolderDocId: String,
        displayName: String,
        sizeBytes: Long,
        mimeType: String
    ): MoveOutcome {
        val sourceParentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, sourceParentDocId)
        val destFolderUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, destFolderDocId)

        // Primary zero-copy instant move (0 extra bytes!)
        try {
            val movedUri = DocumentsContract.moveDocument(
                context.contentResolver,
                sourceDocUri,
                sourceParentUri,
                destFolderUri
            )
            if (movedUri != null) {
                return MoveOutcome.Success(movedUri)
            }
        } catch (_: UnsupportedOperationException) {
            // Fall through to single-file verified copy fallback
        } catch (se: SecurityException) {
            return MoveOutcome.Failed("Permission revoked")
        } catch (_: Exception) {
            // Fall through to safe copy fallback
        }

        // Cross-volume / unsupported move fallback: check free space for ONLY this 1 file + 16 MB buffer
        val needed = sizeBytes.coerceAtLeast(0L) + FALLBACK_STORAGE_BUFFER_BYTES
        if (StorageHelper.getAvailableBytes() < needed) {
            return MoveOutcome.Skipped("Low storage — skipped")
        }

        return try {
            val safeMime = mimeType.ifBlank { "video/mp4" }
            val createdUri = DocumentsContract.createDocument(
                context.contentResolver,
                destFolderUri,
                safeMime,
                displayName
            ) ?: return MoveOutcome.Failed("Could not create destination file")

            var copiedBytes = 0L
            val buf = ByteArray(COPY_BUFFER_BYTES)
            context.contentResolver.openInputStream(sourceDocUri)?.use { input ->
                context.contentResolver.openOutputStream(createdUri, "w")?.use { output ->
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        copiedBytes += read
                    }
                    output.flush()
                } ?: run {
                    DocumentsContract.deleteDocument(context.contentResolver, createdUri)
                    return MoveOutcome.Failed("Read-only destination")
                }
            } ?: run {
                DocumentsContract.deleteDocument(context.contentResolver, createdUri)
                return MoveOutcome.Failed("File missing")
            }

            if (sizeBytes > 0L && copiedBytes != sizeBytes) {
                DocumentsContract.deleteDocument(context.contentResolver, createdUri)
                return MoveOutcome.Failed("Copy size mismatch — original kept safe")
            }

            // Delete original ONLY after verified exact size match
            try {
                DocumentsContract.deleteDocument(context.contentResolver, sourceDocUri)
            } catch (_: Exception) {
                // Non-fatal: destination verified intact
            }
            MoveOutcome.Success(createdUri)
        } catch (e: Exception) {
            MoveOutcome.Failed(conciseErrorReason(e))
        }
    }

    private data class RenameOutcome(val uri: Uri?, val errorReason: String? = null)

    private fun tryRenameInPlace(uri: Uri, newFileName: String): RenameOutcome {
        return try {
            if (uri.scheme == "file" && uri.path != null) {
                val file = File(uri.path!!)
                val target = File(file.parentFile, newFileName)
                if (target.exists() && target.absolutePath != file.absolutePath) {
                    RenameOutcome(null, "Duplicate name conflict")
                } else if (file.renameTo(target)) {
                    RenameOutcome(Uri.fromFile(target))
                } else {
                    RenameOutcome(null, "Read-only file")
                }
            } else {
                val renamed = DocumentsContract.renameDocument(context.contentResolver, uri, newFileName)
                if (renamed != null) RenameOutcome(renamed) else RenameOutcome(null, "Duplicate name conflict")
            }
        } catch (_: SecurityException) {
            RenameOutcome(null, "Permission revoked")
        } catch (_: FileNotFoundException) {
            RenameOutcome(null, "File missing")
        } catch (e: Exception) {
            RenameOutcome(null, conciseErrorReason(e))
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
                                    MetaOutcome.Failed("Verification failed")
                                }
                            }
                            is Mp4EditResult.NeedsFallback -> {
                                fallbackReason = result.reason
                            }
                        }
                    }
                } else {
                    fallbackReason = "Read-only file"
                }
            } ?: run {
                fallbackReason = "Permission revoked"
            }
        } catch (_: SecurityException) {
            fallbackReason = "Permission revoked"
        } catch (_: FileNotFoundException) {
            return MetaOutcome.Failed("File missing")
        } catch (_: OutOfMemoryError) {
            System.gc()
            return MetaOutcome.Skipped("Low memory — skipped safely")
        } catch (e: Exception) {
            fallbackReason = conciseErrorReason(e)
        }

        // Magic-byte invalid container or oversized moov: skip cleanly without wasting temp copy!
        if (fallbackReason?.contains("Not valid MP4/MOV", ignoreCase = true) == true ||
            fallbackReason?.contains("64 MB", ignoreCase = true) == true ||
            fallbackReason?.contains("Low storage", ignoreCase = true) == true ||
            fallbackReason?.contains("Insufficient RAM", ignoreCase = true) == true
        ) {
            return MetaOutcome.Skipped(fallbackReason ?: "Skipped safely")
        }

        // Single-file fallback (checks storage ONLY for THIS 1 video + 16 MB buffer)
        val requiredSpace = fileSizeBytes.coerceAtLeast(0L) + FALLBACK_STORAGE_BUFFER_BYTES
        if (StorageHelper.getAvailableBytes() < requiredSpace) {
            return MetaOutcome.Skipped("Low storage — skipped")
        }

        var tempIn: File? = null
        var tempOut: File? = null
        return try {
            val cacheDir = context.cacheDir
            tempIn = File.createTempFile("cliptag_src_", ".mp4", cacheDir)
            tempOut = File.createTempFile("cliptag_out_", ".mp4", cacheDir)

            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempIn).use { output ->
                    input.copyTo(output, COPY_BUFFER_BYTES)
                }
            } ?: return MetaOutcome.Failed("File missing")

            val ok = RandomAccessFile(tempIn, "r").use { srcRaf ->
                RandomAccessFile(tempOut, "rw").use { dstRaf ->
                    Mp4MetadataEditor.rewriteToTempFile(srcRaf.channel, dstRaf.channel, metadata)
                }
            }
            if (!ok) {
                return MetaOutcome.Skipped(fallbackReason ?: "Skipped (Not valid MP4/MOV)")
            }
            if (!verifyPlayableFile(tempOut)) {
                return MetaOutcome.Failed("Corrupt MP4 header")
            }

            context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
                FileInputStream(tempOut).use { input ->
                    input.copyTo(output, COPY_BUFFER_BYTES)
                }
            } ?: return MetaOutcome.Failed("Read-only file")

            MetaOutcome.Success("Safe single-file fallback")
        } catch (_: OutOfMemoryError) {
            System.gc()
            MetaOutcome.Skipped("Low memory — skipped safely")
        } catch (e: Exception) {
            MetaOutcome.Failed(conciseErrorReason(e))
        } finally {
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

    private fun safeGetDocId(uri: Uri, fallback: String): String {
        return try {
            if (DocumentsContract.isDocumentUri(context, uri)) DocumentsContract.getDocumentId(uri)
            else fallback
        } catch (_: Exception) {
            fallback
        }
    }

    private fun conciseErrorReason(e: Exception): String {
        val msg = e.message.orEmpty().lowercase()
        return when {
            msg.contains("permission") || msg.contains("denied") -> "Permission revoked"
            msg.contains("not found") || msg.contains("enoent") -> "File missing"
            msg.contains("exist") || msg.contains("duplicate") -> "Duplicate name conflict"
            msg.contains("space") || msg.contains("enospc") -> "Low storage"
            msg.contains("read-only") || msg.contains("erofs") -> "Read-only file"
            else -> e.message?.take(48)?.ifBlank { "Processing failed" } ?: "Processing failed"
        }
    }

    private fun CheckpointDatabase.CheckpointItemRow.toProcessingRow(): ProcessingRow =
        ProcessingRow(
            videoId = videoId,
            originalUri = Uri.parse(uriString),
            currentUri = Uri.parse(uriString),
            originalName = originalName,
            displayName = currentName,
            targetFolderName = targetFolderName,
            status = status,
            detailMessage = detailMessage,
            didMove = didMove,
            didRename = didRename,
            didUpdateMetadata = didUpdateMeta,
            metadataSkipped = metaSkipped
        )
}
