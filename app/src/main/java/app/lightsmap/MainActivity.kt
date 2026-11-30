package app.lightsmap

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private var hasPermission by mutableStateOf(false)

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            hasPermission = TrackingService.hasLocationPermission(this)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hasPermission = TrackingService.hasLocationPermission(this)
        if (!hasPermission) requestPermissions()

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val sessionId by AppState.sessionId.collectAsState()
                LaunchedEffect(sessionId) {
                    // Keep the screen on while driving.
                    if (sessionId != null) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                MainScreen(
                    hasPermission = hasPermission,
                    sessionActive = sessionId != null,
                    onRequestPermission = ::requestPermissions,
                    onStart = { TrackingService.send(this, TrackingService.ACTION_START, "app") },
                    onStop = { TrackingService.stop(this) },
                    onExport = { startActivity(Exporter.shareIntent(this)) },
                )
            }
        }
    }

    private fun requestPermissions() {
        val perms = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionLauncher.launch(perms.toTypedArray())
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MainScreen(
    hasPermission: Boolean,
    sessionActive: Boolean,
    onRequestPermission: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onExport: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val version by AppState.version.collectAsState()
    val sessionId by AppState.sessionId.collectAsState()
    var sessionCount by remember { mutableIntStateOf(0) }
    var totalCount by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(version, sessionId) {
        withContext(Dispatchers.IO) {
            val db = Db.get(context)
            sessionCount = sessionId?.let { db.tagCount(it) } ?: 0
            totalCount = db.tagCount(null)
        }
    }

    fun doTag(starred: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            // Tapping the button starts a drive session if one isn't running.
            if (!sessionActive) {
                AppState.ensureSessionId(context)
                onStart()
            }
            val result = withContext(Dispatchers.IO) { Tagger.tag(context, starred, "phone") }
            busy = false
            snackbar.currentSnackbarData?.dismiss()
            when (result) {
                is TagResult.Saved -> {
                    val label = if (result.starred) "⭐ Must-see saved" else "Saved ✓"
                    val acc = result.accuracy?.let { " (±${it.toInt()} m)" } ?: ""
                    val r = snackbar.showSnackbar(
                        message = label + acc,
                        actionLabel = "UNDO",
                        duration = SnackbarDuration.Short,
                    )
                    if (r == SnackbarResult.ActionPerformed) {
                        withContext(Dispatchers.IO) { Tagger.undoLast(context) }
                    }
                }
                TagResult.NoLocation -> snackbar.showSnackbar("No GPS fix yet — try again")
            }
        }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .safeDrawingPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (sessionActive) "● Drive session running" else "No drive session",
                        color = if (sessionActive) Color(0xFF6EE7A8) else Color.Gray,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text("$sessionCount this drive · $totalCount total", color = Color.LightGray, fontSize = 14.sp)
                }
                if (sessionActive) {
                    OutlinedButton(onClick = onStop) { Text("Stop") }
                } else {
                    Button(onClick = onStart, enabled = hasPermission) { Text("Start drive") }
                }
            }

            if (!hasPermission) {
                Button(onClick = onRequestPermission, modifier = Modifier.fillMaxWidth()) {
                    Text("Allow location access")
                }
            }

            // The big button: tap = tag, long-press = must-see.
            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(36.dp))
                    .background(if (busy) Color(0xFF7A1C1C) else Color(0xFFC62828))
                    .combinedClickable(
                        enabled = hasPermission,
                        onClick = { doTag(starred = false) },
                        onLongClick = { doTag(starred = true) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("📍", fontSize = 96.sp)
                    Text("TAG", fontSize = 64.sp, fontWeight = FontWeight.Black, color = Color.White)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Hold for ⭐ must-see",
                        fontSize = 18.sp,
                        color = Color.White.copy(alpha = 0.8f),
                        textAlign = TextAlign.Center,
                    )
                }
            }

            OutlinedButton(
                onClick = onExport,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.LightGray),
            ) { Text("Export tags & tracks (GeoJSON + CSV)") }
        }
    }
}
