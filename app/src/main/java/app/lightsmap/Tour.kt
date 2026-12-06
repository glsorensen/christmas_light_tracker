package app.lightsmap

import android.net.Uri
import com.google.android.gms.maps.model.LatLng

/**
 * Orders stops into a short driving loop: nearest-neighbour to start, then 2-opt to remove crossings.
 * Uses straight-line distance, which is good enough to get a sensible order; Google Maps does the real routing.
 */
object Tour {
    /** Google Maps URLs allow up to 9 waypoints plus a destination per trip. */
    const val STOPS_PER_LEG = 10

    fun plan(origin: LatLng?, stops: List<Tag>, loop: Boolean): List<Tag> {
        if (stops.size <= 1) return stops
        val pts = stops.map { LatLng(it.lat, it.lng) }
        val start = origin ?: pts.first()

        // Nearest neighbour from the start point.
        val left = pts.indices.toMutableList()
        val order = mutableListOf<Int>()
        var cur = start
        while (left.isNotEmpty()) {
            val next = left.minBy { d(cur, pts[it]) }
            order += next; left.removeAt(left.indexOf(next)); cur = pts[next]
        }

        // 2-opt on the path start → stops (→ start if looping).
        fun pathLen(o: List<Int>): Double {
            var total = d(start, pts[o.first()])
            for (i in 1 until o.size) total += d(pts[o[i - 1]], pts[o[i]])
            if (loop) total += d(pts[o.last()], start)
            return total
        }
        var best = order.toList()
        var bestLen = pathLen(best)
        var improved = stops.size <= 150 // 2-opt is O(n³); skip it for huge tours
        var rounds = 0
        while (improved && rounds < 50) {
            improved = false; rounds++
            for (i in 0 until best.size - 1) {
                for (k in i + 1 until best.size) {
                    val candidate = best.subList(0, i) + best.subList(i, k + 1).reversed() + best.subList(k + 1, best.size)
                    val len = pathLen(candidate)
                    if (len < bestLen - 0.5) { best = candidate; bestLen = len; improved = true }
                }
            }
        }
        return best.map { stops[it] }
    }

    /** Straight-line length of the tour in metres. */
    fun length(origin: LatLng?, ordered: List<Tag>, loop: Boolean): Double {
        if (ordered.isEmpty()) return 0.0
        val pts = buildList {
            origin?.let { add(it) }
            ordered.forEach { add(LatLng(it.lat, it.lng)) }
            if (loop && origin != null) add(origin)
        }
        return Geo.length(pts.map { it.latitude to it.longitude })
    }

    /**
     * Google Maps navigation links, split into legs. The first leg starts from wherever the phone is
     * (no origin given); each later leg starts at the previous leg's last stop.
     */
    fun mapsLinks(ordered: List<Tag>, loopBackTo: LatLng?): List<Uri> {
        val stops = ordered.map { LatLng(it.lat, it.lng) } + listOfNotNull(loopBackTo)
        val legs = stops.chunked(STOPS_PER_LEG)
        return legs.mapIndexed { i, leg ->
            val b = Uri.parse("https://www.google.com/maps/dir/").buildUpon()
                .appendQueryParameter("api", "1")
                .appendQueryParameter("travelmode", "driving")
                .appendQueryParameter("destination", ll(leg.last()))
            if (i > 0) b.appendQueryParameter("origin", ll(legs[i - 1].last()))
            if (leg.size > 1) b.appendQueryParameter("waypoints", leg.dropLast(1).joinToString("|") { ll(it) })
            b.build()
        }
    }

    /** The tour split into Google Maps-sized parts, with where each part ends (for arrival detection). */
    fun legs(ordered: List<Tag>, loopBackTo: LatLng?): List<ActiveTour.Leg> {
        val uris = mapsLinks(ordered, loopBackTo)
        val stops = ordered.map { LatLng(it.lat, it.lng) } + listOfNotNull(loopBackTo)
        return stops.chunked(STOPS_PER_LEG).mapIndexed { i, leg ->
            val from = i * STOPS_PER_LEG + 1
            val to = minOf((i + 1) * STOPS_PER_LEG, ordered.size)
            ActiveTour.Leg(
                uri = uris[i].toString(),
                endLat = leg.last().latitude, endLng = leg.last().longitude,
                label = if (from > ordered.size) "Back to start" else "Stops $from–$to",
            )
        }
    }

    private fun ll(p: LatLng) = "${p.latitude},${p.longitude}"
    private fun d(a: LatLng, b: LatLng) = Geo.distance(a.latitude, a.longitude, b.latitude, b.longitude)
}
