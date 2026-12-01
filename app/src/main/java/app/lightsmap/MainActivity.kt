package app.lightsmap

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import app.lightsmap.ui.Bg
import app.lightsmap.ui.CardBg
import app.lightsmap.ui.DriveDetailScreen
import app.lightsmap.ui.DrivesScreen
import app.lightsmap.ui.LightsTheme
import app.lightsmap.ui.MapScreen
import app.lightsmap.ui.Muted
import app.lightsmap.ui.Orange
import app.lightsmap.ui.TourScreen
import app.lightsmap.ui.YouScreen

class MainActivity : ComponentActivity() {

    private var hasPermission by mutableStateOf(false)

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            hasPermission = TrackingService.hasLocationPermission(this)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.Transparent.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(Bg.toArgb()),
        )
        super.onCreate(savedInstanceState)
        hasPermission = TrackingService.hasLocationPermission(this)
        if (!hasPermission) requestPermissions()

        setContent {
            LightsTheme {
                val sessionId by AppState.sessionId.collectAsState()
                LaunchedEffect(sessionId) {
                    // Keep the screen on while driving.
                    if (sessionId != null) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                App(hasPermission, ::requestPermissions)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        Sync.schedule(this)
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

@Composable
private fun App(hasPermission: Boolean, onRequestPermission: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var openDrive by rememberSaveable { mutableStateOf<Long?>(null) }
    var touring by rememberSaveable { mutableStateOf(false) }
    var tourSeason by rememberSaveable { mutableStateOf<Int?>(null) }
    val sessionId by AppState.sessionId.collectAsState()
    val recording = sessionId != null

    LaunchedEffect(recording) { if (recording) { tab = 0; openDrive = null; touring = false } }
    BackHandler(enabled = openDrive != null) { openDrive = null }
    BackHandler(enabled = touring) { touring = false }

    if (touring) {
        TourScreen(tourSeason, onBack = { touring = false })
        return
    }

    val drive = openDrive
    if (drive != null) {
        DriveDetailScreen(drive, onBack = { openDrive = null })
        return
    }

    Scaffold(
        containerColor = Bg,
        bottomBar = {
            if (!recording) {
                NavigationBar(containerColor = CardBg, tonalElevation = 0.dp) {
                    listOf(
                        Triple("Map", Icons.Filled.Place, 0),
                        Triple("Drives", Icons.AutoMirrored.Filled.List, 1),
                        Triple("You", Icons.Filled.Person, 2),
                    ).forEach { (label, icon, i) ->
                        NavigationBarItem(
                            selected = tab == i,
                            onClick = { tab = i },
                            icon = { Icon(icon, label) },
                            label = { Text(label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Orange,
                                selectedTextColor = Orange,
                                indicatorColor = Orange.copy(alpha = 0.15f),
                                unselectedIconColor = Muted,
                                unselectedTextColor = Muted,
                            ),
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize()) {
            when (tab) {
                0 -> MapScreen(
                    bottomInset = padding.calculateBottomPadding(),
                    hasPermission = hasPermission,
                    onRequestPermission = onRequestPermission,
                    onFinished = { openDrive = it },
                    onTour = { tourSeason = it; touring = true },
                )
                1 -> DrivesScreen(padding.calculateBottomPadding()) { openDrive = it }
                else -> YouScreen(padding.calculateBottomPadding())
            }
        }
    }
}
