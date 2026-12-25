package com.forgegrid.cliptag.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.forgegrid.cliptag.data.AppPreferences
import com.forgegrid.cliptag.data.SeparatorOption
import com.forgegrid.cliptag.data.StorageInfo
import com.forgegrid.cliptag.engine.processor.StorageHelper
import com.forgegrid.cliptag.ui.components.ClipTagCard
import com.forgegrid.cliptag.ui.components.ClipTagLogoBadge
import com.forgegrid.cliptag.ui.components.ClipTagPrimaryButton
import com.forgegrid.cliptag.ui.components.ClipTagTopBar
import com.forgegrid.cliptag.ui.motion.staggeredEntrance
import com.forgegrid.cliptag.ui.theme.ClipTagTokens

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    preferences: AppPreferences,
    storageInfo: StorageInfo,
    hasCrashLog: Boolean,
    onDarkThemeChange: (Boolean) -> Unit,
    onFastListModeChange: (Boolean) -> Unit,
    onDefaultSeparatorChange: (SeparatorOption) -> Unit,
    onDefaultPaddingChange: (String) -> Unit,
    onDefaultStripChange: (Boolean) -> Unit,
    onDeepBinaryScrubChange: (Boolean) -> Unit,
    onReduceMotionChange: (Boolean) -> Unit,
    onClearHistory: () -> Unit,
    onReadCrashLog: () -> String?,
    onClearCrashLog: () -> Unit
) {
    val animatedKeys = remember { mutableSetOf<String>() }
    val context = LocalContext.current
    var showAboutDialog by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    var showCrashDialog by remember { mutableStateOf(false) }
    var crashLogText by remember { mutableStateOf<String?>(null) }
    var sepMenuOpen by remember { mutableStateOf(false) }
    var padMenuOpen by remember { mutableStateOf(false) }

    val usedRatio = if (storageInfo.totalBytes > 0L) {
        ((storageInfo.totalBytes - storageInfo.availableBytes).toFloat() / storageInfo.totalBytes.toFloat())
            .coerceIn(0f, 1f)
    } else 0f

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
            ClipTagTopBar(title = "Settings")

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Storage status card
                item {
                    ClipTagCard(
                        cornerRadius = 18.dp,
                        modifier = Modifier.staggeredEntrance(0, "settings_storage", animatedKeys)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.Storage,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "Device storage",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            LinearProgressIndicator(
                                progress = { usedRatio },
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = ClipTagTokens.colors.progressTrack,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                            )
                            Text(
                                text = "${StorageHelper.formatBytes(storageInfo.availableBytes)} free of ${StorageHelper.formatBytes(storageInfo.totalBytes)} • In-place processing uses minimal extra space",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Preferences card
                item {
                    ClipTagCard(
                        cornerRadius = 18.dp,
                        modifier = Modifier.staggeredEntrance(1, "settings_prefs", animatedKeys)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SettingToggleRow(
                                title = "Dark mode",
                                subtitle = "Switch between light and midnight theme",
                                checked = preferences.darkTheme,
                                onCheckedChange = onDarkThemeChange,
                                testTag = "settings_dark_mode_switch"
                            )
                            HorizontalDivider(color = ClipTagTokens.colors.cardBorder)
                            SettingToggleRow(
                                title = "Fast list mode",
                                subtitle = "Recommended for 250+ videos to avoid thumbnail lag",
                                checked = preferences.fastListMode,
                                onCheckedChange = onFastListModeChange,
                                testTag = "settings_fast_list_switch"
                            )
                            HorizontalDivider(color = ClipTagTokens.colors.cardBorder)
                            SettingToggleRow(
                                title = "Strip source metadata by default",
                                subtitle = "Clear old encoder, URL, GPS & XMP tags",
                                checked = preferences.defaultStripSourceMetadata,
                                onCheckedChange = onDefaultStripChange
                            )
                            HorizontalDivider(color = ClipTagTokens.colors.cardBorder)
                            SettingToggleRow(
                                title = "Deep binary scrub (slower)",
                                subtitle = "Zero entire old moov box instead of only sensitive tags",
                                checked = preferences.deepBinaryScrub,
                                onCheckedChange = onDeepBinaryScrubChange,
                                testTag = "settings_deep_scrub_switch"
                            )
                            HorizontalDivider(color = ClipTagTokens.colors.cardBorder)
                            SettingToggleRow(
                                title = "Reduce motion (instant mode)",
                                subtitle = "Bypass stagger, shimmer & bounce animations for max speed",
                                checked = preferences.reduceMotion,
                                onCheckedChange = onReduceMotionChange,
                                testTag = "settings_reduce_motion_switch"
                            )
                            HorizontalDivider(color = ClipTagTokens.colors.cardBorder)
                            Box {
                                SettingActionRow(
                                    title = "Default separator",
                                    value = preferences.defaultSeparator.label,
                                    onClick = { sepMenuOpen = true }
                                )
                                DropdownMenu(
                                    expanded = sepMenuOpen,
                                    onDismissRequest = { sepMenuOpen = false }
                                ) {
                                    SeparatorOption.entries.forEach { option ->
                                        DropdownMenuItem(
                                            text = { Text(option.label) },
                                            onClick = {
                                                onDefaultSeparatorChange(option)
                                                sepMenuOpen = false
                                            }
                                        )
                                    }
                                }
                            }
                            HorizontalDivider(color = ClipTagTokens.colors.cardBorder)
                            Box {
                                SettingActionRow(
                                    title = "Default number padding",
                                    value = preferences.defaultPadding,
                                    onClick = { padMenuOpen = true }
                                )
                                DropdownMenu(
                                    expanded = padMenuOpen,
                                    onDismissRequest = { padMenuOpen = false }
                                ) {
                                    listOf("1", "01", "001", "0001").forEach { pad ->
                                        DropdownMenuItem(
                                            text = { Text(pad) },
                                            onClick = {
                                                onDefaultPaddingChange(pad)
                                                padMenuOpen = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Background Reliability & Diagnostics card
                item {
                    ClipTagCard(
                        cornerRadius = 18.dp,
                        modifier = Modifier.staggeredEntrance(2, "settings_diag", animatedKeys)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(58.dp)
                                    .clickable {
                                        try {
                                            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                                data = Uri.fromParts("package", context.packageName, null)
                                            }
                                            context.startActivity(intent)
                                        } catch (_: Exception) {
                                        }
                                    }
                                    .padding(horizontal = 16.dp)
                                    .testTag("settings_battery_guide_row"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.BatteryChargingFull,
                                    contentDescription = null,
                                    tint = ClipTagTokens.colors.success,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Battery Optimization Guide",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Set Battery to Unrestricted for 3,000+ file jobs",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            HorizontalDivider(color = ClipTagTokens.colors.cardBorder)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(56.dp)
                                    .clickable {
                                        crashLogText = onReadCrashLog()
                                        showCrashDialog = true
                                    }
                                    .padding(horizontal = 16.dp)
                                    .testTag("settings_crash_log_row"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.BugReport,
                                    contentDescription = null,
                                    tint = if (hasCrashLog) ClipTagTokens.colors.warning else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "View Last Crash Log",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = if (hasCrashLog) "Crash report available" else "No crashes recorded",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Actions card
                item {
                    ClipTagCard(
                        cornerRadius = 18.dp,
                        modifier = Modifier.staggeredEntrance(3, "settings_actions", animatedKeys)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(56.dp)
                                    .clickable { showClearDialog = true }
                                    .padding(horizontal = 16.dp)
                                    .testTag("settings_clear_history_row"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = null,
                                    tint = ClipTagTokens.colors.error,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = "Clear job history",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = ClipTagTokens.colors.error,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            HorizontalDivider(color = ClipTagTokens.colors.cardBorder)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(56.dp)
                                    .clickable { showAboutDialog = true }
                                    .padding(horizontal = 16.dp)
                                    .testTag("settings_about_row"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Info,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = "About ClipTag",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Clear job history?") },
            text = { Text("This removes saved batch logs and undo entries. Your video files will not be touched.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onClearHistory()
                        showClearDialog = false
                    }
                ) {
                    Text("Clear", color = ClipTagTokens.colors.error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showCrashDialog) {
        val crashSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showCrashDialog = false },
            sheetState = crashSheetState,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            dragHandle = { BottomSheetDefaults.DragHandle() }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Diagnostics — Last Crash Log",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = crashLogText ?: "No crashes recorded on this device.",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!crashLogText.isNullOrBlank()) {
                        TextButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("ClipTag Crash Log", crashLogText))
                            },
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text("Copy Log", fontWeight = FontWeight.Bold)
                        }
                        TextButton(
                            onClick = {
                                onClearCrashLog()
                                crashLogText = null
                            },
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text("Clear Log", color = ClipTagTokens.colors.error)
                        }
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    TextButton(
                        onClick = { showCrashDialog = false },
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text("Close", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    if (showAboutDialog) {
        val brand = stringResource(R.string.about_brand)
        val contactUrl = stringResource(R.string.about_contact)
        val aboutSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showAboutDialog = false },
            sheetState = aboutSheetState,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            dragHandle = { BottomSheetDefaults.DragHandle() }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ClipTagLogoBadge(size = 48.dp)
                    Column {
                        Text("ClipTag", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Version 1.2 • Offline",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Text(
                    text = "Built by $brand for fast, zero-copy bulk video organizing, renaming, and in-place MP4/MOV/M4V metadata editing.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Contact: $contactUrl",
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable {
                        try {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(contactUrl))
                            context.startActivity(intent)
                        } catch (_: Exception) {
                        }
                    }
                )
                Spacer(modifier = Modifier.height(4.dp))
                ClipTagPrimaryButton(
                    text = "Close",
                    onClick = { showAboutDialog = false },
                    testTag = "about_close_button"
                )
            }
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String = ""
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
            modifier = if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier
        )
    }
}

@Composable
private fun SettingActionRow(
    title: String,
    value: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
