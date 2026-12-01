package app.lightsmap

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID

/** Raw fix captured at the moment of a tap or a breadcrumb tick. */
data class Fix(
    val lat: Double,
    val lng: Double,
    val accuracy: Float?,
    val speed: Float?,
    val heading: Float?,
    val ts: Long,
)

data class Tag(
    val id: Long,
    val uuid: String,
    val sessionId: Long?,
    val season: Int,
    val ts: Long,
    val lat: Double,
    val lng: Double,
    val accuracy: Float?,
    val speed: Float?,
    val heading: Float?,
    val starred: Boolean,
    val source: String,
)

data class Crumb(val sessionId: Long, val ts: Long, val lat: Double, val lng: Double)

data class Session(
    val id: Long,
    val uuid: String,
    val season: Int,
    val startedAt: Long,
    val endedAt: Long?,
)

/** Rows waiting to be uploaded. */
data class DirtyTag(val tag: Tag, val sessionUuid: String?, val deleted: Boolean, val updatedAt: Long)
data class PendingCrumb(
    val rowId: Long, val sessionUuid: String, val ts: Long, val lat: Double, val lng: Double,
    val accuracy: Float?, val speed: Float?, val heading: Float?,
)

/**
 * Local SQLite store: the phone is the source of truth so tagging works with no signal.
 * Every session and tag carries a UUID so [Sync] can upsert it to Supabase idempotently.
 * `dirty` / `synced` flags track what still needs uploading.
 */
