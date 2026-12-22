package com.forgegrid.cliptag.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.forgegrid.cliptag.ui.theme.ThumbnailSwatches
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Lightweight in-memory LRU cache for real video thumbnails (avoids heavy image-loading libraries).
 */
private object ThumbnailCache {
    private val maxKb = (Runtime.getRuntime().maxMemory() / 1024L / 12L).toInt().coerceAtLeast(2048)
    private val cache = object : LruCache<String, Bitmap>(maxKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bitmap: Bitmap) {
        cache.put(key, bitmap)
    }
}

private suspend fun loadVideoThumbnail(context: Context, uri: Uri): Bitmap? =
    withContext(Dispatchers.IO) {
        val key = uri.toString()
        ThumbnailCache.get(key)?.let { return@withContext it }
        var bitmap: Bitmap? = null
        try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(pfd.fileDescriptor)
                    val frame = retriever.getScaledFrameAtTime(
                        1_000_000L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        320,
                        320
                    ) ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    if (frame != null) {
                        val scaled = if (frame.width > 320 || frame.height > 320) {
                            val ratio = minOf(320f / frame.width, 320f / frame.height)
                            Bitmap.createScaledBitmap(
                                frame,
                                (frame.width * ratio).toInt().coerceAtLeast(1),
                                (frame.height * ratio).toInt().coerceAtLeast(1),
                                true
                            )
                        } else {
                            frame
                        }
                        ThumbnailCache.put(key, scaled)
                        bitmap = scaled
                    }
                } finally {
                    retriever.release()
                }
            }
        } catch (_: Exception) {
            // Gracefully fall back to swatch color + play triangle
        }
        bitmap
    }

@Composable
fun VideoThumbnailBox(
    uri: Uri?,
    swatchIndex: Int,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 14.dp,
    playIconSize: Dp = 28.dp
) {
    val context = LocalContext.current
    val swatchColor = ThumbnailSwatches[swatchIndex.mod(ThumbnailSwatches.size).let { if (it < 0) it + ThumbnailSwatches.size else it }]
    var bitmap by remember(uri) { mutableStateOf(uri?.let { ThumbnailCache.get(it.toString()) }) }

    LaunchedEffect(uri) {
        if (uri != null && bitmap == null) {
            bitmap = loadVideoThumbnail(context, uri)
        }
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(swatchColor),
        contentAlignment = Alignment.Center
    ) {
        val loaded = bitmap
        if (loaded != null) {
            Image(
                bitmap = loaded.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.22f))
            )
        }
        Icon(
            imageVector = Icons.Rounded.PlayArrow,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(playIconSize)
        )
    }
}

@Composable
fun SwatchPlayBadge(
    swatchIndex: Int,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    cornerRadius: Dp = 12.dp
) {
    val swatchColor = ThumbnailSwatches[swatchIndex.mod(ThumbnailSwatches.size).let { if (it < 0) it + ThumbnailSwatches.size else it }]
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(swatchColor),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.PlayArrow,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(24.dp)
        )
    }
}
