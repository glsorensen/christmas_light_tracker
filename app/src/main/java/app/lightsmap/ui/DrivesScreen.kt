package app.lightsmap.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lightsmap.AppState
import app.lightsmap.Db
import app.lightsmap.Geo
import app.lightsmap.Sync
import app.lightsmap.R
import app.lightsmap.Session
import app.lightsmap.Tag
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.JointType
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.android.gms.maps.model.RoundCap
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val dayFmt = SimpleDateFormat("EEEE, MMM d", Locale.US)
private val timeFmt = SimpleDateFormat("h:mm a", Locale.US)

@Composable
fun DrivesScreen(bottomInset: Dp, onOpen: (Long) -> Unit) {
    val lib = rememberLibrary()
    val running by AppState.sessionId.collectAsState()
    var toDelete by remember { mutableStateOf<Session?>(null) }
    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomInset + 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text("Drives", fontSize = 32.sp, fontWeight = FontWeight.Black)
        }
        if (lib != null && lib.sessions.isEmpty()) {
            item {
                Column(Modifier.fillMaxWidth().padding(top = 80.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No drives yet", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text("Hit Start drive on the map and go find some lights.", color = Muted)
                }
            }
        }
        if (lib != null) {
            items(lib.sessions, key = { it.id }) { s ->
                DriveCard(
                    s, lib.tracks[s.id].orEmpty(), lib.distances[s.id] ?: 0.0, lib.tagsIn(s.id),
                    onClick = { onOpen(s.id) },
                    onLongClick = { if (s.id != running) toDelete = s },
                )
            }
        }
        item {
            if (lib != null && lib.sessions.isNotEmpty()) {
                Text("Long-press a drive to delete it", color = Muted, fontSize = 12.sp,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
        }
    }

    toDelete?.let { s ->
        DeleteDriveDialog(s, lib?.tagsIn(s.id)?.size ?: 0, onDone = { toDelete = null })
    }
}

/** Confirm, then delete the drive (and optionally its tags). Syncs the delete to the cloud. */
@Composable
fun DeleteDriveDialog(session: Session, tagCount: Int, onDone: (deleted: Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var withTags by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = { onDone(false) },
        title = { Text("Delete this drive?") },
        text = {
            Column {
                Text("${dayFmt.format(Date(session.startedAt))} at ${timeFmt.format(Date(session.startedAt))}. " +
                    "Its route will be removed from the map. This can't be undone.")
                if (tagCount > 0) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        Modifier.fillMaxWidth().clickable { withTags = !withTags },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(withTags, { withTags = it }, colors = CheckboxDefaults.colors(checkedColor = TagRed))
                        Text("Also delete its $tagCount tag${if (tagCount == 1) "" else "s"}")
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { Db.get(context).deleteSession(session.id, withTags) }
                        AppState.changed()
                        Sync.schedule(context)
                        onDone(true)
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = TagRed),
            ) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = { onDone(false) }) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DriveCard(
    s: Session, track: List<LatLng>, metres: Double, tags: List<Tag>,
    onClick: () -> Unit, onLongClick: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(CardBg)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(16.dp),
    ) {
        Text(dayFmt.format(Date(s.startedAt)), fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(
            timeFmt.format(Date(s.startedAt)) + if (s.endedAt == null) "  ·  in progress" else "",
            color = Muted, fontSize = 13.sp,
        )
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth()) {
            Stat(Geo.miles(metres), "Miles", Modifier.weight(1f), size = 20.sp)
            Stat(Geo.duration((s.endedAt ?: System.currentTimeMillis()) - s.startedAt), "Time", Modifier.weight(1f), size = 20.sp)
            Stat("${tags.size}", "Lights", Modifier.weight(1f), size = 20.sp)
            Stat("${tags.count { it.starred }}", "Must-see", Modifier.weight(1f), size = 20.sp, color = Gold)
        }
        Spacer(Modifier.height(14.dp))
        RouteThumb(track, tags, Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(14.dp)))
    }
}

