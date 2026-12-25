package com.forgegrid.cliptag.service

import com.forgegrid.cliptag.data.BatchSummary
import com.forgegrid.cliptag.data.JobRunStatus
import com.forgegrid.cliptag.data.ProcessingRow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class BatchProgressSnapshot(
    val jobId: String = "",
    val status: JobRunStatus = JobRunStatus.IDLE,
    val totalCount: Int = 0,
    val doneCount: Int = 0,
    val movedCount: Int = 0,
    val foldersCreatedCount: Int = 0,
    val renamedCount: Int = 0,
    val metadataUpdatedCount: Int = 0,
    val skippedCount: Int = 0,
    val failedCount: Int = 0,
    val currentFileLabel: String = "",
    val currentActionLabel: String = "",
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long = -1L,
    val visibleRows: List<ProcessingRow> = emptyList(),
    val summary: BatchSummary? = null,
    val pauseRequested: Boolean = false,
    val cancelRequested: Boolean = false
) {
    val progressFraction: Float
        get() = if (totalCount <= 0) 0f else (doneCount.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f)

    val formattedSpeedEta: String
        get() {
            if (speedBytesPerSec <= 0L) return ""
            val mbPerSec = speedBytesPerSec.toDouble() / (1024.0 * 1024.0)
            val speedStr = if (mbPerSec >= 10.0) {
                String.format(java.util.Locale.US, "%.1f MB/s", mbPerSec)
            } else {
                String.format(java.util.Locale.US, "%.2f MB/s", mbPerSec)
            }
            return if (etaSeconds in 0L..86400L) {
                val mins = etaSeconds / 60L
                val secs = etaSeconds % 60L
                val etaStr = if (mins > 0L) "${mins}m ${secs}s left" else "${secs}s left"
                "$speedStr • $etaStr"
            } else {
                speedStr
            }
        }
}

/**
 * In-process reactive state bus connecting BatchProcessingService to Compose UI.
 * Avoids passing large video lists through Intents, Bundles, or SavedStateHandle.
 */
object BatchJobBus {
    private val _snapshot = MutableStateFlow(BatchProgressSnapshot())
    val snapshot: StateFlow<BatchProgressSnapshot> = _snapshot.asStateFlow()

    fun emit(snapshot: BatchProgressSnapshot) {
        _snapshot.value = snapshot
    }

    fun reset() {
        _snapshot.value = BatchProgressSnapshot()
    }
}
