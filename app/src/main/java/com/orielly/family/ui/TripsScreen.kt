package com.orielly.family.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.orielly.family.data.TrailPoint
import com.orielly.family.data.Trails
import com.orielly.family.data.Trip
import kotlinx.coroutines.delay
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.text.SimpleDateFormat
import java.util.Locale

@Composable
fun TripsScreen(fid: String, uid: String, people: People, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val flow = remember(fid, uid) { Trails.recent(fid, uid) }
    val points by flow.collectAsState(initial = null)
    val now by produceState(System.currentTimeMillis()) {
        while (true) { delay(60_000); value = System.currentTimeMillis() }
    }
    val trips = remember(points, now) { points?.let { Trails.trips(it, now) } ?: emptyList() }
    var selected by remember { mutableStateOf<Int?>(null) }
    val color = people.color(uid)
    val name = if (uid == people.me) "Your" else people.name(uid) + "'s"

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Column(Modifier.weight(1f)) {
                Text("$name trips", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                val miles = trips.sumOf { it.meters } / 1609.34
                Text(
                    if (points == null) "Loading…"
                    else "Last 24 hours · ${trips.size} trip${if (trips.size == 1) "" else "s"} · ${"%.1f".format(miles)} mi",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (selected != null) TextButton(onClick = { selected = null }) { Text("Show all") }
        }

        Box(Modifier.fillMaxWidth().weight(1f)) {
            TrailMap(points ?: emptyList(), trips, selected, color, Modifier.fillMaxSize())
            if (points != null && trips.isEmpty()) {
                Surface(
                    Modifier.align(Alignment.Center).padding(24.dp),
                    shape = MaterialTheme.shapes.large, tonalElevation = 3.dp, shadowElevation = 4.dp
                ) {
                    Text(
                        if (points!!.isEmpty()) "No location history yet.\nIt starts saving once location sharing is on."
                        else "No trips in the last 24 hours",
                        Modifier.padding(16.dp)
                    )
                }
            }
        }

        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 320.dp),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(trips) { i, t ->
                TripRow(t, color, isSelected = selected == i) { selected = if (selected == i) null else i }
            }
        }
    }
}

private val clock = SimpleDateFormat("h:mm a", Locale.getDefault())

@Composable
private fun TripRow(t: Trip, color: Color, isSelected: Boolean, onClick: () -> Unit) {
    val from = rememberAddress(t.start.lat, t.start.lng)
    val to = rememberAddress(t.end.lat, t.end.lng)
    val mins = ((t.endAt - t.startAt) / 60_000L).coerceAtLeast(1)
    val duration = if (mins >= 60) "${mins / 60} h ${mins % 60} min" else "$mins min"
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if (isSelected) color.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .then(if (isSelected) Modifier.border(1.5.dp, color, RoundedCornerShape(14.dp)) else Modifier)
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(10.dp).background(Color(0xFF2E9E5B), CircleShape))
            Box(Modifier.width(2.dp).height(22.dp).background(color.copy(alpha = 0.6f)))
            Box(Modifier.size(10.dp).background(Color(0xFFD64545), CircleShape))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "${clock.format(t.startAt)} – ${if (t.ongoing) "now" else clock.format(t.endAt)}",
                fontWeight = FontWeight.SemiBold
            )
            Text(from ?: "…", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (t.ongoing) "On the move" else (to ?: "…"),
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text("${"%.1f".format(t.meters / 1609.34)} mi", fontWeight = FontWeight.Medium)
            Text(duration, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun TrailMap(points: List<TrailPoint>, trips: List<Trip>, selected: Int?, color: Color, modifier: Modifier) {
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
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) map.onResume()
            if (e == Lifecycle.Event.ON_PAUSE) map.onPause()
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); map.onDetach() }
    }
    val memo = remember { object { var key: Any? = null } }
    val argb = color.toArgb()
    val density = ctx.resources.displayMetrics.density

    AndroidView(factory = { map }, modifier = modifier, update = { m ->
        m.overlays.clear()
        trips.forEachIndexed { i, t ->
            val on = selected == null || selected == i
            m.overlays.add(Polyline(m).apply {
                setPoints(t.points.map { GeoPoint(it.lat, it.lng) })
                outlinePaint.color = if (on) argb else (argb and 0x00FFFFFF) or 0x55000000
                outlinePaint.strokeWidth = (if (selected == i) 7f else 5f) * density
                outlinePaint.strokeCap = Paint.Cap.ROUND
                outlinePaint.isAntiAlias = true
            })
        }
        val shown = selected?.let { trips.getOrNull(it) }
        val ends = if (shown != null) listOf(shown) else trips
        ends.forEach { t ->
            m.overlays.add(dot(m, ctx, t.start, 0xFF2E9E5B.toInt(), "Start ${clock.format(t.startAt)}"))
            m.overlays.add(dot(m, ctx, t.end, 0xFFD64545.toInt(), if (t.ongoing) "Latest" else "End ${clock.format(t.endAt)}"))
        }
        // Re-frame the map when what's shown changes
        val key = listOf(selected, trips.size, points.size > 0)
        if (key != memo.key) {
            memo.key = key
            val geo = (shown?.points ?: trips.flatMap { it.points }.ifEmpty { points })
                .map { GeoPoint(it.lat, it.lng) }
            if (geo.isNotEmpty()) m.post {
                if (geo.size == 1) { m.controller.setZoom(15.0); m.controller.setCenter(geo[0]) }
                else {
                    m.zoomToBoundingBox(BoundingBox.fromGeoPoints(geo).increaseByScale(1.3f), false, (32 * density).toInt())
                    if (m.zoomLevelDouble > 17) m.controller.setZoom(17.0)
                }
            }
        }
        m.invalidate()
    })
}

private fun dot(m: MapView, ctx: Context, p: TrailPoint, color: Int, label: String) = Marker(m).apply {
    position = GeoPoint(p.lat, p.lng)
    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
    icon = dotDrawable(ctx, color)
    title = label
}

private fun dotDrawable(ctx: Context, color: Int): Drawable {
    val d = ctx.resources.displayMetrics.density
    val s = (16 * d).toInt()
    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = android.graphics.Color.WHITE
    c.drawCircle(s / 2f, s / 2f, s / 2f, p)
    p.color = color
    c.drawCircle(s / 2f, s / 2f, s / 2f - 3 * d, p)
    return BitmapDrawable(ctx.resources, bmp)
}
