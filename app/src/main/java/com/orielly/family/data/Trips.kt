package com.orielly.family.data

import android.location.Location
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.util.Date

data class TrailPoint(val lat: Double, val lng: Double, val at: Long)

/** A stretch of driving/walking between two places where the person stayed a while. */
data class Trip(
    val points: List<TrailPoint>,
    val startAt: Long,
    val endAt: Long,
    val meters: Double,
    val ongoing: Boolean,
) {
    val start get() = points.first()
    val end get() = points.last()
}

/**
 * Route history: each phone saves a point every time it moves, under
 * families/{fid}/trails/{uid}/points. Points older than a day are deleted.
 */
object Trails {
    const val KEEP_MS = 24 * 60 * 60_000L

    fun points(fid: String, uid: String) =
        FirebaseFirestore.getInstance().collection("families").document(fid)
            .collection("trails").document(uid).collection("points")

    fun recent(fid: String, uid: String): Flow<List<TrailPoint>> = callbackFlow {
        val since = Timestamp(Date(System.currentTimeMillis() - KEEP_MS))
        val reg = points(fid, uid)
            .whereGreaterThan("at", since)
            .orderBy("at", Query.Direction.ASCENDING)
            .addSnapshotListener { s, e ->
                if (s == null) { if (e != null) trySend(emptyList()); return@addSnapshotListener }
                trySend(s.documents.mapNotNull { d ->
                    TrailPoint(
                        lat = d.getDouble("lat") ?: return@mapNotNull null,
                        lng = d.getDouble("lng") ?: return@mapNotNull null,
                        at = d.getTimestamp("at")?.toDate()?.time ?: return@mapNotNull null,
                    )
                })
            }
        awaitClose { reg.remove() }
    }

    fun distance(a: TrailPoint, b: TrailPoint): Double {
        val out = FloatArray(1)
        Location.distanceBetween(a.lat, a.lng, b.lat, b.lng, out)
        return out[0].toDouble()
    }

    private fun length(pts: List<TrailPoint>) =
        pts.zipWithNext().sumOf { (a, b) -> distance(a, b) }

    private const val STAY_RADIUS_M = 150.0
    private const val STAY_MIN_MS = 8 * 60_000L
    private const val MIN_TRIP_M = 300.0

    /** Splits the day's points into trips, using places they stayed 8+ minutes as the breaks. */
    fun trips(all: List<TrailPoint>, now: Long = System.currentTimeMillis()): List<Trip> {
        val pts = all.filter { it.at >= now - KEEP_MS }.sortedBy { it.at }
        if (pts.size < 2) return emptyList()

        // Find stays: runs of points that remain within STAY_RADIUS of the run's first point.
        val stays = mutableListOf<IntRange>()
        var i = 0
        while (i < pts.size) {
            var j = i
            while (j + 1 < pts.size && distance(pts[i], pts[j + 1]) <= STAY_RADIUS_M) j++
            // A stay that is still going (last point, phone not moving) also counts once long enough,
            // or when it's the latest point and the phone has been there since.
            val lastsUntil = if (j == pts.size - 1) maxOf(pts[j].at, now) else pts[j].at
            if (lastsUntil - pts[i].at >= STAY_MIN_MS) {
                stays += i..j
                i = j + 1
            } else {
                i++
            }
        }

        val trips = mutableListOf<Trip>()
        fun add(from: Int, to: Int, ongoing: Boolean) {
            if (to <= from) return
            val seg = pts.subList(from, to + 1)
            val m = length(seg)
            if (m >= MIN_TRIP_M) trips += Trip(seg.toList(), seg.first().at, seg.last().at, m, ongoing)
        }

        if (stays.isEmpty()) {
            add(0, pts.size - 1, ongoing = now - pts.last().at < 15 * 60_000L)
            return trips.reversed()
        }
        add(0, stays.first().first, ongoing = false)
        stays.zipWithNext().forEach { (a, b) -> add(a.last, b.first, ongoing = false) }
        val last = stays.last()
        if (last.last < pts.size - 1) add(last.last, pts.size - 1, ongoing = now - pts.last().at < 15 * 60_000L)
        return trips.reversed() // newest first
    }
}
