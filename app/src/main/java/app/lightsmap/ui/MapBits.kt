package app.lightsmap.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lightsmap.AppState
import app.lightsmap.BuildConfig
import app.lightsmap.Db
import app.lightsmap.Sync
import app.lightsmap.Tag
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.LatLng
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

val mapsConfigured: Boolean get() = BuildConfig.MAPS_API_KEY.isNotBlank()

/** Glowing dot marker icons. Must be created after the map has initialised. */
class TagIcons(density: Float) {
    val dot: BitmapDescriptor = dotIcon(density, TagRed.toArgb(), 8f, star = false)
    val star: BitmapDescriptor = dotIcon(density, Gold.toArgb(), 12f, star = true)
    val off: BitmapDescriptor = dotIcon(density, 0xFF6B7280.toInt(), 8f, star = false)

    private fun dotIcon(density: Float, color: Int, radiusDp: Float, star: Boolean): BitmapDescriptor {
        val r = radiusDp * density
        val glow = r * 1.9f
        val size = (glow * 2).toInt() + 2
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = size / 2f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color; p.alpha = 60
        c.drawCircle(cx, cx, glow, p)
        p.alpha = 255
        c.drawCircle(cx, cx, r, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 2f * density
        p.color = android.graphics.Color.WHITE
        c.drawCircle(cx, cx, r, p)
        if (star) {
            p.style = Paint.Style.FILL
            p.color = 0xFF3A2600.toInt()
            p.textSize = r * 1.25f
            p.textAlign = Paint.Align.CENTER
            c.drawText("★", cx, cx - (p.descent() + p.ascent()) / 2, p)
        }
        return BitmapDescriptorFactory.fromBitmap(bmp)
    }
}

/** Gold numbered stop marker for the tour preview. */
fun numberIcon(density: Float, n: Int, color: Int = Gold.toArgb()): BitmapDescriptor {
    val r = 13f * density
    val size = (r * 2 + 4 * density).toInt()
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val cx = size / 2f
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = color
    c.drawCircle(cx, cx, r, p)
    p.style = Paint.Style.STROKE; p.strokeWidth = 2f * density; p.color = android.graphics.Color.WHITE
    c.drawCircle(cx, cx, r, p)
    p.style = Paint.Style.FILL; p.color = 0xFF2A1C00.toInt()
    p.textSize = r * (if (n >= 10) 0.95f else 1.15f); p.textAlign = Paint.Align.CENTER
    p.isFakeBoldText = true
    c.drawText("$n", cx, cx - (p.descent() + p.ascent()) / 2, p)
    return BitmapDescriptorFactory.fromBitmap(bmp)
}

/**
 * Crosshair "move pin" mode: the pin stays fixed in the middle of the map while you pan
 * the map under it. Place it inside the same box as the map (with the map's content padding).
 */
@Composable
fun MoveCrosshair(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Icon(
            Icons.Filled.Place, null, tint = Orange,
            modifier = Modifier.size(48.dp).offset(y = (-22).dp),
        )
        Box(Modifier.size(6.dp).background(Color.White, CircleShape))
    }
}

@Composable
fun MoveBar(onCancel: () -> Unit, onSave: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(12.dp).background(CardBg, RoundedCornerShape(20.dp)).padding(16.dp),
    ) {
        Text("Move pin", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text("Pan and zoom the map until the pin sits on the house.", color = Muted, fontSize = 14.sp)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) { Text("Cancel") }
            androidx.compose.material3.Button(
                onClick = onSave, modifier = Modifier.weight(1f),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Orange),
            ) { Text("Save") }
        }
    }
}

/** Shown in place of the map until a Maps API key is added. */
@Composable
fun MapPlaceholder(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(Color(0xFF16181D)), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
            Icon(Icons.Filled.Place, null, tint = Muted, modifier = Modifier.size(48.dp))
            Spacer(Modifier.height(12.dp))
            Text("Map needs a Google Maps key", fontWeight = FontWeight.SemiBold)
            Text(
                "Add the MAPS_API_KEY secret to the GitHub repo and rebuild. Tagging still works meanwhile.",
                color = Muted, fontSize = 13.sp, textAlign = TextAlign.Center,
            )
        }
    }
}

