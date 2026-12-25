package com.forgegrid.cliptag.engine.mp4

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets

/**
 * Low-level 64-bit-safe ISO BMFF (MP4 / MOV / M4V) atom helpers with
 * strict overflow guards and magic-byte container verification.
 */
object Mp4Atoms {

    // Adobe XMP UUID: be7acfcb-97a9-42e8-9c71-999491e3afac
    val XMP_UUID: ByteArray = byteArrayOf(
        0xBE.toByte(), 0x7A.toByte(), 0xCF.toByte(), 0xCB.toByte(),
        0x97.toByte(), 0xA9.toByte(), 0x42.toByte(), 0xE8.toByte(),
        0x9C.toByte(), 0x71.toByte(), 0x99.toByte(), 0x94.toByte(),
        0x91.toByte(), 0xE3.toByte(), 0xAF.toByte(), 0xAC.toByte()
    )

    // Verified MP4 / MOV / M4V major brands (first 4 bytes of ftyp payload)
    private val VALID_MP4_BRANDS = setOf(
        "isom", "iso2", "iso3", "iso4", "iso5", "iso6",
        "mp41", "mp42", "M4V ", "M4VP", "M4A ", "M4B ",
        "qt  ", "avc1", "hev1", "hvc1", "mp71", "dash",
        "MSNV", "f4v ", "mmp4", "ndxc", "ndxh", "ndxm"
    )

