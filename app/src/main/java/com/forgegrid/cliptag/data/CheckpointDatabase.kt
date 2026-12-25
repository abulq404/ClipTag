package com.forgegrid.cliptag.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import org.json.JSONObject

/**
 * Zero-dependency SQLite checkpoint database built on Android's native SQLiteOpenHelper.
 * Safely stores 3,000+ queued job items with per-item status (`PENDING`, `DONE`, `SKIPPED`, `FAILED`)
 * so paused, cancelled, or OS-killed jobs resume seamlessly from the exact next pending item!
 */
class CheckpointDatabase(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    companion object {
        private const val DB_NAME = "cliptag_checkpoints.db"
        private const val DB_VERSION = 2

        private const val TABLE_JOBS = "jobs"
        private const val TABLE_ITEMS = "job_items"
    }

    data class JobConfigPayload(
        val jobId: String,
        val folderTreeUriString: String,
        val destTreeUriString: String = "",
        val folderLabel: String,
        val status: JobRunStatus,
        val totalCount: Int,
        val splitConfigJson: String,
        val renameConfigJson: String,
        val batchMetaJson: String,
        val perVideoMetaJson: String,
        val perVideoMode: Boolean,
        val deepBinaryScrub: Boolean = false,
        val createdAtMs: Long,
        val updatedAtMs: Long
    )

    data class CheckpointItemRow(
        val jobId: String,
        val seqIndex: Int,
        val videoId: String,
        val uriString: String,
        val documentId: String,
        val parentDocumentId: String,
        val originalName: String,
        val currentName: String,
        val sizeBytes: Long,
        val mimeType: String,
        val splitEnabled: Boolean,
        val renameEnabled: Boolean,
        val metadataEnabled: Boolean,
        val targetFolderName: String?,
        val targetFileName: String?,
        val status: ItemStatus,
        val detailMessage: String,
        val didMove: Boolean,
        val didRename: Boolean,
        val didUpdateMeta: Boolean,
        val metaSkipped: Boolean
    )

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_JOBS (
                job_id TEXT PRIMARY KEY,
                folder_tree_uri TEXT NOT NULL,
                dest_tree_uri TEXT NOT NULL DEFAULT '',
                folder_label TEXT NOT NULL,
                status TEXT NOT NULL,
                total_count INTEGER NOT NULL,
                split_config_json TEXT NOT NULL,
                rename_config_json TEXT NOT NULL,
                batch_meta_json TEXT NOT NULL,
                per_video_meta_json TEXT NOT NULL,
                per_video_mode INTEGER NOT NULL,
                deep_binary_scrub INTEGER NOT NULL DEFAULT 0,
                created_at_ms INTEGER NOT NULL,
                updated_at_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE $TABLE_ITEMS (
                job_id TEXT NOT NULL,
                seq_index INTEGER NOT NULL,
                video_id TEXT NOT NULL,
                uri_string TEXT NOT NULL,
                document_id TEXT NOT NULL,
                parent_document_id TEXT NOT NULL,
                original_name TEXT NOT NULL,
                current_name TEXT NOT NULL,
                size_bytes INTEGER NOT NULL,
                mime_type TEXT NOT NULL,
                split_enabled INTEGER NOT NULL,
                rename_enabled INTEGER NOT NULL,
                metadata_enabled INTEGER NOT NULL,
                target_folder_name TEXT,
                target_file_name TEXT,
                status TEXT NOT NULL,
                detail_message TEXT NOT NULL,
                did_move INTEGER NOT NULL DEFAULT 0,
                did_rename INTEGER NOT NULL DEFAULT 0,
                did_update_meta INTEGER NOT NULL DEFAULT 0,
                meta_skipped INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (job_id, seq_index)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_items_job_status ON $TABLE_ITEMS(job_id, status)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            try {
                db.execSQL("ALTER TABLE $TABLE_JOBS ADD COLUMN dest_tree_uri TEXT NOT NULL DEFAULT ''")
            } catch (_: Exception) {
            }
            try {
                db.execSQL("ALTER TABLE $TABLE_JOBS ADD COLUMN deep_binary_scrub INTEGER NOT NULL DEFAULT 0")
            } catch (_: Exception) {
            }
        } else {
            db.execSQL("DROP TABLE IF EXISTS $TABLE_ITEMS")
            db.execSQL("DROP TABLE IF EXISTS $TABLE_JOBS")
            onCreate(db)
        }
    }

    fun createJob(job: JobConfigPayload, items: List<CheckpointItemRow>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            // Keep only the newest active checkpoint job to keep storage tiny
            db.delete(TABLE_ITEMS, null, null)
            db.delete(TABLE_JOBS, null, null)

            val jv = ContentValues().apply {
                put("job_id", job.jobId)
                put("folder_tree_uri", job.folderTreeUriString)
                put("dest_tree_uri", job.destTreeUriString)
                put("folder_label", job.folderLabel)
                put("status", job.status.name)
                put("total_count", job.totalCount)
                put("split_config_json", job.splitConfigJson)
                put("rename_config_json", job.renameConfigJson)
                put("batch_meta_json", job.batchMetaJson)
                put("per_video_meta_json", job.perVideoMetaJson)
                put("per_video_mode", if (job.perVideoMode) 1 else 0)
                put("deep_binary_scrub", if (job.deepBinaryScrub) 1 else 0)
                put("created_at_ms", job.createdAtMs)
                put("updated_at_ms", job.updatedAtMs)
            }
            db.insertOrThrow(TABLE_JOBS, null, jv)

            val stmt = db.compileStatement(
                """
                INSERT INTO $TABLE_ITEMS (
                    job_id, seq_index, video_id, uri_string, document_id, parent_document_id,
                    original_name, current_name, size_bytes, mime_type,
                    split_enabled, rename_enabled, metadata_enabled,
                    target_folder_name, target_file_name,
                    status, detail_message, did_move, did_rename, did_update_meta, meta_skipped
                ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """.trimIndent()
            )
            for (item in items) {
                stmt.clearBindings()
                stmt.bindString(1, item.jobId)
                stmt.bindLong(2, item.seqIndex.toLong())
                stmt.bindString(3, item.videoId)
                stmt.bindString(4, item.uriString)
                stmt.bindString(5, item.documentId)
                stmt.bindString(6, item.parentDocumentId)
                stmt.bindString(7, item.originalName)
                stmt.bindString(8, item.currentName)
                stmt.bindLong(9, item.sizeBytes)
                stmt.bindString(10, item.mimeType)
                stmt.bindLong(11, if (item.splitEnabled) 1L else 0L)
                stmt.bindLong(12, if (item.renameEnabled) 1L else 0L)
                stmt.bindLong(13, if (item.metadataEnabled) 1L else 0L)
                if (item.targetFolderName != null) stmt.bindString(14, item.targetFolderName) else stmt.bindNull(14)
                if (item.targetFileName != null) stmt.bindString(15, item.targetFileName) else stmt.bindNull(15)
                stmt.bindString(16, item.status.name)
                stmt.bindString(17, item.detailMessage)
                stmt.bindLong(18, if (item.didMove) 1L else 0L)
                stmt.bindLong(19, if (item.didRename) 1L else 0L)
                stmt.bindLong(20, if (item.didUpdateMeta) 1L else 0L)
                stmt.bindLong(21, if (item.metaSkipped) 1L else 0L)
                stmt.executeInsert()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun updateItemState(
        jobId: String,
        seqIndex: Int,
        newUri: Uri,
        newDocId: String,
        newParentDocId: String,
        currentName: String,
        status: ItemStatus,
        detailMessage: String,
        didMove: Boolean,
        didRename: Boolean,
        didUpdateMeta: Boolean,
        metaSkipped: Boolean
    ) {
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("uri_string", newUri.toString())
            put("document_id", newDocId)
            put("parent_document_id", newParentDocId)
            put("current_name", currentName)
            put("status", status.name)
            put("detail_message", detailMessage)
            put("did_move", if (didMove) 1 else 0)
            put("did_rename", if (didRename) 1 else 0)
            put("did_update_meta", if (didUpdateMeta) 1 else 0)
            put("meta_skipped", if (metaSkipped) 1 else 0)
        }
        db.update(
            TABLE_ITEMS,
            cv,
            "job_id = ? AND seq_index = ?",
            arrayOf(jobId, seqIndex.toString())
        )
    }

    fun updateJobStatus(jobId: String, status: JobRunStatus) {
        val cv = ContentValues().apply {
            put("status", status.name)
            put("updated_at_ms", System.currentTimeMillis())
        }
        writableDatabase.update(TABLE_JOBS, cv, "job_id = ?", arrayOf(jobId))
    }

    fun loadJob(jobId: String): JobConfigPayload? {
        readableDatabase.query(
            TABLE_JOBS,
            null,
            "job_id = ?",
            arrayOf(jobId),
            null,
            null,
            null
        ).use { c ->
            if (!c.moveToFirst()) return null
            val destIdx = c.getColumnIndex("dest_tree_uri")
            val scrubIdx = c.getColumnIndex("deep_binary_scrub")
            return JobConfigPayload(
                jobId = c.getString(c.getColumnIndexOrThrow("job_id")),
                folderTreeUriString = c.getString(c.getColumnIndexOrThrow("folder_tree_uri")),
                destTreeUriString = if (destIdx >= 0) c.getString(destIdx).orEmpty() else "",
                folderLabel = c.getString(c.getColumnIndexOrThrow("folder_label")),
                status = JobRunStatus.entries.firstOrNull {
                    it.name == c.getString(c.getColumnIndexOrThrow("status"))
                } ?: JobRunStatus.PAUSED,
                totalCount = c.getInt(c.getColumnIndexOrThrow("total_count")),
                splitConfigJson = c.getString(c.getColumnIndexOrThrow("split_config_json")),
                renameConfigJson = c.getString(c.getColumnIndexOrThrow("rename_config_json")),
                batchMetaJson = c.getString(c.getColumnIndexOrThrow("batch_meta_json")),
                perVideoMetaJson = c.getString(c.getColumnIndexOrThrow("per_video_meta_json")),
                perVideoMode = c.getInt(c.getColumnIndexOrThrow("per_video_mode")) == 1,
                deepBinaryScrub = scrubIdx >= 0 && c.getInt(scrubIdx) == 1,
                createdAtMs = c.getLong(c.getColumnIndexOrThrow("created_at_ms")),
                updatedAtMs = c.getLong(c.getColumnIndexOrThrow("updated_at_ms"))
            )
        }
    }

    fun getUnfinishedJobSummary(): UnfinishedJobSummary? {
        val db = readableDatabase
        db.query(
            TABLE_JOBS,
            arrayOf("job_id", "folder_label", "status", "total_count", "updated_at_ms"),
            "status != ?",
            arrayOf(JobRunStatus.FINISHED.name),
            null,
            null,
            "updated_at_ms DESC",
            "1"
        ).use { c ->
            if (!c.moveToFirst()) return null
            val jobId = c.getString(0)
            val label = c.getString(1)
            val status = JobRunStatus.entries.firstOrNull { it.name == c.getString(2) } ?: JobRunStatus.PAUSED
            val total = c.getInt(3)
            val updated = c.getLong(4)

            var pending = 0
            db.rawQuery(
                "SELECT COUNT(*) FROM $TABLE_ITEMS WHERE job_id = ? AND status IN (?, ?)",
                arrayOf(jobId, ItemStatus.PENDING.name, ItemStatus.WORKING.name)
            ).use { cc ->
                if (cc.moveToFirst()) pending = cc.getInt(0)
            }
            if (pending <= 0) return null
            return UnfinishedJobSummary(
                jobId = jobId,
                folderLabel = label,
                totalCount = total,
                completedCount = (total - pending).coerceAtLeast(0),
                pendingCount = pending,
                status = status,
                updatedAtMs = updated
            )
        }
    }

    fun loadItems(jobId: String): List<CheckpointItemRow> {
        val out = mutableListOf<CheckpointItemRow>()
        readableDatabase.query(
            TABLE_ITEMS,
            null,
            "job_id = ?",
            arrayOf(jobId),
            null,
            null,
            "seq_index ASC"
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    CheckpointItemRow(
                        jobId = c.getString(c.getColumnIndexOrThrow("job_id")),
                        seqIndex = c.getInt(c.getColumnIndexOrThrow("seq_index")),
                        videoId = c.getString(c.getColumnIndexOrThrow("video_id")),
                        uriString = c.getString(c.getColumnIndexOrThrow("uri_string")),
                        documentId = c.getString(c.getColumnIndexOrThrow("document_id")),
                        parentDocumentId = c.getString(c.getColumnIndexOrThrow("parent_document_id")),
                        originalName = c.getString(c.getColumnIndexOrThrow("original_name")),
                        currentName = c.getString(c.getColumnIndexOrThrow("current_name")),
                        sizeBytes = c.getLong(c.getColumnIndexOrThrow("size_bytes")),
                        mimeType = c.getString(c.getColumnIndexOrThrow("mime_type")),
                        splitEnabled = c.getInt(c.getColumnIndexOrThrow("split_enabled")) == 1,
                        renameEnabled = c.getInt(c.getColumnIndexOrThrow("rename_enabled")) == 1,
                        metadataEnabled = c.getInt(c.getColumnIndexOrThrow("metadata_enabled")) == 1,
                        targetFolderName = c.getString(c.getColumnIndexOrThrow("target_folder_name")),
                        targetFileName = c.getString(c.getColumnIndexOrThrow("target_file_name")),
                        status = ItemStatus.entries.firstOrNull {
                            it.name == c.getString(c.getColumnIndexOrThrow("status"))
                        } ?: ItemStatus.PENDING,
                        detailMessage = c.getString(c.getColumnIndexOrThrow("detail_message")),
                        didMove = c.getInt(c.getColumnIndexOrThrow("did_move")) == 1,
                        didRename = c.getInt(c.getColumnIndexOrThrow("did_rename")) == 1,
                        didUpdateMeta = c.getInt(c.getColumnIndexOrThrow("did_update_meta")) == 1,
                        metaSkipped = c.getInt(c.getColumnIndexOrThrow("meta_skipped")) == 1
                    )
                )
            }
        }
        return out
    }

    fun clearCheckpoint(jobId: String) {
        val db = writableDatabase
        db.delete(TABLE_ITEMS, "job_id = ?", arrayOf(jobId))
        db.delete(TABLE_JOBS, "job_id = ?", arrayOf(jobId))
    }

    fun clearAll() {
        val db = writableDatabase
        db.delete(TABLE_ITEMS, null, null)
        db.delete(TABLE_JOBS, null, null)
    }

    // Compact JSON codecs for small config objects only (never for 3,000 items!)
    object Codecs {
        fun encodeMetadata(m: VideoMetadataInput): String = JSONObject().apply {
            put("title", m.title)
            put("artist", m.artist)
            put("album", m.album)
            put("genre", m.genre)
            put("date", m.date)
            put("comment", m.comment)
            put("copyright", m.copyright)
            put("encoder", m.encoder)
            put("description", m.description)
            put("keywords", m.keywords)
            put("stripSourceMetadata", m.stripSourceMetadata)
            put("resetTimestamps", m.resetTimestamps)
        }.toString()

        fun decodeMetadata(json: String): VideoMetadataInput = try {
            val o = JSONObject(json)
            VideoMetadataInput(
                title = o.optString("title"),
                artist = o.optString("artist"),
                album = o.optString("album"),
                genre = o.optString("genre"),
                date = o.optString("date"),
                comment = o.optString("comment"),
                copyright = o.optString("copyright"),
                encoder = o.optString("encoder"),
                description = o.optString("description"),
                keywords = o.optString("keywords"),
                stripSourceMetadata = o.optBoolean("stripSourceMetadata", true),
                resetTimestamps = o.optBoolean("resetTimestamps", false)
            )
        } catch (_: Exception) {
            VideoMetadataInput()
        }

        fun encodeSplit(s: SplitConfig): String = JSONObject().apply {
            put("filesPerFolder", s.filesPerFolder)
            put("folderBaseName", s.folderBaseName)
            put("folderStartNumberText", s.folderStartNumberText)
            put("folderSeparator", s.folderSeparator.name)
            put("resetRenamePerFolder", s.resetRenamePerFolder)
            put("reuseExistingFolders", s.reuseExistingFolders)
        }.toString()

        fun decodeSplit(json: String): SplitConfig = try {
            val o = JSONObject(json)
            val sepName = o.optString("folderSeparator", SeparatorOption.UNDERSCORE.name)
            SplitConfig(
                filesPerFolder = o.optInt("filesPerFolder", 100).coerceAtLeast(1),
                folderBaseName = o.optString("folderBaseName"),
                folderStartNumberText = o.optString("folderStartNumberText", "01"),
                folderSeparator = SeparatorOption.entries.firstOrNull { it.name == sepName } ?: SeparatorOption.UNDERSCORE,
                resetRenamePerFolder = o.optBoolean("resetRenamePerFolder", true),
                reuseExistingFolders = o.optBoolean("reuseExistingFolders", true)
            )
        } catch (_: Exception) {
            SplitConfig()
        }

        fun encodeRename(r: RenameConfig): String = JSONObject().apply {
            put("baseName", r.baseName)
            put("startNumberText", r.startNumberText)
            put("separator", r.separator.name)
            put("syncTitleWithFilename", r.syncTitleWithFilename)
        }.toString()

        fun decodeRename(json: String): RenameConfig = try {
            val o = JSONObject(json)
            val sepName = o.optString("separator", SeparatorOption.UNDERSCORE.name)
            RenameConfig(
                baseName = o.optString("baseName"),
                startNumberText = o.optString("startNumberText", "001"),
                separator = SeparatorOption.entries.firstOrNull { it.name == sepName } ?: SeparatorOption.UNDERSCORE,
                syncTitleWithFilename = o.optBoolean("syncTitleWithFilename", false)
            )
        } catch (_: Exception) {
            RenameConfig()
        }

        fun encodePerVideoMeta(map: Map<String, VideoMetadataInput>): String {
            val o = JSONObject()
            map.forEach { (k, v) -> o.put(k, encodeMetadata(v)) }
            return o.toString()
        }

        fun decodePerVideoMeta(json: String): Map<String, VideoMetadataInput> = try {
            val o = JSONObject(json)
            val res = mutableMapOf<String, VideoMetadataInput>()
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                res[k] = decodeMetadata(o.optString(k))
            }
            res
        } catch (_: Exception) {
            emptyMap()
        }
    }
}
