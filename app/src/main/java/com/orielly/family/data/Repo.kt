package com.orielly.family.data

import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.userProfileChangeRequest
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.time.LocalDate
import java.time.LocalTime
import java.util.Date

data class UserInfo(val loaded: Boolean = false, val name: String = "", val familyId: String? = null)

data class Family(val id: String, val members: List<String>, val names: Map<String, String>)

data class MemberLocation(
    val uid: String,
    val lat: Double,
    val lng: Double,
    val accuracy: Double,
    val battery: Int?,
    val charging: Boolean,
    val sharing: Boolean,
    val updatedAt: Date?,
)

data class CalEvent(
    val id: String,
    val title: String,
    val date: String,      // yyyy-MM-dd
    val time: String?,     // HH:mm, or null for all day
    val who: String,       // "both" or a member uid
    val notes: String,
    val createdBy: String,
    val reminders: List<String> = emptyList(), // ReminderOption keys: "1m", "1w", "1d"
)

data class Message(val id: String, val text: String, val from: String, val at: Date?)

object Repo {
    val auth: FirebaseAuth get() = FirebaseAuth.getInstance()
    private val db: FirebaseFirestore get() = FirebaseFirestore.getInstance()

    fun isConfigured(): Boolean = try {
        FirebaseApp.getInstance().options.projectId != "placeholder-project"
    } catch (e: Exception) {
        false
    }

    fun fam(fid: String): DocumentReference = db.collection("families").document(fid)
    private fun userRef(uid: String) = db.collection("users").document(uid)

    // ---------- Auth ----------
    fun authState(): Flow<FirebaseUser?> = callbackFlow {
        val l = FirebaseAuth.AuthStateListener { trySend(it.currentUser) }
        auth.addAuthStateListener(l)
        awaitClose { auth.removeAuthStateListener(l) }
    }

    suspend fun signUp(email: String, password: String, name: String) {
        val user = auth.createUserWithEmailAndPassword(email, password).await().user
            ?: error("Couldn't create the account")
        user.updateProfile(userProfileChangeRequest { displayName = name }).await()
        userRef(user.uid).set(mapOf("name" to name), SetOptions.merge()).await()
    }

    suspend fun signIn(email: String, password: String) {
        auth.signInWithEmailAndPassword(email, password).await()
    }

    fun userInfo(uid: String): Flow<UserInfo> = userRef(uid).snapFlow().map { s ->
        UserInfo(
            loaded = true,
            name = s?.getString("name") ?: "",
            familyId = s?.getString("familyId"),
        )
    }

    // ---------- Family ----------
    private const val CODE_CHARS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"

