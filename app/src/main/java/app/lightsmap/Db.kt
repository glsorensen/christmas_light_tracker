package app.lightsmap

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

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
    val sessionId: Long?,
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

/**
 * Plain SQLite store. Columns mirror the spec's data model so a later
 * sync to Supabase/Postgres is a straight copy.
 */
class Db private constructor(context: Context) :
    SQLiteOpenHelper(context, "lightsmap.db", null, 1) {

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
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    fun startSession(now: Long): Long = writableDatabase.insert("sessions", null,
        ContentValues().apply {
            put("season", seasonOf(now))
            put("started_at", now)
        })

    fun endSession(id: Long, now: Long) {
        writableDatabase.update("sessions",
            ContentValues().apply { put("ended_at", now) },
            "id = ?", arrayOf(id.toString()))
    }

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
            sessionId?.let { put("session_id", it) }
            put("season", seasonOf(f.ts))
            put("ts", f.ts)
            put("lat", f.lat); put("lng", f.lng)
            f.accuracy?.let { put("accuracy", it) }
            f.speed?.let { put("speed", it) }
            f.heading?.let { put("heading", it) }
            put("starred", if (starred) 1 else 0)
            put("source", source)
        })

    fun deleteTag(id: Long) {
        writableDatabase.update("tags",
            ContentValues().apply { put("deleted", 1) },
            "id = ?", arrayOf(id.toString()))
    }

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
            "SELECT id, session_id, ts, lat, lng, accuracy, speed, heading, starred, source " +
                "FROM tags WHERE deleted = 0 ORDER BY ts", null
        ).use { c ->
            while (c.moveToNext()) {
                out += Tag(
                    id = c.getLong(0),
                    sessionId = if (c.isNull(1)) null else c.getLong(1),
                    ts = c.getLong(2),
                    lat = c.getDouble(3), lng = c.getDouble(4),
                    accuracy = if (c.isNull(5)) null else c.getFloat(5),
                    speed = if (c.isNull(6)) null else c.getFloat(6),
                    heading = if (c.isNull(7)) null else c.getFloat(7),
                    starred = c.getInt(8) == 1,
                    source = c.getString(9),
                )
            }
        }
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

    companion object {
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
