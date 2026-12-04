package com.orielly.family.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.location.Geocoder
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.orielly.family.data.MemberLocation
import com.orielly.family.data.Repo
import com.orielly.family.util.Intents
import com.orielly.family.util.Sharing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker

private data class Pin(val uid: String, val lat: Double, val lng: Double, val name: String, val color: Int)
private data class Focus(val id: Long, val point: GeoPoint?) // null point = fit everyone

@Composable
fun MapScreen(
    locations: List<MemberLocation>,
    people: People,
    fid: String,
    sharingOn: Boolean,
    hasBackground: Boolean,
    onEnableSharing: () -> Unit,
    onFixBackground: () -> Unit,
) {
    val ctx = LocalContext.current
    val byUid = remember(locations) { locations.associateBy { it.uid } }
    val pins = remember(locations, people) {
        locations.filter { it.sharing && it.uid in people.ids }
            .map { Pin(it.uid, it.lat, it.lng, people.name(it.uid), people.color(it.uid).toArgb()) }
    }
    var focus by remember { mutableStateOf<Focus?>(null) }
    var tripsFor by remember { mutableStateOf<String?>(null) }
    tripsFor?.let { who ->
        TripsScreen(fid, who, people) { tripsFor = null }
        return
    }

    val now by produceState(System.currentTimeMillis()) {
        while (true) { delay(30_000); value = System.currentTimeMillis() }
    }

    Column(Modifier.fillMaxSize()) {
        // ----- banners -----
        when {
            people.partner == null -> Banner(
                "Invite your wife",
                "On her phone, install this app and join with code $fid.",
                "Share code"
            ) { Intents.shareText(ctx, "Join me on our O'Rielly Family app. Our family code is $fid") }
            !sharingOn -> Banner(
                "Your location is off",
                "Turn it on so ${people.name(people.partner)} can see where you are.",
                "Turn on", onEnableSharing
            )
            !hasBackground -> Banner(
                "Only sharing while the app is open",
                "Set location to \"Allow all the time\" to keep sharing in the background.",
                "Fix", onFixBackground
            )
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            OsmMap(pins, focus, Modifier.fillMaxSize())
            if (pins.isEmpty()) {
                Surface(
                    Modifier.align(Alignment.Center).padding(24.dp),
                    shape = MaterialTheme.shapes.large, tonalElevation = 3.dp, shadowElevation = 4.dp
                ) {
                    Text("No one is sharing yet", Modifier.padding(16.dp))
                }
            }
            if (pins.size > 1) {
                SmallFloatingActionButton(
                    onClick = { focus = Focus(System.nanoTime(), null) },
                    modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)
                ) { Icon(Icons.Default.ZoomOutMap, contentDescription = "Show everyone") }
            }
        }

        // ----- people -----
        Column(
            Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            people.ids.forEach { uid ->
                val loc = byUid[uid]
                PersonCard(
                    name = people.name(uid) + if (uid == people.me) " (you)" else "",
                    color = people.color(uid),
                    loc = loc?.takeIf { it.sharing },
                    now = now,
                    isMe = uid == people.me,
                    onFocus = { loc?.let { focus = Focus(System.nanoTime(), GeoPoint(it.lat, it.lng)) } },
                    onRefresh = {
                        if (uid == people.me) Sharing.start(ctx) else Repo.ping(fid, uid, people.me)
                        Toast.makeText(ctx, "Asking for a fresh location…", Toast.LENGTH_SHORT).show()
                    },
                    onDirections = { loc?.let { Intents.directions(ctx, it.lat, it.lng) } },
                    onTrips = { tripsFor = uid },
                )
            }
        }
    }
}

@Composable
private fun Banner(title: String, body: String, action: String, onClick: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Spacer(Modifier.width(8.dp))
            Button(onClick = onClick) { Text(action) }
        }
    }
}

