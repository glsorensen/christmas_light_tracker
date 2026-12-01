package app.lightsmap

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit

data class SyncStatus(val running: Boolean = false, val lastSync: Long = 0, val error: String? = null)

/**
 * Offline-first sync: local SQLite → Supabase whenever there's a connection.
 * Sessions go first (tags and breadcrumbs reference them), then tags, then breadcrumbs in batches.
 * The first sync after sign-in also pulls down anything already in the cloud (new phone restore).
 */
object Sync {
    val status = MutableStateFlow(SyncStatus())

    private fun prefs(c: Context) = c.getSharedPreferences("sync", Context.MODE_PRIVATE)

    fun load(c: Context) {
        status.value = SyncStatus(lastSync = prefs(c).getLong("last_sync", 0))
    }

    /**
     * Queue a sync. Background triggers append behind any sync already queued;
     * [now] (the Sync now button) replaces it, so it runs immediately even if a retry is backing off.
     */
    fun schedule(c: Context, now: Boolean = false) {
        if (!Cloud.configured || Auth.user.value == null) return
        if (now) status.value = status.value.copy(running = true, error = null)
        val req = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(c).enqueueUniqueWork(
            "sync", if (now) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE, req,
        )
    }

    private val upsert = mapOf("Prefer" to "resolution=merge-duplicates,return=minimal")
    private val insertIgnore = mapOf("Prefer" to "resolution=ignore-duplicates,return=minimal")

    fun run(c: Context) {
        val token = Auth.token(c) ?: return
        val uid = Auth.user.value?.id ?: return
        val db = Db.get(c)
        status.value = status.value.copy(running = true, error = null)
        try {
            val pulledKey = "pulled_$uid"
            if (!prefs(c).getBoolean(pulledKey, false)) {
                pull(db, token)
                prefs(c).edit().putBoolean(pulledKey, true).apply()
                AppState.changed()
            }

            val sessions = db.dirtySessions()
            if (sessions.isNotEmpty()) {
                val arr = JSONArray()
                sessions.forEach { (s, _) ->
                    arr.put(JSONObject()
                        .put("id", s.uuid)
                        .put("season", s.season)
                        .put("started_at", iso(s.startedAt))
                        .put("ended_at", s.endedAt?.let(::iso) ?: JSONObject.NULL)
                        .put("distance_m", Geo.length(db.crumbsFor(s.id).map { it.lat to it.lng })))
                }
                Cloud.call("POST", "/rest/v1/sessions", arr.toString(), token, upsert)
                sessions.forEach { (s, updatedAt) -> db.markSessionClean(s.id, updatedAt) }
            }

            val tags = db.dirtyTags()
            if (tags.isNotEmpty()) {
                val arr = JSONArray()
                tags.forEach { d ->
                    val t = d.tag
                    arr.put(JSONObject()
                        .put("id", t.uuid)
                        .put("session_id", d.sessionUuid ?: JSONObject.NULL)
                        .put("season", t.season)
                        .put("ts", iso(t.ts))
                        .put("lat", t.lat).put("lng", t.lng)
                        .put("accuracy", t.accuracy?.toDouble() ?: JSONObject.NULL)
                        .put("speed", t.speed?.toDouble() ?: JSONObject.NULL)
                        .put("heading", t.heading?.toDouble() ?: JSONObject.NULL)
                        .put("starred", t.starred)
                        .put("source", t.source)
                        .put("deleted", d.deleted)
                        .put("updated_at", iso(d.updatedAt)))
                }
                Cloud.call("POST", "/rest/v1/tags", arr.toString(), token, upsert)
                tags.forEach { db.markTagClean(it.tag.id, it.updatedAt) }
            }

            while (true) {
                val batch = db.unsyncedCrumbs(1000)
                if (batch.isEmpty()) break
                val arr = JSONArray()
                batch.forEach { b ->
                    arr.put(JSONObject()
                        .put("session_id", b.sessionUuid)
                        .put("ts", iso(b.ts))
                        .put("lat", b.lat).put("lng", b.lng)
                        .put("accuracy", b.accuracy?.toDouble() ?: JSONObject.NULL)
                        .put("speed", b.speed?.toDouble() ?: JSONObject.NULL)
                        .put("heading", b.heading?.toDouble() ?: JSONObject.NULL))
                }
                Cloud.call("POST", "/rest/v1/breadcrumbs?on_conflict=session_id,ts",
                    arr.toString(), Auth.token(c) ?: break, insertIgnore)
                db.markCrumbsSynced(batch.map { it.rowId })
            }

            // Deleted drives last: their tags (deleted or detached) are already uploaded above.
            db.deletedSessions().chunked(50).forEach { batch ->
                val ids = batch.joinToString(",") { it.second }
                Cloud.call("DELETE", "/rest/v1/sessions?id=in.($ids)", null, Auth.token(c) ?: return@forEach,
                    mapOf("Prefer" to "return=minimal"))
                batch.forEach { db.purgeSession(it.first) }
            }

            val now = System.currentTimeMillis()
            prefs(c).edit().putLong("last_sync", now).apply()
            status.value = SyncStatus(running = false, lastSync = now)
            AppState.changed()
        } catch (e: Exception) {
            status.value = status.value.copy(running = false, error = Cloud.message(e))
            throw e
        }
    }