class Db private constructor(context: Context) :
    SQLiteOpenHelper(context, "lightsmap.db", null, 3) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE sessions(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                season INTEGER NOT NULL,
                started_at INTEGER NOT NULL,
                ended_at INTEGER)"""
        )
        db.execSQL(
            """CREATE TABLE breadcrumbs(
                session_id INTEGER NOT NULL,
                ts INTEGER NOT NULL,
                lat REAL NOT NULL, lng REAL NOT NULL,
                accuracy REAL, speed REAL, heading REAL)"""
        )
        db.execSQL("CREATE INDEX idx_crumbs_session ON breadcrumbs(session_id, ts)")
        db.execSQL(
            """CREATE TABLE tags(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                session_id INTEGER,
                season INTEGER NOT NULL,
                ts INTEGER NOT NULL,
                lat REAL NOT NULL, lng REAL NOT NULL,
                accuracy REAL, speed REAL, heading REAL,
                starred INTEGER NOT NULL DEFAULT 0,
                source TEXT NOT NULL,
                deleted INTEGER NOT NULL DEFAULT 0)"""
        )
        migrateTo2(db)
        migrateTo3(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) migrateTo2(db)
        if (oldVersion < 3) migrateTo3(db)
    }

    /** v3: deleted drives stay as tombstones until the delete reaches the server. */
    private fun migrateTo3(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE sessions ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0")
    }

    /** v2: sync bookkeeping. Existing rows are marked dirty so they upload on first sign-in. */
    private fun migrateTo2(db: SQLiteDatabase) {
        for (table in listOf("sessions", "tags")) {
            db.execSQL("ALTER TABLE $table ADD COLUMN uuid TEXT")
            db.execSQL("ALTER TABLE $table ADD COLUMN dirty INTEGER NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE $table ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0")
            val ids = mutableListOf<Long>()
            db.rawQuery("SELECT id FROM $table", null).use { c -> while (c.moveToNext()) ids += c.getLong(0) }
            ids.forEach { id ->
                db.update(table, ContentValues().apply { put("uuid", UUID.randomUUID().toString()) },
                    "id = ?", arrayOf(id.toString()))
            }
            db.execSQL("CREATE UNIQUE INDEX idx_${table}_uuid ON $table(uuid)")
        }
        db.execSQL("ALTER TABLE breadcrumbs ADD COLUMN synced INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE INDEX idx_crumbs_synced ON breadcrumbs(synced)")
    }

    // ---------- writes ----------

    fun startSession(now: Long): Long = writableDatabase.insert("sessions", null,
        ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            put("season", seasonOf(now))
            put("started_at", now)
            put("dirty", 1)
            put("updated_at", now)
        })

    fun endSession(id: Long, now: Long) =
        touch("sessions", id, ContentValues().apply { put("ended_at", now) })

    fun addCrumb(sessionId: Long, f: Fix) {
        writableDatabase.insert("breadcrumbs", null, ContentValues().apply {
            put("session_id", sessionId)
            put("ts", f.ts)
            put("lat", f.lat); put("lng", f.lng)
            f.accuracy?.let { put("accuracy", it) }
            f.speed?.let { put("speed", it) }
            f.heading?.let { put("heading", it) }
        })
    }

    fun addTag(sessionId: Long?, f: Fix, starred: Boolean, source: String): Long =
        writableDatabase.insert("tags", null, ContentValues().apply {
            put("uuid", UUID.randomUUID().toString())
            sessionId?.let { put("session_id", it) }
            put("season", seasonOf(f.ts))
            put("ts", f.ts)
            put("lat", f.lat); put("lng", f.lng)
            f.accuracy?.let { put("accuracy", it) }
            f.speed?.let { put("speed", it) }
            f.heading?.let { put("heading", it) }
            put("starred", if (starred) 1 else 0)
            put("source", source)
            put("dirty", 1)
            put("updated_at", System.currentTimeMillis())
        })

    /**
     * Deletes a drive: its route goes immediately; the session row stays as a tombstone
     * until [Sync] has deleted it on the server. Tags are either deleted too or kept unattached.
     */
    fun deleteSession(id: Long, deleteTags: Boolean) {
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            db.delete("breadcrumbs", "session_id = ?", arrayOf(id.toString()))
            if (deleteTags) {
                db.execSQL("UPDATE tags SET deleted = 1, dirty = 1, updated_at = ? WHERE session_id = ? AND deleted = 0",
                    arrayOf<Any>(now, id))
            } else {
                db.execSQL("UPDATE tags SET session_id = NULL, dirty = 1, updated_at = ? WHERE session_id = ?",
                    arrayOf<Any>(now, id))
            }
            db.execSQL("UPDATE sessions SET deleted = 1, dirty = 1, updated_at = ? WHERE id = ?", arrayOf<Any>(now, id))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deletedSessions(): List<Pair<Long, String>> {
        val out = mutableListOf<Pair<Long, String>>()
        readableDatabase.rawQuery("SELECT id, uuid FROM sessions WHERE deleted = 1", null).use { c ->
            while (c.moveToNext()) out += c.getLong(0) to c.getString(1)
        }
        return out
    }

    fun purgeSession(id: Long) {
        writableDatabase.delete("sessions", "id = ? AND deleted = 1", arrayOf(id.toString()))
    }

    fun deleteTag(id: Long) = touch("tags", id, ContentValues().apply { put("deleted", 1) })

    fun moveTag(id: Long, lat: Double, lng: Double) =
        touch("tags", id, ContentValues().apply { put("lat", lat); put("lng", lng) })

    fun setStarred(id: Long, starred: Boolean) =
        touch("tags", id, ContentValues().apply { put("starred", if (starred) 1 else 0) })

    private fun touch(table: String, id: Long, cv: ContentValues) {
        cv.put("dirty", 1)
        cv.put("updated_at", System.currentTimeMillis())
        writableDatabase.update(table, cv, "id = ?", arrayOf(id.toString()))
    }

    // ---------- reads ----------

    fun tagCount(sessionId: Long?): Int {
        val (where, args) = if (sessionId != null)
            "deleted = 0 AND session_id = ?" to arrayOf(sessionId.toString())
        else "deleted = 0" to emptyArray<String>()
        readableDatabase.rawQuery("SELECT COUNT(*) FROM tags WHERE $where", args).use {
            it.moveToFirst(); return it.getInt(0)
        }
    }

    fun allTags(): List<Tag> {
        val out = mutableListOf<Tag>()
        readableDatabase.rawQuery(
            "SELECT $TAG_COLS FROM tags t WHERE t.deleted = 0 ORDER BY t.ts", null
        ).use { c -> while (c.moveToNext()) out += c.toTag() }
        return out
    }

    fun allCrumbs(): List<Crumb> {
        val out = mutableListOf<Crumb>()
        readableDatabase.rawQuery(
            "SELECT session_id, ts, lat, lng FROM breadcrumbs ORDER BY session_id, ts", null
        ).use { c ->
            while (c.moveToNext()) out += Crumb(c.getLong(0), c.getLong(1), c.getDouble(2), c.getDouble(3))
        }
        return out
    }

    fun crumbsFor(sessionId: Long): List<Crumb> {
        val out = mutableListOf<Crumb>()
        readableDatabase.rawQuery(
            "SELECT session_id, ts, lat, lng FROM breadcrumbs WHERE session_id = ? ORDER BY ts",
            arrayOf(sessionId.toString()),
        ).use { c ->
            while (c.moveToNext()) out += Crumb(c.getLong(0), c.getLong(1), c.getDouble(2), c.getDouble(3))
        }
        return out
    }

    fun sessions(): List<Session> {
        val out = mutableListOf<Session>()
        readableDatabase.rawQuery(
            "SELECT id, uuid, season, started_at, ended_at FROM sessions WHERE deleted = 0 ORDER BY started_at DESC", null
        ).use { c -> while (c.moveToNext()) out += c.toSession() }
        return out
    }

    // ---------- sync support ----------

    fun dirtySessions(): List<Pair<Session, Long>> {
        val out = mutableListOf<Pair<Session, Long>>()
        readableDatabase.rawQuery(
            "SELECT id, uuid, season, started_at, ended_at, updated_at FROM sessions WHERE dirty = 1 AND deleted = 0", null
        ).use { c -> while (c.moveToNext()) out += c.toSession() to c.getLong(5) }
        return out
    }

    fun markSessionClean(id: Long, updatedAt: Long) {
        writableDatabase.execSQL(
            "UPDATE sessions SET dirty = 0 WHERE id = ? AND updated_at = ?", arrayOf<Any>(id, updatedAt)
        )
    }

    fun dirtyTags(): List<DirtyTag> {
        val out = mutableListOf<DirtyTag>()
        readableDatabase.rawQuery(
            "SELECT $TAG_COLS, t.deleted, t.updated_at, s.uuid FROM tags t " +
                "LEFT JOIN sessions s ON s.id = t.session_id WHERE t.dirty = 1", null
        ).use { c ->
            while (c.moveToNext()) {
                out += DirtyTag(c.toTag(), c.stringOrNull(14), c.getInt(12) == 1, c.getLong(13))
            }
        }
        return out
    }

    fun markTagClean(id: Long, updatedAt: Long) {
        writableDatabase.execSQL(
            "UPDATE tags SET dirty = 0 WHERE id = ? AND updated_at = ?", arrayOf<Any>(id, updatedAt)
        )
    }

    fun unsyncedCrumbs(limit: Int): List<PendingCrumb> {
        val out = mutableListOf<PendingCrumb>()
        readableDatabase.rawQuery(
            "SELECT b.rowid, s.uuid, b.ts, b.lat, b.lng, b.accuracy, b.speed, b.heading " +
                "FROM breadcrumbs b JOIN sessions s ON s.id = b.session_id " +
                "WHERE b.synced = 0 LIMIT $limit", null
        ).use { c ->
            while (c.moveToNext()) out += PendingCrumb(
                c.getLong(0), c.getString(1), c.getLong(2), c.getDouble(3), c.getDouble(4),
                c.floatOrNull(5), c.floatOrNull(6), c.floatOrNull(7),
            )
        }
        return out
    }

    fun markCrumbsSynced(rowIds: List<Long>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val st = db.compileStatement("UPDATE breadcrumbs SET synced = 1 WHERE rowid = ?")
            rowIds.forEach { st.bindLong(1, it); st.executeUpdateDelete() }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun pendingCount(): Int {
        fun count(sql: String) = readableDatabase.rawQuery(sql, null).use { it.moveToFirst(); it.getInt(0) }
        return count("SELECT COUNT(*) FROM sessions WHERE dirty = 1") +
            count("SELECT COUNT(*) FROM tags WHERE dirty = 1") +
            count("SELECT COUNT(*) FROM breadcrumbs WHERE synced = 0")
    }

    fun sessionIdByUuid(uuid: String): Long? =
        readableDatabase.rawQuery("SELECT id FROM sessions WHERE uuid = ?", arrayOf(uuid)).use {
            if (it.moveToFirst()) it.getLong(0) else null
        }

    fun hasTagUuid(uuid: String): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM tags WHERE uuid = ?", arrayOf(uuid)).use { it.moveToFirst() }

    /** Insert a row that came down from the server (already clean). */
    fun importSession(uuid: String, season: Int, startedAt: Long, endedAt: Long?): Long =
        writableDatabase.insert("sessions", null, ContentValues().apply {
            put("uuid", uuid); put("season", season); put("started_at", startedAt)
            endedAt?.let { put("ended_at", it) }
            put("dirty", 0); put("updated_at", System.currentTimeMillis())
        })

    fun importTag(t: Tag) {
        writableDatabase.insert("tags", null, ContentValues().apply {
            put("uuid", t.uuid)
            t.sessionId?.let { put("session_id", it) }
            put("season", t.season); put("ts", t.ts)
            put("lat", t.lat); put("lng", t.lng)
            t.accuracy?.let { put("accuracy", it) }
            t.speed?.let { put("speed", it) }
            t.heading?.let { put("heading", it) }
            put("starred", if (t.starred) 1 else 0)
            put("source", t.source)
            put("dirty", 0); put("updated_at", System.currentTimeMillis())
        })
    }

    fun importCrumbs(sessionId: Long, fixes: List<Fix>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            fixes.forEach { f ->
                db.insert("breadcrumbs", null, ContentValues().apply {
                    put("session_id", sessionId); put("ts", f.ts)
                    put("lat", f.lat); put("lng", f.lng)
                    f.accuracy?.let { put("accuracy", it) }
                    f.speed?.let { put("speed", it) }
                    f.heading?.let { put("heading", it) }
                    put("synced", 1)
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    companion object {
        private const val TAG_COLS =
            "t.id, t.uuid, t.session_id, t.season, t.ts, t.lat, t.lng, t.accuracy, t.speed, t.heading, t.starred, t.source"

        private fun Cursor.floatOrNull(i: Int): Float? = if (isNull(i)) null else getFloat(i)
        private fun Cursor.stringOrNull(i: Int): String? = if (isNull(i)) null else getString(i)

        private fun Cursor.toTag() = Tag(
            id = getLong(0),
            uuid = getString(1),
            sessionId = if (isNull(2)) null else getLong(2),
            season = getInt(3),
            ts = getLong(4),
            lat = getDouble(5), lng = getDouble(6),
            accuracy = floatOrNull(7), speed = floatOrNull(8), heading = floatOrNull(9),
            starred = getInt(10) == 1,
            source = getString(11),
        )

        private fun Cursor.toSession() = Session(
            id = getLong(0), uuid = getString(1), season = getInt(2),
            startedAt = getLong(3), endedAt = if (isNull(4)) null else getLong(4),
        )

        @Volatile private var instance: Db? = null
        fun get(context: Context): Db =
            instance ?: synchronized(this) {
                instance ?: Db(context.applicationContext).also { instance = it }
            }

        /** Holiday season label: a December 2026 or January 2027 drive both count as 2026. */
        fun seasonOf(ts: Long): Int {
            val cal = java.util.Calendar.getInstance().apply { timeInMillis = ts }
            val year = cal.get(java.util.Calendar.YEAR)
            return if (cal.get(java.util.Calendar.MONTH) <= java.util.Calendar.FEBRUARY) year - 1 else year
        }
    }
}
