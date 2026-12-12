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

/**
 * Mancala (Kalah rules): 6 pits per side, 4 stones each.
 * Board indexes: 0–5 = first player's pits, 6 = their store,
 *                7–12 = second player's pits, 13 = their store.
 */
object Mancala {
    fun newBoard(): List<Int> = List(14) { if (it == 6 || it == 13) 0 else 4 }
    fun pits(player: Int): IntRange = if (player == 0) 0..5 else 7..12
    fun store(player: Int): Int = if (player == 0) 6 else 13
    fun opposite(pit: Int): Int = 12 - pit

    data class Outcome(
        val board: List<Int>,
        val nextTurn: Int,
        val over: Boolean,
        val lastPit: Int,
        val captured: Int,
        val extraTurn: Boolean,
    )

    /** Returns null if the move isn't allowed. */
    fun move(board: List<Int>, player: Int, pit: Int): Outcome? {
        if (pit !in pits(player) || board[pit] == 0) return null
        val b = board.toMutableList()
        var stones = b[pit]
        b[pit] = 0
        var i = pit
        val skip = store(1 - player)
        while (stones > 0) {
            i = (i + 1) % 14
            if (i == skip) continue
            b[i]++
            stones--
        }
        // Capture: last stone lands in your own empty pit and the pit across has stones
        var captured = 0
        if (i in pits(player) && b[i] == 1 && b[opposite(i)] > 0) {
            captured = b[opposite(i)] + 1
            b[store(player)] += captured
            b[opposite(i)] = 0
            b[i] = 0
        }
        val extra = i == store(player)
        // Game ends when either side is empty; everyone keeps what's left on their side
        val over = pits(0).all { b[it] == 0 } || pits(1).all { b[it] == 0 }
        if (over) {
            for (p in 0..1) for (k in pits(p)) { b[store(p)] += b[k]; b[k] = 0 }
        }
        val next = if (over || extra) player else 1 - player
        return Outcome(b, next, over, i, captured, extra && !over)
    }
}

data class MancalaGame(
    val board: List<Int>,
    val players: List<String>,
    val turn: Int,
    val over: Boolean,
    val winner: String?,      // uid, "tie", or null while playing
    val lastPit: Int,
    val lastBy: String?,
    val lastNote: String,     // "capture:5", "extra", or ""
    val moves: Int,
    val wins: Map<String, Int>,
    val fromPit: Int = -1,    // pit the last move started from (for the 3D animation)
) {
    fun playerIndex(uid: String) = players.indexOf(uid)

    /** The state the 3D board page needs, as JSON. */
    fun toJs(me: String, myName: String, theirName: String): String = JSONObject().apply {
        put("board", JSONArray(board))
        put("players", JSONArray(players))
        put("me", playerIndex(me))
        put("meId", me)
        put("turn", turn)
        put("over", over)
        put("winner", winner ?: JSONObject.NULL)
        put("lastPit", lastPit)
        put("lastBy", lastBy ?: JSONObject.NULL)
        put("lastNote", lastNote)
        put("fromPit", fromPit)
        put("moves", moves)
        put("names", JSONObject().put("me", myName).put("them", theirName))
    }.toString()
}

object MancalaRepo {
    private fun ref(fid: String) = Repo.fam(fid).collection("games").document("mancala")

    fun parse(s: DocumentSnapshot?): MancalaGame? {
        if (s == null || !s.exists()) return null
        val board = (s.get("board") as? List<*>)?.map { (it as? Number)?.toInt() ?: 0 } ?: return null
        if (board.size != 14) return null
        return MancalaGame(
            board = board,
            players = (s.get("players") as? List<*>)?.filterIsInstance<String>() ?: return null,
            turn = s.getLong("turn")?.toInt() ?: 0,
            over = s.getBoolean("over") ?: false,
            winner = s.getString("winner"),
            lastPit = s.getLong("lastPit")?.toInt() ?: -1,
            lastBy = s.getString("lastBy"),
            lastNote = s.getString("lastNote") ?: "",
            moves = s.getLong("moves")?.toInt() ?: 0,
            wins = (s.get("wins") as? Map<*, *>)?.entries
                ?.associate { (k, v) -> k.toString() to ((v as? Number)?.toInt() ?: 0) } ?: emptyMap(),
            fromPit = s.getLong("fromPit")?.toInt() ?: -1,
        )
    }

    fun game(fid: String): Flow<MancalaGame?> = callbackFlow {
        val reg = ref(fid).addSnapshotListener { s, _ -> trySend(parse(s)) }
        awaitClose { reg.remove() }
    }

    /** Starts a fresh game. Whoever went second last time goes first. */
    suspend fun newGame(fid: String, me: String, other: String) {
        val r = ref(fid)
        r.firestore.runTransaction { tx ->
            val old = parse(tx.get(r))
            val players = if (old != null && old.players.toSet() == setOf(me, other)) old.players.reversed() else listOf(me, other)
            tx.set(
                r, mapOf(
                    "board" to Mancala.newBoard(),
                    "players" to players,
                    "turn" to 0,
                    "over" to false,
                    "winner" to null,
                    "lastPit" to -1,
                    "lastBy" to me,
                    "lastNote" to "new",
                    "fromPit" to -1,
                    "moves" to 0,
                    "wins" to (old?.wins ?: emptyMap<String, Int>()),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            )
        }.await()
    }

    /** Plays a pit. Done in a transaction so both phones can never move at once. */
    suspend fun play(fid: String, me: String, pit: Int) {
        val r = ref(fid)
        r.firestore.runTransaction { tx ->
            val g = parse(tx.get(r)) ?: error("No game")
            val p = g.playerIndex(me)
            if (g.over || p != g.turn) error("It's not your turn")
            val o = Mancala.move(g.board, p, pit) ?: error("Pick one of your pits with stones")
            val update = mutableMapOf<String, Any?>(
                "board" to o.board,
                "turn" to o.nextTurn,
                "over" to o.over,
                "lastPit" to o.lastPit,
                "lastBy" to me,
                "lastNote" to when {
                    o.captured > 0 -> "capture:${o.captured}"
                    o.extraTurn -> "extra"
                    else -> ""
                },
                "moves" to g.moves + 1,
                "fromPit" to pit,
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            if (o.over) {
                val s0 = o.board[Mancala.store(0)]
                val s1 = o.board[Mancala.store(1)]
                val winner = when {
                    s0 > s1 -> g.players[0]
                    s1 > s0 -> g.players[1]
                    else -> "tie"
                }
                update["winner"] = winner
                if (winner != "tie") update["wins"] = g.wins + (winner to (g.wins[winner] ?: 0) + 1)
            }
            tx.update(r, update)
        }.await()
    }
}
