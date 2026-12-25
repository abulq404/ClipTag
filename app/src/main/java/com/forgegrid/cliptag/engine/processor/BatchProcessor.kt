package com.forgegrid.cliptag.engine.processor

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import com.forgegrid.cliptag.data.BatchSummary
import com.forgegrid.cliptag.data.CheckpointDatabase
import com.forgegrid.cliptag.data.ClipTagRepository
import com.forgegrid.cliptag.data.ItemStatus
import com.forgegrid.cliptag.data.JobRunStatus
import com.forgegrid.cliptag.data.ProcessingRow
import com.forgegrid.cliptag.data.RenameUndoEntry
import com.forgegrid.cliptag.data.VideoMetadataInput
import com.forgegrid.cliptag.engine.mp4.Mp4Atoms
import com.forgegrid.cliptag.engine.mp4.Mp4EditResult
import com.forgegrid.cliptag.engine.mp4.Mp4MetadataEditor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicReference

/**
 * High-speed zero-copy sequential batch processor supporting:
 * - Same-volume instant Auto Folder Split (`DocumentsContract.moveDocument`)
 * - Cross-volume Phone → USB OTG Edit-First Pipeline + Double-Buffered 1 MB Pooled Streaming
 * - Saveable target destination tree URI with `reuseExistingFolders` collision protection
 * - FAT32 4 GB limit guard & fast `statSize` verification (no USB re-read!)
 * - In-place Rename (`DocumentsContract.renameDocument`)
 * - Ultra-fast header-only MP4/MOV/M4V Metadata Surgery (single reused `rw` PFD + <1 ms integrity check)
 * - Batched MediaScanner notifications (every 25 files, folder switch, and job end)
 * - SQLite checkpointing after every file for instant Pause/Resume/Crash Recovery
 */
class BatchProcessor(private val context: Context) {

    companion object {
        const val FALLBACK_STORAGE_BUFFER_BYTES = 16L * 1024L * 1024L // 16 MB
        const val STREAM_BUFFER_BYTES = 1024 * 1024 // 1 MB reusable pooled buffer
        const val FAT32_MAX_FILE_BYTES = 4_294_967_295L // 4 GiB - 1 byte
        private const val PROGRESS_THROTTLE_MS = 400L
        private const val MAX_VISIBLE_ROWS = 120
        private const val SCAN_BATCH_SIZE = 25

        fun isFat32Oversize(fileSizeBytes: Long, isRemovableDestination: Boolean): Boolean {
            return isRemovableDestination && fileSizeBytes >= FAT32_MAX_FILE_BYTES
        }
    }

    data class CheckpointRunOutput(
        val summary: BatchSummary,
        val undoEntries: List<RenameUndoEntry>
    )

