package com.forgegrid.cliptag.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Usb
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.forgegrid.cliptag.data.VideoItem
import com.forgegrid.cliptag.data.VideoMetadataInput
import com.forgegrid.cliptag.ui.components.BottomActionContainer
import com.forgegrid.cliptag.ui.components.ClipTagAmberButton
import com.forgegrid.cliptag.ui.components.ClipTagCard
import com.forgegrid.cliptag.ui.components.ClipTagLabeledField
import com.forgegrid.cliptag.ui.components.ClipTagTopBar
import com.forgegrid.cliptag.ui.motion.staggeredEntrance
import com.forgegrid.cliptag.ui.theme.ClipTagTokens

@Composable
fun EditMetadataScreen(
    metadataVideos: List<VideoItem>,
    totalActiveCount: Int,
    perVideoMode: Boolean,
    activeVideoId: String?,
    metadata: VideoMetadataInput,
    showDirectUsbTip: Boolean = false,
    onBack: () -> Unit,
    onToggleMode: () -> Unit,
    onSelectVideo: (String) -> Unit,
    onUpdateMetadata: ((VideoMetadataInput) -> VideoMetadataInput) -> Unit,
    onApply: () -> Unit
) {
    var showMoreDetails by remember { mutableStateOf(false) }
    val animatedKeys = remember { mutableSetOf<String>() }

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
            ClipTagTopBar(title = "Edit metadata", onBack = onBack)

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Soft #E2E3FC info banner matching mockup (tap to toggle Batch vs Per-Video mode)
                item {
                    Surface(
                        onClick = onToggleMode,
                        shape = RoundedCornerShape(14.dp),
                        color = ClipTagTokens.colors.infoPillBg,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .staggeredEntrance(0, "meta_banner", animatedKeys)
                            .testTag("metadata_mode_banner")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = if (perVideoMode) {
                                    "Editing 1 video at a time (tap for batch)"
                                } else {
                                    "Same details for ${metadataVideos.size} ${if (metadataVideos.size == 1) "video" else "videos"}"
                                },
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = ClipTagTokens.colors.infoPillText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                        }
                    }
                }

                if (showDirectUsbTip) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = ClipTagTokens.colors.warning.copy(alpha = 0.14f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .staggeredEntrance(1, "meta_usb", animatedKeys)
                                .testTag("metadata_usb_tip_banner")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Usb,
                                    contentDescription = null,
                                    tint = ClipTagTokens.colors.warning
                                )
                                Text(
                                    text = "Tip: Tagging directly on USB drives is slower than on phone storage",
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = ClipTagTokens.colors.warning
                                )
                            }
                        }
                    }
                }

                if (perVideoMode && metadataVideos.isNotEmpty()) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            metadataVideos.forEach { item ->
                                val selected = item.id == activeVideoId
                                Surface(
                                    onClick = { onSelectVideo(item.id) },
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) MaterialTheme.colorScheme.primary
                                        else ClipTagTokens.colors.cardBorder
                                    ),
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Box(
                                        modifier = Modifier.padding(horizontal = 14.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = item.displayName,
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = if (selected) MaterialTheme.colorScheme.onPrimary
                                            else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Privacy & cleaning switches
                item {
                    ClipTagCard(
                        cornerRadius = 16.dp,
                        modifier = Modifier.staggeredEntrance(2, "meta_switches", animatedKeys)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SwitchRow(
                                title = "Strip original download & source tags",
                                subtitle = "Removes old encoder, URL, GPS & XMP metadata",
                                checked = metadata.stripSourceMetadata,
                                onCheckedChange = { checked ->
                                    onUpdateMetadata { it.copy(stripSourceMetadata = checked) }
                                }
                            )
                            HorizontalDivider(color = ClipTagTokens.colors.cardBorder)
                            SwitchRow(
                                title = "Reset creation & modified date",
                                subtitle = "Sanitizes container header timestamps",
                                checked = metadata.resetTimestamps,
                                onCheckedChange = { checked ->
                                    onUpdateMetadata { it.copy(resetTimestamps = checked) }
                                }
                            )
                        }
                    }
                }

                // Core form fields matching mockup (all ForgeGrid placeholders)
                item {
                    ClipTagLabeledField(
                        label = "Title",
                        value = metadata.title,
                        onValueChange = { v -> onUpdateMetadata { it.copy(title = v) } },
                        placeholder = "ForgeGrid Showcase",
                        testTag = "meta_title_input",
                        modifier = Modifier.staggeredEntrance(3, "meta_title", animatedKeys)
                    )
                }
                item {
                    ClipTagLabeledField(
                        label = "Artist / Author",
                        value = metadata.artist,
                        onValueChange = { v -> onUpdateMetadata { it.copy(artist = v) } },
                        placeholder = "ForgeGrid",
                        testTag = "meta_artist_input",
                        modifier = Modifier.staggeredEntrance(4, "meta_artist", animatedKeys)
                    )
                }
                item {
                    ClipTagLabeledField(
                        label = "Album",
                        value = metadata.album,
                        onValueChange = { v -> onUpdateMetadata { it.copy(album = v) } },
                        placeholder = "ForgeGrid Series 2026",
                        testTag = "meta_album_input",
                        modifier = Modifier.staggeredEntrance(5, "meta_album", animatedKeys)
                    )
                }
                item {
                    ClipTagLabeledField(
                        label = "Genre",
                        value = metadata.genre,
                        onValueChange = { v -> onUpdateMetadata { it.copy(genre = v) } },
                        placeholder = "Education",
                        testTag = "meta_genre_input",
                        modifier = Modifier.staggeredEntrance(6, "meta_genre", animatedKeys)
                    )
                }
                item {
                    ClipTagLabeledField(
                        label = "Date",
                        value = metadata.date,
                        onValueChange = { v -> onUpdateMetadata { it.copy(date = v) } },
                        placeholder = "2026-12-22",
                        testTag = "meta_date_input",
                        modifier = Modifier.staggeredEntrance(7, "meta_date", animatedKeys)
                    )
                }
                item {
                    ClipTagLabeledField(
                        label = "Comment",
                        value = metadata.comment,
                        onValueChange = { v -> onUpdateMetadata { it.copy(comment = v) } },
                        placeholder = "Edited with ForgeGrid",
                        testTag = "meta_comment_input",
                        modifier = Modifier.staggeredEntrance(8, "meta_comment", animatedKeys)
                    )
                }

                // Collapsible More details section
                item {
                    ClipTagCard(cornerRadius = 16.dp) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { showMoreDetails = !showMoreDetails }
                                    .padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "More details",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Icon(
                                    imageVector = if (showMoreDetails) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = if (showMoreDetails) "Collapse more details" else "Expand more details",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            AnimatedVisibility(visible = showMoreDetails) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp)
                                        .padding(bottom = 16.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    ClipTagLabeledField(
                                        label = "Copyright",
                                        value = metadata.copyright,
                                        onValueChange = { v -> onUpdateMetadata { it.copy(copyright = v) } },
                                        placeholder = "ForgeGrid"
                                    )
                                    ClipTagLabeledField(
                                        label = "Encoder / Software",
                                        value = metadata.encoder,
                                        onValueChange = { v -> onUpdateMetadata { it.copy(encoder = v) } },
                                        placeholder = "ForgeGrid"
                                    )
                                    ClipTagLabeledField(
                                        label = "Description",
                                        value = metadata.description,
                                        onValueChange = { v -> onUpdateMetadata { it.copy(description = v) } },
                                        placeholder = "Video description",
                                        singleLine = false,
                                        maxLines = 3
                                    )
                                    ClipTagLabeledField(
                                        label = "Keywords",
                                        value = metadata.keywords,
                                        onValueChange = { v -> onUpdateMetadata { it.copy(keywords = v) } },
                                        placeholder = "tutorial, forgegrid, 2026"
                                    )
                                }
                            }
                        }
                    }
                }

                item { Spacer(modifier = Modifier.height(8.dp)) }
            }

            BottomActionContainer {
                ClipTagAmberButton(
                    text = if (totalActiveCount == 1) "Apply to 1 video" else "Apply to $totalActiveCount videos",
                    onClick = onApply,
                    testTag = "metadata_apply_button"
                )
            }
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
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
            colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary)
        )
    }
}
