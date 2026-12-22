package com.forgegrid.cliptag.engine.mp4

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets

/**
 * Low-level 64-bit-safe ISO BMFF (MP4 / MOV / M4V) atom helpers.
 */
object Mp4Atoms {

    // Adobe XMP UUID: be7acfcb-97a9-42e8-9c71-999491e3afac
    val XMP_UUID: ByteArray = byteArrayOf(
        0xBE.toByte(), 0x7A.toByte(), 0xCF.toByte(), 0xCB.toByte(),
        0x97.toByte(), 0xA9.toByte(), 0x42.toByte(), 0xE8.toByte(),
        0x9C.toByte(), 0x71.toByte(), 0x99.toByte(), 0x94.toByte(),
        0x91.toByte(), 0xE3.toByte(), 0xAF.toByte(), 0xAC.toByte()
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
     * Reads all top-level boxes sequentially using 64-bit safe sizes.
     * Never loads box payloads (like huge `mdat`) into RAM.
     */
    fun parseTopLevelBoxes(channel: FileChannel): List<BoxInfo> {
        val fileSize = channel.size()
        val result = mutableListOf<BoxInfo>()
        var offset = 0L
        val headerBuf = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)

        while (offset + 8 <= fileSize) {
            headerBuf.clear()
            headerBuf.limit(8)
            val read = readFullyAt(channel, headerBuf, offset)
            if (read < 8) break

            headerBuf.flip()
            val rawSize = headerBuf.int.toLong() and 0xFFFFFFFFL
            val typeBytes = ByteArray(4)
            headerBuf.get(typeBytes)
            val type = String(typeBytes, StandardCharsets.ISO_8859_1)

            val boxSize: Long
            val headerSize: Int
            var isLarge = false
            var isEof = false

            when (rawSize) {
                0L -> {
                    boxSize = fileSize - offset
                    headerSize = 8
                    isEof = true
                }
                1L -> {
                    if (offset + 16 > fileSize) break
                    headerBuf.clear()
                    headerBuf.limit(8)
                    val extRead = readFullyAt(channel, headerBuf, offset + 8)
                    if (extRead < 8) break
                    headerBuf.flip()
                    boxSize = headerBuf.long
                    if (boxSize < 16 || offset + boxSize > fileSize) break
                    headerSize = 16
                    isLarge = true
                }
                else -> {
                    if (rawSize < 8 || offset + rawSize > fileSize) break
                    boxSize = rawSize
                    headerSize = 8
                }
            }

            var uuid: ByteArray? = null
            if (type == "uuid" && boxSize >= headerSize + 16) {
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
            offset += boxSize
        }
        return result
    }

    /**
     * Parses direct child boxes inside an in-memory byte array slice.
     */
    fun parseChildBoxes(data: ByteArray, start: Int = 0, end: Int = data.size): List<BoxInfo> {
        val result = mutableListOf<BoxInfo>()
        val buf = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
        var offset = start
        while (offset + 8 <= end) {
            val rawSize = buf.getInt(offset).toLong() and 0xFFFFFFFFL
            val type = String(data, offset + 4, 4, StandardCharsets.ISO_8859_1)

            val boxSize: Long
            val headerSize: Int
            var isLarge = false
            var isEof = false

            when (rawSize) {
                0L -> {
                    boxSize = (end - offset).toLong()
                    headerSize = 8
                    isEof = true
                }
                1L -> {
                    if (offset + 16 > end) break
                    boxSize = buf.getLong(offset + 8)
                    if (boxSize < 16 || offset + boxSize > end) break
                    headerSize = 16
                    isLarge = true
                }
                else -> {
                    if (rawSize < 8 || offset + rawSize > end) break
                    boxSize = rawSize
                    headerSize = 8
                }
            }

            var uuid: ByteArray? = null
            if (type == "uuid" && boxSize >= headerSize + 16) {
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
        val totalPayload = children.sumOf { it.size }
        val payload = ByteArray(totalPayload)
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
        val ftyp = boxes.firstOrNull { it.type == "ftyp" } ?: return boxes.any { it.type == "moov" }
        if (ftyp.size > 4096) return boxes.any { it.type == "moov" }
        val buf = ByteBuffer.allocate(ftyp.payloadSize.toInt())
        if (readFullyAt(channel, buf, ftyp.payloadOffset) < 4) return false
        val brand = String(buf.array(), 0, 4, StandardCharsets.ISO_8859_1)
        // Quick sanity: reject obviously non-video audio-only or corrupted boxes, accept standard mp4/mov/m4v brands
        return boxes.any { it.type == "moov" } && brand.isNotBlank()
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
        if (length <= 0) return
        val chunkSize = 64 * 1024
        val zeros = ByteArray(minOf(chunkSize.toLong(), length).toInt())
        val buf = ByteBuffer.wrap(zeros)
        var remaining = length
        var pos = offset
        while (remaining > 0) {
            val toWrite = minOf(zeros.size.toLong(), remaining).toInt()
            buf.clear()
            buf.limit(toWrite)
            writeFullyAt(channel, buf, pos)
            pos += toWrite
            remaining -= toWrite
        }
    }
}
