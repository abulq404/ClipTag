package com.forgegrid.cliptag.engine.rename

import com.forgegrid.cliptag.data.RenameConfig
import com.forgegrid.cliptag.data.RenamePreviewItem
import com.forgegrid.cliptag.data.SplitConfig
import com.forgegrid.cliptag.data.VideoItem
import com.forgegrid.cliptag.engine.split.SplitEngine

/**
 * Pure Kotlin filename sanitizer and O(N) collision-safe batch rename planner.
 * Preserves Unicode letters, spaces, and numerals while removing illegal Android/FAT chars.
 * Supports combined Split + Rename with per-folder reset numbering or continuous numbering.
 */
object RenameEngine {

    private val ILLEGAL_CHARS_REGEX = Regex("[/\\\\:*?\"<>|\\u0000-\\u001F\\u007F]")

    fun sanitizeFileName(raw: String): String {
        return raw
            .replace(ILLEGAL_CHARS_REGEX, "")
            .trim()
            .trimEnd('.')
    }

    fun detectPaddingWidth(startNumberText: String): Int {
        val digits = startNumberText.trim().filter { it.isDigit() }
        return when {
            digits.isEmpty() -> 1
            digits.startsWith("0") -> digits.length.coerceIn(1, 6)
            else -> 1
        }
    }

    fun parseStartNumber(startNumberText: String): Int {
        val digits = startNumberText.trim().filter { it.isDigit() }
        return digits.toIntOrNull()?.coerceAtLeast(0) ?: 1
    }

    /**
     * Generates deterministic, O(N) collision-safe rename targets for videos where `renameEnabled == true`.
     * Existing untouched filenames inside `existingFolderNames` are avoided automatically using `(1)`.
     */
    fun buildPreview(
        videos: List<VideoItem>,
        config: RenameConfig,
        existingFolderNames: Set<String> = emptySet(),
        splitConfig: SplitConfig? = null,
        maxPreviewItems: Int = Int.MAX_VALUE
    ): List<RenamePreviewItem> {
        val selected = videos.filter { it.isSelected }
        val toRename = selected.filter { it.renameEnabled }
        if (toRename.isEmpty()) return emptyList()

        val renameIds = HashSet<String>(toRename.size * 2)
        toRename.forEach { renameIds.add(it.id) }

        val splitActive = splitConfig != null && selected.any { it.splitEnabled }
        val resetPerFolder = splitActive && (splitConfig?.resetRenamePerFolder == true)

        // O(1) collision sets keyed by folder scope (null = source folder)
        val reservedByFolder = HashMap<String?, HashSet<String>>()
        val claimedByFolder = HashMap<String?, HashSet<String>>()
        val rootReserved = HashSet<String>(existingFolderNames.size + selected.size)
        existingFolderNames.forEach { rootReserved.add(it.lowercase()) }
        videos.forEach {
            if (it.id !in renameIds) {
                rootReserved.add(it.displayName.lowercase())
            }
        }
        reservedByFolder[null] = rootReserved
        claimedByFolder[null] = HashSet(rootReserved)

        val sanitizedBase = sanitizeFileName(config.baseName)
        val startNum = parseStartNumber(config.startNumberText)
        val padWidth = detectPaddingWidth(config.startNumberText)
        val sep = config.separator.value

        val results = mutableListOf<RenamePreviewItem>()
        val folderCounters = HashMap<String, Int>()
        var continuousCounter = 0

        selected.forEachIndexed { selIdx, item ->
            if (!item.renameEnabled) return@forEachIndexed
            val targetFolderName = if (splitActive && item.splitEnabled && splitConfig != null) {
                val fIdx = SplitEngine.folderIndexForItem(selIdx, splitConfig.filesPerFolder)
                SplitEngine.buildFolderName(splitConfig, fIdx)
            } else {
                null
            }

            val seqIndex = if (resetPerFolder && targetFolderName != null) {
                val count = folderCounters[targetFolderName] ?: 0
                folderCounters[targetFolderName] = count + 1
                count
            } else {
                val c = continuousCounter
                continuousCounter++
                c
            }

            val numberStr = (startNum + seqIndex).toString().padStart(padWidth, '0')
            val extPart = if (item.extension.isNotEmpty()) ".${item.extension}" else ""
            val stem = if (sanitizedBase.isEmpty()) numberStr else "$sanitizedBase$sep$numberStr"

            var candidate = "$stem$extPart"
            var adjusted = false

            val reserved = reservedByFolder.getOrPut(targetFolderName) { HashSet() }
            val claimed = claimedByFolder.getOrPut(targetFolderName) { HashSet() }

            val isSameAsOwn = targetFolderName == null && candidate.equals(item.displayName, ignoreCase = true)
            if (!isSameAsOwn && claimed.contains(candidate.lowercase())) {
                // Avoid colliding with static untouched names OR previously assigned targets in same scope
                val isStaticCollision = reserved.contains(candidate.lowercase())
                val isTargetCollision = claimed.contains(candidate.lowercase())
                if (isStaticCollision || isTargetCollision) {
                    var suffix = 1
                    while (claimed.contains("$stem ($suffix)$extPart".lowercase())) {
                        suffix++
                    }
                    candidate = "$stem ($suffix)$extPart"
                    adjusted = true
                }
            }

            claimed.add(candidate.lowercase())
            if (results.size < maxPreviewItems) {
                results.add(
                    RenamePreviewItem(
                        videoId = item.id,
                        originalName = item.displayName,
                        targetName = candidate,
                        folderName = targetFolderName,
                        hasCollisionAdjustment = adjusted
                    )
                )
            }
        }
        return results
    }
}
