package com.forgegrid.cliptag.engine.mp4

import com.forgegrid.cliptag.data.VideoMetadataInput
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets

sealed class Mp4EditResult {
    data class Success(val strategy: String, val extraBytesAllocated: Long) : Mp4EditResult()
    data class NeedsFallback(val reason: String) : Mp4EditResult()
}

/**
 * Zero-copy lossless in-place ISO BMFF (MP4 / MOV / M4V) metadata engine.
 *
 * Strategy order (never copies the huge `mdat` video payload!):
 * 1. `moov` after `mdat` (at EOF): overwrite in place + truncate -> 0 extra bytes.
 * 2. `moov` before `mdat` and `newMoovSize <= oldMoovSize + adjacentFreeSize`: overwrite + pad with `free` -> 0 extra bytes.
 * 3. `moov` before `mdat` and larger: Append-and-Free (fix `mdat` size if 0, append new `moov`, fsync,
 *    THEN overwrite old `moov` type to `free` and zero old payload, fsync).
 * 4. Trailing XMP / `uuid` boxes after `mdat`: convert type to `free` and zero payload in place.
 */
object Mp4MetadataEditor {

    private const val MAX_MOOV_MEMORY_BYTES = 64L * 1024L * 1024L // Safety cap for moov in RAM (64 MB)
    private const val MIN_APPEND_SAFETY_BYTES = 2L * 1024L * 1024L // 2 MB free space margin

    // Standard Apple/iTunes handler payload for `meta/hdlr`
    private val MDIR_HANDLER_PAYLOAD = byteArrayOf(
        0x00, 0x00, 0x00, 0x00, // version + flags
        0x00, 0x00, 0x00, 0x00, // pre_defined
        'm'.code.toByte(), 'd'.code.toByte(), 'i'.code.toByte(), 'r'.code.toByte(), // handler_type
        'a'.code.toByte(), 'p'.code.toByte(), 'p'.code.toByte(), 'l'.code.toByte(), // manufacturer
        0x00, 0x00, 0x00, 0x00, // reserved
        0x00, 0x00, 0x00, 0x00, // reserved
        0x00                    // name (empty C-string)
    )