    data class BoxInfo(
        val type: String,
        val offset: Long,
        val size: Long,
        val headerSize: Int,
        val isExtendedToEof: Boolean,
        val isLargeSize: Boolean,
        val uuid: ByteArray? = null
    ) {
        val payloadOffset: Long get() = offset + headerSize
        val payloadSize: Long get() = (size - headerSize).coerceAtLeast(0L)
        val endOffset: Long get() = offset + size

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is BoxInfo) return false
            return type == other.type &&
                offset == other.offset &&
                size == other.size &&
                headerSize == other.headerSize &&
                isExtendedToEof == other.isExtendedToEof &&
                isLargeSize == other.isLargeSize &&
                (uuid?.contentEquals(other.uuid) ?: (other.uuid == null))
        }

        override fun hashCode(): Int {
            var result = type.hashCode()
            result = 31 * result + offset.hashCode()
            result = 31 * result + size.hashCode()
            result = 31 * result + headerSize
            result = 31 * result + isExtendedToEof.hashCode()
            result = 31 * result + isLargeSize.hashCode()
            result = 31 * result + (uuid?.contentHashCode() ?: 0)
            return result
        }
    }

    /**
     * Reads the first 12 bytes to confirm a valid ISO BMFF `ftyp` header and recognized brand.
     * Prevents blindly treating renamed WebM/MKV/HTML/corrupt files as MP4.
     */
    fun hasValidFtypMagic(channel: FileChannel): Boolean {
        return try {
            val fileSize = channel.size()
            if (fileSize < 12L) return false
            val buf = ByteBuffer.allocate(12).order(ByteOrder.BIG_ENDIAN)
            if (readFullyAt(channel, buf, 0L) < 12) return false
            buf.flip()
            val ftypSize = buf.int.toLong() and 0xFFFFFFFFL
            val typeBytes = ByteArray(4)
            buf.get(typeBytes)
            val boxType = String(typeBytes, StandardCharsets.ISO_8859_1)
            val brandBytes = ByteArray(4)
            buf.get(brandBytes)
            val brand = String(brandBytes, StandardCharsets.ISO_8859_1)

            if (boxType != "ftyp") return false
            if (ftypSize < 12L || ftypSize > fileSize || ftypSize > 64L * 1024L) return false
            brand in VALID_MP4_BRANDS || brand.startsWith("iso") || brand.startsWith("mp4") || brand.startsWith("M4V")
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Reads all top-level boxes sequentially using overflow-safe 64-bit math.
     * Never loads box payloads (like huge `mdat`) into RAM.
     */
    fun parseTopLevelBoxes(channel: FileChannel, maxBoxes: Int = 512): List<BoxInfo> {
        val fileSize = try { channel.size() } catch (_: Exception) { return emptyList() }
        if (fileSize < 8L) return emptyList()

        val result = mutableListOf<BoxInfo>()
        var offset = 0L
        val headerBuf = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
        val typeBytes = ByteArray(4)

        while (offset >= 0L && offset <= fileSize - 8L && result.size < maxBoxes) {
            headerBuf.clear()
            headerBuf.limit(8)
            val read = readFullyAt(channel, headerBuf, offset)
            if (read < 8) break

            headerBuf.flip()
            val rawSize = headerBuf.int.toLong() and 0xFFFFFFFFL
            headerBuf.get(typeBytes)
            val type = String(typeBytes, StandardCharsets.ISO_8859_1)

            val boxSize: Long
            val headerSize: Int
            var isLarge = false
            var isEof = false
            val maxRemaining = fileSize - offset

            when (rawSize) {
                0L -> {
                    boxSize = maxRemaining
                    headerSize = 8
                    isEof = true
                }
                1L -> {
                    if (maxRemaining < 16L) break
                    headerBuf.clear()
                    headerBuf.limit(8)
                    val extRead = readFullyAt(channel, headerBuf, offset + 8L)
                    if (extRead < 8) break
                    headerBuf.flip()
                    val large = headerBuf.long
                    // Guard against negative or overflowing 64-bit box sizes
                    if (large < 16L || large > maxRemaining) break
                    boxSize = large
                    headerSize = 16
                    isLarge = true
                }
                else -> {
                    if (rawSize < 8L || rawSize > maxRemaining) break
                    boxSize = rawSize
                    headerSize = 8
                }
            }

            var uuid: ByteArray? = null
            if (type == "uuid" && boxSize >= headerSize + 16L) {
                val uuidBuf = ByteBuffer.allocate(16)
                if (readFullyAt(channel, uuidBuf, offset + headerSize) == 16) {
                    uuid = uuidBuf.array()
                }
            }

            result.add(
                BoxInfo(
                    type = type,
                    offset = offset,
                    size = boxSize,
                    headerSize = headerSize,
                    isExtendedToEof = isEof,
                    isLargeSize = isLarge,
                    uuid = uuid
                )
            )
            if (boxSize <= 0L) break
            // Jump directly over payloads (including huge `mdat`) using offset math only
            offset += boxSize
        }
        return result
    }

    /**
     * Parses direct child boxes inside an in-memory byte array slice safely.
     */
    fun parseChildBoxes(data: ByteArray, start: Int = 0, end: Int = data.size): List<BoxInfo> {
        val safeEnd = end.coerceAtMost(data.size)
        val result = mutableListOf<BoxInfo>()
        val buf = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
        var offset = start.coerceAtLeast(0)
        var guard = 0
        while (offset <= safeEnd - 8 && guard < 4096) {
            guard++
            val rawSize = buf.getInt(offset).toLong() and 0xFFFFFFFFL
            val type = String(data, offset + 4, 4, StandardCharsets.ISO_8859_1)
            val remaining = (safeEnd - offset).toLong()

            val boxSize: Long
            val headerSize: Int
            var isLarge = false
            var isEof = false

            when (rawSize) {
                0L -> {
                    boxSize = remaining
                    headerSize = 8
                    isEof = true
                }
                1L -> {
                    if (remaining < 16L) break
                    val large = buf.getLong(offset + 8)
                    if (large < 16L || large > remaining) break
                    boxSize = large
                    headerSize = 16
                    isLarge = true
                }
                else -> {
                    if (rawSize < 8L || rawSize > remaining) break
                    boxSize = rawSize
                    headerSize = 8
                }
            }

            var uuid: ByteArray? = null
            if (type == "uuid" && boxSize >= headerSize + 16L) {
                uuid = data.copyOfRange(offset + headerSize, offset + headerSize + 16)
            }

            result.add(
                BoxInfo(
                    type = type,
                    offset = offset.toLong(),
                    size = boxSize,
                    headerSize = headerSize,
                    isExtendedToEof = isEof,
                    isLargeSize = isLarge,
                    uuid = uuid
                )
            )
            if (boxSize <= 0L || boxSize > Int.MAX_VALUE.toLong()) break
            offset += boxSize.toInt()
        }
        return result
    }

    fun buildBox(type: String, payload: ByteArray): ByteArray {
        val typeBytes = type.toByteArray(StandardCharsets.ISO_8859_1)
        require(typeBytes.size == 4) { "Box type must be 4 bytes: $type" }
        val total = 8L + payload.size.toLong()
        return if (total <= 0xFFFFFFFFL) {
            val out = ByteBuffer.allocate(8 + payload.size).order(ByteOrder.BIG_ENDIAN)
            out.putInt(total.toInt())
            out.put(typeBytes)
            out.put(payload)
            out.array()
        } else {
            val out = ByteBuffer.allocate(16 + payload.size).order(ByteOrder.BIG_ENDIAN)
            out.putInt(1)
            out.put(typeBytes)
            out.putLong(16L + payload.size.toLong())
            out.put(payload)
            out.array()
        }
    }

    fun buildContainerBox(type: String, children: List<ByteArray>): ByteArray {
        val totalPayload = children.sumOf { it.size.toLong() }
        if (totalPayload > Int.MAX_VALUE.toLong() - 16L) {
            throw IllegalStateException("Container box exceeds safe memory limit")
        }
        val payload = ByteArray(totalPayload.toInt())
        var pos = 0
        for (child in children) {
            System.arraycopy(child, 0, payload, pos, child.size)
            pos += child.size
        }
        return buildBox(type, payload)
    }

    fun buildFreeBox(totalSize: Int): ByteArray {
        require(totalSize >= 8) { "free box must be at least 8 bytes, got $totalSize" }
        val out = ByteArray(totalSize)
        val buf = ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(totalSize)
        out[4] = 'f'.code.toByte()
        out[5] = 'r'.code.toByte()
        out[6] = 'e'.code.toByte()
        out[7] = 'e'.code.toByte()
        return out
    }

    fun isXmpUuid(box: BoxInfo): Boolean {
        return box.type == "uuid" && box.uuid != null && box.uuid.contentEquals(XMP_UUID)
    }

    fun isMp4BrandCompatible(channel: FileChannel, boxes: List<BoxInfo>): Boolean {
        return hasValidFtypMagic(channel) && boxes.any { it.type == "moov" }
    }

    fun readFullyAt(channel: FileChannel, buffer: ByteBuffer, position: Long): Int {
        var total = 0
        var pos = position
        while (buffer.hasRemaining()) {
            val r = channel.read(buffer, pos)
            if (r <= 0) break
            total += r
            pos += r
        }
        return total
    }

    fun writeFullyAt(channel: FileChannel, buffer: ByteBuffer, position: Long) {
        var pos = position
        while (buffer.hasRemaining()) {
            val w = channel.write(buffer, pos)
            if (w <= 0) throw IllegalStateException("Short write to FileChannel at offset $pos")
            pos += w
        }
    }

    fun zeroRegion(channel: FileChannel, offset: Long, length: Long) {
        if (length <= 0L) return
        val chunkSize = 64 * 1024
        val zeros = ByteBuffer.allocate(minOf(chunkSize.toLong(), length).toInt())
        zeroRegionReusable(channel, offset, length, zeros)
    }

    /**
     * Zeroes a byte region in place using a single reusable zero-filled ByteBuffer.
     */
    fun zeroRegionReusable(channel: FileChannel, offset: Long, length: Long, zeroBuf: ByteBuffer) {
        if (length <= 0L) return
        val cap = zeroBuf.capacity()
        var remaining = length
        var pos = offset
        while (remaining > 0L) {
            val toWrite = minOf(cap.toLong(), remaining).toInt()
            zeroBuf.position(0)
            zeroBuf.limit(toWrite)
            writeFullyAt(channel, zeroBuf, pos)
            pos += toWrite
            remaining -= toWrite
        }
    }

    /**
     * Fast (<1 ms) header-only container integrity check over FileChannel.
     * Verifies `ftyp`, `mdat`, and `moov` top-level boxes are valid and within file bounds
     * without invoking MediaMetadataRetriever.
     */
    fun verifyContainerIntegrity(channel: FileChannel, expectedMinSize: Long = 16L): Boolean {
        return try {
            val fileSize = channel.size()
            if (fileSize < expectedMinSize || fileSize < 16L) return false
            if (!hasValidFtypMagic(channel)) return false
            val boxes = parseTopLevelBoxes(channel)
            if (boxes.isEmpty()) return false
            val hasFtyp = boxes.first().type == "ftyp"
            val hasMoov = boxes.any { it.type == "moov" && it.payloadSize > 0L && it.endOffset <= fileSize }
            val hasMdat = boxes.any { it.type == "mdat" && it.endOffset <= fileSize }
            val lastEnd = boxes.last().endOffset
            hasFtyp && hasMoov && hasMdat && lastEnd == fileSize
        } catch (_: Exception) {
            false
        }
    }
}
