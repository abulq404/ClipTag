package com.forgegrid.cliptag.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Lightweight, zero-dependency local JSON store for real saved batch job history.
 * Never seeds fake permanent history rows.
 */
class HistoryStore(context: Context) {

    private val file = File(context.filesDir, "cliptag_history.json")
    private val maxRecords = 100

    fun loadAll(): List<JobHistoryRecord> {
        if (!file.exists()) return emptyList()
        return try {
            val text = file.readText()
            if (text.isBlank()) return emptyList()
            val array = JSONArray(text)
            val list = mutableListOf<JobHistoryRecord>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val undoArr = obj.optJSONArray("undoEntries") ?: JSONArray()
                val undoList = mutableListOf<RenameUndoEntry>()
                for (j in 0 until undoArr.length()) {
                    val u = undoArr.getJSONObject(j)
                    undoList.add(
                        RenameUndoEntry(
                            uriString = u.optString("uriString"),
                            currentName = u.optString("currentName"),
                            previousName = u.optString("previousName")
                        )
                    )
                }
                list.add(
                    JobHistoryRecord(
                        id = obj.optString("id"),
                        title = obj.optString("title"),
                        timestampMs = obj.optLong("timestampMs"),
                        totalCount = obj.optInt("totalCount"),
                        movedCount = obj.optInt("movedCount", 0),
                        foldersCreatedCount = obj.optInt("foldersCreatedCount", 0),
                        renamedCount = obj.optInt("renamedCount"),
                        metadataUpdatedCount = obj.optInt("metadataUpdatedCount"),
                        skippedCount = obj.optInt("skippedCount"),
                        failedCount = obj.optInt("failedCount"),
                        folderLabel = obj.optString("folderLabel"),
                        swatchIndex = obj.optInt("swatchIndex"),
                        undoEntries = undoList,
                        undone = obj.optBoolean("undone", false)
                    )
                )
            }
            list.sortedByDescending { it.timestampMs }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveAll(records: List<JobHistoryRecord>) {
        try {
            val trimmed = records.sortedByDescending { it.timestampMs }.take(maxRecords)
            val array = JSONArray()
            for (r in trimmed) {
                val obj = JSONObject()
                obj.put("id", r.id)
                obj.put("title", r.title)
                obj.put("timestampMs", r.timestampMs)
                obj.put("totalCount", r.totalCount)
                obj.put("movedCount", r.movedCount)
                obj.put("foldersCreatedCount", r.foldersCreatedCount)
                obj.put("renamedCount", r.renamedCount)
                obj.put("metadataUpdatedCount", r.metadataUpdatedCount)
                obj.put("skippedCount", r.skippedCount)
                obj.put("failedCount", r.failedCount)
                obj.put("folderLabel", r.folderLabel)
                obj.put("swatchIndex", r.swatchIndex)
                obj.put("undone", r.undone)
                val undoArr = JSONArray()
                for (u in r.undoEntries.take(500)) {
                    val uObj = JSONObject()
                    uObj.put("uriString", u.uriString)
                    uObj.put("currentName", u.currentName)
                    uObj.put("previousName", u.previousName)
                    undoArr.put(uObj)
                }
                obj.put("undoEntries", undoArr)
                array.put(obj)
            }
            val tmp = File(file.parentFile, "cliptag_history.json.tmp")
            tmp.writeText(array.toString())
            if (!tmp.renameTo(file)) {
                file.writeText(array.toString())
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }

    fun clear() {
        try {
            if (file.exists()) file.delete()
        } catch (_: Exception) {
        }
    }
}
