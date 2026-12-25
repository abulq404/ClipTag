package com.forgegrid.cliptag.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R
import com.forgegrid.cliptag.data.CheckpointDatabase
import com.forgegrid.cliptag.data.HistoryStore
import com.forgegrid.cliptag.data.JobHistoryRecord
import com.forgegrid.cliptag.data.JobRunStatus
import com.forgegrid.cliptag.engine.processor.BatchProcessor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android Foreground Service (`foregroundServiceType="dataSync"`) executing large batch jobs
 * reliably in the background when the screen turns off or user switches apps (Samsung One UI safe).
 * Uses SQLite checkpointing so ONLY a lightweight `jobId` string is passed via Intent!
 */
class BatchProcessingService : Service() {

    companion object {
        const val ACTION_START = "com.forgegrid.cliptag.action.START_BATCH"
        const val ACTION_PAUSE = "com.forgegrid.cliptag.action.PAUSE_BATCH"
        const val ACTION_CANCEL = "com.forgegrid.cliptag.action.CANCEL_BATCH"
        const val EXTRA_JOB_ID = "extra_job_id"

        private const val CHANNEL_ID = "cliptag_batch_progress"
        private const val NOTIFICATION_ID = 4041
        private const val WAKELOCK_TIMEOUT_MS = 30L * 60L * 1000L // 30 min max safety timeout

        fun startJob(context: Context, jobId: String) {
            val intent = Intent(context, BatchProcessingService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_JOB_ID, jobId)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun pauseJob(context: Context) {
            val intent = Intent(context, BatchProcessingService::class.java).apply {
                action = ACTION_PAUSE
            }
            context.startService(intent)
        }

        fun cancelJob(context: Context) {
            val intent = Intent(context, BatchProcessingService::class.java).apply {
                action = ACTION_CANCEL
            }
            context.startService(intent)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val pauseRequested = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)

    private lateinit var notificationManager: NotificationManager
    private lateinit var checkpointDb: CheckpointDatabase
    private lateinit var historyStore: HistoryStore
    private lateinit var processor: BatchProcessor

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        checkpointDb = CheckpointDatabase(applicationContext)
        historyStore = HistoryStore(applicationContext)
        processor = BatchProcessor(applicationContext)
        ensureNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> {
                pauseRequested.set(true)
                val current = BatchJobBus.snapshot.value
                BatchJobBus.emit(current.copy(pauseRequested = true, currentActionLabel = "Pausing safely..."))
                updateNotification(current.doneCount, current.totalCount, "Pausing after current file...")
                return START_NOT_STICKY
            }
            ACTION_CANCEL -> {
                cancelRequested.set(true)
                val current = BatchJobBus.snapshot.value
                BatchJobBus.emit(current.copy(cancelRequested = true, currentActionLabel = "Cancelling safely..."))
                updateNotification(current.doneCount, current.totalCount, "Stopping after current file...")
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val jobId = intent.getStringExtra(EXTRA_JOB_ID) ?: return START_NOT_STICKY
                if (activeJob?.isActive == true) {
                    return START_NOT_STICKY
                }
                startForegroundSafe(0, 0, "Preparing batch...")
                pauseRequested.set(false)
                cancelRequested.set(false)
                runBatchJob(jobId)
            }
        }
        return START_NOT_STICKY
    }

