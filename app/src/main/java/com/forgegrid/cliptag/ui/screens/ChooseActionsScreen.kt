package com.forgegrid.cliptag.ui.screens

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.forgegrid.cliptag.data.SortOption
import com.forgegrid.cliptag.data.VideoItem
import com.forgegrid.cliptag.engine.processor.StorageHelper
import com.forgegrid.cliptag.ui.components.BottomActionContainer
import com.forgegrid.cliptag.ui.components.ClipTagCard
import com.forgegrid.cliptag.ui.components.ClipTagCheckbox
import com.forgegrid.cliptag.ui.components.ClipTagPrimaryButton
import com.forgegrid.cliptag.ui.components.ClipTagTopBar
import com.forgegrid.cliptag.ui.components.SwipeActionRowContainer
import com.forgegrid.cliptag.ui.components.VideoThumbnailBox
import com.forgegrid.cliptag.ui.motion.ClipTagMotion
import com.forgegrid.cliptag.ui.motion.LocalReduceMotion
import com.forgegrid.cliptag.ui.motion.RollingCounterText
import com.forgegrid.cliptag.ui.motion.staggeredEntrance
import com.forgegrid.cliptag.ui.theme.ClipTagTokens
import kotlinx.coroutines.delay

private enum class ActionFilter(val label: String) {
    ALL("All"),
    RENAME("Rename"),
    METADATA("Metadata"),
    CONFLICTS("Conflicts"),
    NON_MP4("Non-MP4")
}

@Composable
fun ChooseActionsScreen(
    selectedVideos: List<VideoItem>,
    splitCount: Int,
    renameCount: Int,
    metadataCount: Int,
    fastListMode: Boolean,
    currentSort: SortOption,
    onBack: () -> Unit,
    onToggleSplit: (String) -> Unit,
    onToggleRename: (String) -> Unit,
    onToggleMetadata: (String) -> Unit,
    onMoveUp: (String) -> Unit,
    onMoveDown: (String) -> Unit,
    onSortSelected: (SortOption) -> Unit,
    onInspectVideo: (VideoItem) -> Unit,
    onRemoveVideo: (String) -> Unit,
    onContinue: () -> Unit
) {
    var showSortMenu by remember { mutableStateOf(false) }
    var activeFilter by remember { mutableStateOf(ActionFilter.ALL) }
    var activeMovedId by remember { mutableStateOf<String?>(null) }
    val animatedKeys = remember { mutableSetOf<String>() }

    LaunchedEffect(activeMovedId) {
        if (activeMovedId != null) {
            delay(280)
            activeMovedId = null
        }
    }

    val duplicateNames by remember(selectedVideos) {
        derivedStateOf {
            selectedVideos.groupingBy { it.displayName.lowercase() }
                .eachCount()
                .filterValues { it > 1 }
                .keys
        }
    }

    val filterCounts by remember(selectedVideos, duplicateNames) {
        derivedStateOf {
            mapOf(
                ActionFilter.ALL to selectedVideos.size,
                ActionFilter.RENAME to selectedVideos.count { it.renameEnabled },
                ActionFilter.METADATA to selectedVideos.count { it.metadataEnabled },
                ActionFilter.CONFLICTS to selectedVideos.count { it.displayName.lowercase() in duplicateNames },
                ActionFilter.NON_MP4 to selectedVideos.count { !it.isMp4Family }
            )
        }
    }

    val filteredVideos by remember(selectedVideos, activeFilter, duplicateNames) {
        derivedStateOf {
            when (activeFilter) {
                ActionFilter.ALL -> selectedVideos
                ActionFilter.RENAME -> selectedVideos.filter { it.renameEnabled }
                ActionFilter.METADATA -> selectedVideos.filter { it.metadataEnabled }
                ActionFilter.CONFLICTS -> selectedVideos.filter { it.displayName.lowercase() in duplicateNames }
                ActionFilter.NON_MP4 -> selectedVideos.filter { !it.isMp4Family }
            }
        }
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
            ClipTagTopBar(
                title = "Choose actions",
                onBack = onBack,
                trailing = {
                    Box {
                        IconButton(
                            onClick = { showSortMenu = true },
                            modifier = Modifier.testTag("sort_menu_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Sort,
                                contentDescription = "Sort videos",
                                tint = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false }
                        ) {
                            SortOption.entries.forEach { option ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = option.label,
                                            fontWeight = if (option == currentSort) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    onClick = {
                                        onSortSelected(option)
                                        showSortMenu = false
                                    }
                                )
                            }
                        }
                    }
                }
            )

            // Fast O(n) in-memory filter chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ActionFilter.entries.forEach { filter ->
                    val count = filterCounts[filter] ?: 0
                    val selected = activeFilter == filter
                    FilterChip(
                        selected = selected,
                        onClick = { activeFilter = filter },
                        label = {
                            Text(
                                text = "${filter.label} ($count)",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                )
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ClipTagTokens.colors.infoPillBg,
                            selectedLabelColor = ClipTagTokens.colors.infoPillText
                        ),
                        modifier = Modifier.testTag("actions_filter_${filter.name.lowercase()}")
                    )
                }
            }

            // Right-aligned column headers: Split | Rename | Tag
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Swipe right inspect • left remove",
                    style = MaterialTheme.typography.labelSmall,
                    color = ClipTagTokens.colors.textMuted,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "Split",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(48.dp)
                )
                Text(
                    text = "Rename",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(48.dp)
                )
                Text(
                    text = "Tag",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(48.dp)
                )
            }

            if (filteredVideos.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No videos match the ${activeFilter.label} filter.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    itemsIndexed(filteredVideos, key = { _, it -> it.id }) { index, item ->
                        val isFiltered = activeFilter != ActionFilter.ALL
                        SwipeActionRowContainer(
                            onInspect = { onInspectVideo(item) },
                            onRemove = { onRemoveVideo(item.id) },
                            modifier = Modifier
                                .animateItem()
                                .staggeredEntrance(index, "actions_${item.id}", animatedKeys)
                        ) {
                            ActionVideoRow(
                                item = item,
                                isLifted = activeMovedId == item.id,
                                hasConflict = item.displayName.lowercase() in duplicateNames,
                                loadThumbnails = !fastListMode,
                                canMoveUp = !isFiltered && index > 0,
                                canMoveDown = !isFiltered && index < filteredVideos.lastIndex,
                                onToggleSplit = { onToggleSplit(item.id) },
                                onToggleRename = { onToggleRename(item.id) },
                                onToggleMetadata = { onToggleMetadata(item.id) },
                                onMoveUp = {
                                    activeMovedId = item.id
                                    onMoveUp(item.id)
                                },
                                onMoveDown = {
                                    activeMovedId = item.id
                                    onMoveDown(item.id)
                                },
                                onInspect = { onInspectVideo(item) }
                            )
                        }
                    }
                }
            }

            BottomActionContainer {
                RollingCounterText(
                    text = "$splitCount to split, $renameCount to rename, $metadataCount to tag",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                val ctaText = when {
                    splitCount > 0 -> "Set up folders"
                    renameCount > 0 -> "Set up rename"
                    metadataCount > 0 -> "Edit metadata"
                    else -> "Choose an action"
                }
                ClipTagPrimaryButton(
                    text = ctaText,
                    onClick = onContinue,
                    enabled = splitCount > 0 || renameCount > 0 || metadataCount > 0,
                    testTag = "actions_continue_button"
                )
            }
        }
    }
}