    private class StreamChunk(
        val bufferIndex: Int,
        val data: ByteArray,
        val length: Int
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
            speedBytesPerSec: Long,
            etaSeconds: Long,
            visibleRows: List<ProcessingRow>
        ) -> Unit
    ): CheckpointRunOutput = withContext(Dispatchers.IO) {
        val sourceTreeUri = if (job.folderTreeUriString.isNotBlank()) Uri.parse(job.folderTreeUriString) else null
        val destTreeUri = if (job.destTreeUriString.isNotBlank()) {
            Uri.parse(job.destTreeUriString)
        } else {
            sourceTreeUri
        }
        val sourceRootDocId = safeTreeDocId(sourceTreeUri)
        val destRootDocId = safeTreeDocId(destTreeUri)
        val isCrossVolume = sourceTreeUri != null && destTreeUri != null && isDifferentVolume(sourceTreeUri, destTreeUri)
        val isDestRemovable = destTreeUri != null && ClipTagRepository.isRemovableDriveUri(destTreeUri)

        val splitConfig = CheckpointDatabase.Codecs.decodeSplit(job.splitConfigJson)
        val renameConfig = CheckpointDatabase.Codecs.decodeRename(job.renameConfigJson)
        val batchMeta = CheckpointDatabase.Codecs.decodeMetadata(job.batchMetaJson)
        val perVideoMeta = CheckpointDatabase.Codecs.decodePerVideoMeta(job.perVideoMetaJson)
        val deepBinaryScrub = job.deepBinaryScrub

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

        // Pre-populate folder-ID cache (HashMap!) and existing names (HashSet!) in a single SAF query
        val folderDocIdCache = HashMap<String, String>()
        val existingFolderNames = HashSet<String>()
        val resolvedFolderNameMap = HashMap<String, String>()
        val createdFoldersSet = HashSet<String>()
        if (destTreeUri != null && destRootDocId.isNotBlank()) {
            preloadExistingSubfolders(destTreeUri, destRootDocId, folderDocIdCache, existingFolderNames)
        }

        // Two 1 MB reusable pooled buffers allocated ONCE for the entire job (double-buffering)
        val pooledBuffers = arrayOf(ByteArray(STREAM_BUFFER_BYTES), ByteArray(STREAM_BUFFER_BYTES))

        // Batched gallery/media scanner notifier (flushes every 25 files, folder change, and end)
        val mediaNotifier = MediaScannerHelper.BatchMediaNotifier(context, SCAN_BATCH_SIZE)

        // Speed & ETA tracking for cross-volume transfers
        val totalPendingBytes = items
            .filter { it.status == ItemStatus.PENDING && it.splitEnabled }
            .sumOf { it.sizeBytes.coerceAtLeast(0L) }
        var totalBytesTransferred = 0L
        var transferStartMs = 0L
        var currentSpeedBps = 0L
        var currentEtaSec = -1L
        var lastTargetFolder: String? = null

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

        fun updateSpeedAndEta(bytesNow: Long) {
            if (bytesNow <= 0L) return
            totalBytesTransferred += bytesNow
            val now = System.currentTimeMillis()
            if (transferStartMs == 0L) {
                transferStartMs = now
                return
            }
            val elapsedMs = (now - transferStartMs).coerceAtLeast(1L)
            if (elapsedMs >= 250L) {
                currentSpeedBps = (totalBytesTransferred * 1000L) / elapsedMs
                val remainingBytes = (totalPendingBytes - totalBytesTransferred).coerceAtLeast(0L)
                currentEtaSec = if (currentSpeedBps > 0L && remainingBytes > 0L) {
                    remainingBytes / currentSpeedBps
                } else {
                    0L
                }
            }
        }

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
                    currentSpeedBps,
                    currentEtaSec,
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

            // Flush batched gallery scan whenever switching target subfolder
            if (lastTargetFolder != null && item.targetFolderName != lastTargetFolder) {
                mediaNotifier.flush()
            }
            lastTargetFolder = item.targetFolderName

            var currentUri = Uri.parse(item.uriString)
            var currentDocId = item.documentId
            var currentParentDocId = item.parentDocumentId.ifBlank { sourceRootDocId }
            var currentName = item.currentName
            var didMove = item.didMove
            var didRename = item.didRename
            var didUpdateMeta = item.didUpdateMeta
            var metaSkipped = item.metaSkipped
            var errorMsg: String? = null
            var skipMsg: String? = null

            val targetName = item.targetFileName
            val targetFolder = item.targetFolderName
            val willMove = item.splitEnabled && !targetFolder.isNullOrBlank() && destTreeUri != null && destRootDocId.isNotBlank()
            val actionLabel = when {
                willMove && isCrossVolume -> "Transferring to $targetFolder"
                willMove -> "Moving to $targetFolder"
                item.renameEnabled -> "Renaming $currentName"
                item.metadataEnabled -> "Tagging $currentName"
                else -> "Processing $currentName"
            }

            upsertVisibleRow(
                item.toProcessingRow().copy(
                    status = ItemStatus.WORKING,
                    detailMessage = actionLabel
                )
            )
            emitMaybe(currentName, actionLabel)

            try {
                if (isCrossVolume && willMove && !targetFolder.isNullOrBlank() && destTreeUri != null) {
                    // =========================================================================
                    // EDIT-FIRST PIPELINE (Cross-Volume: Phone → USB OTG / SD Card)
                    // 1) Tag metadata FIRST on fast internal phone storage (zero USB random writes!)
                    // 2) Stream-copy ONCE to destination USB folder directly under final filename
                    // =========================================================================
                    if (isFat32Oversize(item.sizeBytes, isDestRemovable)) {
                        skipMsg = "Exceeds FAT32 4GB limit"
                    } else {
                        val effectiveTargetFileName = if (item.renameEnabled && !targetName.isNullOrBlank()) {
                            targetName
                        } else {
                            currentName
                        }

                        // Step 1: Metadata edit on fast source storage
                        if (item.metadataEnabled) {
                            val baseMeta = if (job.perVideoMode) perVideoMeta[item.videoId] ?: batchMeta else batchMeta
                            val finalMeta = if (renameConfig.syncTitleWithFilename && item.renameEnabled) {
                                val dot = effectiveTargetFileName.lastIndexOf('.')
                                val stem = if (dot > 0) effectiveTargetFileName.substring(0, dot) else effectiveTargetFileName
                                baseMeta.copy(title = stem)
                            } else {
                                baseMeta
                            }

                            val metaOutcome = applyMetadataInPlace(
                                uri = currentUri,
                                fileSizeBytes = item.sizeBytes,
                                metadata = finalMeta,
                                deepBinaryScrub = deepBinaryScrub
                            )
                            when (metaOutcome) {
                                is MetaOutcome.Success -> {
                                    didUpdateMeta = true
                                    metaUpdatedCount++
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

                        // Step 2: Single double-buffered stream copy to USB under final target name
                        if (errorMsg == null) {
                            val destFolderDocId = getOrCreateFolderDocId(
                                destTreeUri = destTreeUri,
                                destRootDocId = destRootDocId,
                                logicalFolderName = targetFolder,
                                reuseExisting = splitConfig.reuseExistingFolders,
                                cache = folderDocIdCache,
                                existingNames = existingFolderNames,
                                resolvedNameMap = resolvedFolderNameMap,
                                createdTracker = createdFoldersSet
                            )
                            if (destFolderDocId == null) {
                                errorMsg = "Could not create folder $targetFolder"
                            } else {
                                val oldName = currentName
                                val copyOutcome = streamMoveCrossVolume(
                                    destTreeUri = destTreeUri,
                                    sourceDocUri = currentUri,
                                    destFolderDocId = destFolderDocId,
                                    targetFileName = effectiveTargetFileName,
                                    sizeBytes = item.sizeBytes,
                                    mimeType = item.mimeType,
                                    isDestRemovable = isDestRemovable,
                                    pooledBuffers = pooledBuffers,
                                    onChunkWritten = { bytes ->
                                        updateSpeedAndEta(bytes.toLong())
                                        emitMaybe(effectiveTargetFileName, actionLabel)
                                    }
                                )
                                when (copyOutcome) {
                                    is MoveOutcome.Success -> {
                                        currentUri = copyOutcome.newUri
                                        currentDocId = safeGetDocId(currentUri, currentDocId)
                                        currentParentDocId = destFolderDocId
                                        if (effectiveTargetFileName != oldName) {
                                            currentName = effectiveTargetFileName
                                            didRename = true
                                            renamedCount++
                                            if (undoEntries.size < 500) {
                                                undoEntries.add(
                                                    RenameUndoEntry(
                                                        uriString = currentUri.toString(),
                                                        currentName = effectiveTargetFileName,
                                                        previousName = oldName
                                                    )
                                                )
                                            }
                                        }
                                        didMove = true
                                        movedCount++
                                        mediaNotifier.enqueue(currentUri, currentName)
                                    }
                                    is MoveOutcome.Skipped -> {
                                        skipMsg = copyOutcome.reason
                                    }
                                    is MoveOutcome.Failed -> {
                                        errorMsg = copyOutcome.reason
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // =========================================================================
                    // SAME-VOLUME ZERO-COPY PIPELINE
                    // 1) In-place Rename -> 2) In-place Metadata -> 3) Zero-copy moveDocument
                    // =========================================================================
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
                            mediaNotifier.enqueue(currentUri, currentName)
                        } else {
                            errorMsg = renameOutcome.errorReason ?: "Could not rename file"
                        }
                    }

                    if (errorMsg == null && item.metadataEnabled) {
                        val baseMeta = if (job.perVideoMode) perVideoMeta[item.videoId] ?: batchMeta else batchMeta
                        val finalMeta = if (renameConfig.syncTitleWithFilename && item.renameEnabled) {
                            val dot = currentName.lastIndexOf('.')
                            val stem = if (dot > 0) currentName.substring(0, dot) else currentName
                            baseMeta.copy(title = stem)
                        } else {
                            baseMeta
                        }

                        val metaOutcome = applyMetadataInPlace(
                            uri = currentUri,
                            fileSizeBytes = item.sizeBytes,
                            metadata = finalMeta,
                            deepBinaryScrub = deepBinaryScrub
                        )
                        when (metaOutcome) {
                            is MetaOutcome.Success -> {
                                didUpdateMeta = true
                                metaUpdatedCount++
                                mediaNotifier.enqueue(currentUri, currentName)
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

                    if (errorMsg == null && willMove && !targetFolder.isNullOrBlank() && sourceTreeUri != null && destTreeUri != null) {
                        val destFolderDocId = getOrCreateFolderDocId(
                            destTreeUri = destTreeUri,
                            destRootDocId = destRootDocId,
                            logicalFolderName = targetFolder,
                            reuseExisting = splitConfig.reuseExistingFolders,
                            cache = folderDocIdCache,
                            existingNames = existingFolderNames,
                            resolvedNameMap = resolvedFolderNameMap,
                            createdTracker = createdFoldersSet
                        )
                        if (destFolderDocId == null) {
                            errorMsg = "Could not create folder $targetFolder"
                        } else if (currentParentDocId != destFolderDocId) {
                            val moveOutcome = tryMoveZeroCopyOrFallback(
                                sourceTreeUri = sourceTreeUri,
                                destTreeUri = destTreeUri,
                                sourceDocUri = currentUri,
                                sourceParentDocId = currentParentDocId,
                                destFolderDocId = destFolderDocId,
                                displayName = currentName,
                                sizeBytes = item.sizeBytes,
                                mimeType = item.mimeType,
                                isDestRemovable = isDestRemovable,
                                pooledBuffers = pooledBuffers,
                                onChunkWritten = { bytes ->
                                    updateSpeedAndEta(bytes.toLong())
                                    emitMaybe(currentName, actionLabel)
                                }
                            )
                            when (moveOutcome) {
                                is MoveOutcome.Success -> {
                                    currentUri = moveOutcome.newUri
                                    currentDocId = safeGetDocId(currentUri, currentDocId)
                                    currentParentDocId = destFolderDocId
                                    didMove = true
                                    movedCount++
                                    mediaNotifier.enqueue(currentUri, currentName)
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
                }
            } catch (oom: OutOfMemoryError) {
                System.gc()
                errorMsg = "Low memory — skipped safely"
            } catch (_: SecurityException) {
                errorMsg = "Permission revoked"
            } catch (_: FileNotFoundException) {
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
                        val resolvedFolder = targetFolder?.let { resolvedFolderNameMap[it.lowercase()] ?: it }
                        if (didMove && !resolvedFolder.isNullOrBlank()) add("Moved to $resolvedFolder")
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
                    targetFolderName = targetFolder?.let { resolvedFolderNameMap[it.lowercase()] ?: it },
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

        // Always flush remaining batched MediaScanner updates once at job end
        mediaNotifier.flush()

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
                folderUri = destTreeUri ?: sourceTreeUri,
                rows = recentRows.toList()
            ),
            undoEntries = undoEntries
        )
    }

    suspend fun undoRenameEntries(entries: List<RenameUndoEntry>): Int = withContext(Dispatchers.IO) {
        if (entries.isEmpty()) return@withContext 0
        val notifier = MediaScannerHelper.BatchMediaNotifier(context, SCAN_BATCH_SIZE)
        var restored = 0
        for (entry in entries.reversed()) {
            val uri = Uri.parse(entry.uriString)
            val outcome = tryRenameInPlace(uri, entry.previousName)
            if (outcome.uri != null) {
                restored++
                notifier.enqueue(outcome.uri, entry.previousName)
            }
        }
        notifier.flush()
        restored
    }

    private fun safeTreeDocId(treeUri: Uri?): String {
        return try {
            if (treeUri != null) DocumentsContract.getTreeDocumentId(treeUri) else ""
        } catch (_: Exception) {
            ""
        }
    }

    private fun isDifferentVolume(sourceTree: Uri, destTree: Uri): Boolean {
        if (sourceTree.authority != destTree.authority) return true
        val srcId = safeTreeDocId(sourceTree)
        val dstId = safeTreeDocId(destTree)
        val srcVol = srcId.substringBefore(':', srcId).lowercase()
        val dstVol = dstId.substringBefore(':', dstId).lowercase()
        return srcVol != dstVol
    }

    private fun preloadExistingSubfolders(
        treeUri: Uri,
        rootDocId: String,
        cache: HashMap<String, String>,
        existingNames: HashSet<String>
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
                        val key = name.lowercase()
                        cache[key] = docId
                        existingNames.add(key)
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun getOrCreateFolderDocId(
        destTreeUri: Uri,
        destRootDocId: String,
        logicalFolderName: String,
        reuseExisting: Boolean,
        cache: HashMap<String, String>,
        existingNames: HashSet<String>,
        resolvedNameMap: HashMap<String, String>,
        createdTracker: HashSet<String>
    ): String? {
        val logicalKey = logicalFolderName.lowercase()

        // If we already mapped this logical folder in this job run, reuse it immediately
        resolvedNameMap[logicalKey]?.let { resolvedName ->
            cache[resolvedName.lowercase()]?.let { return it }
        }

        val finalFolderName: String
        if (reuseExisting) {
            cache[logicalKey]?.let { existingId ->
                resolvedNameMap[logicalKey] = logicalFolderName
                return existingId
            }
            finalFolderName = logicalFolderName
        } else {
            // Avoid reusing pre-existing folders by choosing a unique non-colliding name via HashSet
            var candidate = logicalFolderName
            var suffix = 1
            while (existingNames.contains(candidate.lowercase())) {
                candidate = "$logicalFolderName ($suffix)"
                suffix++
            }
            finalFolderName = candidate
        }

        val finalKey = finalFolderName.lowercase()
        cache[finalKey]?.let {
            resolvedNameMap[logicalKey] = finalFolderName
            return it
        }

        return try {
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(destTreeUri, destRootDocId)
            val createdUri = DocumentsContract.createDocument(
                context.contentResolver,
                parentDocUri,
                DocumentsContract.Document.MIME_TYPE_DIR,
                finalFolderName
            ) ?: return null
            val newDocId = DocumentsContract.getDocumentId(createdUri)
            cache[finalKey] = newDocId
            existingNames.add(finalKey)
            resolvedNameMap[logicalKey] = finalFolderName
            createdTracker.add(finalKey)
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

    private suspend fun tryMoveZeroCopyOrFallback(
        sourceTreeUri: Uri,
        destTreeUri: Uri,
        sourceDocUri: Uri,
        sourceParentDocId: String,
        destFolderDocId: String,
        displayName: String,
        sizeBytes: Long,
        mimeType: String,
        isDestRemovable: Boolean,
        pooledBuffers: Array<ByteArray>,
        onChunkWritten: (Int) -> Unit
    ): MoveOutcome {
        val sourceParentUri = DocumentsContract.buildDocumentUriUsingTree(sourceTreeUri, sourceParentDocId)
        val destFolderUri = DocumentsContract.buildDocumentUriUsingTree(destTreeUri, destFolderDocId)

        // Primary zero-copy instant move on same volume (0 extra bytes!)
        if (!isDifferentVolume(sourceTreeUri, destTreeUri)) {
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
                // Fall through to double-buffered stream copy
            } catch (_: SecurityException) {
                return MoveOutcome.Failed("Permission revoked")
            } catch (_: Exception) {
                // Fall through to safe copy fallback
            }
        }

        return streamMoveCrossVolume(
            destTreeUri = destTreeUri,
            sourceDocUri = sourceDocUri,
            destFolderDocId = destFolderDocId,
            targetFileName = displayName,
            sizeBytes = sizeBytes,
            mimeType = mimeType,
            isDestRemovable = isDestRemovable,
            pooledBuffers = pooledBuffers,
            onChunkWritten = onChunkWritten
        )
    }

    /**
     * High-speed double-buffered sequential stream move (Phone → USB OTG / SD Card):
     * - Single writer (`concurrency = 1`) backed by 2 reusable 1 MB pooled buffers
     * - Producer coroutine reads from source `ParcelFileDescriptor("r")` while consumer writes
     *   concurrently to destination `ParcelFileDescriptor("w")`
     * - Verifies written byte counter + destination `statSize` without re-reading from USB
     * - Deletes original ONLY after exact match
     */
    private suspend fun streamMoveCrossVolume(
        destTreeUri: Uri,
        sourceDocUri: Uri,
        destFolderDocId: String,
        targetFileName: String,
        sizeBytes: Long,
        mimeType: String,
        isDestRemovable: Boolean,
        pooledBuffers: Array<ByteArray>,
        onChunkWritten: (Int) -> Unit
    ): MoveOutcome {
        if (isFat32Oversize(sizeBytes, isDestRemovable)) {
            return MoveOutcome.Skipped("Exceeds FAT32 4GB limit")
        }

        // Check free space for ONLY this 1 file + 16 MB buffer
        val needed = sizeBytes.coerceAtLeast(0L) + FALLBACK_STORAGE_BUFFER_BYTES
        if (StorageHelper.getAvailableBytes() < needed) {
            return MoveOutcome.Skipped("Low storage — skipped")
        }

        val resolver = context.contentResolver
        val destFolderUri = DocumentsContract.buildDocumentUriUsingTree(destTreeUri, destFolderDocId)
        val safeMime = mimeType.ifBlank { "video/mp4" }

        val createdUri = try {
            DocumentsContract.createDocument(resolver, destFolderUri, safeMime, targetFileName)
                ?: return MoveOutcome.Failed("Could not create destination file")
        } catch (_: SecurityException) {
            return MoveOutcome.Failed("Permission revoked")
        } catch (e: Exception) {
            return MoveOutcome.Failed(conciseErrorReason(e))
        }

        var copiedBytes = 0L
        var actualSourceSize = sizeBytes
        var destStatSize = -1L

        try {
            val srcPfd: ParcelFileDescriptor = resolver.openFileDescriptor(sourceDocUri, "r") ?: run {
                safeDelete(createdUri)
                return MoveOutcome.Failed("File missing")
            }
            val dstPfd: ParcelFileDescriptor = resolver.openFileDescriptor(createdUri, "w") ?: run {
                srcPfd.close()
                safeDelete(createdUri)
                return MoveOutcome.Failed("Read-only destination")
            }

            srcPfd.use { sPfd ->
                dstPfd.use { dPfd ->
                    val probedSourceSize = try { sPfd.statSize } catch (_: Exception) { -1L }
                    if (probedSourceSize > 0L) {
                        actualSourceSize = probedSourceSize
                        if (isFat32Oversize(actualSourceSize, isDestRemovable)) {
                            safeDelete(createdUri)
                            return MoveOutcome.Skipped("Exceeds FAT32 4GB limit")
                        }
                    }

                    val dataChannel = Channel<StreamChunk>(capacity = 2)
                    val freeBuffers = Channel<Int>(capacity = 2)
                    freeBuffers.trySend(0)
                    freeBuffers.trySend(1)

                    val failureRef = AtomicReference<Throwable?>(null)

                    coroutineScope {
                        val producer = launch(Dispatchers.IO) {
                            try {
                                FileInputStream(sPfd.fileDescriptor).use { input ->
                                    while (failureRef.get() == null) {
                                        val bufIdx = freeBuffers.receive()
                                        val buf = pooledBuffers[bufIdx]
                                        val read = input.read(buf)
                                        if (read <= 0) {
                                            freeBuffers.send(bufIdx)
                                            break
                                        }
                                        dataChannel.send(StreamChunk(bufIdx, buf, read))
                                    }
                                }
                            } catch (t: Throwable) {
                                failureRef.compareAndSet(null, t)
                            } finally {
                                dataChannel.close()
                            }
                        }

                        val consumer = launch(Dispatchers.IO) {
                            try {
                                FileOutputStream(dPfd.fileDescriptor).use { output ->
                                    for (chunk in dataChannel) {
                                        if (failureRef.get() != null) {
                                            freeBuffers.send(chunk.bufferIndex)
                                            continue
                                        }
                                        output.write(chunk.data, 0, chunk.length)
                                        copiedBytes += chunk.length
                                        onChunkWritten(chunk.length)
                                        freeBuffers.send(chunk.bufferIndex)
                                    }
                                    output.flush()
                                }
                            } catch (t: Throwable) {
                                failureRef.compareAndSet(null, t)
                            }
                        }

                        producer.join()
                        consumer.join()
                    }

                    failureRef.get()?.let { err ->
                        safeDelete(createdUri)
                        val msg = err.message.orEmpty().lowercase()
                        return if (isDestRemovable && (msg.contains("efbig") || msg.contains("too large") || msg.contains("4gb") || copiedBytes >= FAT32_MAX_FILE_BYTES - (4L * 1024L * 1024L))) {
                            MoveOutcome.Skipped("Exceeds FAT32 4GB limit")
                        } else if (err is Exception) {
                            MoveOutcome.Failed(conciseErrorReason(err))
                        } else {
                            MoveOutcome.Failed("Transfer failed")
                        }
                    }

                    destStatSize = try { dPfd.statSize } catch (_: Exception) { -1L }
                }
            }

            // Fast verification: check byte counter + statSize (NEVER re-read full file from USB!)
            val sourceMismatch = actualSourceSize > 0L && copiedBytes != actualSourceSize
            val statMismatch = destStatSize > 0L && destStatSize != copiedBytes
            if (sourceMismatch || statMismatch) {
                safeDelete(createdUri)
                return MoveOutcome.Failed("Copy size mismatch — original kept safe")
            }

            // Delete original ONLY after exact verified match
            safeDelete(sourceDocUri)
            return MoveOutcome.Success(createdUri)
        } catch (e: Exception) {
            safeDelete(createdUri)
            val msg = e.message.orEmpty().lowercase()
            return if (isDestRemovable && (msg.contains("efbig") || msg.contains("too large"))) {
                MoveOutcome.Skipped("Exceeds FAT32 4GB limit")
            } else {
                MoveOutcome.Failed(conciseErrorReason(e))
            }
        }
    }

    private fun safeDelete(uri: Uri) {
        try {
            DocumentsContract.deleteDocument(context.contentResolver, uri)
        } catch (_: Exception) {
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

    /**
     * Single-PFD fast path: opens `ParcelFileDescriptor("rw")` ONCE for parsing, editing,
     * and fast `<1 ms` top-level atom integrity verification (`ftyp`/`mdat`/`moov` bounds).
     * Reserves `MediaMetadataRetriever` strictly for temp-copy fallback.
     */
    private fun applyMetadataInPlace(
        uri: Uri,
        fileSizeBytes: Long,
        metadata: VideoMetadataInput,
        deepBinaryScrub: Boolean
    ): MetaOutcome {
        var fallbackReason: String? = null
        try {
            context.contentResolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                val fdFile = File("/proc/self/fd/${pfd.fd}")
                if (fdFile.canRead() && fdFile.canWrite()) {
                    RandomAccessFile(fdFile, "rw").use { raf ->
                        val channel = raf.channel
                        val result = Mp4MetadataEditor.editInPlace(
                            channel = channel,
                            metadata = metadata,
                            availableBytesProvider = { StorageHelper.getAvailableBytes() },
                            deepBinaryScrub = deepBinaryScrub
                        )
                        when (result) {
                            is Mp4EditResult.Success -> {
                                return if (Mp4Atoms.verifyContainerIntegrity(channel)) {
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
                    input.copyTo(output, STREAM_BUFFER_BYTES)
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
                    input.copyTo(output, STREAM_BUFFER_BYTES)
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
            msg.contains("efbig") || msg.contains("too large") -> "Exceeds FAT32 4GB limit"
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