    fun editInPlace(
        channel: FileChannel,
        metadata: VideoMetadataInput,
        availableBytesProvider: () -> Long,
        deepBinaryScrub: Boolean = false
    ): Mp4EditResult {
        val fileSize = try { channel.size() } catch (_: Exception) {
            return Mp4EditResult.NeedsFallback("Skipped (Unreadable file)")
        }
        if (fileSize < 16L) return Mp4EditResult.NeedsFallback("Skipped (Not valid MP4/MOV)")

        // Magic-byte verification: never blindly trust file extension!
        if (!Mp4Atoms.hasValidFtypMagic(channel)) {
            return Mp4EditResult.NeedsFallback("Skipped (Not valid MP4/MOV)")
        }

        val topBoxes = Mp4Atoms.parseTopLevelBoxes(channel)
        val moovIndex = topBoxes.indexOfFirst { it.type == "moov" }
        if (moovIndex == -1) return Mp4EditResult.NeedsFallback("Corrupt MP4 header")

        val moovBox = topBoxes[moovIndex]
        if (moovBox.payloadSize <= 0L || moovBox.payloadSize > MAX_MOOV_MEMORY_BYTES) {
            return Mp4EditResult.NeedsFallback("moov atom exceeds 64 MB limit")
        }

        // Reject fragmented MP4 (moof) to guarantee 100% lossless playback safety
        if (topBoxes.any { it.type == "moof" }) {
            return Mp4EditResult.NeedsFallback("Fragmented MP4 requires fallback rewrite")
        }

        val oldMoovPayload = try {
            val oldMoovBuf = ByteBuffer.allocate(moovBox.payloadSize.toInt())
            val bytesRead = Mp4Atoms.readFullyAt(channel, oldMoovBuf, moovBox.payloadOffset)
            if (bytesRead != moovBox.payloadSize.toInt()) {
                return Mp4EditResult.NeedsFallback("Corrupt MP4 header")
            }
            oldMoovBuf.array()
        } catch (_: OutOfMemoryError) {
            System.gc()
            return Mp4EditResult.NeedsFallback("Skipped (Insufficient RAM for moov)")
        }

        // Single reusable 64 KB zeroed buffer allocated only if needed
        var sharedZeroBuf: ByteBuffer? = null
        fun zeroBuf(): ByteBuffer {
            return sharedZeroBuf ?: ByteBuffer.allocate(64 * 1024).also { sharedZeroBuf = it }
        }

        // Rebuild moov payload with stripped/updated udta/meta/ilst and optional timestamp reset
        val newMoovBytes = rebuildMoov(oldMoovPayload, metadata)

        val mdatBox = topBoxes.firstOrNull { it.type == "mdat" }
        val moovIsAfterMdat = mdatBox != null && moovBox.offset > mdatBox.offset

        // Strategy 4 (applied safely in place to trailing XMP/uuid boxes when stripping source metadata)
        val shouldStripXmp = metadata.stripSourceMetadata

        if (moovIsAfterMdat) {
            // Check if moov is literally the last box (or only followed by free/uuid boxes)
            val trailingBoxes = topBoxes.drop(moovIndex + 1)
            val onlyDisposableAfterMoov = trailingBoxes.all {
                it.type == "free" || it.type == "skip" || (shouldStripXmp && Mp4Atoms.isXmpUuid(it))
            }
            if (onlyDisposableAfterMoov) {
                val delta = (newMoovBytes.size - moovBox.size).coerceAtLeast(0L)
                if (delta > 0 && availableBytesProvider() < delta + MIN_APPEND_SAFETY_BYTES) {
                    return Mp4EditResult.NeedsFallback("Low storage — skipped safely")
                }
                if (shouldStripXmp) {
                    scrubXmpUuidBoxes(channel, topBoxes, ignoreAfterOffset = moovBox.offset, zeroBuf = zeroBuf())
                }
                val newBuf = ByteBuffer.wrap(newMoovBytes)
                Mp4Atoms.writeFullyAt(channel, newBuf, moovBox.offset)
                channel.truncate(moovBox.offset + newMoovBytes.size)
                channel.force(false)
                return Mp4EditResult.Success("In-place trailing moov overwrite", delta)
            }
        }

        // Strategy 2: moov before mdat (or non-trailing moov) and fits in oldMoovSize + adjacent free/skip
        var contiguousSpan = moovBox.size
        var scanIdx = moovIndex + 1
        while (scanIdx < topBoxes.size &&
            (topBoxes[scanIdx].type == "free" || topBoxes[scanIdx].type == "skip")
        ) {
            contiguousSpan += topBoxes[scanIdx].size
            scanIdx++
        }

        val remaining = contiguousSpan - newMoovBytes.size
        if (remaining == 0L || remaining >= 8L) {
            if (shouldStripXmp) {
                scrubXmpUuidBoxes(channel, topBoxes, zeroBuf = zeroBuf())
            }
            val writeBuf = ByteBuffer.wrap(newMoovBytes)
            Mp4Atoms.writeFullyAt(channel, writeBuf, moovBox.offset)
            if (remaining >= 8L) {
                // Zero-fill and write valid free box header safely
                if (remaining <= 64 * 1024) {
                    val freeBox = Mp4Atoms.buildFreeBox(remaining.toInt())
                    Mp4Atoms.writeFullyAt(channel, ByteBuffer.wrap(freeBox), moovBox.offset + newMoovBytes.size)
                } else {
                    val hdr = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
                    hdr.putInt(remaining.toInt())
                    hdr.put('f'.code.toByte())
                    hdr.put('r'.code.toByte())
                    hdr.put('e'.code.toByte())
                    hdr.put('e'.code.toByte())
                    hdr.flip()
                    Mp4Atoms.writeFullyAt(channel, hdr, moovBox.offset + newMoovBytes.size)
                    Mp4Atoms.zeroRegionReusable(
                        channel,
                        moovBox.offset + newMoovBytes.size + 8L,
                        remaining - 8L,
                        zeroBuf()
                    )
                }
            }
            channel.force(false)
            return Mp4EditResult.Success("In-place moov overwrite (0 extra bytes)", 0L)
        }

        // Strategy 3: Append-and-Free (NEVER copy mdat!)
        val requiredFree = newMoovBytes.size.toLong() + MIN_APPEND_SAFETY_BYTES
        if (availableBytesProvider() < requiredFree) {
            return Mp4EditResult.NeedsFallback("Low storage — skipped safely")
        }

        // If any box (especially mdat) had size == 0 (extends to EOF), update its explicit size header FIRST
        val eofBox = topBoxes.lastOrNull { it.isExtendedToEof }
        if (eofBox != null) {
            val actualSize = fileSize - eofBox.offset
            if (actualSize <= 0xFFFFFFFFL && eofBox.headerSize == 8) {
                val szBuf = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN)
                szBuf.putInt(actualSize.toInt())
                szBuf.flip()
                Mp4Atoms.writeFullyAt(channel, szBuf, eofBox.offset)
            } else {
                // Cannot grow an 8-byte header into a 16-byte largesize header in place without shifting payload
                return Mp4EditResult.NeedsFallback("64-bit EOF mdat header requires fallback rewrite")
            }
        }

