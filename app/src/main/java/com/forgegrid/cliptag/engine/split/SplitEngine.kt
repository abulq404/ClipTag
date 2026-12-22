package com.forgegrid.cliptag.engine.split

import com.forgegrid.cliptag.data.SplitConfig
import com.forgegrid.cliptag.data.SplitFolderRange
import com.forgegrid.cliptag.data.SplitPreviewSummary
import com.forgegrid.cliptag.engine.rename.RenameEngine

/**
 * Pure Kotlin Auto Folder Split planner.
 * Computes deterministic folder names, zero-padded numbering, and live split previews.
 */
object SplitEngine {

    fun buildFolderName(config: SplitConfig, folderZeroBasedIndex: Int): String {
        val startNum = RenameEngine.parseStartNumber(config.folderStartNumberText)
        val padWidth = RenameEngine.detectPaddingWidth(config.folderStartNumberText)
        val numberStr = (startNum + folderZeroBasedIndex).toString().padStart(padWidth, '0')
        val cleanBase = RenameEngine.sanitizeFileName(config.folderBaseName)
        return if (cleanBase.isEmpty()) {
            numberStr
        } else {
            "$cleanBase${config.folderSeparator.value}$numberStr"
        }
    }

    fun folderIndexForItem(itemZeroBasedIndex: Int, filesPerFolder: Int): Int {
        val perFolder = filesPerFolder.coerceAtLeast(1)
        return itemZeroBasedIndex / perFolder
    }

    fun indexInsideFolder(itemZeroBasedIndex: Int, filesPerFolder: Int): Int {
        val perFolder = filesPerFolder.coerceAtLeast(1)
        return itemZeroBasedIndex % perFolder
    }

    fun buildPreview(totalFiles: Int, config: SplitConfig): SplitPreviewSummary {
        val perFolder = config.filesPerFolder.coerceAtLeast(1)
        if (totalFiles <= 0) {
            return SplitPreviewSummary(
                totalFiles = 0,
                filesPerFolder = perFolder,
                folderCount = 0
            )
        }
        val folderCount = (totalFiles + perFolder - 1) / perFolder
        fun rangeAt(fIdx: Int): SplitFolderRange {
            val start = fIdx * perFolder + 1
            val end = minOf((fIdx + 1) * perFolder, totalFiles)
            return SplitFolderRange(
                folderIndex = fIdx,
                folderName = buildFolderName(config, fIdx),
                startPosition = start,
                endPosition = end
            )
        }

        val first = rangeAt(0)
        val last = rangeAt(folderCount - 1)
        val previewList = mutableListOf<SplitFolderRange>()
        val headCount = minOf(folderCount, 3)
        for (i in 0 until headCount) {
            previewList.add(rangeAt(i))
        }
        if (folderCount > headCount) {
            previewList.add(last)
        }

        return SplitPreviewSummary(
            totalFiles = totalFiles,
            filesPerFolder = perFolder,
            folderCount = folderCount,
            firstRange = first,
            lastRange = last,
            previewRanges = previewList
        )
    }
}
