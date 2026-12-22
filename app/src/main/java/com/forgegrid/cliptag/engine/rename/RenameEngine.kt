package com.forgegrid.cliptag.engine.rename

import com.forgegrid.cliptag.data.RenameConfig
import com.forgegrid.cliptag.data.RenamePreviewItem
import com.forgegrid.cliptag.data.VideoItem

/**
 * Pure Kotlin filename sanitizer and collision-safe batch rename planner.
 * Preserves Unicode letters, spaces, and numerals while removing illegal Android/FAT chars.
 */
object RenameEngine {

    private val ILLEGAL_CHARS_REGEX = Regex("[/\\\\:*?\"<>|\\u0000-\\u001F\\u007F]")

    fun sanitizeFileName(raw: String): String {
        val cleaned = raw
            .replace(ILLEGAL_CHARS_REGEX, "")
            .trim()
            .trimEnd('.')
        return cleaned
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
     * Generates deterministic, collision-safe rename targets for videos where `renameEnabled == true`.
     * Existing untouched filenames inside `existingFolderNames` are avoided automatically using `(1)`.
     */
    fun buildPreview(
        videos: List<VideoItem>,
        config: RenameConfig,
        existingFolderNames: Set<String> = emptySet()
    ): List<RenamePreviewItem> {
        val toRename = videos.filter { it.isSelected && it.renameEnabled }
        if (toRename.isEmpty()) return emptyList()

        val renameIds = toRename.map { it.id }.toSet()
        // Names occupied by unselected / non-renamed videos in the same batch cannot be overwritten
        val reservedLower = mutableSetOf<String>()
        existingFolderNames.forEach { reservedLower.add(it.lowercase()) }
        videos.filter { it.id !in renameIds }.forEach {
            reservedLower.add(it.displayName.lowercase())
        }

        val sanitizedBase = sanitizeFileName(config.baseName)
        val startNum = parseStartNumber(config.startNumberText)
        val padWidth = detectPaddingWidth(config.startNumberText)
        val sep = config.separator.value

        val results = mutableListOf<RenamePreviewItem>()
        val claimedLower = mutableSetOf<String>()
        claimedLower.addAll(reservedLower)

        toRename.forEachIndexed { index, item ->
            val numberStr = (startNum + index).toString().padStart(padWidth, '0')
            val extPart = if (item.extension.isNotEmpty()) ".${item.extension}" else ""

            val stem = if (sanitizedBase.isEmpty()) {
                // Blank base name produces pure numbers like 1.mp4, 001.mp4
                numberStr
            } else {
                "$sanitizedBase$sep$numberStr"
            }

            var candidate = "$stem$extPart"
            var adjusted = false

            // Allow renaming a file to its own exact existing name without suffix
            val isSameAsOwn = candidate.equals(item.displayName, ignoreCase = true)
            if (!isSameAsOwn && claimedLower.contains(candidate.lowercase())) {
                // Check whether collision is only with another video being renamed out of that slot
                val occupiedByStatic = reservedLower.contains(candidate.lowercase())
                val occupiedByEarlierTarget = results.any { it.targetName.equals(candidate, ignoreCase = true) }
                if (occupiedByStatic || occupiedByEarlierTarget) {
                    var suffix = 1
                    while (claimedLower.contains("$stem ($suffix)$extPart".lowercase())) {
                        suffix++
                    }
                    candidate = "$stem ($suffix)$extPart"
                    adjusted = true
                }
            }

            claimedLower.add(candidate.lowercase())
            results.add(
                RenamePreviewItem(
                    videoId = item.id,
                    originalName = item.displayName,
                    targetName = candidate,
                    hasCollisionAdjustment = adjusted
                )
            )
        }
        return results
    }
}