        // Scrub trailing XMP uuid boxes before appending new moov
        if (shouldStripXmp) {
            scrubXmpUuidBoxes(channel, topBoxes, zeroBuf = zeroBuf())
        }

        // Step 3a: Append new moov at EOF and flush data BEFORE touching the old moov!
        val appendOffset = channel.size()
        Mp4Atoms.writeFullyAt(channel, ByteBuffer.wrap(newMoovBytes), appendOffset)
        channel.force(false)

        // Step 3b: Flip old moov box type to 'free'
        val freeType = ByteBuffer.wrap(
            byteArrayOf('f'.code.toByte(), 'r'.code.toByte(), 'e'.code.toByte(), 'e'.code.toByte())
        )
        Mp4Atoms.writeFullyAt(channel, freeType, moovBox.offset + 4L)

        // Step 3c: Fast Metadata Mode zeroes ONLY sensitive sub-boxes; Deep scrub zeroes full dead payload
        val zb = zeroBuf()
        if (deepBinaryScrub) {
            Mp4Atoms.zeroRegionReusable(channel, moovBox.payloadOffset, moovBox.payloadSize, zb)
        } else {
            scrubSensitiveRegionsInOldMoov(
                channel = channel,
                moovPayloadOffset = moovBox.payloadOffset,
                oldMoovPayload = oldMoovPayload,
                zeroBuf = zb
            )
        }
        channel.force(false)

