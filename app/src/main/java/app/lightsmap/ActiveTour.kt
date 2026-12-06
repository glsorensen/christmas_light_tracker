package app.lightsmap

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * A must-see tour in progress. Google Maps only takes 10 stops per route, so long tours run in parts.
 * While the drive is recording, [onFix] watches for arrival at the end of the current part and posts a
 * heads-up notification whose button opens the next part in Google Maps.
 */
object ActiveTour {
    data class Leg(val uri: String, val endLat: Double, val endLng: Double, val label: String)
    data class State(val legs: List<Leg>, val index: Int, val arrived: Boolean)

    val state = MutableStateFlow<State?>(null)

    private const val ARRIVE_M = 75.0
    private const val CHANNEL = "tour"
    private const val NOTIF_ID = 7
    const val EXTRA_LEG = "leg"

    private fun prefs(c: Context) = c.getSharedPreferences("tour", Context.MODE_PRIVATE)

    fun load(c: Context) {
        val json = prefs(c).getString("state", null) ?: return
        state.value = runCatching {
            val o = JSONObject(json)
            val arr = o.getJSONArray("legs")
            State(
                legs = (0 until arr.length()).map { i ->
                    val l = arr.getJSONObject(i)
                    Leg(l.getString("uri"), l.getDouble("lat"), l.getDouble("lng"), l.getString("label"))
                },
                index = o.getInt("index"),
                arrived = o.getBoolean("arrived"),
            )
        }.getOrNull()
    }

    private fun save(c: Context, s: State?) {
        state.value = s
        if (s == null) { prefs(c).edit().remove("state").apply(); return }
        val arr = JSONArray()
        s.legs.forEach { arr.put(JSONObject().put("uri", it.uri).put("lat", it.endLat).put("lng", it.endLng).put("label", it.label)) }
        prefs(c).edit().putString("state", JSONObject().put("legs", arr).put("index", s.index).put("arrived", s.arrived).toString()).apply()
    }

    /** Start (or jump to) a part: remember it, make sure the drive is recording, open Google Maps. */
    fun start(c: Context, legs: List<Leg>, index: Int) {
        save(c, State(legs, index, arrived = false))
        c.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)
        if (AppState.sessionId.value == null && TrackingService.hasLocationPermission(c)) {
            AppState.ensureSessionId(c)
            TrackingService.send(c, TrackingService.ACTION_START, "tour")
        }
        open(c, legs[index].uri)
    }

    fun next(c: Context, index: Int) {
        val s = state.value ?: return
        if (index in s.legs.indices) start(c, s.legs, index)
    }

    fun clear(c: Context) {
        save(c, null)
        c.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)
    }

    /** Called for every GPS fix while a drive is recording. */
    fun onFix(c: Context, fix: Fix) {
        val s = state.value ?: return
        if (s.arrived) return
        val leg = s.legs.getOrNull(s.index) ?: return
        if (Geo.distance(fix.lat, fix.lng, leg.endLat, leg.endLng) > ARRIVE_M) return
        val last = s.index == s.legs.lastIndex
        if (last) {
            notify(c, "Tour complete 🎄", "That's every must-see on the list.", null)
            save(c, null)
        } else {
            save(c, s.copy(arrived = true))
            val n = s.index + 1
            notify(c, "Part ${s.index + 1} done", "Tap to start part ${n + 1} of ${s.legs.size} (${s.legs[n].label.lowercase()}).", n)
        }
    }

    private fun notify(c: Context, title: String, text: String, nextLeg: Int?) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Tour parts", NotificationManager.IMPORTANCE_HIGH))
        val b = NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_tag)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setAutoCancel(true)
        if (nextLeg != null) {
            val pi = PendingIntent.getActivity(
                c, 100 + nextLeg,
                Intent(c, TourNextActivity::class.java).putExtra(EXTRA_LEG, nextLeg)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            b.setContentIntent(pi).addAction(0, "▶ Start part ${nextLeg + 1}", pi)
        }
        runCatching { nm.notify(NOTIF_ID, b.build()) }
    }

    private fun open(c: Context, uri: String) {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            c.startActivity(Intent(i).setPackage("com.google.android.apps.maps"))
        } catch (e: ActivityNotFoundException) {
            try { c.startActivity(i) } catch (e2: ActivityNotFoundException) {
                Toast.makeText(c, "Google Maps isn't installed", Toast.LENGTH_LONG).show()
            }
        }
    }
}

/** Invisible trampoline for the "Start part N" notification button. */
class TourNextActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActiveTour.next(this, intent.getIntExtra(ActiveTour.EXTRA_LEG, -1))
        finish()
    }
}
