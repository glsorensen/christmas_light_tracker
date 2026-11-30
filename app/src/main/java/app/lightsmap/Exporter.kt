package app.lightsmap

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Exports everything as GeoJSON (opens in geojson.io, QGIS, Google My Maps via import)
 * plus a CSV of tags, and hands both to the Android share sheet.
 */
object Exporter {
    private val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    fun shareIntent(context: Context): Intent {
        val db = Db.get(context)
        val tags = db.allTags()
        val crumbs = db.allCrumbs()

        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        val geo = File(dir, "lights-$stamp.geojson").apply { writeText(geoJson(tags, crumbs).toString(2)) }
        val csv = File(dir, "lights-tags-$stamp.csv").apply { writeText(csv(tags)) }

        val uris = ArrayList<Uri>(
            listOf(geo, csv).map { FileProvider.getUriForFile(context, "${context.packageName}.files", it) }
        )
        return Intent.createChooser(
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                putExtra(Intent.EXTRA_SUBJECT, "Lights Map export $stamp")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            },
            "Export tags & tracks",
        )
    }

    private fun geoJson(tags: List<Tag>, crumbs: List<Crumb>): JSONObject {
        val features = JSONArray()
        tags.forEach { t ->
            features.put(JSONObject().apply {
                put("type", "Feature")
                put("geometry", JSONObject().apply {
                    put("type", "Point")
                    put("coordinates", JSONArray().put(t.lng).put(t.lat))
                })
                put("properties", JSONObject().apply {
                    put("kind", "tag")
                    put("id", t.id)
                    put("session_id", t.sessionId ?: JSONObject.NULL)
                    put("time", iso.format(Date(t.ts)))
                    put("tier", if (t.starred) "star" else "normal")
                    put("source", t.source)
                    put("accuracy_m", t.accuracy?.toDouble() ?: JSONObject.NULL)
                    put("speed_mps", t.speed?.toDouble() ?: JSONObject.NULL)
                    put("heading_deg", t.heading?.toDouble() ?: JSONObject.NULL)
                    put("marker-color", if (t.starred) "#f5b301" else "#d62828")
                })
            })
        }
        crumbs.groupBy { it.sessionId }.forEach { (sessionId, pts) ->
            if (pts.size < 2) return@forEach
            features.put(JSONObject().apply {
                put("type", "Feature")
                put("geometry", JSONObject().apply {
                    put("type", "LineString")
                    put("coordinates", JSONArray().apply {
                        pts.forEach { put(JSONArray().put(it.lng).put(it.lat)) }
                    })
                })
                put("properties", JSONObject().apply {
                    put("kind", "track")
                    put("session_id", sessionId)
                    put("start", iso.format(Date(pts.first().ts)))
                    put("end", iso.format(Date(pts.last().ts)))
                    put("stroke", "#3a86ff")
                    put("stroke-opacity", 0.5)
                })
            })
        }
        return JSONObject().put("type", "FeatureCollection").put("features", features)
    }

    private fun csv(tags: List<Tag>): String = buildString {
        appendLine("id,session_id,time_utc,lat,lng,tier,source,accuracy_m,speed_mps,heading_deg,google_maps")
        tags.forEach { t ->
            appendLine(listOf(
                t.id, t.sessionId ?: "", iso.format(Date(t.ts)),
                t.lat, t.lng, if (t.starred) "star" else "normal", t.source,
                t.accuracy ?: "", t.speed ?: "", t.heading ?: "",
                "https://www.google.com/maps?q=${t.lat},${t.lng}",
            ).joinToString(","))
        }
    }
}