        return Mp4EditResult.Success(
            strategy = if (deepBinaryScrub) "Append-and-Free (deep scrub)" else "Append-and-Free (fast)",
            extraBytesAllocated = newMoovBytes.size.toLong()
        )
    }

    /**
     * Single-file safe fallback rewrite into a caller-provided temporary file.
     * Used only when direct rw FileChannel surgery is unavailable or unsupported.
     */
    fun rewriteToTempFile(
        sourceChannel: FileChannel,
        tempFileChannel: FileChannel,
        metadata: VideoMetadataInput
    ): Boolean {
        val topBoxes = Mp4Atoms.parseTopLevelBoxes(sourceChannel)
        val moovBox = topBoxes.firstOrNull { it.type == "moov" } ?: return false
        if (moovBox.payloadSize <= 0 || moovBox.payloadSize > MAX_MOOV_MEMORY_BYTES) return false

        val oldMoovBuf = ByteBuffer.allocate(moovBox.payloadSize.toInt())
        if (Mp4Atoms.readFullyAt(sourceChannel, oldMoovBuf, moovBox.payloadOffset) != moovBox.payloadSize.toInt()) {
            return false
        }
        val newMoovBytes = rebuildMoov(oldMoovBuf.array(), metadata)

        val copyBuf = ByteBuffer.allocate(256 * 1024)
        var outPos = 0L
        val mdatBox = topBoxes.firstOrNull { it.type == "mdat" }
        val moovBeforeMdat = mdatBox != null && moovBox.offset < mdatBox.offset

        // Always write ftyp first, then non-moov/non-xmp boxes, then new moov at end (keeps offsets valid if we skip shifting)
        // Wait: if moov was before mdat, placing new moov at EOF preserves exact mdat byte offset ONLY if we keep a same-size free placeholder!
        for (box in topBoxes) {
            when {
                box.type == "moov" -> {
                    if (moovBeforeMdat) {
                        // Keep exact span as free box so all stco/co64 chunk offsets remain 100% valid
                        val freeSize = box.size
                        writeFreeBoxStreaming(tempFileChannel, outPos, freeSize)
                        outPos += freeSize
                    } else {
                        // Replace in place at end
                        Mp4Atoms.writeFullyAt(tempFileChannel, ByteBuffer.wrap(newMoovBytes), outPos)
                        outPos += newMoovBytes.size
                    }
                }
                metadata.stripSourceMetadata && Mp4Atoms.isXmpUuid(box) -> {
                    writeFreeBoxStreaming(tempFileChannel, outPos, box.size)
                    outPos += box.size
                }
                else -> {
                    // Stream copy raw box (including huge mdat) in 256 KB chunks
                    var remaining = box.size
                    var srcPos = box.offset
                    val isEofMdat = box.isExtendedToEof
                    val actualHeaderBytes = if (isEofMdat && box.size <= 0xFFFFFFFFL && box.headerSize == 8) {
                        val hdr = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
                        hdr.putInt(box.size.toInt())
                        hdr.put(box.type.toByteArray(StandardCharsets.ISO_8859_1))
                        hdr.flip()
                        Mp4Atoms.writeFullyAt(tempFileChannel, hdr, outPos)
                        outPos += 8
                        srcPos += 8
                        remaining -= 8
                        true
                    } else {
                        false
                    }
                    while (remaining > 0) {
                        copyBuf.clear()
                        copyBuf.limit(minOf(copyBuf.capacity().toLong(), remaining).toInt())
                        val r = Mp4Atoms.readFullyAt(sourceChannel, copyBuf, srcPos)
                        if (r <= 0) return false
                        copyBuf.flip()
                        Mp4Atoms.writeFullyAt(tempFileChannel, copyBuf, outPos)
                        srcPos += r
                        outPos += r
                        remaining -= r
                    }
                    @Suppress("UNUSED_VARIABLE")
                    val unused = actualHeaderBytes
                }
            }
        }

        if (moovBeforeMdat) {
            Mp4Atoms.writeFullyAt(tempFileChannel, ByteBuffer.wrap(newMoovBytes), outPos)
        }
        tempFileChannel.force(true)
        return true
    }

    private fun writeFreeBoxStreaming(channel: FileChannel, offset: Long, size: Long) {
        if (size < 8) return
        val hdr = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
        if (size <= 0xFFFFFFFFL) {
            hdr.putInt(size.toInt())
        } else {
            hdr.putInt(1)
        }
        hdr.put('f'.code.toByte())
        hdr.put('r'.code.toByte())
        hdr.put('e'.code.toByte())
        hdr.put('e'.code.toByte())
        hdr.flip()
        Mp4Atoms.writeFullyAt(channel, hdr, offset)
        if (size > 0xFFFFFFFFL) {
            val ext = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
            ext.putLong(size)
            ext.flip()
            Mp4Atoms.writeFullyAt(channel, ext, offset + 8)
            Mp4Atoms.zeroRegion(channel, offset + 16, size - 16)
        } else {
            Mp4Atoms.zeroRegion(channel, offset + 8, size - 8)
        }
    }

    private val SENSITIVE_MOOV_BOXES = setOf(
        "udta", "meta", "ilst", "\u00A9too", "\u00A9xyz", "\u00A9cmt", "desc", "ldes", "cprt"
    )

    private fun scrubSensitiveRegionsInOldMoov(
        channel: FileChannel,
        moovPayloadOffset: Long,
        oldMoovPayload: ByteArray,
        zeroBuf: ByteBuffer
    ) {
        val children = Mp4Atoms.parseChildBoxes(oldMoovPayload)
        for (child in children) {
            when {
                child.type in SENSITIVE_MOOV_BOXES || Mp4Atoms.isXmpUuid(child) -> {
                    Mp4Atoms.zeroRegionReusable(
                        channel = channel,
                        offset = moovPayloadOffset + child.payloadOffset,
                        length = child.payloadSize,
                        zeroBuf = zeroBuf
                    )
                }
                child.type == "trak" && child.payloadSize > 8L -> {
                    val trakStart = child.payloadOffset.toInt()
                    val trakEnd = child.endOffset.toInt().coerceAtMost(oldMoovPayload.size)
                    val trakChildren = Mp4Atoms.parseChildBoxes(oldMoovPayload, trakStart, trakEnd)
                    for (tc in trakChildren) {
                        if (tc.type in SENSITIVE_MOOV_BOXES || Mp4Atoms.isXmpUuid(tc)) {
                            Mp4Atoms.zeroRegionReusable(
                                channel = channel,
                                offset = moovPayloadOffset + tc.payloadOffset,
                                length = tc.payloadSize,
                                zeroBuf = zeroBuf
                            )
                        }
                    }
                }
            }
        }
    }

    private fun scrubXmpUuidBoxes(
        channel: FileChannel,
        topBoxes: List<Mp4Atoms.BoxInfo>,
        ignoreAfterOffset: Long = Long.MAX_VALUE,
        zeroBuf: ByteBuffer
    ) {
        for (box in topBoxes) {
            if (box.offset >= ignoreAfterOffset) continue
            if (Mp4Atoms.isXmpUuid(box) && box.size >= 8) {
                val freeType = ByteBuffer.wrap(
                    byteArrayOf('f'.code.toByte(), 'r'.code.toByte(), 'e'.code.toByte(), 'e'.code.toByte())
                )
                Mp4Atoms.writeFullyAt(channel, freeType, box.offset + 4L)
                Mp4Atoms.zeroRegionReusable(channel, box.payloadOffset, box.payloadSize, zeroBuf)
            }
        }
    }

    private fun rebuildMoov(oldMoovPayload: ByteArray, metadata: VideoMetadataInput): ByteArray {
        val children = Mp4Atoms.parseChildBoxes(oldMoovPayload)
        val newChildren = mutableListOf<ByteArray>()

        for (child in children) {
            when (child.type) {
                "udta" -> {
                    // Strip original udta completely if stripping source metadata; otherwise still replace cleanly
                    if (!metadata.stripSourceMetadata) {
                        val preserved = preserveNonTagUdtaChildren(oldMoovPayload, child)
                        newChildren.addAll(preserved)
                    }
                    // Skip adding old udta directly; rebuilt udta is appended below
                }
                "meta" -> {
                    // Drop top-level moov/meta to prevent duplicate stale tags
                }
                "uuid" -> {
                    if (!(metadata.stripSourceMetadata && Mp4Atoms.isXmpUuid(child))) {
                        newChildren.add(oldMoovPayload.copyOfRange(child.offset.toInt(), child.endOffset.toInt()))
                    }
                }
                "mvhd" -> {
                    val mvhdBytes = oldMoovPayload.copyOfRange(child.offset.toInt(), child.endOffset.toInt())
                    if (metadata.resetTimestamps) {
                        resetFullBoxTimestamps(mvhdBytes)
                    }
                    newChildren.add(mvhdBytes)
                }
                "trak" -> {
                    val trakBytes = oldMoovPayload.copyOfRange(child.offset.toInt(), child.endOffset.toInt())
                    val processedTrak = if (metadata.stripSourceMetadata || metadata.resetTimestamps) {
                        sanitizeTrakBox(trakBytes, metadata.stripSourceMetadata, metadata.resetTimestamps)
                    } else {
                        trakBytes
                    }
                    newChildren.add(processedTrak)
                }
                else -> {
                    newChildren.add(oldMoovPayload.copyOfRange(child.offset.toInt(), child.endOffset.toInt()))
                }
            }
        }

        val ilstItems = buildIlstItems(metadata)
        if (ilstItems.isNotEmpty()) {
            val ilstBox = Mp4Atoms.buildContainerBox("ilst", ilstItems)
            val hdlrBox = Mp4Atoms.buildBox("hdlr", MDIR_HANDLER_PAYLOAD)
            val metaPayload = ByteArray(4 + hdlrBox.size + ilstBox.size)
            // First 4 bytes are version(0) + flags(0)
            System.arraycopy(hdlrBox, 0, metaPayload, 4, hdlrBox.size)
            System.arraycopy(ilstBox, 0, metaPayload, 4 + hdlrBox.size, ilstBox.size)
            val metaBox = Mp4Atoms.buildBox("meta", metaPayload)
            val udtaBox = Mp4Atoms.buildContainerBox("udta", listOf(metaBox))
            newChildren.add(udtaBox)
        }

        return Mp4Atoms.buildContainerBox("moov", newChildren)
    }

    private fun preserveNonTagUdtaChildren(moovPayload: ByteArray, udta: Mp4Atoms.BoxInfo): List<ByteArray> {
        // Keep nothing destructive; meta/©xyz/©too/©cmt/cprt/---- are rebuilt cleanly
        return emptyList()
    }

    private fun sanitizeTrakBox(
        trakBoxBytes: ByteArray,
        stripSource: Boolean,
        resetTimestamps: Boolean
    ): ByteArray {
        val headerLen = 8
        if (trakBoxBytes.size <= headerLen) return trakBoxBytes
        val children = Mp4Atoms.parseChildBoxes(trakBoxBytes, headerLen, trakBoxBytes.size)
        val outChildren = mutableListOf<ByteArray>()

        for (child in children) {
            when (child.type) {
                "tkhd" -> {
                    val bytes = trakBoxBytes.copyOfRange(child.offset.toInt(), child.endOffset.toInt())
                    if (resetTimestamps) resetFullBoxTimestamps(bytes)
                    outChildren.add(bytes)
                }
                "mdia" -> {
                    val bytes = trakBoxBytes.copyOfRange(child.offset.toInt(), child.endOffset.toInt())
                    outChildren.add(if (resetTimestamps) sanitizeMdiaBox(bytes) else bytes)
                }
                "udta" -> {
                    if (!stripSource) {
                        outChildren.add(trakBoxBytes.copyOfRange(child.offset.toInt(), child.endOffset.toInt()))
                    }
                }
                "uuid" -> {
                    if (!(stripSource && Mp4Atoms.isXmpUuid(child))) {
                        outChildren.add(trakBoxBytes.copyOfRange(child.offset.toInt(), child.endOffset.toInt()))
                    }
                }
                else -> {
                    outChildren.add(trakBoxBytes.copyOfRange(child.offset.toInt(), child.endOffset.toInt()))
                }
            }
        }
        return Mp4Atoms.buildContainerBox("trak", outChildren)
    }

    private fun sanitizeMdiaBox(mdiaBytes: ByteArray): ByteArray {
        if (mdiaBytes.size <= 8) return mdiaBytes
        val children = Mp4Atoms.parseChildBoxes(mdiaBytes, 8, mdiaBytes.size)
        val outChildren = mutableListOf<ByteArray>()
        for (child in children) {
            val bytes = mdiaBytes.copyOfRange(child.offset.toInt(), child.endOffset.toInt())
            if (child.type == "mdhd") {
                resetFullBoxTimestamps(bytes)
            }
            outChildren.add(bytes)
        }
        return Mp4Atoms.buildContainerBox("mdia", outChildren)
    }

    /**
     * Zeroes creation_time and modification_time in FullBox headers (`mvhd`, `tkhd`, `mdhd`).
     * Supports both version 0 (32-bit timestamps) and version 1 (64-bit timestamps).
     */
    private fun resetFullBoxTimestamps(boxBytes: ByteArray) {
        if (boxBytes.size < 20) return
        val version = boxBytes[8].toInt() and 0xFF
        val buf = ByteBuffer.wrap(boxBytes).order(ByteOrder.BIG_ENDIAN)
        if (version == 0) {
            // [0..3 size][4..7 type][8 ver][9..11 flags][12..15 ctime][16..19 mtime]
            buf.putInt(12, 0)
            buf.putInt(16, 0)
        } else if (version == 1 && boxBytes.size >= 28) {
            // [12..19 ctime][20..27 mtime]
            buf.putLong(12, 0L)
            buf.putLong(20, 0L)
        }
    }

    private fun buildIlstItems(metadata: VideoMetadataInput): List<ByteArray> {
        val items = mutableListOf<ByteArray>()
        fun addUtf8Tag(fourCc: String, value: String) {
            val trimmed = value.trim()
            if (trimmed.isNotEmpty()) {
                val utf8 = trimmed.toByteArray(StandardCharsets.UTF_8)
                val dataPayload = ByteArray(8 + utf8.size)
                // type indicator = 1 (UTF-8 text) at bytes 0..3
                dataPayload[3] = 0x01
                // locale = 0 at bytes 4..7
                System.arraycopy(utf8, 0, dataPayload, 8, utf8.size)
                val dataBox = Mp4Atoms.buildBox("data", dataPayload)
                items.add(Mp4Atoms.buildBox(fourCc, dataBox))
            }
        }

        addUtf8Tag("\u00A9nam", metadata.title)
        addUtf8Tag("\u00A9ART", metadata.artist)
        addUtf8Tag("\u00A9alb", metadata.album)
        addUtf8Tag("\u00A9gen", metadata.genre)
        addUtf8Tag("\u00A9day", metadata.date)
        addUtf8Tag("\u00A9cmt", metadata.comment)
        addUtf8Tag("cprt", metadata.copyright)
        addUtf8Tag("\u00A9too", metadata.encoder)
        addUtf8Tag("desc", metadata.description)
        addUtf8Tag("ldes", metadata.description)
        addUtf8Tag("keyw", metadata.keywords)
        return items
    }

    /** Convenience helper for unit testing directly on a local File via RandomAccessFile */
    fun editFileInPlaceForTest(
        file: java.io.File,
        metadata: VideoMetadataInput,
        deepBinaryScrub: Boolean = false
    ): Mp4EditResult {
        RandomAccessFile(file, "rw").use { raf ->
            return editInPlace(raf.channel, metadata, { Long.MAX_VALUE }, deepBinaryScrub = deepBinaryScrub)
        }
    }
}
