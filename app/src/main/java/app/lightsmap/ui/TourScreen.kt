package app.lightsmap.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lightsmap.Geo
import app.lightsmap.R
import app.lightsmap.Tag
import app.lightsmap.TrackingService
import app.lightsmap.Tour
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.Dash
import com.google.android.gms.maps.model.Gap
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Plan a loop through your must-see houses and hand it to Google Maps for turn-by-turn. */
@Composable
fun TourScreen(season: Int?, onBack: () -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val lib = rememberLibrary()
    val cam = rememberCameraPositionState()
    val style = remember { MapStyleOptions.loadRawResourceStyle(context, R.raw.map_style) }
    var origin by remember { mutableStateOf<LatLng?>(null) }
    var loop by remember { mutableStateOf(true) }
    var skipped by remember { mutableStateOf(setOf<Long>()) }
    var ordered by remember { mutableStateOf<List<Tag>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }

    val stars = lib?.tags?.filter { it.starred && (season == null || it.season == season) }.orEmpty()
    val included = stars.filter { it.id !in skipped }

    LaunchedEffect(Unit) { origin = lastKnown(context, TrackingService.hasLocationPermission(context)) }
    LaunchedEffect(included.map { it.id }, origin, loop) {
        ordered = withContext(Dispatchers.Default) { Tour.plan(origin, included, loop && origin != null) }
    }
    LaunchedEffect(loaded, stars.size, origin) {
        if (!loaded || stars.isEmpty()) return@LaunchedEffect
        val b = LatLngBounds.builder().apply {
            stars.forEach { include(LatLng(it.lat, it.lng)) }
            origin?.let { include(it) }
        }.build()
        runCatching { cam.move(CameraUpdateFactory.newLatLngBounds(b, (60 * density).toInt())) }
    }

    val looping = loop && origin != null
    val links = remember(ordered, looping) { Tour.mapsLinks(ordered, if (looping) origin else null) }
    val metres = remember(ordered, looping) { Tour.length(origin, ordered, looping) }

    Box(Modifier.fillMaxSize().background(Bg)) {
        if (mapsConfigured) {
            GoogleMap(
                modifier = Modifier.fillMaxSize(),
                cameraPositionState = cam,
                properties = MapProperties(mapStyleOptions = style),
                uiSettings = MapUiSettings(zoomControlsEnabled = false, mapToolbarEnabled = false),
                contentPadding = PaddingValues(top = 70.dp, bottom = 260.dp),
                onMapLoaded = { loaded = true },
            ) {
                val icons = remember { TagIcons(density) }
                val numbers = remember { HashMap<Int, BitmapDescriptor>() }
                val path = listOfNotNull(origin) + ordered.map { LatLng(it.lat, it.lng) } +
                    (if (looping) listOfNotNull(origin) else emptyList())
                if (path.size > 1) {
                    Polyline(
                        points = path, color = Gold.copy(alpha = 0.8f), width = 3f * density,
                        pattern = listOf(Dash(14f * density), Gap(8f * density)),
                    )
                }
                ordered.forEachIndexed { i, t ->
                    key(t.id) {
                        Marker(
                            state = remember(t.lat, t.lng) { MarkerState(LatLng(t.lat, t.lng)) },
                            icon = numbers.getOrPut(i + 1) { numberIcon(density, i + 1) },
                            anchor = Offset(0.5f, 0.5f),
                            zIndex = 3f,
                            onClick = { skipped = skipped + t.id; true },
                        )
                    }
                }
                stars.filter { it.id in skipped }.forEach { t ->
                    key("off", t.id) {
                        Marker(
                            state = remember(t.lat, t.lng) { MarkerState(LatLng(t.lat, t.lng)) },
                            icon = icons.off,
                            anchor = Offset(0.5f, 0.5f),
                            onClick = { skipped = skipped - t.id; true },
                        )
                    }
                }
            }
        } else {
            MapPlaceholder()
        }

        Row(
            Modifier.statusBarsPadding().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(44.dp).shadow(6.dp, CircleShape).clip(CircleShape).background(CardBg).clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Spacer(Modifier.width(10.dp))
            Text(
                "⭐ Must-see tour" + (season?.let { " · $it" } ?: ""),
                Modifier.background(CardBg.copy(alpha = 0.92f), RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 10.dp),
                fontWeight = FontWeight.Bold,
            )
        }

        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(CardBg, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .navigationBarsPadding()
                .padding(20.dp),
        ) {
            Row(Modifier.fillMaxWidth()) {
                Stat("${ordered.size}", "Stops", Modifier.weight(1f), color = Gold)
                Stat(Geo.miles(metres), "Miles (approx)", Modifier.weight(1f))
                Stat("${skipped.size}", "Skipped", Modifier.weight(1f))
            }
            Spacer(Modifier.height(6.dp))
            Text("Tap a numbered pin to skip it; tap a grey one to add it back.", color = Muted, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("End back where I started", Modifier.weight(1f))
                Switch(
                    checked = looping, onCheckedChange = { loop = it }, enabled = origin != null,
                    colors = SwitchDefaults.colors(checkedTrackColor = Orange),
                )
            }
            Spacer(Modifier.height(10.dp))
            if (ordered.isEmpty()) {
                Text("No must-sees selected. Hold the TAG button while driving to mark one.", color = Muted)
            } else if (links.size == 1) {
                Button(
                    onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, links[0])) },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Orange),
                ) { Text("Start in Google Maps", fontSize = 18.sp, fontWeight = FontWeight.Bold) }
            } else {
                Text(
                    "Google Maps takes up to ${Tour.STOPS_PER_LEG} stops at a time, so this tour is in ${links.size} parts. " +
                        "Start part 2 when you finish part 1.",
                    color = Muted, fontSize = 13.sp,
                )
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    links.forEachIndexed { i, uri ->
                        val from = i * Tour.STOPS_PER_LEG + 1
                        val to = minOf((i + 1) * Tour.STOPS_PER_LEG, ordered.size)
                        val label = if (from > ordered.size) "Part ${i + 1}: back to start" else "Part ${i + 1}: stops $from–$to"
                        val open = { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                        if (i == 0) {
                            Button(
                                onClick = open, modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = Orange),
                            ) { Text(label, fontWeight = FontWeight.Bold) }
                        } else {
                            OutlinedButton(onClick = open, modifier = Modifier.fillMaxWidth()) { Text(label) }
                        }
                    }
                }
            }
        }
    }
}

