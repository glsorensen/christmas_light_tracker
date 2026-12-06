package app.lightsmap.ui

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lightsmap.AppState
import app.lightsmap.Db
import app.lightsmap.Geo
import app.lightsmap.R
import app.lightsmap.Sync
import app.lightsmap.Tag
import app.lightsmap.TagResult
import app.lightsmap.Tagger
import app.lightsmap.TrackingService
import com.google.android.gms.location.LocationServices
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.JointType
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.android.gms.maps.model.RoundCap
import com.google.maps.android.compose.CameraMoveStartedReason
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

@Composable
fun MapScreen(
    bottomInset: androidx.compose.ui.unit.Dp,
    hasPermission: Boolean,
    onRequestPermission: () -> Unit,
    onFinished: (Long) -> Unit,
    onTour: (season: Int?) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lib = rememberLibrary()
    val sessionId by AppState.sessionId.collectAsState()
    val recording = sessionId != null
    val live by AppState.liveTrack.collectAsState()
    val currentSeason = remember { Db.seasonOf(System.currentTimeMillis()) }
    var season by rememberSaveable { mutableStateOf<Int?>(currentSeason) }
    var follow by remember { mutableStateOf(true) }
    var selected by remember { mutableStateOf<Tag?>(null) }
    var moving by remember { mutableStateOf<Tag?>(null) }
    var confirmFinish by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val cam = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(LatLng(39.5, -98.35), 4f)
    }

    // Start centred on the user (or their last tag).
    LaunchedEffect(lib != null) {
        if (lib == null) return@LaunchedEffect
        val here = AppState.lastFix?.let { LatLng(it.lat, it.lng) }
            ?: lastKnown(context, hasPermission)
            ?: lib.tags.lastOrNull()?.let { LatLng(it.lat, it.lng) }
        if (here != null && cam.position.zoom < 6f) cam.move(CameraUpdateFactory.newLatLngZoom(here, 15f))
    }
    // Follow the car while recording, until the user pans away.
    LaunchedEffect(live.lastOrNull(), follow, recording) {
        if (!recording || !follow) return@LaunchedEffect
        val target = live.lastOrNull() ?: AppState.lastFix?.let { LatLng(it.lat, it.lng) } ?: return@LaunchedEffect
        runCatching { cam.animate(CameraUpdateFactory.newLatLngZoom(target, maxOf(cam.position.zoom, 16f)), 700) }
    }
    LaunchedEffect(cam.isMoving) {
        if (cam.isMoving && cam.cameraMoveStartedReason == CameraMoveStartedReason.GESTURE) follow = false
    }
    LaunchedEffect(recording) { if (recording) follow = true }

    fun doTag(starred: Boolean) {
        if (busy || !hasPermission) return
        busy = true
        scope.launch {
            if (!recording) {
                AppState.ensureSessionId(context)
                TrackingService.send(context, TrackingService.ACTION_START, "app")
            }
            val result = withContext(Dispatchers.IO) { Tagger.tag(context, starred, "phone") }
            busy = false
            snackbar.currentSnackbarData?.dismiss()
            when (result) {
                is TagResult.Saved -> {
                    val label = if (result.starred) "⭐ Must-see saved" else "📍 Lights saved"
                    val acc = result.accuracy?.let { "  ±${it.toInt()} m" } ?: ""
                    val r = snackbar.showSnackbar(label + acc, actionLabel = "UNDO", duration = SnackbarDuration.Short)
                    if (r == SnackbarResult.ActionPerformed) withContext(Dispatchers.IO) { Tagger.undoLast(context) }
                }
                TagResult.NoLocation -> snackbar.showSnackbar("No GPS fix yet. Try again in a second.")
            }
        }
    }

    fun inSeason(s: Int) = recording || season == null || s == season
    val shownTags = lib?.tags?.filter { inSeason(it.season) }.orEmpty()
    val shownTracks = if (lib == null) emptyList() else lib.sessions
        .filter { it.id != sessionId && inSeason(it.season) }
        .mapNotNull { s -> lib.tracks[s.id]?.takeIf { it.size > 1 } }

    Box(Modifier.fillMaxSize().padding(bottom = bottomInset)) {
        if (mapsConfigured) {
            LightsMap(
                cam, hasPermission, shownTracks, live,
                shownTags.filter { it.id != moving?.id },
                onTagClick = { if (moving == null) selected = it },
            )
        } else {
            MapPlaceholder()
        }

        moving?.let { t ->
            MoveCrosshair(Modifier.padding(top = 60.dp, bottom = 200.dp))
            MoveBar(
                onCancel = { moving = null },
                onSave = {
                    val target = cam.position.target
                    moving = null
                    scope.launch {
                        withContext(Dispatchers.IO) { Db.get(context).moveTag(t.id, target.latitude, target.longitude) }
                        AppState.changed()
                        Sync.schedule(context)
                    }
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        // ----- top overlay -----
        if (moving == null) Column(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp)) {
            if (recording) {
                RecordingPill()
            } else if (lib != null && lib.seasons.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (listOf<Int?>(null) + lib.seasons).forEach { s ->
                        FilterChip(
                            selected = season == s,
                            onClick = { season = s },
                            label = { Text(s?.let { "$it season" } ?: "All time") },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = CardBg.copy(alpha = 0.92f),
                                selectedContainerColor = Orange,
                                selectedLabelColor = Color.White,
                            ),
                        )
                    }
                }
            }
        }

        // ----- bottom overlay -----
        if (moving == null) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            SnackbarHost(snackbar, Modifier.padding(horizontal = 8.dp))
            if (recording) {
                TourBanner()
                Row(Modifier.fillMaxWidth().padding(end = 16.dp, bottom = 12.dp), horizontalArrangement = Arrangement.End) {
                    RoundIconButton(Icons.Filled.LocationOn, active = follow) { follow = true }
                }
                RecordPanel(
                    live = live,
                    lights = lib?.tags?.count { it.sessionId == sessionId } ?: 0,
                    busy = busy,
                    onTag = ::doTag,
                    onFinish = { confirmFinish = true },
                )
            } else {
                IdlePanel(
                    totals = lib?.totals(season),
                    seasonLabel = season?.let { "$it season" } ?: "All time",
                    hasPermission = hasPermission,
                    onRequestPermission = onRequestPermission,
                    onStart = {
                        AppState.ensureSessionId(context)
                        TrackingService.send(context, TrackingService.ACTION_START, "app")
                    },
                    onTour = if ((lib?.totals(season)?.stars ?: 0) > 0) ({ onTour(season) }) else null,
                )
            }
        }
    }

    selected?.let { t ->
        TagSheet(t, onMove = {
            follow = false
            moving = t
            scope.launch { runCatching { cam.animate(CameraUpdateFactory.newLatLngZoom(LatLng(t.lat, t.lng), 19f), 600) } }
        }) { selected = null }
    }

    if (confirmFinish) {
        AlertDialog(
            onDismissRequest = { confirmFinish = false },
            title = { Text("Finish drive?") },
            text = { Text("Your route and tags are saved and will back up when you're online.") },
            confirmButton = {
                Button(onClick = {
                    confirmFinish = false
                    val id = sessionId
                    TrackingService.stop(context)
                    Sync.schedule(context)
                    if (id != null) onFinished(id)
                }) { Text("Finish") }
            },
            dismissButton = { TextButton(onClick = { confirmFinish = false }) { Text("Keep going") } },
        )
    }
}

