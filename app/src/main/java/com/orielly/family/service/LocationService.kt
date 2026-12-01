package com.orielly.family.service

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.BatteryManager
import android.os.Build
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
import com.orielly.family.util.Fmt
import com.orielly.family.util.Perms
import java.time.LocalDate

/**
 * Runs while location sharing is on. It:
 *  - uploads this phone's location every few minutes (or after moving ~30 m)
 *  - sends a fresh location immediately when the other person taps "refresh"
 *  - shows notifications for new messages and new calendar items
 */
class LocationService : Service() {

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
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 3 * 60_000L)
            .setMinUpdateIntervalMillis(60_000L)
            .setMinUpdateDistanceMeters(30f)
            .build()
        try {
            client.requestLocationUpdates(request, callback, Looper.getMainLooper())
        } catch (e: SecurityException) {
            return false
        }
        pushNow()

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

    private fun upload(loc: Location) {
        if (uid.isEmpty() || fid.isEmpty()) return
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
        fused?.removeLocationUpdates(callback)
        listeners.forEach { it.remove() }
        listeners.clear()
        super.onDestroy()
    }
}
