package com.forgegrid.cliptag.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.forgegrid.cliptag.data.RenameConfig
import com.forgegrid.cliptag.data.RenamePreviewItem
import com.forgegrid.cliptag.data.SeparatorOption
import com.forgegrid.cliptag.ui.components.BottomActionContainer
import com.forgegrid.cliptag.ui.components.ClipTagCard
import com.forgegrid.cliptag.ui.components.ClipTagLabeledField
import com.forgegrid.cliptag.ui.components.ClipTagPrimaryButton
import com.forgegrid.cliptag.ui.components.ClipTagTopBar
import com.forgegrid.cliptag.ui.motion.MorphPreviewText
import com.forgegrid.cliptag.ui.motion.staggeredEntrance
import com.forgegrid.cliptag.ui.theme.ClipTagTokens

private enum class RenameFilter(val label: String) {
    ALL("All"),
    RENAME("Rename"),
    CONFLICTS("Conflicts"),
    NON_MP4("Non-MP4")
}

private val MP4_FAMILY_EXTS = setOf("mp4", "mov", "m4v", "3gp", "3g2")

@Composable
fun RenameScreen(
    config: RenameConfig,
    previewItems: List<RenamePreviewItem>,
    metadataCount: Int,
    totalActiveCount: Int,
    onBack: () -> Unit,
    onBaseNameChange: (String) -> Unit,
    onStartNumberChange: (String) -> Unit,
    onSeparatorChange: (SeparatorOption) -> Unit,
    onSyncTitleChange: (Boolean) -> Unit,
    onApplyPreset: (String, String, SeparatorOption) -> Unit,
    onContinue: () -> Unit
) {
    var separatorExpanded by remember { mutableStateOf(false) }
    var activeFilter by remember { mutableStateOf(RenameFilter.ALL) }
    val animatedKeys = remember { mutableSetOf<String>() }

    val filterCounts by remember(previewItems) {
        derivedStateOf {
            mapOf(
                RenameFilter.ALL to previewItems.size,
                RenameFilter.RENAME to previewItems.count { it.originalName != it.targetName },
                RenameFilter.CONFLICTS to previewItems.count { it.hasCollisionAdjustment },
                RenameFilter.NON_MP4 to previewItems.count {
                    it.originalName.substringAfterLast('.', "").lowercase() !in MP4_FAMILY_EXTS
                }
            )
        }
    }

    val filteredItems by remember(previewItems, activeFilter) {
        derivedStateOf {
            when (activeFilter) {
                RenameFilter.ALL -> previewItems
                RenameFilter.RENAME -> previewItems.filter { it.originalName != it.targetName }
                RenameFilter.CONFLICTS -> previewItems.filter { it.hasCollisionAdjustment }
                RenameFilter.NON_MP4 -> previewItems.filter {
                    it.originalName.substringAfterLast('.', "").lowercase() !in MP4_FAMILY_EXTS
                }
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
            ClipTagTopBar(title = "Rename", onBack = onBack)

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    ClipTagLabeledField(
                        label = "Base name (leave blank for numbers only)",
                        value = config.baseName,
                        onValueChange = onBaseNameChange,
                        placeholder = "ForgeGrid_Video",
                        testTag = "rename_base_name_input",
                        modifier = Modifier.staggeredEntrance(0, "rename_base", animatedKeys)
                    )
                }

                item {
                    ClipTagLabeledField(
                        label = "Start number",
                        value = config.startNumberText,
                        onValueChange = onStartNumberChange,
                        placeholder = "001",
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        testTag = "rename_start_number_input",
                        modifier = Modifier.staggeredEntrance(1, "rename_start", animatedKeys)
                    )
                }

                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .staggeredEntrance(2, "rename_sep", animatedKeys)
                    ) {
                        Text(
                            text = "Separator",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 2.dp, bottom = 6.dp)
                        )
                        Box(modifier = Modifier.fillMaxWidth()) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, ClipTagTokens.colors.cardBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(54.dp)
                                    .clickable { separatorExpanded = true }
                                    .testTag("rename_separator_dropdown")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = config.separator.label,
                                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Icon(
                                        imageVector = Icons.Rounded.KeyboardArrowDown,
                                        contentDescription = "Choose separator",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = separatorExpanded,
                                onDismissRequest = { separatorExpanded = false }
                            ) {
                                SeparatorOption.entries.forEach { option ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = option.label,
                                                fontWeight = if (option == config.separator) FontWeight.Bold else FontWeight.Normal
                                            )
                                        },
                                        onClick = {
                                            onSeparatorChange(option)
                                            separatorExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // Quick English preset chips
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .staggeredEntrance(3, "rename_presets", animatedKeys)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PresetChip("1, 2, 3...") {
                            onApplyPreset("", "1", SeparatorOption.NONE)
                        }
                        PresetChip("01, 02, 03...") {
                            onApplyPreset("", "01", SeparatorOption.NONE)
                        }
                        PresetChip("ForgeGrid 1, 2...") {
                            onApplyPreset("ForgeGrid", "1", SeparatorOption.SPACE)
                        }
                        PresetChip("ForgeGrid_Video_001") {
                            onApplyPreset("ForgeGrid_Video", "001", SeparatorOption.UNDERSCORE)
                        }
                    }
                }

                if (metadataCount > 0) {
                    item {
                        ClipTagCard(
                            cornerRadius = 16.dp,
                            modifier = Modifier.staggeredEntrance(4, "rename_sync", animatedKeys)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                    Text(
                                        text = "Sync Title with new filename",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Sets embedded Title to match each renamed clip",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = config.syncTitleWithFilename,
                                    onCheckedChange = onSyncTitleChange,
                                    colors = SwitchDefaults.colors(
                                        checkedTrackColor = MaterialTheme.colorScheme.primary
                                    )
                                )
                            }
                        }
                    }
                }

                item {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.staggeredEntrance(5, "rename_preview_hdr", animatedKeys)
                    ) {
                        Text(
                            text = "Preview",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            RenameFilter.entries.forEach { filter ->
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
                                    modifier = Modifier.testTag("rename_filter_${filter.name.lowercase()}")
                                )
                            }
                        }
                    }
                }

                if (filteredItems.isEmpty()) {
                    item {
                        ClipTagCard(cornerRadius = 14.dp) {
                            Text(
                                text = "No videos match the ${activeFilter.label} filter.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                } else {
                    itemsIndexed(filteredItems, key = { _, it -> it.videoId }) { index, preview ->
                        val targetLabel = if (!preview.folderName.isNullOrBlank()) {
                            "${preview.folderName} / ${preview.targetName}"
                        } else {
                            preview.targetName
                        }
                        ClipTagCard(
                            cornerRadius = 14.dp,
                            modifier = Modifier
                                .animateItem()
                                .staggeredEntrance(6 + index, "rename_item_${preview.videoId}", animatedKeys)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp)
                            ) {
                                Text(
                                    text = preview.originalName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    MorphPreviewText(
                                        text = targetLabel,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        normalColor = MaterialTheme.colorScheme.primary,
                                        flashColor = ClipTagTokens.colors.amber,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (preview.hasCollisionAdjustment) {
                                        Text(
                                            text = "Safe suffix",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ClipTagTokens.colors.warning
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                item { Spacer(modifier = Modifier.height(8.dp)) }
            }

            BottomActionContainer {
                val cta = if (metadataCount > 0) {
                    "Next: metadata"
                } else {
                    if (totalActiveCount == 1) "Process 1 video" else "Process $totalActiveCount videos"
                }
                ClipTagPrimaryButton(
                    text = cta,
                    onClick = onContinue,
                    enabled = previewItems.isNotEmpty(),
                    testTag = "rename_continue_button"
                )
            }
        }
    }
}

@Composable
private fun PresetChip(
    label: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = ClipTagTokens.colors.infoPillBg,
        modifier = Modifier.height(48.dp)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = ClipTagTokens.colors.infoPillText,
                maxLines = 1
            )
        }
    }
}
