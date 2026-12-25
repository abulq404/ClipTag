package com.forgegrid.cliptag.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material.icons.rounded.ViewList
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.forgegrid.cliptag.data.VideoItem
import com.forgegrid.cliptag.engine.processor.StorageHelper
import com.forgegrid.cliptag.ui.components.BottomActionContainer
import com.forgegrid.cliptag.ui.components.ClipTagCard
import com.forgegrid.cliptag.ui.components.ClipTagCheckbox
import com.forgegrid.cliptag.ui.components.ClipTagPrimaryButton
import com.forgegrid.cliptag.ui.components.ClipTagTopBar
import com.forgegrid.cliptag.ui.components.SwatchPlayBadge
import com.forgegrid.cliptag.ui.components.VideoThumbnailBox
import com.forgegrid.cliptag.ui.motion.ClipTagMotion
import com.forgegrid.cliptag.ui.motion.LocalReduceMotion
import com.forgegrid.cliptag.ui.motion.RollingCounterText
import com.forgegrid.cliptag.ui.motion.ShimmerFolderScanSkeleton
import com.forgegrid.cliptag.ui.theme.ClipTagTokens

@Composable
fun SelectVideosScreen(
    videos: List<VideoItem>,
    skippedJunkCount: Int,
    fastListMode: Boolean,
    isLoading: Boolean,
    onBack: () -> Unit,
    onPickFolder: () -> Unit,
    onPickVideos: () -> Unit,
    onToggleFastListMode: () -> Unit,
    onToggleSelect: (String) -> Unit,
    onSelectAllToggle: () -> Unit,
    onContinue: () -> Unit
) {
    val selectedCount = videos.count { it.isSelected }
    val allSelected = videos.isNotEmpty() && selectedCount == videos.size
    var gridColumns by remember { mutableIntStateOf(3) }
    val reduceMotion = LocalReduceMotion.current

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
            ClipTagTopBar(
                title = "Select videos",
                onBack = onBack,
                trailing = {
                    if (videos.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (!fastListMode) {
                                TextButton(
                                    onClick = {
                                        gridColumns = when (gridColumns) {
                                            2 -> 3
                                            3 -> 4
                                            else -> 2
                                        }
                                    },
                                    modifier = Modifier.testTag("cycle_grid_columns_button")
                                ) {
                                    Text(
                                        text = "${gridColumns}×",
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            IconButton(
                                onClick = onToggleFastListMode,
                                modifier = Modifier.testTag("toggle_fast_list_button")
                            ) {
                                Icon(
                                    imageVector = if (fastListMode) Icons.Rounded.GridView else Icons.Rounded.ViewList,
                                    contentDescription = if (fastListMode) "Switch to thumbnail grid" else "Switch to fast list mode",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PickerChip(
                    label = "Open folder",
                    icon = Icons.Rounded.CreateNewFolder,
                    onClick = onPickFolder,
                    modifier = Modifier.weight(1f),
                    testTag = "pick_folder_button"
                )
                PickerChip(
                    label = "Pick videos",
                    icon = Icons.Rounded.VideoFile,
                    onClick = onPickVideos,
                    modifier = Modifier.weight(1f),
                    testTag = "pick_videos_button"
                )
            }

            if (skippedJunkCount > 0) {
                Text(
                    text = "Skipped $skippedJunkCount temp/unreadable ${if (skippedJunkCount == 1) "item" else "items"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = ClipTagTokens.colors.warning,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
                )
            }

            if (videos.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RollingCounterText(
                        text = "$selectedCount of ${videos.size} selected" + if (fastListMode) " • Fast list" else " • Pinch grid",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (allSelected) "Clear all" else "Select all",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onSelectAllToggle)
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("select_all_toggle")
                    )
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when {
                    isLoading -> {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Top
                        ) {
                            Text(
                                text = "Scanning folder in single pass...",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                            )
                            ShimmerFolderScanSkeleton(rowCount = 9)
                        }
                    }
                    videos.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            ClipTagCard(cornerRadius = 20.dp) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CreateNewFolder,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(44.dp)
                                    )
                                    Text(
                                        text = "Choose videos or a folder",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Fast single-pass scanning handles 3,000+ videos smoothly with zero duplicate copies.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                    fastListMode -> {
                        // Zero-lag Fast List Mode (default ON for 250+ videos — never invokes MediaMetadataRetriever!)
                        LazyColumn(
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(videos, key = { it.id }) { item ->
                                ClipTagCard(
                                    cornerRadius = 14.dp,
                                    onClick = { onToggleSelect(item.id) },
                                    modifier = Modifier.animateItem()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        SwatchPlayBadge(
                                            swatchIndex = item.swatchIndex,
                                            size = 40.dp,
                                            cornerRadius = 10.dp
                                        )
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = item.displayName,
                                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = StorageHelper.formatBytes(item.sizeBytes),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        ClipTagCheckbox(
                                            checked = item.isSelected,
                                            onCheckedChange = { onToggleSelect(item.id) },
                                            contentDescription = if (item.isSelected) "Deselect ${item.displayName}" else "Select ${item.displayName}",
                                            visualSize = 22.dp
                                        )
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(gridColumns),
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        var cumulativeZoom = 1f
                                        var resizedThisGesture = false
                                        do {
                                            val event = awaitPointerEvent()
                                            if (event.changes.size >= 2) {
                                                val zoomChange = event.calculateZoom()
                                                if (zoomChange != 1f) {
                                                    cumulativeZoom *= zoomChange
                                                    if (!resizedThisGesture) {
                                                        when {
                                                            cumulativeZoom > 1.28f && gridColumns > 2 -> {
                                                                gridColumns = (gridColumns - 1).coerceIn(2, 4)
                                                                resizedThisGesture = true
                                                            }
                                                            cumulativeZoom < 0.78f && gridColumns < 4 -> {
                                                                gridColumns = (gridColumns + 1).coerceIn(2, 4)
                                                                resizedThisGesture = true
                                                            }
                                                        }
                                                    }
                                                    event.changes.forEach { it.consume() }
                                                }
                                            }
                                        } while (event.changes.any { it.pressed })
                                    }
                                }
                        ) {
                            items(videos, key = { it.id }) { item ->
                                VideoGridTile(
                                    item = item,
                                    onToggle = { onToggleSelect(item.id) },
                                    modifier = Modifier.animateItem()
                                )
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = selectedCount >= 1,
                enter = if (reduceMotion) EnterTransition.None else (
                    slideInVertically(tween(220, easing = ClipTagMotion.EaseOutCubic)) { it } +
                        fadeIn(tween(180))
                    ),
                exit = if (reduceMotion) ExitTransition.None else (
                    slideOutVertically(tween(180, easing = ClipTagMotion.EaseOutCubic)) { it } +
                        fadeOut(tween(140))
                    )
            ) {
                BottomActionContainer {
                    ClipTagPrimaryButton(
                        text = if (selectedCount == 1) "Continue with 1 video" else "Continue with $selectedCount videos",
                        onClick = onContinue,
                        enabled = selectedCount > 0,
                        testTag = "select_continue_button"
                    )
                }
            }
        }
    }
}

@Composable
private fun PickerChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = ClipTagTokens.colors.infoPillBg,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
        modifier = modifier
            .height(48.dp)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = ClipTagTokens.colors.infoPillText,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = ClipTagTokens.colors.infoPillText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun VideoGridTile(
    item: VideoItem,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onToggle)
            .testTag("video_grid_tile")
    ) {
        VideoThumbnailBox(
            uri = item.uri,
            swatchIndex = item.swatchIndex,
            cornerRadius = 14.dp,
            playIconSize = 30.dp,
            loadThumbnails = true,
            modifier = Modifier.fillMaxSize()
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.58f))))
        )
        Text(
            text = item.displayName,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = 7.dp, vertical = 5.dp)
        )
        ClipTagCheckbox(
            checked = item.isSelected,
            onCheckedChange = onToggle,
            contentDescription = if (item.isSelected) "Deselect ${item.displayName}" else "Select ${item.displayName}",
            visualSize = 22.dp,
            onDarkOverlay = true,
            modifier = Modifier.align(Alignment.TopEnd)
        )
    }
}