@Composable
fun DriveDetailScreen(sessionId: Long, onBack: () -> Unit) {
    val lib = rememberLibrary()
    val session = lib?.sessions?.firstOrNull { it.id == sessionId }
    val track = lib?.tracks?.get(sessionId).orEmpty()
    val tags = lib?.tagsIn(sessionId).orEmpty()
    var selected by remember { mutableStateOf<Tag?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf<Tag?>(null) }
    val running by AppState.sessionId.collectAsState()
    val cam = rememberCameraPositionState()
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val style = remember { MapStyleOptions.loadRawResourceStyle(context, R.raw.map_style) }

    val points = track + tags.map { LatLng(it.lat, it.lng) }
    LaunchedEffect(loaded, points.size) {
        if (!loaded || points.isEmpty()) return@LaunchedEffect
        if (points.size == 1) {
            cam.move(CameraUpdateFactory.newLatLngZoom(points.first(), 16f))
        } else {
            val b = LatLngBounds.builder().apply { points.forEach { include(it) } }.build()
            cam.move(CameraUpdateFactory.newLatLngBounds(b, (56 * density).toInt()))
        }
    }

    LazyColumn(Modifier.fillMaxSize().background(Bg)) {
        item {
            Box(Modifier.fillMaxWidth().height(if (moving != null) 520.dp else 380.dp)) {
                if (mapsConfigured) {
                    GoogleMap(
                        modifier = Modifier.fillMaxSize(),
                        cameraPositionState = cam,
                        properties = MapProperties(mapStyleOptions = style),
                        uiSettings = MapUiSettings(zoomControlsEnabled = false, mapToolbarEnabled = false),
                        onMapLoaded = { loaded = true },
                    ) {
                        val icons = remember { TagIcons(density) }
                        if (track.size > 1) {
                            Polyline(
                                points = track, color = Orange, width = 6f * density,
                                jointType = JointType.ROUND, startCap = RoundCap(), endCap = RoundCap(),
                            )
                        }
                        tags.filter { it.id != moving?.id }.forEach { t ->
                            key(t.id) {
                                Marker(
                                    state = remember(t.lat, t.lng) { MarkerState(LatLng(t.lat, t.lng)) },
                                    icon = if (t.starred) icons.star else icons.dot,
                                    anchor = Offset(0.5f, 0.5f),
                                    onClick = { if (moving == null) selected = t; true },
                                )
                            }
                        }
                    }
                } else {
                    RouteThumb(track, tags, Modifier.fillMaxSize())
                }
                Box(
                    Modifier.statusBarsPadding().padding(12.dp).size(44.dp)
                        .shadow(6.dp, CircleShape).clip(CircleShape).background(CardBg).clickable(onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                moving?.let { t ->
                    MoveCrosshair()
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
                if (session != null && sessionId != running && moving == null) {
                    Box(
                        Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp).size(44.dp)
                            .shadow(6.dp, CircleShape).clip(CircleShape).background(CardBg)
                            .clickable { confirmDelete = true },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Delete, "Delete drive", tint = TagRed) }
                }
            }
        }
        if (session != null) {
            item {
                Column(Modifier.padding(20.dp)) {
                    Text(dayFmt.format(Date(session.startedAt)), fontSize = 26.sp, fontWeight = FontWeight.Black)
                    Text(
                        timeFmt.format(Date(session.startedAt)) +
                            (session.endedAt?.let { " – " + timeFmt.format(Date(it)) } ?: "  ·  in progress"),
                        color = Muted,
                    )
                    Spacer(Modifier.height(20.dp))
                    Row(Modifier.fillMaxWidth()) {
                        Stat(Geo.miles(lib?.distances?.get(sessionId) ?: 0.0), "Miles", Modifier.weight(1f))
                        Stat(Geo.duration((session.endedAt ?: System.currentTimeMillis()) - session.startedAt), "Time", Modifier.weight(1f))
                        Stat("${tags.size}", "Lights", Modifier.weight(1f), color = Orange)
                        Stat("${tags.count { it.starred }}", "Must-see", Modifier.weight(1f), color = Gold)
                    }
                    Spacer(Modifier.height(24.dp))
                    if (tags.isNotEmpty()) Text("Tagged", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }
            items(tags.sortedBy { it.ts }, key = { it.id }) { t ->
                Row(
                    Modifier.fillMaxWidth()
                        .clickable {
                            selected = t
                            scope.launch { runCatching { cam.animate(CameraUpdateFactory.newLatLngZoom(LatLng(t.lat, t.lng), 18f), 600) } }
                        }
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(12.dp).background(if (t.starred) Gold else TagRed, CircleShape))
                    Spacer(Modifier.size(14.dp))
                    Text(if (t.starred) "Must-see" else "Lights", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    Text(timeFmt.format(Date(t.ts)), color = Muted, fontSize = 13.sp)
                }
            }
            item { Spacer(Modifier.navigationBarsPadding().height(24.dp)) }
        }
    }

    selected?.let { t ->
        TagSheet(t, onMove = if (mapsConfigured) ({
            moving = t
            scope.launch { runCatching { cam.animate(CameraUpdateFactory.newLatLngZoom(LatLng(t.lat, t.lng), 19f), 600) } }
        }) else null) { selected = null }
    }

    if (confirmDelete && session != null) {
        DeleteDriveDialog(session, tags.size) { deleted ->
            confirmDelete = false
            if (deleted) onBack()
        }
    }
}
