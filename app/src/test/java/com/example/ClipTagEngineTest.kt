package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.forgegrid.cliptag.data.CheckpointDatabase
import com.forgegrid.cliptag.data.ItemStatus
import com.forgegrid.cliptag.data.JobRunStatus
import com.forgegrid.cliptag.data.RenameConfig
import com.forgegrid.cliptag.data.SeparatorOption
import com.forgegrid.cliptag.data.SplitConfig
import com.forgegrid.cliptag.data.VideoItem
import com.forgegrid.cliptag.data.VideoMetadataInput
import com.forgegrid.cliptag.engine.mp4.Mp4Atoms
import com.forgegrid.cliptag.engine.mp4.Mp4EditResult
import com.forgegrid.cliptag.engine.mp4.Mp4MetadataEditor
import com.forgegrid.cliptag.engine.rename.RenameEngine
import com.forgegrid.cliptag.engine.split.SplitEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

    private fun sampleVideo(id: String, name: String, split: Boolean = false): VideoItem = VideoItem(
        id = id,
        uri = Uri.parse("content://test/$id"),
        displayName = name,
        sizeBytes = 1024L,
        splitEnabled = split
    )

    @Test
    fun `split engine computes 3120 files into 32 folders accurately`() {
        val cfg = SplitConfig(
            filesPerFolder = 100,
            folderBaseName = "ForgeGrid_Folder",
            folderStartNumberText = "01",
            folderSeparator = SeparatorOption.UNDERSCORE
        )
        val preview = SplitEngine.buildPreview(3120, cfg)
        assertEquals(32, preview.folderCount)
        assertEquals("ForgeGrid_Folder_01", preview.firstRange?.folderName)
        assertEquals(1, preview.firstRange?.startPosition)
        assertEquals(100, preview.firstRange?.endPosition)
        assertEquals("ForgeGrid_Folder_32", preview.lastRange?.folderName)
        assertEquals(3101, preview.lastRange?.startPosition)
        assertEquals(3120, preview.lastRange?.endPosition)
    }

    @Test
    fun `combined split and rename resets numbering per folder or continues`() {
        val items = (1..4).map { sampleVideo(it.toString(), "VID_$it.mp4", split = true) }
        val splitReset = SplitConfig(
            filesPerFolder = 2,
            folderBaseName = "ForgeGrid_Folder",
            folderStartNumberText = "01",
            folderSeparator = SeparatorOption.UNDERSCORE,
            resetRenamePerFolder = true
        )
        val renameCfg = RenameConfig(baseName = "", startNumberText = "1", separator = SeparatorOption.NONE)

        val resetPreview = RenameEngine.buildPreview(items, renameCfg, splitConfig = splitReset)
        assertEquals(listOf("1.mp4", "2.mp4", "1.mp4", "2.mp4"), resetPreview.map { it.targetName })
        assertEquals(listOf("ForgeGrid_Folder_01", "ForgeGrid_Folder_01", "ForgeGrid_Folder_02", "ForgeGrid_Folder_02"), resetPreview.map { it.folderName })

        val continuousPreview = RenameEngine.buildPreview(
            items,
            renameCfg,
            splitConfig = splitReset.copy(resetRenamePerFolder = false)
        )
        assertEquals(listOf("1.mp4", "2.mp4", "3.mp4", "4.mp4"), continuousPreview.map { it.targetName })
    }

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
        assertEquals("ForgeGridDemoClip2026", RenameEngine.sanitizeFileName("ForgeGrid:Demo/Clip*2026?\"|"))
        assertEquals("ForgeGrid_ভিডিও", RenameEngine.sanitizeFileName("ForgeGrid_ভিডিও"))
    }

    @Test
    fun `magic byte check rejects fake html disguised as mp4`() {
        val temp = File.createTempFile("cliptag_fake_", ".mp4")
        try {
            temp.writeText("<html><body>not a real video file</body></html>")
            val result = Mp4MetadataEditor.editFileInPlaceForTest(
                temp,
                VideoMetadataInput(title = "Should Skip")
            )
            assertTrue(result is Mp4EditResult.NeedsFallback)
            assertTrue((result as Mp4EditResult.NeedsFallback).reason.contains("Not valid MP4/MOV"))
        } finally {
            temp.delete()
        }
    }

    @Test
    fun `sqlite checkpoint handles 3120 items and tracks resume counts`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = CheckpointDatabase(context)
        try {
            val jobId = "test-job-3120"
            val items = (0 until 3120).map { i ->
                CheckpointDatabase.CheckpointItemRow(
                    jobId = jobId,
                    seqIndex = i,
                    videoId = "v$i",
                    uriString = "content://test/v$i",
                    documentId = "doc$i",
                    parentDocumentId = "root",
                    originalName = "VID_$i.mp4",
                    currentName = "VID_$i.mp4",
                    sizeBytes = 2048L,
                    mimeType = "video/mp4",
                    splitEnabled = true,
                    renameEnabled = false,
                    metadataEnabled = false,
                    targetFolderName = "ForgeGrid_Folder_${(i / 100 + 1).toString().padStart(2, '0')}",
                    targetFileName = null,
                    status = if (i < 120) ItemStatus.DONE else ItemStatus.PENDING,
                    detailMessage = "",
                    didMove = i < 120,
                    didRename = false,
                    didUpdateMeta = false,
                    metaSkipped = false
                )
            }
            db.createJob(
                CheckpointDatabase.JobConfigPayload(
                    jobId = jobId,
                    folderTreeUriString = "content://tree/root",
                    folderLabel = "ForgeGrid Clips",
                    status = JobRunStatus.PAUSED,
                    totalCount = 3120,
                    splitConfigJson = CheckpointDatabase.Codecs.encodeSplit(SplitConfig()),
                    renameConfigJson = CheckpointDatabase.Codecs.encodeRename(RenameConfig()),
                    batchMetaJson = CheckpointDatabase.Codecs.encodeMetadata(VideoMetadataInput()),
                    perVideoMetaJson = "{}",
                    perVideoMode = false,
                    createdAtMs = 1L,
                    updatedAtMs = 2L
                ),
                items
            )
            val summary = db.getUnfinishedJobSummary()
            assertNotNull(summary)
            assertEquals(3120, summary?.totalCount)
            assertEquals(120, summary?.completedCount)
            assertEquals(3000, summary?.pendingCount)
        } finally {
            db.clearAll()
            db.close()
        }
    }

    @Test
    fun `mp4 leading moov growing uses append and free fast scrub by default and full zero with deep scrub`() {
        val tempFast = File.createTempFile("cliptag_test_fast_", ".mp4")
        val tempDeep = File.createTempFile("cliptag_test_deep_", ".mp4")
        try {
            val ftyp = Mp4Atoms.buildBox("ftyp", "isom\u0000\u0000\u0002\u0000isom".toByteArray(StandardCharsets.ISO_8859_1))
            val mvhd = Mp4Atoms.buildBox("mvhd", ByteArray(24) { 0x11 })
            val secretBytes = "SECRET_CAMERA_TAG_12345".toByteArray(StandardCharsets.UTF_8)
            val udta = Mp4Atoms.buildBox("udta", secretBytes)
            val moov = Mp4Atoms.buildContainerBox("moov", listOf(mvhd, udta))
            val mdatPayload = ByteArray(2048) { 0x55 }
            val mdatHeader = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).apply {
                putInt(0)
                put("mdat".toByteArray(StandardCharsets.ISO_8859_1))
            }.array()
            val mdatOffsetBefore = (ftyp.size + moov.size).toLong()
            val initialBytes = ftyp + moov + mdatHeader + mdatPayload

            tempFast.writeBytes(initialBytes)
            tempDeep.writeBytes(initialBytes)

            val meta = VideoMetadataInput(
                title = "ForgeGrid FastStart Video",
                artist = "ForgeGrid",
                album = "ForgeGrid Series 2026",
                description = "Zero copy append and free verification payload",
                stripSourceMetadata = true
            )

            // 1. Fast Metadata Mode (default): zeroes sensitive `udta`, leaves `mvhd` bytes untouched
            val fastResult = Mp4MetadataEditor.editFileInPlaceForTest(tempFast, meta, deepBinaryScrub = false)
            assertTrue("Expected Success, got $fastResult", fastResult is Mp4EditResult.Success)
            assertTrue((fastResult as Mp4EditResult.Success).strategy.contains("fast"))

            RandomAccessFile(tempFast, "r").use { raf ->
                assertTrue(Mp4Atoms.verifyContainerIntegrity(raf.channel))
                val boxes = Mp4Atoms.parseTopLevelBoxes(raf.channel)
                assertEquals(listOf("ftyp", "free", "mdat", "moov"), boxes.map { it.type })
                val mdatAfter = boxes.first { it.type == "mdat" }
                assertEquals(mdatOffsetBefore, mdatAfter.offset)
                assertFalse("EOF mdat size must be finalized", mdatAfter.isExtendedToEof)

                val oldFree = boxes[1]
                val rawBuf = ByteBuffer.allocate(oldFree.payloadSize.toInt())
                Mp4Atoms.readFullyAt(raf.channel, rawBuf, oldFree.payloadOffset)
                val oldText = String(rawBuf.array(), StandardCharsets.ISO_8859_1)
                assertFalse("Sensitive udta must be zeroed in fast mode", oldText.contains("SECRET_CAMERA_TAG_12345"))
                assertTrue("Non-sensitive mvhd bytes stay untouched in fast mode", rawBuf.array().any { it == 0x11.toByte() })
            }

            // 2. Deep binary scrub mode: zeroes entire dead moov payload
            val deepResult = Mp4MetadataEditor.editFileInPlaceForTest(tempDeep, meta, deepBinaryScrub = true)
            assertTrue("Expected Success, got $deepResult", deepResult is Mp4EditResult.Success)
            assertTrue((deepResult as Mp4EditResult.Success).strategy.contains("deep"))

            RandomAccessFile(tempDeep, "r").use { raf ->
                assertTrue(Mp4Atoms.verifyContainerIntegrity(raf.channel))
                val boxes = Mp4Atoms.parseTopLevelBoxes(raf.channel)
                val oldFree = boxes[1]
                val zeroCheck = ByteBuffer.allocate(oldFree.payloadSize.toInt())
                Mp4Atoms.readFullyAt(raf.channel, zeroCheck, oldFree.payloadOffset)
                assertTrue("Entire dead moov must be zeroed in deep scrub mode", zeroCheck.array().all { it == 0.toByte() })
            }
        } finally {
            tempFast.delete()
            tempDeep.delete()
        }
    }

    @Test
    fun `fat32 4gb limit guard triggers only for removable drives at or above boundary`() {
        val boundary = com.forgegrid.cliptag.engine.processor.BatchProcessor.FAT32_MAX_FILE_BYTES
        assertFalse(com.forgegrid.cliptag.engine.processor.BatchProcessor.isFat32Oversize(boundary - 1L, true))
        assertTrue(com.forgegrid.cliptag.engine.processor.BatchProcessor.isFat32Oversize(boundary, true))
        assertTrue(com.forgegrid.cliptag.engine.processor.BatchProcessor.isFat32Oversize(boundary + 1024L, true))
        assertFalse(com.forgegrid.cliptag.engine.processor.BatchProcessor.isFat32Oversize(boundary + 1024L, false))
    }

    @Test
    fun `fast integrity check rejects truncated file`() {
        val temp = File.createTempFile("cliptag_trunc_", ".mp4")
        try {
            val ftyp = Mp4Atoms.buildBox("ftyp", "isom\u0000\u0000\u0002\u0000isom".toByteArray(StandardCharsets.ISO_8859_1))
            val mdatHeader = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).apply {
                putInt(5000) // declares 5000 bytes but file is truncated!
                put("mdat".toByteArray(StandardCharsets.ISO_8859_1))
            }.array()
            temp.writeBytes(ftyp + mdatHeader + ByteArray(64))
            RandomAccessFile(temp, "r").use { raf ->
                assertFalse(Mp4Atoms.verifyContainerIntegrity(raf.channel))
            }
        } finally {
            temp.delete()
        }
    }
}