    /** Download everything this account has that isn't on the phone yet. */
    private fun pull(db: Db, token: String) {
        val sessions = pageAll("/rest/v1/sessions?select=id,season,started_at,ended_at&order=started_at", token)
        sessions.forEach { s ->
            val uuid = s.getString("id")
            if (db.sessionIdByUuid(uuid) != null) return@forEach
            val localId = db.importSession(
                uuid, s.getInt("season"), ms(s.getString("started_at")),
                if (s.isNull("ended_at")) null else ms(s.getString("ended_at")),
            )
            val crumbs = pageAll(
                "/rest/v1/breadcrumbs?select=ts,lat,lng,accuracy,speed,heading&session_id=eq.$uuid&order=ts", token
            ).map { b ->
                Fix(
                    lat = b.getDouble("lat"), lng = b.getDouble("lng"),
                    accuracy = b.floatOrNull("accuracy"), speed = b.floatOrNull("speed"),
                    heading = b.floatOrNull("heading"), ts = ms(b.getString("ts")),
                )
            }
            db.importCrumbs(localId, crumbs)
        }
        pageAll("/rest/v1/tags?select=*&deleted=eq.false&order=ts", token).forEach { t ->
            val uuid = t.getString("id")
            if (db.hasTagUuid(uuid)) return@forEach
            db.importTag(
                Tag(
                    id = 0, uuid = uuid,
                    sessionId = if (t.isNull("session_id")) null else db.sessionIdByUuid(t.getString("session_id")),
                    season = t.getInt("season"), ts = ms(t.getString("ts")),
                    lat = t.getDouble("lat"), lng = t.getDouble("lng"),
                    accuracy = t.floatOrNull("accuracy"), speed = t.floatOrNull("speed"),
                    heading = t.floatOrNull("heading"),
                    starred = t.optBoolean("starred"), source = t.optString("source", "phone"),
                )
            )
        }
    }

    private fun pageAll(path: String, token: String): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        var offset = 0
        while (true) {
            val arr = JSONArray(Cloud.call("GET", "$path&limit=1000&offset=$offset", null, token))
            for (i in 0 until arr.length()) out += arr.getJSONObject(i)
            if (arr.length() < 1000) return out
            offset += 1000
        }
    }

    private fun JSONObject.floatOrNull(k: String): Float? = if (isNull(k)) null else getDouble(k).toFloat()
    private fun iso(ms: Long): String = Instant.ofEpochMilli(ms).toString()
    private fun ms(iso: String): Long = OffsetDateTime.parse(iso).toInstant().toEpochMilli()
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            Sync.run(applicationContext)
            Result.success()
        } catch (e: Exception) {
            if (runAttemptCount < 5) Result.retry() else Result.failure()
        }
    }
}
