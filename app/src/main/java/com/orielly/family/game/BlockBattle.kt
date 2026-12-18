package com.orielly.family.game

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.orielly.family.data.Repo
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random

/**
 * Block Battle: each player has a block castle with 3 buddies on it. Take turns firing
 * balls, heavy balls and bombs at the other castle; knock all their buddies off to win.
 * The 3D scene and physics live in assets/blox; this keeps the shared state.
 */
data class BloxGame(
    val seed: Long,
    val players: List<String>,
    val turn: Int,
    val over: Boolean,
    val winner: String?,
    val moves: Int,
    val bodies: List<Double>?,
    val gems: List<Boolean>?,           // buddies still on their castle: 3 for players[0], then 3 for players[1]
    val ammo: Map<String, Map<String, Int>>,
    val lastBy: String?,
    val lastType: String,
    val replay: String,
    val wins: Map<String, Int>,
) {
    fun playerIndex(uid: String) = players.indexOf(uid)

    /** Buddies left for a player. */
    fun buddiesLeft(uid: String): Int {
        val p = playerIndex(uid)
        val g = gems ?: return 3
        if (p < 0 || g.size < 6) return 3
        return g.subList(p * 3, p * 3 + 3).count { it }
    }

    fun toJs(me: String, myColorHex: String, theirColorHex: String): String = JSONObject().apply {
        put("seed", seed)
        put("me", playerIndex(me))
        put("meId", me)
        put("turn", turn)
        put("over", over)
        put("moves", moves)
        put("bodies", bodies?.let { JSONArray(it) } ?: JSONObject.NULL)
        put("gems", gems?.let { JSONArray(it) } ?: JSONObject.NULL)
        val mine = ammo[me] ?: BloxRepo.START_AMMO
        put("ammo", JSONObject().put("heavy", mine["heavy"] ?: 0).put("bomb", mine["bomb"] ?: 0))
        put("lastBy", lastBy ?: JSONObject.NULL)
        put("replay", replay)
        put("colors", JSONObject().put("me", myColorHex).put("them", theirColorHex))
    }.toString()
}

object BloxRepo {
    val START_AMMO = mapOf("heavy" to 3, "bomb" to 1)
    private fun ref(fid: String) = Repo.fam(fid).collection("games").document("blox")

    private fun intMap(v: Any?): Map<String, Int> =
        (v as? Map<*, *>)?.entries?.associate { (k, x) -> k.toString() to ((x as? Number)?.toInt() ?: 0) } ?: emptyMap()

    fun parse(s: DocumentSnapshot?): BloxGame? {
        if (s == null || !s.exists()) return null
        return BloxGame(
            seed = s.getLong("seed") ?: return null,
            players = (s.get("players") as? List<*>)?.filterIsInstance<String>() ?: return null,
            turn = s.getLong("turn")?.toInt() ?: 0,
            over = s.getBoolean("over") ?: false,
            winner = s.getString("winner"),
            moves = s.getLong("moves")?.toInt() ?: 0,
            bodies = (s.get("bodies") as? List<*>)?.mapNotNull { (it as? Number)?.toDouble() },
            gems = (s.get("gems") as? List<*>)?.mapNotNull { it as? Boolean },
            ammo = (s.get("ammo") as? Map<*, *>)?.entries?.associate { (k, v) -> k.toString() to intMap(v) } ?: emptyMap(),
            lastBy = s.getString("lastBy"),
            lastType = s.getString("lastType") ?: "",
            replay = s.getString("replay") ?: "",
            wins = intMap(s.get("wins")),
        )
    }

    fun game(fid: String): Flow<BloxGame?> = callbackFlow {
        val reg = ref(fid).addSnapshotListener { s, _ -> trySend(parse(s)) }
        awaitClose { reg.remove() }
    }

    suspend fun newGame(fid: String, me: String, other: String) {
        val r = ref(fid)
        r.firestore.runTransaction { tx ->
            val old = parse(tx.get(r))
            val players = if (old != null && old.players.toSet() == setOf(me, other)) old.players.reversed() else listOf(me, other)
            tx.set(
                r, mapOf(
                    "seed" to Random.nextLong(1, 2_000_000_000L),
                    "players" to players,
                    "turn" to 0,
                    "over" to false,
                    "winner" to null,
                    "moves" to 0,
                    "bodies" to null,
                    "gems" to List(6) { true },
                    "ammo" to mapOf(me to START_AMMO, other to START_AMMO),
                    "lastBy" to me,
                    "lastType" to "",
                    "replay" to "",
                    "wins" to (old?.wins ?: emptyMap<String, Int>()),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            )
        }.await()
    }

    /** Records a shot simulated on this phone (JSON from the 3D page). */
    suspend fun play(fid: String, me: String, moveJson: String) {
        val mv = JSONObject(moveJson)
        val type = mv.getString("type")
        val bodies = mv.getJSONArray("bodies").let { a -> (0 until a.length()).map { a.getDouble(it) } }
        val gems = mv.getJSONArray("gems").let { a -> (0 until a.length()).map { a.getBoolean(it) } }
        val replay = mv.optString("replay", "")
        require(type in setOf("ball", "heavy", "bomb")) { "Unknown ammo" }
        require(bodies.isNotEmpty() && bodies.size % 7 == 0 && gems.size == 6) { "Bad shot data" }

        val r = ref(fid)
        r.firestore.runTransaction { tx ->
            val g = parse(tx.get(r)) ?: error("No game")
            val p = g.playerIndex(me)
            if (g.over || p != g.turn) error("It's not your turn")
            if (g.bodies != null && g.bodies.size != bodies.size) error("Shot doesn't match this game")
            val myAmmo = (g.ammo[me] ?: START_AMMO).toMutableMap()
            if (type != "ball") {
                val left = myAmmo[type] ?: 0
                if (left <= 0) error("No ${type}s left")
                myAmmo[type] = left - 1
            }
            val left0 = gems.subList(0, 3).count { it }
            val left1 = gems.subList(3, 6).count { it }
            val over = left0 == 0 || left1 == 0
            val update = mutableMapOf<String, Any?>(
                "bodies" to bodies,
                "gems" to gems,
                "ammo" to g.ammo + (me to myAmmo),
                "moves" to g.moves + 1,
                "turn" to if (over) g.turn else 1 - g.turn,
                "over" to over,
                "lastBy" to me,
                "lastType" to type,
                "replay" to replay,
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            if (over) {
                val winner = when {
                    left0 == 0 && left1 == 0 -> "tie"
                    left0 == 0 -> g.players[1]
                    else -> g.players[0]
                }
                update["winner"] = winner
                if (winner != "tie") update["wins"] = g.wins + (winner to (g.wins[winner] ?: 0) + 1)
            }
            tx.update(r, update)
        }.await()
    }
}