    private fun runBatchJob(jobId: String) {
        activeJob = serviceScope.launch {
            acquireWakeLock()
            try {
                val job = checkpointDb.loadJob(jobId)
                if (job == null) {
                    stopSelfSafely()
                    return@launch
                }
                checkpointDb.updateJobStatus(jobId, JobRunStatus.RUNNING)

                BatchJobBus.emit(
                    BatchProgressSnapshot(
                        jobId = jobId,
                        status = JobRunStatus.RUNNING,
                        totalCount = job.totalCount,
                        currentActionLabel = "Starting..."
                    )
                )

                val output = processor.runFromCheckpoint(
                    job = job,
                    checkpointDb = checkpointDb,
                    shouldPause = { pauseRequested.get() },
                    shouldCancel = { cancelRequested.get() },
                    onProgress = { total, done, moved, folders, renamed, tagged, skipped, failed, file, action, speedBps, etaSec, rows ->
                        val snap = BatchProgressSnapshot(
                            jobId = jobId,
                            status = JobRunStatus.RUNNING,
                            totalCount = total,
                            doneCount = done,
                            movedCount = moved,
                            foldersCreatedCount = folders,
                            renamedCount = renamed,
                            metadataUpdatedCount = tagged,
                            skippedCount = skipped,
                            failedCount = failed,
                            currentFileLabel = file,
                            currentActionLabel = action,
                            speedBytesPerSec = speedBps,
                            etaSeconds = etaSec,
                            visibleRows = rows,
                            pauseRequested = pauseRequested.get(),
                            cancelRequested = cancelRequested.get()
                        )
                        BatchJobBus.emit(snap)
                        val notifTitle = if (snap.formattedSpeedEta.isNotBlank() && total > 0) {
                            val speedOnly = snap.formattedSpeedEta.substringBefore(" •")
                            "$speedOnly • $done / $total done"
                        } else if (total > 0) {
                            "$done / $total done"
                        } else {
                            "ClipTag processing"
                        }
                        updateNotification(done, total, action, titleOverride = notifTitle)
                    }
                )

                val summary = output.summary
                val finalStatus = when {
                    summary.paused -> JobRunStatus.PAUSED
                    summary.cancelled -> JobRunStatus.CANCELLED
                    else -> JobRunStatus.FINISHED
                }

                // Save real history entry when completed (or cancelled with progress made)
                if (finalStatus == JobRunStatus.FINISHED ||
                    (finalStatus == JobRunStatus.CANCELLED && (summary.movedCount + summary.renamedCount + summary.metadataUpdatedCount) > 0)
                ) {
                    val existing = historyStore.loadAll()
                    val record = JobHistoryRecord(
                        id = UUID.randomUUID().toString(),
                        title = job.folderLabel,
                        timestampMs = System.currentTimeMillis(),
                        totalCount = summary.totalCount,
                        movedCount = summary.movedCount,
                        foldersCreatedCount = summary.foldersCreatedCount,
                        renamedCount = summary.renamedCount,
                        metadataUpdatedCount = summary.metadataUpdatedCount,
                        skippedCount = summary.skippedCount,
                        failedCount = summary.failedCount,
                        folderLabel = job.folderLabel,
                        swatchIndex = existing.size % 6,
                        undoEntries = output.undoEntries
                    )
                    historyStore.saveAll(listOf(record) + existing)
                }

                // If completely finished, clean checkpoint table
                if (finalStatus == JobRunStatus.FINISHED) {
                    checkpointDb.clearCheckpoint(jobId)
                }

                BatchJobBus.emit(
                    BatchProgressSnapshot(
                        jobId = jobId,
                        status = finalStatus,
                        totalCount = summary.totalCount,
                        doneCount = summary.movedCount.coerceAtLeast(
                            summary.renamedCount.coerceAtLeast(summary.metadataUpdatedCount)
                        ).coerceAtLeast(
                            if (finalStatus == JobRunStatus.FINISHED) summary.totalCount
                            else BatchJobBus.snapshot.value.doneCount
                        ),
                        movedCount = summary.movedCount,
                        foldersCreatedCount = summary.foldersCreatedCount,
                        renamedCount = summary.renamedCount,
                        metadataUpdatedCount = summary.metadataUpdatedCount,
                        skippedCount = summary.skippedCount,
                        failedCount = summary.failedCount,
                        currentActionLabel = when (finalStatus) {
                            JobRunStatus.PAUSED -> "Paused — resume anytime"
                            JobRunStatus.CANCELLED -> "Cancelled safely"
                            else -> "All finished"
                        },
                        visibleRows = summary.rows,
                        summary = summary
                    )
                )
            } finally {
                releaseWakeLock()
                stopSelfSafely()
            }
        }
    }

    private fun startForegroundSafe(done: Int, total: Int, contentText: String) {
        val notification = buildNotification(done, total, contentText)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        } catch (_: Exception) {
            // Fallback safe start
            try {
                startForeground(NOTIFICATION_ID, notification)
            } catch (_: Exception) {
            }
        }
    }

    private fun updateNotification(done: Int, total: Int, contentText: String, titleOverride: String? = null) {
        try {
            notificationManager.notify(NOTIFICATION_ID, buildNotification(done, total, contentText, titleOverride))
        } catch (_: Exception) {
        }
    }

    private fun buildNotification(done: Int, total: Int, actionText: String, titleOverride: String? = null): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, BatchProcessingService::class.java).apply { action = ACTION_PAUSE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, BatchProcessingService::class.java).apply { action = ACTION_CANCEL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = titleOverride ?: if (total > 0) "$done / $total done" else "ClipTag processing"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(actionText.ifBlank { "Working in place..." })
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setProgress(total.coerceAtLeast(1), done.coerceAtMost(total.coerceAtLeast(1)), total <= 0)
            .setContentIntent(openAppIntent)
            .addAction(0, "Pause", pauseIntent)
            .addAction(0, "Cancel", cancelIntent)
            .build()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "ClipTag Batch Progress",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Live progress for folder splitting, renaming, and metadata tagging"
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun acquireWakeLock() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ClipTag:BatchProcessing").apply {
                setReferenceCounted(false)
                acquire(WAKELOCK_TIMEOUT_MS)
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let {
                if (it.isHeld) it.release()
            }
        } catch (_: Exception) {
        } finally {
            wakeLock = null
        }
    }

    private fun stopSelfSafely() {
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        stopSelf()
    }

    override fun onDestroy() {
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }
}