@Composable
private fun LightsMap(
    cam: CameraPositionState,
    hasPermission: Boolean,
    pastTracks: List<List<LatLng>>,
    live: List<LatLng>,
    tags: List<Tag>,
    onTagClick: (Tag) -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val style = remember { MapStyleOptions.loadRawResourceStyle(context, R.raw.map_style) }
    GoogleMap(
        modifier = Modifier.fillMaxSize(),
        cameraPositionState = cam,
        properties = MapProperties(isMyLocationEnabled = hasPermission, mapStyleOptions = style),
        uiSettings = MapUiSettings(
            zoomControlsEnabled = false,
            myLocationButtonEnabled = false,
            mapToolbarEnabled = false,
            compassEnabled = false,
        ),
        contentPadding = PaddingValues(top = 60.dp, bottom = 200.dp),
    ) {
        val icons = remember { TagIcons(density) }
        // Coverage: every street you've already driven.
        pastTracks.forEach { pts ->
            Polyline(
                points = pts, color = Coverage.copy(alpha = 0.55f), width = 4f * density,
                jointType = JointType.ROUND, startCap = RoundCap(), endCap = RoundCap(),
            )
        }
        // This drive, live.
        if (live.size > 1) {
            Polyline(
                points = live, color = Orange, width = 6f * density, zIndex = 2f,
                jointType = JointType.ROUND, startCap = RoundCap(), endCap = RoundCap(),
            )
        }
        tags.forEach { t ->
            key(t.id) {
                Marker(
                    state = remember(t.lat, t.lng) { MarkerState(LatLng(t.lat, t.lng)) },
                    icon = if (t.starred) icons.star else icons.dot,
                    anchor = Offset(0.5f, 0.5f),
                    zIndex = if (t.starred) 4f else 3f,
                    onClick = { onTagClick(t); true },
                )
            }
        }
    }
}

@Composable
private fun RecordingPill() {
    var on by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { while (true) { delay(700); on = !on } }
    Row(
        Modifier.background(CardBg.copy(alpha = 0.92f), RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).background(if (on) TagRed else TagRed.copy(alpha = 0.3f), CircleShape))
        Spacer(Modifier.width(8.dp))
        Text("RECORDING", fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 1.5.sp)
    }
}

