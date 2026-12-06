package app.lightsmap

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.Looper
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.maps.model.LatLng
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground service that runs during a drive session:
 *  - logs a GPS breadcrumb every few seconds (coverage tracking)
 *  - keeps a fresh fix so taps save instantly
 *  - shows a notification with big Tag / Star / Stop actions
 *  - handles tag requests from the widget and quick-settings tile
 */
class TrackingService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fused by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private var tracking = false

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val sessionId = AppState.sessionId.value ?: return
            for (loc in result.locations) {
                val fix = loc.toFix()
                AppState.lastFix = fix
                // Skip poor fixes so the drawn route stays clean.
                if ((fix.accuracy ?: 0f) > 40f) continue
                AppState.liveTrack.value = AppState.liveTrack.value + LatLng(fix.lat, fix.lng)
                ActiveTour.onFix(this@TrackingService, fix)
                scope.launch { Db.get(this@TrackingService).addCrumb(sessionId, fix) }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!hasLocationPermission(this)) {
            Toast.makeText(this, "Open Lights Map to grant location access", Toast.LENGTH_LONG).show()
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_STOP -> { stopSession(); return START_NOT_STICKY }
            ACTION_TAG, ACTION_STAR -> {
                ensureSession()
                val starred = intent.action == ACTION_STAR
                val source = intent.getStringExtra(EXTRA_SOURCE) ?: "notification"
                scope.launch {
                    val r = Tagger.tag(this@TrackingService, starred, source)
                    withContext(Dispatchers.Main) {
                        val msg = when (r) {
                            is TagResult.Saved -> if (r.starred) "⭐ Must-see saved" else "📍 Tagged"
                            TagResult.NoLocation -> "No GPS fix — tag not saved"
                        }
                        Toast.makeText(this@TrackingService, msg, Toast.LENGTH_SHORT).show()
                        refreshNotification()
                    }
                }
            }
            else -> ensureSession() // ACTION_START or a restart
        }
        return START_STICKY
    }

    private fun ensureSession() {
        AppState.ensureSessionId(this)
        ServiceCompat.startForeground(
            this, NOTIF_ID, buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
        )
        startUpdates()
    }

    @SuppressLint("MissingPermission")
    private fun startUpdates() {
        if (tracking) return
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 3_000L)
            .setMinUpdateIntervalMillis(2_000L)
            .setMinUpdateDistanceMeters(5f) // no crumbs while parked
            .build()
        fused.requestLocationUpdates(request, callback, Looper.getMainLooper())
        tracking = true
    }

    private fun stopSession() {
        AppState.sessionId.value?.let { Db.get(this).endSession(it, System.currentTimeMillis()) }
        AppState.sessionId.value = null
        AppState.sessionStart.value = null
        AppState.liveTrack.value = emptyList()
        AppState.lastFix = null
        AppState.changed()
        Sync.schedule(this)
        ActiveTour.clear(this)
        if (tracking) fused.removeLocationUpdates(callback)
        tracking = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (tracking) fused.removeLocationUpdates(callback)
        scope.cancel()
        super.onDestroy()
    }

    private fun refreshNotification() {
        if (AppState.sessionId.value == null) return
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Drive session", NotificationManager.IMPORTANCE_LOW)
        )
        val count = Db.get(this).tagCount(AppState.sessionId.value)
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_tag)
            .setContentTitle("Drive session running")
            .setContentText("$count tagged this drive")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "📍 TAG", servicePending(this, ACTION_TAG, 1, "notification"))
            .addAction(0, "⭐ MUST-SEE", servicePending(this, ACTION_STAR, 2, "notification"))
            .addAction(0, "Stop", stopPending(this))
            .build()
    }

    companion object {
        const val ACTION_START = "app.lightsmap.START"
        const val ACTION_STOP = "app.lightsmap.STOP"
        const val ACTION_TAG = "app.lightsmap.TAG"
        const val ACTION_STAR = "app.lightsmap.STAR"
        const val EXTRA_SOURCE = "source"
        private const val CHANNEL = "session"
        private const val NOTIF_ID = 1

        fun intent(context: Context, action: String, source: String) =
            Intent(context, TrackingService::class.java)
                .setAction(action)
                .putExtra(EXTRA_SOURCE, source)

        fun servicePending(context: Context, action: String, requestCode: Int, source: String): PendingIntent =
            PendingIntent.getForegroundService(
                context, requestCode, intent(context, action, source),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        /** Stop uses a plain service start: the service is already in the foreground. */
        fun stopPending(context: Context): PendingIntent =
            PendingIntent.getService(
                context, 3, intent(context, ACTION_STOP, "notification"),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        /** Stop from inside the app (app is visible, so a plain start is allowed). */
        fun stop(context: Context) {
            context.startService(intent(context, ACTION_STOP, "app"))
        }

        fun send(context: Context, action: String, source: String) {
            ContextCompat.startForegroundService(context, intent(context, action, source))
        }

        fun hasLocationPermission(context: Context) =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
    }
}
