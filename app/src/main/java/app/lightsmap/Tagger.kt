package app.lightsmap

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.google.android.gms.location.LocationServices
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.location.Priority
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/** Shared live state the UI observes. */
object AppState {
    /** Non-null while a drive session is running. */
    val sessionId = MutableStateFlow<Long?>(null)

    /** Start time of the running session (for the live timer). */
    val sessionStart = MutableStateFlow<Long?>(null)

    /** The running session's route so far, drawn live on the map. */
    val liveTrack = MutableStateFlow<List<LatLng>>(emptyList())

    /** Latest fix from the tracking service, used for instant tags. */
    @Volatile var lastFix: Fix? = null

    /** Bumped on every write so the UI refreshes counts. */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version
    fun changed() { _version.value++ }

    /** Opens a session row if none is running; returns its id. */
    @Synchronized
    fun ensureSessionId(context: Context): Long =
        sessionId.value ?: run {
            val now = System.currentTimeMillis()
            val id = Db.get(context).startSession(now)
            sessionStart.value = now
            liveTrack.value = emptyList()
            sessionId.value = id
            changed()
            id
        }

    /** Most recent tag, for Undo. */
    @Volatile var lastTagId: Long? = null
}

fun Location.toFix() = Fix(
    lat = latitude,
    lng = longitude,
    accuracy = if (hasAccuracy()) accuracy else null,
    speed = if (hasSpeed()) speed else null,
    heading = if (hasBearing()) bearing else null,
    ts = System.currentTimeMillis(),
)

sealed interface TagResult {
    data class Saved(val id: Long, val starred: Boolean, val accuracy: Float?) : TagResult
    data object NoLocation : TagResult
}

object Tagger {
    /** A tracking-service fix younger than this is used as-is (instant save). */
    private const val FRESH_MS = 5_000L

    @SuppressLint("MissingPermission") // callers check permission first
    suspend fun tag(context: Context, starred: Boolean, source: String): TagResult {
        val now = System.currentTimeMillis()
        val cached = AppState.lastFix?.takeIf { now - it.ts < FRESH_MS }
        val fix = cached ?: withTimeoutOrNull(8_000) {
            LocationServices.getFusedLocationProviderClient(context)
                .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                .await()
        }?.toFix()?.copy(ts = now)

        if (fix == null) {
            buzz(context, longArrayOf(0, 80, 80, 80, 80, 80))
            return TagResult.NoLocation
        }
        // Keep the tap time even when reusing a slightly older fix;
        // the review step corrects position from the breadcrumb track.
        val id = Db.get(context).addTag(AppState.sessionId.value, fix.copy(ts = now), starred, source)
        AppState.lastTagId = id
        AppState.changed()
        Sync.schedule(context)
        buzz(context, if (starred) longArrayOf(0, 60, 80, 60) else longArrayOf(0, 60))
        return TagResult.Saved(id, starred, fix.accuracy)
    }

    fun undoLast(context: Context): Boolean {
        val id = AppState.lastTagId ?: return false
        Db.get(context).deleteTag(id)
        AppState.lastTagId = null
        AppState.changed()
        Sync.schedule(context)
        buzz(context, longArrayOf(0, 30))
        return true
    }

    private fun buzz(context: Context, pattern: LongArray) {
        val vibrator: Vibrator = if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(VibratorManager::class.java).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
        vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
    }
}