@Composable
private fun IdlePanel(
    totals: Library.Totals?,
    seasonLabel: String,
    hasPermission: Boolean,
    onRequestPermission: () -> Unit,
    onStart: () -> Unit,
    onTour: (() -> Unit)?,
) {
    Column(
        Modifier.fillMaxWidth().padding(12.dp)
            .shadow(12.dp, RoundedCornerShape(24.dp))
            .background(CardBg, RoundedCornerShape(24.dp))
            .padding(20.dp),
    ) {
        Text(seasonLabel, color = Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Stat("${totals?.drives ?: 0}", "Drives", Modifier.weight(1f))
            Stat(Geo.miles(totals?.metres ?: 0.0), "Miles", Modifier.weight(1f))
            Stat("${totals?.lights ?: 0}", "Lights", Modifier.weight(1f))
            Stat("${totals?.stars ?: 0}", "Must-see", Modifier.weight(1f), color = Gold)
        }
        Spacer(Modifier.height(18.dp))
        if (hasPermission) {
            Button(
                onClick = onStart,
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Orange),
            ) { Text("Start drive", fontSize = 18.sp, fontWeight = FontWeight.Bold) }
        } else {
            Button(
                onClick = onRequestPermission,
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(16.dp),
            ) { Text("Allow location to start", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
        }
        if (onTour != null) {
            Spacer(Modifier.height(8.dp))
            androidx.compose.material3.OutlinedButton(
                onClick = onTour,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(16.dp),
            ) { Text("⭐  Plan a must-see tour", color = Gold, fontWeight = FontWeight.SemiBold) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecordPanel(
    live: List<LatLng>,
    lights: Int,
    busy: Boolean,
    onTag: (Boolean) -> Unit,
    onFinish: () -> Unit,
) {
    val start by AppState.sessionStart.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val metres = remember(live.size) { Geo.length(live.map { it.latitude to it.longitude }) }

    Column(
        Modifier.fillMaxWidth()
            .background(CardBg, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .navigationBarsPadding()
            .padding(top = 20.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Stat(Geo.duration(now - (start ?: now)), "Time", Modifier.weight(1f), size = 30.sp)
            Stat(Geo.miles(metres), "Miles", Modifier.weight(1f), size = 30.sp)
            Stat("$lights", "Lights", Modifier.weight(1f), size = 30.sp, color = Orange)
        }
        Spacer(Modifier.height(18.dp))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 28.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            // Finish: Strava's square stop button.
            Box(
                Modifier.size(64.dp).clip(CircleShape).background(CardBg2).clickable(onClick = onFinish),
                contentAlignment = Alignment.Center,
            ) { Box(Modifier.size(20.dp).background(Color.White, RoundedCornerShape(4.dp))) }

            // The big TAG button: tap = lights, hold = must-see.
            Box(
                Modifier.size(124.dp)
                    .shadow(20.dp, CircleShape, ambientColor = TagRed, spotColor = TagRed)
                    .clip(CircleShape)
                    .background(if (busy) TagRed.copy(alpha = 0.6f) else TagRed)
                    .border(4.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                    .combinedClickable(onClick = { onTag(false) }, onLongClick = { onTag(true) }),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.Place, null, tint = Color.White, modifier = Modifier.size(36.dp))
                    Text("TAG", fontSize = 24.sp, fontWeight = FontWeight.Black, color = Color.White)
                }
            }

            Spacer(Modifier.size(64.dp))
        }
        Spacer(Modifier.height(10.dp))
        Text("Tap to tag · hold for ⭐ must-see", color = Muted, fontSize = 13.sp)
    }
}

@Composable
private fun RoundIconButton(icon: androidx.compose.ui.graphics.vector.ImageVector, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).shadow(6.dp, CircleShape).clip(CircleShape).background(CardBg).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = if (active) Orange else Color.White) }
}

@SuppressLint("MissingPermission")
internal suspend fun lastKnown(context: Context, hasPermission: Boolean): LatLng? {
    if (!hasPermission) return null
    return runCatching {
        LocationServices.getFusedLocationProviderClient(context).lastLocation.await()
            ?.let { LatLng(it.latitude, it.longitude) }
    }.getOrNull()
}

/** While a multi-part must-see tour is running: where you are, and a one-tap "next part". */
@Composable
private fun TourBanner() {
    val context = LocalContext.current
    val tour by app.lightsmap.ActiveTour.state.collectAsState()
    val t = tour ?: return
    val next = t.index + 1
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
            .background(CardBg.copy(alpha = 0.95f), RoundedCornerShape(16.dp))
            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "⭐ Tour · part ${t.index + 1} of ${t.legs.size}" + if (t.arrived) " done" else "",
            Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
        )
        if (next < t.legs.size) {
            TextButton(onClick = { app.lightsmap.ActiveTour.next(context, next) }) {
                Text("Start part ${next + 1}", color = Orange, fontWeight = FontWeight.Bold)
            }
        } else {
            TextButton(onClick = { app.lightsmap.ActiveTour.start(context, t.legs, t.index) }) {
                Text("Reopen", color = Orange, fontWeight = FontWeight.Bold)
            }
        }
        TextButton(onClick = { app.lightsmap.ActiveTour.clear(context) }) { Text("End", color = Muted) }
    }
}
