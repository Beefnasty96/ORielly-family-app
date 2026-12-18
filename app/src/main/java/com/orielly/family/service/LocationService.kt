package com.orielly.family.service

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
import com.orielly.family.data.AppState
import com.orielly.family.data.CalEvent
import com.orielly.family.data.Prefs
import com.orielly.family.data.Repo
import com.orielly.family.data.Trails
import com.orielly.family.game.MancalaRepo
import com.orielly.family.game.MarbleRepo
import com.orielly.family.game.BloxRepo
import com.orielly.family.util.Fmt
import com.orielly.family.util.Perms
import java.time.LocalDate
import java.util.Date

/**
 * Runs while location sharing is on. It:
 *  - uploads this phone's location every few minutes (or after moving ~30 m)
 *  - sends a fresh location immediately when the other person taps "refresh"
 *  - shows notifications for new messages and new calendar items
 */
class LocationService : Service() {
    companion object {
        private const val HEARTBEAT_MS = 15 * 60_000L
    }

    private var fused: FusedLocationProviderClient? = null
    private val listeners = mutableListOf<ListenerRegistration>()
    private var started = false
    private var uid: String = ""
    private var fid: String = ""
    private var names: Map<String, String> = emptyMap()

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.lastLocation?.let { upload(it) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(Notifs.ONGOING_ID, Notifs.ongoing(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(Notifs.ONGOING_ID, Notifs.ongoing(this))
            }
        } catch (e: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) {
            started = true
            if (!begin()) {
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_STICKY
    }

    private fun begin(): Boolean {
        uid = FirebaseAuth.getInstance().currentUser?.uid ?: return false
        fid = Prefs.familyId(this) ?: return false
        if (!Perms.fine(this)) return false

        val client = LocationServices.getFusedLocationProviderClient(this)
        fused = client
        // About once a minute while moving (for smooth trip routes); nothing while parked.
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 60_000L)
            .setMinUpdateIntervalMillis(30_000L)
            .setMinUpdateDistanceMeters(40f)
            .build()
        try {
            client.requestLocationUpdates(request, callback, Looper.getMainLooper())
        } catch (e: SecurityException) {
            return false
        }
        pushNow()
        handler.postDelayed(heartbeat, HEARTBEAT_MS)

        val family = Repo.fam(fid)
        val since = Timestamp.now()

        listeners += family.addSnapshotListener { s, _ ->
            @Suppress("UNCHECKED_CAST")
            (s?.get("names") as? Map<String, Any?>)?.let { m -> names = m.mapValues { it.value?.toString() ?: "" } }
        }

        // Someone tapped refresh on my location
        listeners += family.collection("pings").document(uid).addSnapshotListener { s, _ ->
            val at = s?.getTimestamp("at") ?: return@addSnapshotListener
            if (at > since) pushNow()
        }

        // New messages from the other person
        listeners += family.collection("messages").whereGreaterThan("at", since)
            .addSnapshotListener { s, _ ->
                s ?: return@addSnapshotListener
                for (ch in s.documentChanges) {
                    if (ch.type != DocumentChange.Type.ADDED) continue
                    val from = ch.document.getString("from") ?: continue
                    if (from == uid) continue
                    if (AppState.foreground && AppState.chatVisible) continue
                    Notifs.message(this, nameOf(from), ch.document.getString("text") ?: "")
                }
            }

        // Keep event alarms up to date, including ones the other person sets
        listeners += family.collection("events").addSnapshotListener { s, _ ->
            s ?: return@addSnapshotListener
            val events = s.documents.mapNotNull { d ->
                CalEvent(
                    id = d.id,
                    title = d.getString("title") ?: return@mapNotNull null,
                    date = d.getString("date") ?: return@mapNotNull null,
                    time = d.getString("time"),
                    who = d.getString("who") ?: "both",
                    notes = "",
                    createdBy = d.getString("createdBy") ?: "",
                    reminders = (d.get("reminders") as? List<*>)?.filterIsInstance<String>() ?: emptyList(),
                )
            }
            Reminders.sync(this, events)
        }

        // Mancala: tell me when it's my turn
        listeners += family.collection("games").document("mancala").addSnapshotListener { s, _ ->
            val g = MancalaRepo.parse(s) ?: return@addSnapshotListener
            val at = s?.getTimestamp("updatedAt") ?: return@addSnapshotListener
            if (at <= since || g.lastBy == null || g.lastBy == uid) return@addSnapshotListener
            if (AppState.foreground && AppState.gamesVisible) return@addSnapshotListener
            val by = nameOf(g.lastBy)
            val me = g.playerIndex(uid)
            if (me < 0) return@addSnapshotListener
            when {
                g.over -> Notifs.game(
                    this, "Mancala: game over",
                    when (g.winner) { uid -> "You won!"; "tie" -> "It's a tie."; else -> "$by won this one. Rematch?" },
                    "mancala"
                )
                g.turn == me -> Notifs.game(
                    this, "Your turn in Mancala",
                    if (g.moves == 0) "$by started a new game" else "$by made a move",
                    "mancala"
                )
            }
        }

        // Marble Drop: same idea
        listeners += family.collection("games").document("marbles").addSnapshotListener { s, _ ->
            val g = MarbleRepo.parse(s) ?: return@addSnapshotListener
            val at = s?.getTimestamp("updatedAt") ?: return@addSnapshotListener
            if (at <= since || g.lastBy == null || g.lastBy == uid) return@addSnapshotListener
            if (AppState.foreground && AppState.gamesVisible) return@addSnapshotListener
            val by = nameOf(g.lastBy)
            val me = g.playerIndex(uid)
            if (me < 0) return@addSnapshotListener
            val dropped = g.fallenBy[g.lastBy] ?: 0
            when {
                g.over -> Notifs.game(
                    this, "Marble Drop: game over",
                    when (g.winner) { uid -> "You won!"; "tie" -> "It's a tie."; else -> "$by won this one. Rematch?" },
                    "marbles"
                )
                g.turn == me -> Notifs.game(
                    this, "Your turn in Marble Drop",
                    if (g.moves == 0) "$by started a new game" else "$by pulled a stick ($dropped dropped so far)",
                    "marbles"
                )
            }
        }

        // Block Battle
        listeners += family.collection("games").document("blox").addSnapshotListener { s, _ ->
            val g = BloxRepo.parse(s) ?: return@addSnapshotListener
            val at = s?.getTimestamp("updatedAt") ?: return@addSnapshotListener
            if (at <= since || g.lastBy == null || g.lastBy == uid) return@addSnapshotListener
            if (AppState.foreground && AppState.gamesVisible) return@addSnapshotListener
            val by = nameOf(g.lastBy)
            val me = g.playerIndex(uid)
            if (me < 0) return@addSnapshotListener
            when {
                g.over -> Notifs.game(
                    this, "Block Battle: it's over",
                    when (g.winner) { uid -> "You won the battle!"; "tie" -> "It's a tie."; else -> "$by knocked off all your buddies. Rematch?" },
                    "blox"
                )
                g.turn == me -> Notifs.game(
                    this, "Your turn in Block Battle",
                    when {
                        g.moves == 0 -> "$by started a battle"
                        g.lastType == "bomb" -> "$by dropped a bomb on your castle! You have ${g.buddiesLeft(uid)} buddies left"
                        else -> "$by fired at your castle. You have ${g.buddiesLeft(uid)} buddies left"
                    },
                    "blox"
                )
            }
        }

        // New calendar items from the other person
        listeners += family.collection("events").whereGreaterThan("createdAt", since)
            .addSnapshotListener { s, _ ->
                s ?: return@addSnapshotListener
                for (ch in s.documentChanges) {
                    if (ch.type != DocumentChange.Type.ADDED) continue
                    val d = ch.document
                    val by = d.getString("createdBy") ?: continue
                    if (by == uid) continue
                    val title = d.getString("title") ?: continue
                    val day = d.getString("date")?.let { runCatching { Fmt.day(LocalDate.parse(it)) }.getOrNull() } ?: ""
                    val time = Fmt.time(d.getString("time"))?.let { " at $it" } ?: ""
                    Notifs.calendar(this, "${nameOf(by)} added to the calendar", "$title · $day$time")
                }
            }
        return true
    }

    private fun nameOf(id: String) = names[id]?.takeIf { it.isNotBlank() } ?: "Family"

    private fun pushNow() {
        val client = fused ?: return
        try {
            client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, CancellationTokenSource().token)
                .addOnSuccessListener { loc -> if (loc != null) upload(loc) }
        } catch (e: SecurityException) {
            // permission revoked
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val heartbeat = object : Runnable {
        override fun run() {
            pushNow() // keeps "updated" fresh while parked
            handler.postDelayed(this, HEARTBEAT_MS)
        }
    }
    private var lastTrail: Location? = null
    private var lastCleanup = 0L

    /** Save a route point when we've moved, or every 10 minutes while staying put. */
    private fun recordTrail(loc: Location) {
        if (loc.accuracy > 100f) return
        val prev = lastTrail
        val moved = prev == null || prev.distanceTo(loc) >= 40f
        val longGap = prev == null || loc.time - prev.time >= 10 * 60_000L
        if (!moved && !longGap) return
        lastTrail = loc
        Trails.points(fid, uid).add(
            mapOf(
                "lat" to loc.latitude,
                "lng" to loc.longitude,
                "acc" to loc.accuracy.toDouble(),
                "at" to Timestamp(Date(loc.time)),
            )
        )
        val now = System.currentTimeMillis()
        if (now - lastCleanup > 30 * 60_000L) {
            lastCleanup = now
            Trails.points(fid, uid)
                .whereLessThan("at", Timestamp(Date(now - Trails.KEEP_MS - 60 * 60_000L)))
                .limit(300)
                .get()
                .addOnSuccessListener { old ->
                    if (old.isEmpty) return@addOnSuccessListener
                    val batch = Repo.fam(fid).firestore.batch()
                    old.documents.forEach { batch.delete(it.reference) }
                    batch.commit()
                }
        }
    }

    private fun upload(loc: Location) {
        if (uid.isEmpty() || fid.isEmpty()) return
        recordTrail(loc)
        val bm = getSystemService(BatteryManager::class.java)
        val battery = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        Repo.fam(fid).collection("locations").document(uid).set(
            mapOf(
                "lat" to loc.latitude,
                "lng" to loc.longitude,
                "accuracy" to loc.accuracy.toDouble(),
                "battery" to battery,
                "charging" to (bm?.isCharging ?: false),
                "sharing" to true,
                "updatedAt" to FieldValue.serverTimestamp(),
            )
        )
    }

    override fun onDestroy() {
        handler.removeCallbacks(heartbeat)
        fused?.removeLocationUpdates(callback)
        listeners.forEach { it.remove() }
        listeners.clear()
        super.onDestroy()
    }
}
