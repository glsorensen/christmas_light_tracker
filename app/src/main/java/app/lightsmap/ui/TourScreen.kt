package app.lightsmap.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import app.lightsmap.ActiveTour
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
    val densityObj = LocalDensity.current
    val density = densityObj.density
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
    val legs = remember(ordered, looping) { Tour.legs(ordered, if (looping) origin else null) }
    val metres = remember(ordered, looping) { Tour.length(origin, ordered, looping) }
    val active by ActiveTour.state.collectAsState()
    // Pick up where you left off if this is the tour that's running.
    var part by remember(legs) {
        val a = active
        mutableIntStateOf(
            if (a != null && a.legs.map { it.uri } == legs.map { it.uri })
                (if (a.arrived) a.index + 1 else a.index).coerceAtMost(legs.lastIndex).coerceAtLeast(0)
            else 0
        )
    }
    var panelHeight by remember { mutableStateOf(220.dp) }
    val partRange = (part * Tour.STOPS_PER_LEG) until ((part + 1) * Tour.STOPS_PER_LEG)

    // When you pick a part, frame its stops.
    LaunchedEffect(part, loaded, legs.size) {
        if (!loaded || legs.size < 2) return@LaunchedEffect
        val pts = ordered.filterIndexed { i, _ -> i in partRange }.map { LatLng(it.lat, it.lng) }
        if (pts.size < 2) return@LaunchedEffect
        val b = LatLngBounds.builder().apply { pts.forEach { include(it) } }.build()
        runCatching { cam.animate(CameraUpdateFactory.newLatLngBounds(b, (60 * density).toInt()), 500) }
    }

    Box(Modifier.fillMaxSize().background(Bg)) {
        if (mapsConfigured) {
            GoogleMap(
                modifier = Modifier.fillMaxSize(),
                cameraPositionState = cam,
                properties = MapProperties(mapStyleOptions = style),
                uiSettings = MapUiSettings(zoomControlsEnabled = false, mapToolbarEnabled = false),
                contentPadding = PaddingValues(top = 70.dp, bottom = panelHeight),
                onMapLoaded = { loaded = true },
            ) {
                val icons = remember { TagIcons(density) }
                val numbers = remember { HashMap<Int, BitmapDescriptor>() }
                val path = listOfNotNull(origin) + ordered.map { LatLng(it.lat, it.lng) } +
                    (if (looping) listOfNotNull(origin) else emptyList())
                if (path.size > 1) {
                    Polyline(
                        points = path, color = Gold.copy(alpha = 0.7f), width = 3f * density,
                        pattern = listOf(Dash(14f * density), Gap(8f * density)),
                    )
                }
                ordered.forEachIndexed { i, t ->
                    key(t.id) {
                        val inPart = legs.size < 2 || i in partRange
                        Marker(
                            state = remember(t.lat, t.lng) { MarkerState(LatLng(t.lat, t.lng)) },
                            icon = numbers.getOrPut(i + 1) { numberIcon(density, i + 1) },
                            anchor = Offset(0.5f, 0.5f),
                            alpha = if (inPart) 1f else 0.35f,
                            zIndex = if (inPart) 4f else 3f,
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

        // Compact panel: never more than ~40% of the screen, so the map stays visible.
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .onSizeChanged { panelHeight = with(densityObj) { it.height.toDp() } }
                .background(CardBg, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .navigationBarsPadding()
                .heightIn(max = 340.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 14.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${ordered.size} stops", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Gold)
                Text("  ·  ~${Geo.miles(metres)} mi" + if (skipped.isNotEmpty()) "  ·  ${skipped.size} skipped" else "",
                    color = Muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Text("Loop", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.width(6.dp))
                Switch(
                    checked = looping, onCheckedChange = { loop = it }, enabled = origin != null,
                    colors = SwitchDefaults.colors(checkedTrackColor = Orange),
                )
            }
            if (ordered.isEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text("No must-sees selected. Hold the TAG button while driving to mark one.", color = Muted)
            } else {
                if (legs.size > 1) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        legs.forEachIndexed { i, leg ->
                            val done = active?.let { a -> a.legs.map { it.uri } == legs.map { it.uri } && (i < a.index || (i == a.index && a.arrived)) } == true
                            FilterChip(
                                selected = part == i,
                                onClick = { part = i },
                                label = { Text((if (done) "✓ " else "") + "Part ${i + 1} · " + leg.label.removePrefix("Stops ")) },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = CardBg2, selectedContainerColor = Orange, selectedLabelColor = Color.White,
                                ),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { ActiveTour.start(context, legs, part) },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Orange),
                ) {
                    Text(
                        if (legs.size > 1) "Start part ${part + 1} of ${legs.size} in Google Maps" else "Start in Google Maps",
                        fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    if (legs.size > 1) "Google Maps takes 10 stops at a time. When you reach the end of a part, " +
                        "you'll get a notification to start the next one. Tap a pin to skip it."
                    else "Tap a pin to skip it; tap a grey one to add it back.",
                    color = Muted, fontSize = 12.sp,
                )
            }
        }
    }
}
