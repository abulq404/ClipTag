package com.forgegrid.cliptag.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.forgegrid.cliptag.data.JobHistoryRecord
import com.forgegrid.cliptag.data.UnfinishedJobSummary
import com.forgegrid.cliptag.ui.components.ClipTagCard
import com.forgegrid.cliptag.ui.components.SectionHeader
import com.forgegrid.cliptag.ui.components.SwatchPlayBadge
import com.forgegrid.cliptag.ui.motion.rememberVisualBounceScale
import com.forgegrid.cliptag.ui.motion.staggeredEntrance
import com.forgegrid.cliptag.ui.theme.ClipTagIndigo
import com.forgegrid.cliptag.ui.theme.ClipTagTokens

@Composable
fun HomeScreen(
    recentJobs: List<JobHistoryRecord>,
    unfinishedJob: UnfinishedJobSummary?,
    onSelectVideosClick: () -> Unit,
    onSplitFoldersClick: () -> Unit,
    onResumeJobClick: () -> Unit,
    onDismissUnfinishedClick: () -> Unit,
    onViewAllHistoryClick: () -> Unit
) {
    val animatedKeys = remember { mutableSetOf<String>() }
    val heroCtaInteraction = remember { MutableInteractionSource() }
    val heroCtaScale = rememberVisualBounceScale(heroCtaInteraction, pressedScale = 0.96f)
    var staggerIdx = 0

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                val titleIdx = staggerIdx++
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier
                        .padding(vertical = 4.dp)
                        .staggeredEntrance(titleIdx, "home_title", animatedKeys)
                )
            }

            // Resume unfinished job card (visible when a paused/killed job checkpoint exists)
            if (unfinishedJob != null) {
                item {
                    val resumeIdx = staggerIdx++
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = ClipTagTokens.colors.amber.copy(alpha = 0.16f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .staggeredEntrance(resumeIdx, "home_resume", animatedKeys)
                            .testTag("home_resume_job_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Resume unfinished job",
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                    Text(
                                        text = "${unfinishedJob.folderLabel} • ${unfinishedJob.completedCount} of ${unfinishedJob.totalCount} done",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    onClick = onResumeJobClick,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = ClipTagTokens.colors.amber,
                                        contentColor = ClipTagTokens.colors.onAmber
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("home_resume_job_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Resume (${unfinishedJob.pendingCount})", fontWeight = FontWeight.Bold)
                                }
                                TextButton(
                                    onClick = onDismissUnfinishedClick,
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Text("Discard", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }

            // Prominent Indigo Hero Card
            item {
                val heroIdx = staggerIdx++
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .staggeredEntrance(heroIdx, "home_hero", animatedKeys)
                        .clip(RoundedCornerShape(22.dp))
                        .background(ClipTagIndigo)
                        .padding(horizontal = 22.dp, vertical = 22.dp)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = stringResource(R.string.hero_title),
                            style = MaterialTheme.typography.headlineMedium,
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.hero_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                        Spacer(modifier = Modifier.height(20.dp))
                        Button(
                            onClick = onSelectVideosClick,
                            interactionSource = heroCtaInteraction,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = ClipTagIndigo
                            ),
                            contentPadding = PaddingValues(vertical = 14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .graphicsLayer {
                                    scaleX = heroCtaScale
                                    scaleY = heroCtaScale
                                }
                                .testTag("home_select_videos_button")
                        ) {
                            Text(
                                text = stringResource(R.string.select_videos_cta),
                                style = MaterialTheme.typography.labelLarge,
                                color = ClipTagIndigo
                            )
                        }
                    }
                }
            }

            // Dedicated quick-launch card for Zero-Copy Auto Folder Split
            item {
                val splitIdx = staggerIdx++
                ClipTagCard(
                    cornerRadius = 18.dp,
                    onClick = onSplitFoldersClick,
                    modifier = Modifier
                        .staggeredEntrance(splitIdx, "home_split", animatedKeys)
                        .testTag("home_split_folders_card")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(ClipTagTokens.colors.infoPillBg),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FolderCopy,
                                contentDescription = null,
                                tint = ClipTagTokens.colors.infoPillText,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Split into folders",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Zero-copy organizer for 3,000+ videos",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            item {
                val sectionIdx = staggerIdx++
                Spacer(modifier = Modifier.height(2.dp))
                SectionHeader(
                    title = stringResource(R.string.recent_jobs),
                    actionText = if (recentJobs.size > 3) "See all" else null,
                    onAction = if (recentJobs.size > 3) onViewAllHistoryClick else null,
                    modifier = Modifier.staggeredEntrance(sectionIdx, "home_recent_header", animatedKeys)
                )
            }

            if (recentJobs.isEmpty()) {
                item {
                    val emptyIdx = staggerIdx++
                    ClipTagCard(
                        cornerRadius = 18.dp,
                        modifier = Modifier.staggeredEntrance(emptyIdx, "home_empty", animatedKeys)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp, horizontal = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.VideoLibrary,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                                modifier = Modifier.size(34.dp)
                            )
                            Text(
                                text = "No recent jobs yet",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Tap + Select videos or Split into folders to organize clips in place with zero duplicate copies.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                val baseJobIdx = staggerIdx
                itemsIndexed(recentJobs.take(5), key = { _, job -> job.id }) { idx, job ->
                    ClipTagCard(
                        cornerRadius = 18.dp,
                        onClick = onViewAllHistoryClick,
                        modifier = Modifier
                            .staggeredEntrance(baseJobIdx + idx, "home_job_${job.id}", animatedKeys)
                            .testTag("recent_job_card")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SwatchPlayBadge(swatchIndex = job.swatchIndex, size = 48.dp, cornerRadius = 12.dp)
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = job.title,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = if (job.undone) "${job.summaryText} (Undone)" else job.summaryText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
    }
}