@Composable
private fun PersonCard(
    name: String, color: Color, loc: MemberLocation?, now: Long, isMe: Boolean,
    onFocus: () -> Unit, onRefresh: () -> Unit, onDirections: () -> Unit, onTrips: () -> Unit,
) {
    val address = rememberAddress(loc?.lat, loc?.lng)
    val updated = loc?.updatedAt?.time
    val stale = updated != null && now - updated > 30 * 60_000L
    ElevatedCard(onClick = onFocus, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).background(color, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(name.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        loc == null -> "Not sharing location"
                        address != null -> address
                        else -> "Finding address…"
                    },
                    style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                if (loc != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val ago = updated?.let {
                            if (now - it < 60_000L) "Just now"
                            else DateUtils.getRelativeTimeSpanString(it, now, DateUtils.MINUTE_IN_MILLIS).toString()
                        } ?: "Updating…"
                        Text(
                            ago,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (stale) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        loc.battery?.let { b ->
                            Spacer(Modifier.width(10.dp))
                            Icon(
                                if (loc.charging) Icons.Default.BatteryChargingFull else Icons.Default.BatteryStd, null,
                                Modifier.size(14.dp),
                                tint = if (b <= 15 && !loc.charging) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text("$b%", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            IconButton(onClick = onTrips) { Icon(Icons.Default.Timeline, contentDescription = "Trips in the last 24 hours") }
            IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, contentDescription = "Refresh location") }
            if (!isMe && loc != null) {
                IconButton(onClick = onDirections) { Icon(Icons.Default.Directions, contentDescription = "Directions") }
            } else if (loc != null) {
                IconButton(onClick = onFocus) { Icon(Icons.Default.LocationOn, contentDescription = "Show on map") }
            }
        }
    }
}

@Composable
internal fun rememberAddress(lat: Double?, lng: Double?): String? {
    val ctx = LocalContext.current
    // Round so we only look up again after moving ~50 m
    val key = if (lat == null || lng == null) null else "%.3f,%.3f".format(lat, lng)
    val state = produceState<String?>(null, key) {
        if (lat == null || lng == null) { value = null; return@produceState }
        value = withContext(Dispatchers.IO) {
            try {
                @Suppress("DEPRECATION")
                Geocoder(ctx).getFromLocation(lat, lng, 1)?.firstOrNull()?.let { a ->
                    val street = a.thoroughfare?.let { t -> listOfNotNull(a.subThoroughfare, t).joinToString(" ") }
                    listOfNotNull(street, a.locality).joinToString(", ").ifBlank { a.getAddressLine(0) }
                }
            } catch (e: Exception) {
                null
            }
        } ?: "%.4f, %.4f".format(lat, lng)
    }
    return state.value
}

@Composable
private fun OsmMap(pins: List<Pin>, focus: Focus?, modifier: Modifier) {
    val ctx = LocalContext.current
    val map = remember {
        MapView(ctx).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            isTilesScaledToDpi = true
            controller.setZoom(4.0)
            controller.setCenter(GeoPoint(39.8, -98.6))
        }
    }
    val memo = remember { MapMemo() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> map.onResume()
                Lifecycle.Event.ON_PAUSE -> map.onPause()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            map.onDetach()
        }
    }

    AndroidView(factory = { map }, modifier = modifier, update = { m ->
        m.overlays.removeAll { it is Marker }
        val points = pins.map { p ->
            val gp = GeoPoint(p.lat, p.lng)
            m.overlays.add(Marker(m).apply {
                position = gp
                title = p.name
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                icon = memo.icon(ctx, p.color, p.name.take(1).uppercase())
            })
            gp
        }
        if (focus != null && focus.id != memo.focusId) {
            memo.focusId = focus.id
            if (focus.point == null) fit(m, points) else m.controller.animateTo(focus.point, 16.0, 600L)
        } else if (!memo.fitted && points.isNotEmpty()) {
            memo.fitted = true
            fit(m, points)
        }
        m.invalidate()
    })
}

private class MapMemo {
    var fitted = false
    var focusId = -1L
    private val icons = HashMap<String, Drawable>()
    fun icon(ctx: Context, color: Int, letter: String): Drawable =
        icons.getOrPut("$color$letter") { pinDrawable(ctx, color, letter) }
}

private fun fit(m: MapView, points: List<GeoPoint>) {
    if (points.isEmpty()) return
    m.post {
        if (points.size == 1) {
            m.controller.setZoom(15.5)
            m.controller.setCenter(points[0])
        } else {
            val box = BoundingBox.fromGeoPoints(points).increaseByScale(1.5f)
            m.zoomToBoundingBox(box, false, 120)
            if (m.zoomLevelDouble > 16.5) m.controller.setZoom(16.5)
        }
    }
}

private fun pinDrawable(ctx: Context, color: Int, letter: String): Drawable {
    val d = ctx.resources.displayMetrics.density
    val w = (44 * d).toInt()
    val h = (56 * d).toInt()
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val r = w / 2f
    // pointer
    p.color = android.graphics.Color.WHITE
    c.drawPath(Path().apply {
        moveTo(r - 10 * d, w - 12 * d); lineTo(r, h.toFloat()); lineTo(r + 10 * d, w - 12 * d); close()
    }, p)
    // ring + fill
    c.drawCircle(r, r, r, p)
    p.color = color
    c.drawCircle(r, r, r - 3 * d, p)
    c.drawPath(Path().apply {
        moveTo(r - 7 * d, w - 9 * d); lineTo(r, h - 4 * d); lineTo(r + 7 * d, w - 9 * d); close()
    }, p)
    // initial
    p.color = android.graphics.Color.WHITE
    p.textSize = 20 * d
    p.textAlign = Paint.Align.CENTER
    p.typeface = Typeface.DEFAULT_BOLD
    c.drawText(letter, r, r - (p.descent() + p.ascent()) / 2, p)
    return BitmapDrawable(ctx.resources, bmp)
}