@Composable
private fun ActionVideoRow(
    item: VideoItem,
    isLifted: Boolean,
    hasConflict: Boolean,
    loadThumbnails: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onToggleSplit: () -> Unit,
    onToggleRename: () -> Unit,
    onToggleMetadata: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onInspect: () -> Unit
) {
    val reduceMotion = LocalReduceMotion.current
    val scale by animateFloatAsState(
        targetValue = if (isLifted && !reduceMotion) 1.03f else 1f,
        animationSpec = ClipTagMotion.liftSpring(),
        label = "action_row_lift_scale"
    )
    val elevation by animateDpAsState(
        targetValue = if (isLifted) 8.dp else 0.dp,
        label = "action_row_lift_elevation"
    )
    val borderColor = when {
        isLifted -> ClipTagTokens.colors.infoPillBg
        hasConflict -> ClipTagTokens.colors.warning.copy(alpha = 0.55f)
        else -> ClipTagTokens.colors.cardBorder
    }

    ClipTagCard(
        cornerRadius = 16.dp,
        borderColor = borderColor,
        elevation = elevation,
        modifier = Modifier.graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(enabled = canMoveUp, onClick = onMoveUp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowUp,
                        contentDescription = "Move up",
                        tint = if (canMoveUp) MaterialTheme.colorScheme.onSurfaceVariant
                        else ClipTagTokens.colors.textMuted.copy(alpha = 0.35f),
                        modifier = Modifier.size(18.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(enabled = canMoveDown, onClick = onMoveDown),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Move down",
                        tint = if (canMoveDown) MaterialTheme.colorScheme.onSurfaceVariant
                        else ClipTagTokens.colors.textMuted.copy(alpha = 0.35f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onInspect)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                VideoThumbnailBox(
                    uri = item.uri,
                    swatchIndex = item.swatchIndex,
                    cornerRadius = 10.dp,
                    playIconSize = 18.dp,
                    loadThumbnails = loadThumbnails,
                    modifier = Modifier.size(40.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.displayName,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(1.dp))
                    val subtitle = buildString {
                        append(StorageHelper.formatBytes(item.sizeBytes))
                        if (!item.isMp4Family) append(" • No tag")
                        if (hasConflict) append(" • Duplicate name")
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (item.isMp4Family && !hasConflict) MaterialTheme.colorScheme.onSurfaceVariant
                        else ClipTagTokens.colors.warning,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            ClipTagCheckbox(
                checked = item.splitEnabled,
                onCheckedChange = onToggleSplit,
                contentDescription = "Toggle split for ${item.displayName}",
                visualSize = 21.dp
            )
            ClipTagCheckbox(
                checked = item.renameEnabled,
                onCheckedChange = onToggleRename,
                contentDescription = "Toggle rename for ${item.displayName}",
                visualSize = 21.dp
            )
            ClipTagCheckbox(
                checked = item.metadataEnabled,
                onCheckedChange = onToggleMetadata,
                contentDescription = "Toggle metadata for ${item.displayName}",
                visualSize = 21.dp
            )
        }
    }
}
