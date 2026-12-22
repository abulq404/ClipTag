package com.forgegrid.cliptag.ui.screens

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.forgegrid.cliptag.data.BatchSummary
import com.forgegrid.cliptag.ui.components.BottomActionContainer
import com.forgegrid.cliptag.ui.components.ClipTagCard
import com.forgegrid.cliptag.ui.components.ClipTagPrimaryButton
import com.forgegrid.cliptag.ui.components.ClipTagSecondaryButton
import com.forgegrid.cliptag.ui.components.ClipTagTopBar
import com.forgegrid.cliptag.ui.theme.ClipTagTokens

@Composable
fun FinishedScreen(
    summary: BatchSummary,
    onOpenFolder: () -> Unit,
    onBackToHome: () -> Unit
) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }
    val checkScale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.6f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "check_scale"
    )

    val succeededCount = (summary.totalCount - summary.failedCount - summary.skippedCount).coerceAtLeast(0)
    val heading = when {
        summary.cancelled -> "Stopped safely ($succeededCount of ${summary.totalCount} done)"
        summary.failedCount == 0 && summary.skippedCount == 0 ->
            "All ${summary.totalCount} ${if (summary.totalCount == 1) "video" else "videos"} finished"
        else ->
            "$succeededCount of ${summary.totalCount} videos finished"
    }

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
            ClipTagTopBar(title = "Finished", onBack = onBackToHome)

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(116.dp)
                        .scale(checkScale)
                        .clip(CircleShape)
                        .background(ClipTagTokens.colors.success),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = "Finished",
                        tint = Color.White,
                        modifier = Modifier.size(64.dp)
                    )
                }

                Spacer(modifier = Modifier.height(26.dp))

                Text(
                    text = heading,
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(24.dp))

                ClipTagCard(cornerRadius = 18.dp) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 14.dp)
                    ) {
                        if (summary.movedCount > 0 || summary.foldersCreatedCount > 0) {
                            SummaryRow("Moved to folders", "${summary.movedCount} (${summary.foldersCreatedCount} folders)")
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 12.dp),
                                color = ClipTagTokens.colors.cardBorder
                            )
                        }
                        SummaryRow("Renamed", summary.renamedCount.toString())
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 12.dp),
                            color = ClipTagTokens.colors.cardBorder
                        )
                        SummaryRow("Metadata updated", summary.metadataUpdatedCount.toString())
                        if (summary.skippedCount > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 12.dp),
                                color = ClipTagTokens.colors.cardBorder
                            )
                            SummaryRow("Skipped", summary.skippedCount.toString())
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 12.dp),
                            color = ClipTagTokens.colors.cardBorder
                        )
                        SummaryRow(
                            "Failed",
                            summary.failedCount.toString(),
                            valueColor = if (summary.failedCount > 0) ClipTagTokens.colors.error
                            else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "Updated in place — no duplicate copies created",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }

            BottomActionContainer {
                ClipTagPrimaryButton(
                    text = "Open folder",
                    onClick = onOpenFolder,
                    testTag = "finished_open_folder_button"
                )
                ClipTagSecondaryButton(
                    text = "Back to home",
                    onClick = onBackToHome,
                    testTag = "finished_home_button"
                )
            }
        }
    }
}

@Composable
private fun SummaryRow(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = valueColor
        )
    }
}