    suspend fun createFamily(uid: String, name: String): String {
        repeat(10) {
            val code = (1..6).map { CODE_CHARS.random() }.joinToString("")
            val ref = fam(code)
            if (!ref.get().await().exists()) {
                ref.set(
                    mapOf(
                        "members" to listOf(uid),
                        "names" to mapOf(uid to name),
                        "createdAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
                userRef(uid).set(mapOf("familyId" to code, "name" to name), SetOptions.merge()).await()
                return code
            }
        }
        error("Couldn't make a family code, please try again")
    }

    suspend fun joinFamily(uid: String, name: String, rawCode: String) {
        val code = rawCode.trim().uppercase().replace(" ", "")
        if (code.length != 6) error("Codes are 6 characters")
        val ref = fam(code)
        if (!ref.get().await().exists()) error("No family found with code $code")
        ref.update(
            mapOf(
                "members" to FieldValue.arrayUnion(uid),
                "names.$uid" to name,
            )
        ).await()
        userRef(uid).set(mapOf("familyId" to code, "name" to name), SetOptions.merge()).await()
    }

    fun family(fid: String): Flow<Family?> = fam(fid).snapFlow().map { s ->
        if (s == null || !s.exists()) null else Family(
            id = s.id,
            members = (s.get("members") as? List<*>)?.filterIsInstance<String>() ?: emptyList(),
            names = (s.get("names") as? Map<*, *>)?.entries
                ?.associate { (k, v) -> k.toString() to v.toString() } ?: emptyMap(),
        )
    }

    fun setName(fid: String, uid: String, name: String) {
        userRef(uid).set(mapOf("name" to name), SetOptions.merge())
        fam(fid).update("names.$uid", name)
    }

    // ---------- Locations ----------
    fun locations(fid: String): Flow<List<MemberLocation>> =
        fam(fid).collection("locations").snapFlow().map { docs ->
            docs.mapNotNull { d ->
                val lat = d.getDouble("lat") ?: return@mapNotNull null
                val lng = d.getDouble("lng") ?: return@mapNotNull null
                MemberLocation(
                    uid = d.id,
                    lat = lat,
                    lng = lng,
                    accuracy = d.getDouble("accuracy") ?: 0.0,
                    battery = d.getLong("battery")?.toInt(),
                    charging = d.getBoolean("charging") ?: false,
                    sharing = d.getBoolean("sharing") ?: true,
                    updatedAt = d.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)?.toDate(),
                )
            }
        }

    fun setNotSharing(fid: String, uid: String) {
        fam(fid).collection("locations").document(uid).set(mapOf("sharing" to false), SetOptions.merge())
    }

    /** Ask another member's phone to send a fresh location right now. */
    fun ping(fid: String, target: String, me: String) {
        fam(fid).collection("pings").document(target)
            .set(mapOf("at" to FieldValue.serverTimestamp(), "by" to me))
    }

    // ---------- Calendar ----------
    fun events(fid: String): Flow<List<CalEvent>> =
        fam(fid).collection("events").snapFlow().map { docs ->
            docs.mapNotNull { d ->
                CalEvent(
                    id = d.id,
                    title = d.getString("title") ?: return@mapNotNull null,
                    date = d.getString("date") ?: return@mapNotNull null,
                    time = d.getString("time"),
                    who = d.getString("who") ?: "both",
                    notes = d.getString("notes") ?: "",
                    createdBy = d.getString("createdBy") ?: "",
                    reminders = (d.get("reminders") as? List<*>)?.filterIsInstance<String>() ?: emptyList(),
                )
            }.sortedWith(compareBy({ it.date }, { it.time ?: "" }))
        }

    fun addEvent(
        fid: String, title: String, date: LocalDate, time: LocalTime?, who: String, notes: String, me: String,
        reminders: List<String> = emptyList(),
    ) {
        fam(fid).collection("events").add(
            mapOf(
                "title" to title,
                "date" to date.toString(),
                "time" to time?.let { "%02d:%02d".format(it.hour, it.minute) },
                "who" to who,
                "notes" to notes,
                "reminders" to reminders,
                "createdBy" to me,
                "createdAt" to FieldValue.serverTimestamp(),
            )
        )
    }

    fun updateEvent(
        fid: String, id: String, title: String, date: LocalDate, time: LocalTime?, who: String, notes: String,
        reminders: List<String>,
    ) {
        fam(fid).collection("events").document(id).update(
            mapOf(
                "title" to title,
                "date" to date.toString(),
                "time" to time?.let { "%02d:%02d".format(it.hour, it.minute) },
                "who" to who,
                "notes" to notes,
                "reminders" to reminders,
            )
        )
    }

    fun deleteEvent(fid: String, id: String) {
        fam(fid).collection("events").document(id).delete()
    }

    // ---------- Messages ----------
    fun messages(fid: String): Flow<List<Message>> =
        fam(fid).collection("messages")
            .orderBy("at", Query.Direction.DESCENDING)
            .limit(300)
            .snapFlow()
            .map { docs ->
                docs.map { d ->
                    Message(
                        id = d.id,
                        text = d.getString("text") ?: "",
                        from = d.getString("from") ?: "",
                        at = d.getTimestamp("at", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)?.toDate(),
                    )
                }.reversed()
            }

    fun sendMessage(fid: String, me: String, text: String) {
        fam(fid).collection("messages").add(
            mapOf("text" to text, "from" to me, "at" to FieldValue.serverTimestamp())
        )
    }

    // ---------- helpers ----------
    private fun DocumentReference.snapFlow(): Flow<DocumentSnapshot?> = callbackFlow {
        val reg = addSnapshotListener { s, e -> trySend(if (e != null) null else s) }
        awaitClose { reg.remove() }
    }

    private fun Query.snapFlow(): Flow<List<DocumentSnapshot>> = callbackFlow {
        val reg = addSnapshotListener { s, e ->
            if (s != null) trySend(s.documents) else if (e != null) trySend(emptyList())
        }
        awaitClose { reg.remove() }
    }
}
