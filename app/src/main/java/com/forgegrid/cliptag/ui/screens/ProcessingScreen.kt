package com.forgegrid.cliptag.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.forgegrid.cliptag.data.ItemStatus
import com.forgegrid.cliptag.data.ProcessingRow
import com.forgegrid.cliptag.ui.components.BottomActionContainer
import com.forgegrid.cliptag.ui.components.ClipTagCard
import com.forgegrid.cliptag.ui.components.ClipTagSecondaryButton
import com.forgegrid.cliptag.ui.components.ClipTagTopBar
import com.forgegrid.cliptag.ui.motion.ClipTagMotion
import com.forgegrid.cliptag.ui.motion.LocalReduceMotion
import com.forgegrid.cliptag.ui.motion.RollingCounterText
import com.forgegrid.cliptag.ui.theme.ClipTagTokens

@Composable
fun ProcessingScreen(
    rows: List<ProcessingRow>,
    totalCount: Int,
    doneCount: Int,
    progressFraction: Float,
    currentActionLabel: String,
    speedEtaLabel: String = "",
    pauseRequested: Boolean,
    cancelRequested: Boolean,
    onBack: () -> Unit,
    onPause: () -> Unit,
    onCancel: () -> Unit
) {
    val reduceMotion = LocalReduceMotion.current
    val animatedProgress by animateFloatAsState(
        targetValue = progressFraction.coerceIn(0f, 1f),
        animationSpec = if (reduceMotion) snap() else tween(
            durationMillis = ClipTagMotion.PROGRESS_RING_MS,
            easing = ClipTagMotion.EaseOutCubic
        ),
        label = "ring_progress"
    )
    val percent = (animatedProgress * 100f).toInt()
    val trackColor = ClipTagTokens.colors.progressTrack
    val arcColor = MaterialTheme.colorScheme.primary

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
        ) {
            ClipTagTopBar(title = "Processing", onBack = onBack)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp, bottom = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier.size(168.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val strokeWidth = 16.dp.toPx()
                        drawArc(
                            color = trackColor,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                        )
                        drawArc(
                            color = arcColor,
                            startAngle = -90f,
                            sweepAngle = animatedProgress * 360f,
                            useCenter = false,
                            style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                        )
                    }
                    RollingCounterText(
                        text = "$percent%",
                        style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.ExtraBold),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))
                RollingCounterText(
                    text = "$doneCount of $totalCount ${if (totalCount == 1) "video" else "videos"} done",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (speedEtaLabel.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = speedEtaLabel,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = when {
                        cancelRequested -> "Cancelling safely after current file..."
                        pauseRequested -> "Pausing safely after current file..."
                        currentActionLabel.isNotBlank() -> currentActionLabel
                        else -> "Running in background — safe to lock screen"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = ClipTagTokens.colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(rows, key = { it.videoId }) { row ->
                    val statusColor = when (row.status) {
                        ItemStatus.DONE -> ClipTagTokens.colors.success
                        ItemStatus.WORKING -> MaterialTheme.colorScheme.primary
                        ItemStatus.PENDING -> MaterialTheme.colorScheme.onSurfaceVariant
                        ItemStatus.SKIPPED -> ClipTagTokens.colors.warning
                        ItemStatus.FAILED -> ClipTagTokens.colors.error
                    }
                    ClipTagCard(cornerRadius = 14.dp) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp)
                            ) {
                                Text(
                                    text = row.displayName,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (row.detailMessage.isNotBlank()) {
                                    Text(
                                        text = row.detailMessage,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Text(
                                text = row.status.label,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = statusColor
                            )
                        }
                    }
                }
            }

            BottomActionContainer {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ClipTagSecondaryButton(
                        text = if (pauseRequested) "Pausing..." else "Pause",
                        onClick = onPause,
                        enabled = !pauseRequested && !cancelRequested,
                        textColor = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                        testTag = "processing_pause_button"
                    )
                    ClipTagSecondaryButton(
                        text = if (cancelRequested) "Stopping..." else "Cancel",
                        onClick = onCancel,
                        enabled = !cancelRequested,
                        textColor = ClipTagTokens.colors.error,
                        modifier = Modifier.weight(1f),
                        testTag = "processing_cancel_button"
                    )
                }
            }
        }
    }
}
