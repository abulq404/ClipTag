package com.forgegrid.cliptag.ui.screens

import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.forgegrid.cliptag.data.SeparatorOption
import com.forgegrid.cliptag.data.SplitConfig
import com.forgegrid.cliptag.data.SplitPreviewSummary
import com.forgegrid.cliptag.data.TargetLocationStatus
import com.forgegrid.cliptag.data.VideoItem
import com.forgegrid.cliptag.ui.components.BottomActionContainer
import com.forgegrid.cliptag.ui.components.ClipTagCard
import com.forgegrid.cliptag.ui.components.ClipTagLabeledField
import com.forgegrid.cliptag.ui.components.ClipTagPrimaryButton
import com.forgegrid.cliptag.ui.components.ClipTagTopBar
import com.forgegrid.cliptag.ui.motion.RollingCounterText
import com.forgegrid.cliptag.ui.motion.staggeredEntrance
import com.forgegrid.cliptag.ui.theme.ClipTagTokens

@Composable
fun SplitFoldersScreen(
    config: SplitConfig,
    preview: SplitPreviewSummary,
    hasFolderTreeAccess: Boolean,
    targetLocationStatus: TargetLocationStatus,
    rememberDefaultTarget: Boolean,
    renameCount: Int,
    metadataCount: Int,
    totalActiveCount: Int,
    onBack: () -> Unit,
    onFilesPerFolderChange: (Int) -> Unit,
    onFolderBaseNameChange: (String) -> Unit,
    onFolderStartNumberChange: (String) -> Unit,
    onFolderSeparatorChange: (SeparatorOption) -> Unit,
    onResetRenamePerFolderChange: (Boolean) -> Unit,
    onReuseExistingFoldersChange: (Boolean) -> Unit,
    onRememberDefaultTargetChange: (Boolean) -> Unit,
    onChooseTargetFolder: () -> Unit,
    onResetTargetFolder: () -> Unit,
    onApplyFolderPreset: (String, String, SeparatorOption) -> Unit,
    onPickFolderRequired: () -> Unit,
    onContinue: () -> Unit,
    splitVideos: List<VideoItem> = emptyList()
) {
    var separatorExpanded by remember { mutableStateOf(false) }
    var customCountText by remember(config.filesPerFolder) { mutableStateOf(config.filesPerFolder.toString()) }
    var expandedFolderKey by remember { mutableStateOf<String?>(null) }
    val animatedKeys = remember { mutableSetOf<String>() }
    val quickCounts = listOf(10, 25, 50, 100, 200, 500)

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
            ClipTagTopBar(title = "Split into folders", onBack = onBack)

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (!hasFolderTreeAccess) {
                    item {
                        Surface(
                            onClick = onPickFolderRequired,
                            shape = RoundedCornerShape(14.dp),
                            color = ClipTagTokens.colors.infoPillBg,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("split_pick_folder_banner")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FolderCopy,
                                    contentDescription = null,
                                    tint = ClipTagTokens.colors.infoPillText
                                )
                                Text(
                                    text = "Tap to open a folder for zero-copy subfolder moves.",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = ClipTagTokens.colors.infoPillText
                                )
                            }
                        }
                    }
                }

                // Target location card (persistent output path for Folder Split)
                item {
                    val isDisconnected = targetLocationStatus is TargetLocationStatus.Disconnected
                    val targetPathLabel = when (targetLocationStatus) {
                        TargetLocationStatus.SameAsSource -> "Same as source folder (default)"
                        is TargetLocationStatus.Connected -> targetLocationStatus.label
                        is TargetLocationStatus.Disconnected -> targetLocationStatus.label
                    }
                    ClipTagCard(
                        cornerRadius = 16.dp,
                        modifier = Modifier.staggeredEntrance(0, "split_target", animatedKeys)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = if (isDisconnected) Icons.Rounded.WarningAmber else Icons.Rounded.FolderOpen,
                                    contentDescription = null,
                                    tint = if (isDisconnected) ClipTagTokens.colors.warning else MaterialTheme.colorScheme.primary
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Target location",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = targetPathLabel,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            if (targetLocationStatus is TargetLocationStatus.Disconnected) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = ClipTagTokens.colors.warning.copy(alpha = 0.14f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = targetLocationStatus.reason,
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = ClipTagTokens.colors.warning,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                    )
                                }
                            } else if (targetLocationStatus is TargetLocationStatus.Connected && targetLocationStatus.isRemovableDrive) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = ClipTagTokens.colors.infoPillBg,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "USB / SD target: tags apply first on fast phone storage, then stream sequentially.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ClipTagTokens.colors.infoPillText,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    onClick = onChooseTargetFolder,
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("split_choose_target_button")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = "Choose folder",
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            maxLines = 1
                                        )
                                    }
                                }
                                Surface(
                                    onClick = onResetTargetFolder,
                                    shape = RoundedCornerShape(12.dp),
                                    color = ClipTagTokens.colors.infoPillBg,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("split_reset_target_button")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = "Reset to source",
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                            color = ClipTagTokens.colors.infoPillText,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }

                            HorizontalDivider(color = ClipTagTokens.colors.cardBorder)

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                    Text(
                                        text = "Remember as default target path",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Keep this destination saved for future batches",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = rememberDefaultTarget,
                                    onCheckedChange = onRememberDefaultTargetChange,
                                    colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
                                    modifier = Modifier.testTag("split_remember_target_switch")
                                )
                            }

                            HorizontalDivider(color = ClipTagTokens.colors.cardBorder)

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                    Text(
                                        text = "Reuse existing folders",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = if (config.reuseExistingFolders) {
                                            "Place files inside matching subfolder names"
                                        } else {
                                            "Create unique numbered folders to avoid collisions"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = config.reuseExistingFolders,
                                    onCheckedChange = onReuseExistingFoldersChange,
                                    colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
                                    modifier = Modifier.testTag("split_reuse_folders_switch")
                                )
                            }
                        }
                    }
                }

                // Files per folder input + quick chips
                item {
                    ClipTagLabeledField(
                        label = "Files per folder",
                        value = customCountText,
                        onValueChange = { raw ->
                            val digits = raw.filter { it.isDigit() }.take(6)
                            customCountText = digits
                            val parsed = digits.toIntOrNull()
                            if (parsed != null && parsed >= 1) {
                                onFilesPerFolderChange(parsed)
                            }
                        },
                        placeholder = "100",
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        testTag = "split_count_input"
                    )
                }

                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        quickCounts.forEach { count ->
                            val selected = config.filesPerFolder == count
                            Surface(
                                onClick = {
                                    customCountText = count.toString()
                                    onFilesPerFolderChange(count)
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) MaterialTheme.colorScheme.primary
                                else ClipTagTokens.colors.infoPillBg,
                                modifier = Modifier.height(48.dp)
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = count.toString(),
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = if (selected) MaterialTheme.colorScheme.onPrimary
                                        else ClipTagTokens.colors.infoPillText
                                    )
                                }
                            }
                        }
                    }
                }

                // Folder Naming Format
                item {
                    ClipTagLabeledField(
                        label = "Folder base name (leave blank for numbers only)",
                        value = config.folderBaseName,
                        onValueChange = onFolderBaseNameChange,
                        placeholder = "ForgeGrid_Folder",
                        testTag = "split_folder_base_input"
                    )
                }

                item {
                    ClipTagLabeledField(
                        label = "Start number",
                        value = config.folderStartNumberText,
                        onValueChange = onFolderStartNumberChange,
                        placeholder = "01",
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        testTag = "split_start_number_input"
                    )
                }

                item {
                    Column(modifier = Modifier.fillMaxWidth()) {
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
                                    .testTag("split_separator_dropdown")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = config.folderSeparator.label,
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
                                                fontWeight = if (option == config.folderSeparator) FontWeight.Bold else FontWeight.Normal
                                            )
                                        },
                                        onClick = {
                                            onFolderSeparatorChange(option)
                                            separatorExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // Quick English folder presets
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FolderPresetChip("1, 2, 3...") {
                            onApplyFolderPreset("", "1", SeparatorOption.NONE)
                        }
                        FolderPresetChip("01, 02, 03...") {
                            onApplyFolderPreset("", "01", SeparatorOption.NONE)
                        }
                        FolderPresetChip("ForgeGrid 1, 2...") {
                            onApplyFolderPreset("ForgeGrid", "1", SeparatorOption.SPACE)
                        }
                        FolderPresetChip("ForgeGrid_Folder_01") {
                            onApplyFolderPreset("ForgeGrid_Folder", "01", SeparatorOption.UNDERSCORE)
                        }
                    }
                }

                // Combined Rename numbering mode toggle
                if (renameCount > 0) {
                    item {
                        ClipTagCard(cornerRadius = 16.dp) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                    Text(
                                        text = "Reset numbering per folder",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = if (config.resetRenamePerFolder) {
                                            "Files restart 1..${config.filesPerFolder} inside each folder"
                                        } else {
                                            "Continuous numbering across folders (1..${preview.totalFiles})"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = config.resetRenamePerFolder,
                                    onCheckedChange = onResetRenamePerFolderChange,
                                    colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary)
                                )
                            }
                        }
                    }
                }

                // Inline recommendation when batch exceeds 5,000 files
                if (preview.totalFiles > 5000) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = ClipTagTokens.colors.amber.copy(alpha = 0.14f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Speed,
                                    contentDescription = null,
                                    tint = ClipTagTokens.colors.warning,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "Large batch (5,000+ files): enabling Reduce motion in Settings keeps UI instant.",
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = ClipTagTokens.colors.warning
                                )
                            }
                        }
                    }
                }

                // Live Split Preview
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = ClipTagTokens.colors.infoPillBg,
                        modifier = Modifier
                            .fillMaxWidth()
                            .staggeredEntrance(4, "split_summary", animatedKeys)
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            RollingCounterText(
                                text = "${preview.totalFiles} files / ${preview.filesPerFolder} per folder = ${preview.folderCount} ${if (preview.folderCount == 1) "folder" else "folders"}",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = ClipTagTokens.colors.infoPillText
                            )
                            Text(
                                text = "Moves instantly in place (0 extra storage on same volume)",
                                style = MaterialTheme.typography.bodySmall,
                                color = ClipTagTokens.colors.infoPillText.copy(alpha = 0.85f)
                            )
                        }
                    }
                }

                if (preview.previewRanges.isNotEmpty()) {
                    item {
                        ClipTagCard(
                            cornerRadius = 16.dp,
                            modifier = Modifier.staggeredEntrance(5, "split_ranges", animatedKeys)
                        ) {
                            Column(
                                modifier = Modifier
                                    .padding(horizontal = 16.dp, vertical = 10.dp)
                                    .animateContentSize()
                            ) {
                                preview.previewRanges.forEachIndexed { idx, range ->
                                    if (preview.folderCount > 4 && idx == preview.previewRanges.lastIndex) {
                                        Text(
                                            text = "•••",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = ClipTagTokens.colors.textMuted,
                                            modifier = Modifier.padding(vertical = 4.dp)
                                        )
                                    }
                                    val folderKey = "${range.folderName}_${range.startPosition}"
                                    val isExpanded = expandedFolderKey == folderKey
                                    val assignedSlice = if (splitVideos.isNotEmpty()) {
                                        val startIdx = (range.startPosition - 1).coerceIn(0, splitVideos.size)
                                        val endIdx = range.endPosition.coerceIn(startIdx, splitVideos.size)
                                        splitVideos.subList(startIdx, endIdx)
                                    } else {
                                        emptyList()
                                    }

                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable {
                                                expandedFolderKey = if (isExpanded) null else folderKey
                                            }
                                            .padding(vertical = 6.dp, horizontal = 2.dp)
                                            .testTag("split_preview_folder_$idx")
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = range.folderName,
                                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                                color = MaterialTheme.colorScheme.primary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                                            )
                                            Text(
                                                text = "Files ${range.startPosition}–${range.endPosition}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Icon(
                                                imageVector = if (isExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                                                contentDescription = if (isExpanded) "Collapse preview" else "Expand preview",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }

                                        if (isExpanded) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(top = 6.dp, bottom = 4.dp, start = 4.dp, end = 4.dp),
                                                verticalArrangement = Arrangement.spacedBy(3.dp)
                                            ) {
                                                if (assignedSlice.isEmpty()) {
                                                    Text(
                                                        text = "${range.endPosition - range.startPosition + 1} files assigned to this folder",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = ClipTagTokens.colors.textMuted
                                                    )
                                                } else {
                                                    val firstFive = assignedSlice.take(5)
                                                    val lastTwo = if (assignedSlice.size > 7) {
                                                        assignedSlice.takeLast(2)
                                                    } else if (assignedSlice.size > 5) {
                                                        assignedSlice.drop(5)
                                                    } else {
                                                        emptyList()
                                                    }
                                                    firstFive.forEach { vid ->
                                                        Text(
                                                            text = "• ${vid.displayName}",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                    if (assignedSlice.size > 7) {
                                                        Text(
                                                            text = "  … ${assignedSlice.size - 7} more files …",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = ClipTagTokens.colors.textMuted
                                                        )
                                                    }
                                                    lastTwo.forEach { vid ->
                                                        Text(
                                                            text = "• ${vid.displayName}",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    if (idx < preview.previewRanges.lastIndex &&
                                        !(preview.folderCount > 4 && idx == preview.previewRanges.lastIndex - 1)
                                    ) {
                                        HorizontalDivider(color = ClipTagTokens.colors.cardBorder)
                                    }
                                }
                            }
                        }
                    }
                }

                item { Spacer(modifier = Modifier.height(8.dp)) }
            }

            BottomActionContainer {
                val cta = when {
                    renameCount > 0 -> "Next: rename"
                    metadataCount > 0 -> "Next: metadata"
                    else -> if (totalActiveCount == 1) "Split 1 video" else "Split $totalActiveCount videos"
                }
                val isTargetDisconnected = targetLocationStatus is TargetLocationStatus.Disconnected
                ClipTagPrimaryButton(
                    text = cta,
                    onClick = onContinue,
                    enabled = preview.totalFiles > 0 && hasFolderTreeAccess && !isTargetDisconnected,
                    testTag = "split_continue_button"
                )
            }
        }
    }
}

@Composable
private fun FolderPresetChip(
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
