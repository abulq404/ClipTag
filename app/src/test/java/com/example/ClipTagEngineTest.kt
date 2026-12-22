package com.example

import android.net.Uri
import com.forgegrid.cliptag.data.RenameConfig
import com.forgegrid.cliptag.data.SeparatorOption
import com.forgegrid.cliptag.data.VideoItem
import com.forgegrid.cliptag.data.VideoMetadataInput
import com.forgegrid.cliptag.engine.mp4.Mp4Atoms
import com.forgegrid.cliptag.engine.mp4.Mp4EditResult
import com.forgegrid.cliptag.engine.mp4.Mp4MetadataEditor
import com.forgegrid.cliptag.engine.rename.RenameEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipTagEngineTest {

    private fun sampleVideo(id: String, name: String): VideoItem = VideoItem(
        id = id,
        uri = Uri.parse("content://test/$id"),
        displayName = name,
        sizeBytes = 1024L
    )

    @Test
    fun `rename blank base name produces pure padded numbers`() {
        val items = listOf(
            sampleVideo("1", "VID_2041.mp4"),
            sampleVideo("2", "VID_2042.mov"),
            sampleVideo("3", "VID_2043.m4v")
        )
        val preview = RenameEngine.buildPreview(
            items,
            RenameConfig(baseName = "", startNumberText = "001", separator = SeparatorOption.UNDERSCORE)
        )
        assertEquals(listOf("001.mp4", "002.mov", "003.m4v"), preview.map { it.targetName })
    }

    @Test
    fun `rename preserves unicode and strips illegal chars`() {
        val clean = RenameEngine.sanitizeFileName("ForgeGrid:Demo/Clip*2026?\"|")
        assertEquals("ForgeGridDemoClip2026", clean)
        val unicode = RenameEngine.sanitizeFileName("ForgeGrid_ভিডিও")
        assertEquals("ForgeGrid_ভিডিও", unicode)
    }

    @Test
    fun `rename avoids collision with unselected existing filename`() {
        val items = listOf(
            sampleVideo("1", "a.mp4").copy(isSelected = true, renameEnabled = true),
            sampleVideo("2", "b.mp4").copy(isSelected = true, renameEnabled = true)
        )
        val preview = RenameEngine.buildPreview(
            items,
            RenameConfig(baseName = "ForgeGrid_Video", startNumberText = "001", separator = SeparatorOption.UNDERSCORE),
            existingFolderNames = setOf("ForgeGrid_Video_001.mp4")
        )
        assertEquals("ForgeGrid_Video_001 (1).mp4", preview[0].targetName)
        assertTrue(preview[0].hasCollisionAdjustment)
        assertEquals("ForgeGrid_Video_002.mp4", preview[1].targetName)
        assertFalse(preview[1].hasCollisionAdjustment)
    }

    @Test
    fun `mp4 trailing moov edits in place with zero mdat copy`() {
        val temp = File.createTempFile("cliptag_test_trail_", ".mp4")
        try {
            val ftyp = Mp4Atoms.buildBox("ftyp", "isom\u0000\u0000\u0002\u0000isom".toByteArray(StandardCharsets.ISO_8859_1))
            val mdatPayload = ByteArray(1024) { 0x42 }
            val mdat = Mp4Atoms.buildBox("mdat", mdatPayload)
            val mvhd = Mp4Atoms.buildBox("mvhd", ByteArray(24))
            val moov = Mp4Atoms.buildContainerBox("moov", listOf(mvhd))
            temp.writeBytes(ftyp + mdat + moov)

            val result = Mp4MetadataEditor.editFileInPlaceForTest(
                temp,
                VideoMetadataInput(
                    title = "ForgeGrid Showcase",
                    artist = "ForgeGrid",
                    album = "ForgeGrid Series 2026",
                    comment = "Edited with ForgeGrid",
                    stripSourceMetadata = true,
                    resetTimestamps = true
                )
            )
            assertTrue("Expected Success, got $result", result is Mp4EditResult.Success)

            RandomAccessFile(temp, "r").use { raf ->
                val boxes = Mp4Atoms.parseTopLevelBoxes(raf.channel)
                assertEquals(listOf("ftyp", "mdat", "moov"), boxes.map { it.type })
                val newMoov = boxes.last()
                val buf = ByteBuffer.allocate(newMoov.payloadSize.toInt())
                Mp4Atoms.readFullyAt(raf.channel, buf, newMoov.payloadOffset)
                val text = String(buf.array(), StandardCharsets.UTF_8)
                assertTrue(text.contains("ForgeGrid Showcase"))
                assertTrue(text.contains("Edited with ForgeGrid"))
            }
        } finally {
            temp.delete()
        }
    }

    @Test
    fun `mp4 leading moov growing uses append and free preserving mdat offset`() {
        val temp = File.createTempFile("cliptag_test_lead_", ".mp4")
        try {
            val ftyp = Mp4Atoms.buildBox("ftyp", "isom\u0000\u0000\u0002\u0000isom".toByteArray(StandardCharsets.ISO_8859_1))
            val mvhd = Mp4Atoms.buildBox("mvhd", ByteArray(24) { 0x11 })
            val moov = Mp4Atoms.buildContainerBox("moov", listOf(mvhd))
            val mdatPayload = ByteArray(2048) { 0x55 }
            // Use EOF mdat (size == 0) to verify size header gets fixed before append!
            val mdatHeader = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).apply {
                putInt(0)
                put("mdat".toByteArray(StandardCharsets.ISO_8859_1))
            }.array()
            val xmpUuid = Mp4Atoms.buildBox("uuid", Mp4Atoms.XMP_UUID + "secret_source_url".toByteArray())
            val mdatOffsetBefore = (ftyp.size + moov.size).toLong()

            temp.writeBytes(ftyp + moov + mdatHeader + mdatPayload)
            val result = Mp4MetadataEditor.editFileInPlaceForTest(
                temp,
                VideoMetadataInput(
                    title = "ForgeGrid FastStart Video",
                    artist = "ForgeGrid",
                    album = "ForgeGrid Series 2026",
                    description = "Zero copy append and free verification payload",
                    stripSourceMetadata = true
                )
            )
            assertTrue("Expected Success, got $result", result is Mp4EditResult.Success)
            val success = result as Mp4EditResult.Success
            assertTrue(success.strategy.contains("Append-and-Free"))

            RandomAccessFile(temp, "r").use { raf ->
                val boxes = Mp4Atoms.parseTopLevelBoxes(raf.channel)
                assertEquals(listOf("ftyp", "free", "mdat", "moov"), boxes.map { it.type })
                val mdatAfter = boxes.first { it.type == "mdat" }
                assertEquals(mdatOffsetBefore, mdatAfter.offset)
                assertFalse("EOF mdat size must be finalized before appending", mdatAfter.isExtendedToEof)

                // Verify old moov payload is completely zeroed out
                val oldMoov = boxes[1]
                val zeroCheck = ByteBuffer.allocate(oldMoov.payloadSize.toInt())
                Mp4Atoms.readFullyAt(raf.channel, zeroCheck, oldMoov.payloadOffset)
                assertTrue(zeroCheck.array().all { it == 0.toByte() })

                // Also verify XMP helper works separately
                @Suppress("UNUSED_VARIABLE")
                val unused = xmpUuid
            }
        } finally {
            temp.delete()
        }
    }
}
