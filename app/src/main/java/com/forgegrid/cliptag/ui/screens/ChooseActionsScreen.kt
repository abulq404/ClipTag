package com.forgegrid.cliptag.ui.screens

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
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.forgegrid.cliptag.ui.components.VideoThumbnailBox
import com.forgegrid.cliptag.ui.theme.ClipTagTokens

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
    onContinue: () -> Unit
) {
    var showSortMenu by remember { mutableStateOf(false) }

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

            // Right-aligned column headers: Split | Rename | Tag
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Tap video to inspect",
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

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(selectedVideos, key = { _, it -> it.id }) { index, item ->
                    ActionVideoRow(
                        item = item,
                        loadThumbnails = !fastListMode,
                        canMoveUp = index > 0,
                        canMoveDown = index < selectedVideos.lastIndex,
                        onToggleSplit = { onToggleSplit(item.id) },
                        onToggleRename = { onToggleRename(item.id) },
                        onToggleMetadata = { onToggleMetadata(item.id) },
                        onMoveUp = { onMoveUp(item.id) },
                        onMoveDown = { onMoveDown(item.id) },
                        onInspect = { onInspectVideo(item) }
                    )
                }
            }

            BottomActionContainer {
                Text(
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
    ClipTagCard(cornerRadius = 16.dp) {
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
                    Text(
                        text = if (item.isMp4Family) StorageHelper.formatBytes(item.sizeBytes)
                        else "${StorageHelper.formatBytes(item.sizeBytes)} • No tag",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (item.isMp4Family) MaterialTheme.colorScheme.onSurfaceVariant else ClipTagTokens.colors.warning,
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
