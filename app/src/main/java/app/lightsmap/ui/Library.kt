package app.lightsmap.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.lightsmap.AppState
import app.lightsmap.Db
import app.lightsmap.Geo
import app.lightsmap.Session
import app.lightsmap.Tag
import com.google.android.gms.maps.model.LatLng
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Everything on the phone, shaped for the screens. Reloaded whenever data changes. */
data class Library(
    val sessions: List<Session>,
    val tracks: Map<Long, List<LatLng>>,
    val distances: Map<Long, Double>,
    val tags: List<Tag>,
) {
    val seasons: List<Int> =
        (sessions.map { it.season } + tags.map { it.season }).distinct().sortedDescending()

    fun tagsIn(sessionId: Long) = tags.filter { it.sessionId == sessionId }

    data class Totals(val drives: Int, val metres: Double, val lights: Int, val stars: Int)

    fun totals(season: Int?): Totals {
        val ss = sessions.filter { season == null || it.season == season }
        val ts = tags.filter { season == null || it.season == season }
        return Totals(ss.size, ss.sumOf { distances[it.id] ?: 0.0 }, ts.size, ts.count { it.starred })
    }

    companion object {
        fun load(context: Context): Library {
            val db = Db.get(context)
            val tracks = db.allCrumbs().groupBy { it.sessionId }
                .mapValues { (_, cs) -> cs.map { LatLng(it.lat, it.lng) } }
            return Library(
                sessions = db.sessions(),
                tracks = tracks,
                distances = tracks.mapValues { (_, pts) -> Geo.length(pts.map { it.latitude to it.longitude }) },
                tags = db.allTags(),
            )
        }
    }
}

@Composable
fun rememberLibrary(): Library? {
    val context = LocalContext.current
    val version by AppState.version.collectAsState()
    var lib by remember { mutableStateOf<Library?>(null) }
    LaunchedEffect(version) {
        lib = withContext(Dispatchers.IO) { Library.load(context) }
    }
    return lib
}
