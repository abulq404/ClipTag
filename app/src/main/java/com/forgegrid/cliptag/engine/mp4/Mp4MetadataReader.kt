package com.forgegrid.cliptag.engine.mp4

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.forgegrid.cliptag.data.VideoTechnicalInfo
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

/**
 * Reads existing MP4/MOV/M4V iTunes ilst tags and video technical details without loading mdat.
 */
object Mp4MetadataReader {

    private val TAG_LABELS = mapOf(
        "\u00A9nam" to "Title",
        "\u00A9ART" to "Artist",
        "aART" to "Album Artist",
        "\u00A9alb" to "Album",
        "\u00A9gen" to "Genre",
        "\u00A9day" to "Date",
        "\u00A9cmt" to "Comment",
        "cprt" to "Copyright",
        "\u00A9too" to "Encoder",
        "desc" to "Description",
        "ldes" to "Long Description",
        "keyw" to "Keywords",
        "\u00A9xyz" to "GPS Location"
    )

    fun readTechnicalInfo(
        context: Context,
        uri: Uri,
        displayName: String,
        sizeBytes: Long,
        mimeType: String,
        isEditableContainer: Boolean
    ): VideoTechnicalInfo {
        var durationMs = 0L
        var width = 0
        var height = 0
        var bitrateBps = 0L
        val tags = linkedMapOf<String, String>()

        var pfd: ParcelFileDescriptor? = null
        try {
            pfd = context.contentResolver.openFileDescriptor(uri, "r")
            if (pfd != null) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(pfd.fileDescriptor)
                    durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L
                    width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                        ?.toIntOrNull() ?: 0
                    height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                        ?.toIntOrNull() ?: 0
                    bitrateBps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                        ?.toLongOrNull() ?: 0L

                    // Fallback standard retriever tags
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                        ?.takeIf { it.isNotBlank() }?.let { tags["Title"] = it }
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                        ?.takeIf { it.isNotBlank() }?.let { tags["Artist"] = it }
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                        ?.takeIf { it.isNotBlank() }?.let { tags["Album"] = it }
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)
                        ?.takeIf { it.isNotBlank() }?.let { tags["Genre"] = it }
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)
                        ?.takeIf { it.isNotBlank() }?.let { tags["Date"] = it }
                } catch (_: Exception) {
                    // Non-fatal: still inspect raw atoms below
                } finally {
                    retriever.release()
                }
            }
        } catch (_: Exception) {
            // Ignore read failure here
        } finally {
            try {
                pfd?.close()
            } catch (_: Exception) {
            }
        }

        if (isEditableContainer) {
            readMp4AtomTags(context, uri).forEach { (k, v) ->
                if (v.isNotBlank()) tags[k] = v
            }
        }

        return VideoTechnicalInfo(
            displayName = displayName,
            sizeBytes = sizeBytes,
            durationMs = durationMs,
            width = width,
            height = height,
            bitrateBps = bitrateBps,
            mimeType = mimeType,
            existingTags = tags,
            isEditableContainer = isEditableContainer
        )
    }

    private fun readMp4AtomTags(context: Context, uri: Uri): Map<String, String> {
        val result = linkedMapOf<String, String>()
        try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { fis ->
                    val channel = fis.channel
                    val topBoxes = Mp4Atoms.parseTopLevelBoxes(channel)
                    if (topBoxes.any { Mp4Atoms.isXmpUuid(it) }) {
                        result["XMP Metadata"] = "Present"
                    }
                    val moov = topBoxes.firstOrNull { it.type == "moov" } ?: return result
                    if (moov.payloadSize <= 0 || moov.payloadSize > 64L * 1024L * 1024L) {
                        return result
                    }
                    val buf = ByteBuffer.allocate(moov.payloadSize.toInt())
                    Mp4Atoms.readFullyAt(channel, buf, moov.payloadOffset)
                    val moovPayload = buf.array()
                    val moovChildren = Mp4Atoms.parseChildBoxes(moovPayload)

                    val udta = moovChildren.firstOrNull { it.type == "udta" } ?: return result
                    val udtaChildren = Mp4Atoms.parseChildBoxes(
                        moovPayload,
                        udta.payloadOffset.toInt(),
                        udta.endOffset.toInt()
                    )

                    // Check QuickTime ©xyz directly under udta
                    udtaChildren.firstOrNull { it.type == "\u00A9xyz" }?.let { xyz ->
                        result["GPS Location"] = "Present"
                    }

                    val meta = udtaChildren.firstOrNull { it.type == "meta" } ?: return result
                    // FullBox meta has 4-byte version/flags
                    val metaChildStart = meta.payloadOffset.toInt() + 4
                    if (metaChildStart >= meta.endOffset.toInt()) return result
                    val metaChildren = Mp4Atoms.parseChildBoxes(
                        moovPayload,
                        metaChildStart,
                        meta.endOffset.toInt()
                    )
                    val ilst = metaChildren.firstOrNull { it.type == "ilst" } ?: return result
                    val ilstItems = Mp4Atoms.parseChildBoxes(
                        moovPayload,
                        ilst.payloadOffset.toInt(),
                        ilst.endOffset.toInt()
                    )

                    for (item in ilstItems) {
                        if (item.type == "----") {
                            result["Custom Reverse-DNS Tag"] = "Present"
                            continue
                        }
                        val label = TAG_LABELS[item.type] ?: continue
                        val dataBoxes = Mp4Atoms.parseChildBoxes(
                            moovPayload,
                            item.payloadOffset.toInt(),
                            item.endOffset.toInt()
                        )
                        val dataBox = dataBoxes.firstOrNull { it.type == "data" } ?: continue
                        val textStart = dataBox.payloadOffset.toInt() + 8
                        val textEnd = dataBox.endOffset.toInt()
                        if (textEnd > textStart) {
                            val value = String(
                                moovPayload,
                                textStart,
                                textEnd - textStart,
                                StandardCharsets.UTF_8
                            ).trim()
                            if (value.isNotEmpty()) {
                                result[label] = value
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // Best-effort read
        }
        return result
    }
}