/** Route shape drawn without a map: the Strava activity-card look, and free (no API calls). */
@Composable
fun RouteThumb(track: List<LatLng>, tags: List<Tag>, modifier: Modifier = Modifier) {
    Canvas(modifier.background(Color(0xFF15171C))) {
        val all = track + tags.map { LatLng(it.lat, it.lng) }
        if (all.isEmpty()) return@Canvas
        var minLat = all.minOf { it.latitude }; var maxLat = all.maxOf { it.latitude }
        var minLng = all.minOf { it.longitude }; var maxLng = all.maxOf { it.longitude }
        val minSpan = 0.002
        if (maxLat - minLat < minSpan) { val m = (maxLat + minLat) / 2; minLat = m - minSpan / 2; maxLat = m + minSpan / 2 }
        if (maxLng - minLng < minSpan) { val m = (maxLng + minLng) / 2; minLng = m - minSpan / 2; maxLng = m + minSpan / 2 }
        val k = cos(Math.toRadians((minLat + maxLat) / 2))
        val pad = 18.dp.toPx()
        val w = (maxLng - minLng) * k
        val h = maxLat - minLat
        val scale = min((size.width - 2 * pad) / w, (size.height - 2 * pad) / h)
        val ox = (size.width - w * scale) / 2
        val oy = (size.height - h * scale) / 2
        fun p(ll: LatLng) = Offset(
            (ox + (ll.longitude - minLng) * k * scale).toFloat(),
            (oy + (maxLat - ll.latitude) * scale).toFloat(),
        )
        if (track.size > 1) {
            val path = Path()
            track.forEachIndexed { i, ll -> val o = p(ll); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
            drawPath(path, Orange, style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawCircle(Color.White, 4.dp.toPx(), p(track.first()))
            drawCircle(Color(0xFF2E7D32), 3.dp.toPx(), p(track.first()))
        }
        tags.forEach { t ->
            val o = p(LatLng(t.lat, t.lng))
            val color = if (t.starred) Gold else TagRed
            drawCircle(color.copy(alpha = 0.3f), max(5f, 6.dp.toPx()), o)
            drawCircle(color, 3.dp.toPx(), o)
        }
    }
}

private val sheetTime = SimpleDateFormat("EEE MMM d · h:mm a", Locale.US)

/** Bottom sheet for one tagged house: star it, delete it, look at it, drive back to it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagSheet(tag: Tag, onMove: (() -> Unit)? = null, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun update(block: (Db) -> Unit) {
        scope.launch {
            withContext(Dispatchers.IO) { block(Db.get(context)) }
            AppState.changed()
            Sync.schedule(context)
            onDismiss()
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = CardBg) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(40.dp).background(if (tag.starred) Gold else TagRed, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(if (tag.starred) Icons.Filled.Star else Icons.Filled.LocationOn, null,
                        tint = if (tag.starred) Color(0xFF3A2600) else Color.White)
                }
                Spacer(Modifier.size(12.dp))
                Column {
                    Text(if (tag.starred) "Must-see" else "Lights", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    val acc = tag.accuracy?.let { " · ±${it.toInt()} m" } ?: ""
                    Text(sheetTime.format(Date(tag.ts)) + acc, color = Muted, fontSize = 13.sp)
                }
            }
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(onClick = { openStreetView(context, tag) }, modifier = Modifier.weight(1f)) {
                    Text("Street View")
                }
                FilledTonalButton(onClick = { openDirections(context, tag) }, modifier = Modifier.weight(1f)) {
                    Text("Directions")
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = { update { it.setStarred(tag.id, !tag.starred) } },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.Star, null, tint = Gold, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(if (tag.starred) "Unmark must-see" else "Mark must-see")
                }
                if (onMove != null) {
                    TextButton(onClick = { onDismiss(); onMove() }) { Text("Move pin") }
                }
                TextButton(onClick = { update { it.deleteTag(tag.id) } }) {
                    Icon(Icons.Filled.Delete, null, tint = TagRed, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("Delete", color = TagRed)
                }
            }
        }
    }
}

private fun openStreetView(context: Context, t: Tag) {
    val heading = t.heading?.let { "&heading=${it.toInt()}" } ?: ""
    open(context, "google.streetview:cbll=${t.lat},${t.lng}",
        "https://www.google.com/maps/@?api=1&map_action=pano&viewpoint=${t.lat},${t.lng}$heading")
}

private fun openDirections(context: Context, t: Tag) =
    open(context, "google.navigation:q=${t.lat},${t.lng}",
        "https://www.google.com/maps/dir/?api=1&destination=${t.lat},${t.lng}")

private fun open(context: Context, appUri: String, webUrl: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(appUri)).setPackage("com.google.android.apps.maps"))
    } catch (e: ActivityNotFoundException) {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(webUrl)))
    }
}
