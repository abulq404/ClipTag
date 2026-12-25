package com.forgegrid.cliptag.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.forgegrid.cliptag.ui.motion.AnimatedCheckmarkCircle
import com.forgegrid.cliptag.ui.motion.staggeredEntrance
import com.forgegrid.cliptag.ui.theme.ClipTagTokens

@Composable
fun FinishedScreen(
    summary: BatchSummary,
    onOpenFolder: () -> Unit,
    onBackToHome: () -> Unit
) {
    val animatedKeys = remember { mutableSetOf<String>() }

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
                AnimatedCheckmarkCircle(size = 116.dp)

                Spacer(modifier = Modifier.height(26.dp))

                Text(
                    text = heading,
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.staggeredEntrance(1, "finished_heading", animatedKeys)
                )

                Spacer(modifier = Modifier.height(24.dp))

                ClipTagCard(
                    cornerRadius = 18.dp,
                    modifier = Modifier.staggeredEntrance(2, "finished_summary", animatedKeys)
                ) {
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
