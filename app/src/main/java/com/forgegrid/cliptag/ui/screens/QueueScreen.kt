package com.forgegrid.cliptag.ui.screens

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.forgegrid.cliptag.data.VideoItem
import com.forgegrid.cliptag.engine.processor.StorageHelper
import com.forgegrid.cliptag.ui.components.ClipTagCard
import com.forgegrid.cliptag.ui.components.ClipTagPrimaryButton
import com.forgegrid.cliptag.ui.components.ClipTagTopBar
import com.forgegrid.cliptag.ui.components.SwipeActionRowContainer
import com.forgegrid.cliptag.ui.components.VideoThumbnailBox
import com.forgegrid.cliptag.ui.motion.ClipTagMotion
import com.forgegrid.cliptag.ui.motion.LocalReduceMotion
import com.forgegrid.cliptag.ui.motion.staggeredEntrance
import com.forgegrid.cliptag.ui.theme.ClipTagTokens
import kotlinx.coroutines.delay

@Composable
fun QueueScreen(
    videos: List<VideoItem>,
    onSelectVideos: () -> Unit,
    onContinueToActions: () -> Unit,
    onMoveUp: (String) -> Unit,
    onMoveDown: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClearAll: () -> Unit,
    onInspect: (VideoItem) -> Unit
) {
    var activeMovedId by remember { mutableStateOf<String?>(null) }
    val animatedKeys = remember { mutableSetOf<String>() }
    val reduceMotion = LocalReduceMotion.current

    LaunchedEffect(activeMovedId) {
        if (activeMovedId != null) {
            delay(280)
            activeMovedId = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
        ) {
            ClipTagTopBar(
                title = "Queue",
                trailing = {
                    if (videos.isNotEmpty()) {
                        IconButton(
                            onClick = onClearAll,
                            modifier = Modifier.testTag("queue_clear_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteSweep,
                                contentDescription = "Clear queue",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            )

            if (videos.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    ClipTagCard(
                        cornerRadius = 20.dp,
                        modifier = Modifier.staggeredEntrance(0, "queue_empty", animatedKeys)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.QueuePlayNext,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                                modifier = Modifier.size(40.dp)
                            )
                            Text(
                                text = "Your queue is empty",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Pick videos or open a folder to reorder items and inspect embedded tags.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            ClipTagPrimaryButton(
                                text = "+ Select videos",
                                onClick = onSelectVideos,
                                testTag = "queue_select_videos_button"
                            )
                        }
                    }
                }
            } else {
                Text(
                    text = "Swipe right to inspect • Swipe left to remove",
                    style = MaterialTheme.typography.labelSmall,
                    color = ClipTagTokens.colors.textMuted,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
                )

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    itemsIndexed(videos, key = { _, it -> it.id }) { index, item ->
                        val isLifted = activeMovedId == item.id
                        val scale by animateFloatAsState(
                            targetValue = if (isLifted && !reduceMotion) 1.03f else 1f,
                            animationSpec = ClipTagMotion.liftSpring(),
                            label = "queue_row_lift_scale"
                        )
                        val elevation by animateDpAsState(
                            targetValue = if (isLifted) 8.dp else 0.dp,
                            label = "queue_row_lift_elevation"
                        )

                        SwipeActionRowContainer(
                            onInspect = { onInspect(item) },
                            onRemove = { onRemove(item.id) },
                            modifier = Modifier
                                .animateItem()
                                .staggeredEntrance(index, "queue_${item.id}", animatedKeys)
                        ) {
                            ClipTagCard(
                                cornerRadius = 16.dp,
                                borderColor = if (isLifted) ClipTagTokens.colors.infoPillBg else ClipTagTokens.colors.cardBorder,
                                elevation = elevation,
                                modifier = Modifier.graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onInspect(item) }
                                        .padding(horizontal = 10.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    VideoThumbnailBox(
                                        uri = item.uri,
                                        swatchIndex = item.swatchIndex,
                                        cornerRadius = 10.dp,
                                        playIconSize = 20.dp,
                                        modifier = Modifier.size(48.dp)
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.displayName,
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${StorageHelper.formatBytes(item.sizeBytes)} • Tap to inspect",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier = Modifier
                                                .size(30.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable(enabled = index > 0) {
                                                    activeMovedId = item.id
                                                    onMoveUp(item.id)
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.KeyboardArrowUp,
                                                contentDescription = "Move up",
                                                tint = if (index > 0) MaterialTheme.colorScheme.onSurfaceVariant
                                                else ClipTagTokens.colors.textMuted.copy(alpha = 0.3f),
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                        Box(
                                            modifier = Modifier
                                                .size(30.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable(enabled = index < videos.lastIndex) {
                                                    activeMovedId = item.id
                                                    onMoveDown(item.id)
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                                contentDescription = "Move down",
                                                tint = if (index < videos.lastIndex) MaterialTheme.colorScheme.onSurfaceVariant
                                                else ClipTagTokens.colors.textMuted.copy(alpha = 0.3f),
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                        IconButton(onClick = { onRemove(item.id) }) {
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "Remove ${item.displayName}",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                ) {
                    ClipTagPrimaryButton(
                        text = "Configure ${videos.count { it.isSelected }} videos",
                        onClick = onContinueToActions,
                        enabled = videos.any { it.isSelected },
                        testTag = "queue_configure_button"
                    )
                }
            }
        }
    }
}
