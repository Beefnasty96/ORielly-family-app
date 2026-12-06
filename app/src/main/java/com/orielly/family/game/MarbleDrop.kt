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
 * Marble Drop: take turns pulling sticks out of a tube full of marbles.
 * Marbles that fall count against whoever pulled. Fewest dropped marbles wins.
 * The 3D view and physics live in assets/marbles; this file keeps the shared state.
 */
data class MarbleGame(
    val seed: Long,
    val players: List<String>,
    val turn: Int,
    val over: Boolean,
    val winner: String?,
    val moves: Int,
    val removed: List<Int>,
    val marbles: List<Double>?,
    val fallenIds: List<Int>,
    val fallenBy: Map<String, Int>,
    val lastBy: String?,
    val lastStick: Int?,
    val replay: String,
    val wins: Map<String, Int>,
) {
    fun playerIndex(uid: String) = players.indexOf(uid)

    /** The state the 3D page needs, as JSON. */
    fun toJs(me: String): String = JSONObject().apply {
        put("seed", seed)
        put("me", playerIndex(me))
        put("meId", me)
        put("turn", turn)
        put("over", over)
        put("moves", moves)
        put("removed", JSONArray(removed))
        put("marbles", marbles?.let { JSONArray(it) } ?: JSONObject.NULL)
        put("fallenIds", JSONArray(fallenIds))
        put("lastBy", lastBy ?: JSONObject.NULL)
        put("lastStick", lastStick ?: JSONObject.NULL)
        put("replay", replay)
    }.toString()
}

object MarbleRepo {
    const val STICKS = 34   // must match STICK_COUNT in web/marbles/src/main.js
    const val MARBLES = 30  // must match MARBLE_COUNT

    private fun ref(fid: String) = Repo.fam(fid).collection("games").document("marbles")

    private fun ints(v: Any?) = (v as? List<*>)?.mapNotNull { (it as? Number)?.toInt() } ?: emptyList()

    fun parse(s: DocumentSnapshot?): MarbleGame? {
        if (s == null || !s.exists()) return null
        return MarbleGame(
            seed = s.getLong("seed") ?: return null,
            players = (s.get("players") as? List<*>)?.filterIsInstance<String>() ?: return null,
            turn = s.getLong("turn")?.toInt() ?: 0,
            over = s.getBoolean("over") ?: false,
            winner = s.getString("winner"),
            moves = s.getLong("moves")?.toInt() ?: 0,
            removed = ints(s.get("removed")),
            marbles = (s.get("marbles") as? List<*>)?.mapNotNull { (it as? Number)?.toDouble() },
            fallenIds = ints(s.get("fallenIds")),
            fallenBy = (s.get("fallenBy") as? Map<*, *>)?.entries
                ?.associate { (k, v) -> k.toString() to ((v as? Number)?.toInt() ?: 0) } ?: emptyMap(),
            lastBy = s.getString("lastBy"),
            lastStick = s.getLong("lastStick")?.toInt(),
            replay = s.getString("replay") ?: "",
            wins = (s.get("wins") as? Map<*, *>)?.entries
                ?.associate { (k, v) -> k.toString() to ((v as? Number)?.toInt() ?: 0) } ?: emptyMap(),
        )
    }

    fun game(fid: String): Flow<MarbleGame?> = callbackFlow {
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
                    "removed" to emptyList<Int>(),
                    "marbles" to null,
                    "fallenIds" to emptyList<Int>(),
                    "fallenBy" to mapOf(me to 0, other to 0),
                    "lastBy" to me,
                    "lastStick" to null,
                    "replay" to "",
                    "wins" to (old?.wins ?: emptyMap<String, Int>()),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            )
        }.await()
    }

    /** Records a pull simulated on this phone (JSON from the 3D page). */
    suspend fun play(fid: String, me: String, moveJson: String) {
        val mv = JSONObject(moveJson)
        val stick = mv.getInt("stick")
        val marbles = mv.getJSONArray("marbles").let { a -> (0 until a.length()).map { a.getDouble(it) } }
        val newlyFallen = mv.getJSONArray("fallen").let { a -> (0 until a.length()).map { a.getInt(it) } }
        val replay = mv.optString("replay", "")
        require(marbles.size == MARBLES * 3) { "Bad marble data" }

        val r = ref(fid)
        r.firestore.runTransaction { tx ->
            val g = parse(tx.get(r)) ?: error("No game")
            val p = g.playerIndex(me)
            if (g.over || p != g.turn) error("It's not your turn")
            if (stick in g.removed || stick !in 0 until STICKS) error("That stick is already out")

            val removed = g.removed + stick
            val fallenIds = (g.fallenIds + newlyFallen).distinct()
            val added = fallenIds.size - g.fallenIds.size
            val fallenBy = g.fallenBy + (me to (g.fallenBy[me] ?: 0) + added)
            val over = fallenIds.size >= MARBLES || removed.size >= STICKS
            val update = mutableMapOf<String, Any?>(
                "removed" to removed,
                "marbles" to marbles,
                "fallenIds" to fallenIds,
                "fallenBy" to fallenBy,
                "moves" to g.moves + 1,
                "turn" to if (over) g.turn else 1 - g.turn,
                "over" to over,
                "lastBy" to me,
                "lastStick" to stick,
                "replay" to replay,
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            if (over) {
                val a = fallenBy[g.players[0]] ?: 0
                val b = fallenBy[g.players[1]] ?: 0
                val winner = when {
                    a < b -> g.players[0]
                    b < a -> g.players[1]
                    else -> "tie"
                }
                update["winner"] = winner
                if (winner != "tie") update["wins"] = g.wins + (winner to (g.wins[winner] ?: 0) + 1)
            }
            tx.update(r, update)
        }.await()
    }
}
