package com.orielly.family.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.orielly.family.data.AppState
import com.orielly.family.game.Mancala
import com.orielly.family.game.MancalaGame
import com.orielly.family.game.MancalaRepo
import com.orielly.family.game.MarbleRepo
import com.orielly.family.game.BloxRepo
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

@Composable
fun GamesScreen(fid: String, people: People, openGame: String?, onOpenGame: (String?) -> Unit) {
    DisposableEffect(Unit) {
        AppState.gamesVisible = true
        onDispose { AppState.gamesVisible = false }
    }
    when (openGame) {
        "mancala" -> MancalaScreen(fid, people) { onOpenGame(null) }
        "marbles" -> MarbleScreen(fid, people) { onOpenGame(null) }
        "blox" -> BloxScreen(fid, people) { onOpenGame(null) }
        else -> GameList(fid, people) { onOpenGame(it) }
    }
}

@Composable
private fun GameList(fid: String, people: People, onOpen: (String) -> Unit) {
    val flow = remember(fid) { MancalaRepo.game(fid) }
    val game by flow.collectAsState(initial = null)
    val g = game
    val status = when {
        g == null -> "Not started"
        g.over -> "Game over · tap for a rematch"
        g.players.getOrNull(g.turn) == people.me -> "Your turn!"
        else -> "Waiting for ${people.name(g.players.getOrNull(g.turn))}"
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ElevatedCard(onClick = { onOpen("mancala") }, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(Wood),
                    contentAlignment = Alignment.Center
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        repeat(3) { Box(Modifier.size(10.dp).background(WoodDark, CircleShape)) }
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("Mancala", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        status,
                        color = if (status == "Your turn!") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (status == "Your turn!") FontWeight.SemiBold else FontWeight.Normal
                    )
                }
                Icon(Icons.Default.ChevronRight, null)
            }
        }
        val mflow = remember(fid) { MarbleRepo.game(fid) }
        val marbles by mflow.collectAsState(initial = null)
        val m = marbles
        val mStatus = when {
            m == null -> "Not started"
            m.over -> "Game over · tap for a rematch"
            m.players.getOrNull(m.turn) == people.me -> "Your turn!"
            else -> "Waiting for ${people.name(m.players.getOrNull(m.turn))}"
        }
        ElevatedCard(onClick = { onOpen("marbles") }, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFFDCE6FB)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Box(Modifier.size(9.dp).background(StoneColors[0], CircleShape))
                            Box(Modifier.size(9.dp).background(StoneColors[3], CircleShape))
                        }
                        Box(Modifier.padding(vertical = 3.dp).size(width = 34.dp, height = 3.dp).background(StoneColors[1]))
                        Box(Modifier.size(width = 34.dp, height = 3.dp).background(StoneColors[0]))
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("Marble Drop (3D)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        mStatus,
                        color = if (mStatus == "Your turn!") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (mStatus == "Your turn!") FontWeight.SemiBold else FontWeight.Normal
                    )
                }
                Icon(Icons.Default.ChevronRight, null)
            }
        }
        val bflow = remember(fid) { BloxRepo.game(fid) }
        val blox by bflow.collectAsState(initial = null)
        val bx = blox
        val bStatus = when {
            bx == null -> "Not started"
            bx.over -> "Battle over · tap for a rematch"
            bx.players.getOrNull(bx.turn) == people.me -> "Your turn!"
            else -> "Waiting for ${people.name(bx.players.getOrNull(bx.turn))}"
        }
        ElevatedCard(onClick = { onOpen("blox") }, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFFBFE3FF)),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(bottom = 6.dp)) {
                        Box(Modifier.size(12.dp).background(StoneColors[1], RoundedCornerShape(2.dp)))
                        Row {
                            repeat(3) { Box(Modifier.padding(0.5.dp).size(10.dp).background(Color(0xFFC98C4B), RoundedCornerShape(1.dp))) }
                        }
                        Row {
                            repeat(3) { Box(Modifier.padding(0.5.dp).size(10.dp).background(Color(0xFF9AA0A6), RoundedCornerShape(1.dp))) }
                        }
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("Block Battle (3D)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        bStatus,
                        color = if (bStatus == "Your turn!") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (bStatus == "Your turn!") FontWeight.SemiBold else FontWeight.Normal
                    )
                }
                Icon(Icons.Default.ChevronRight, null)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
            Icon(Icons.Default.Casino, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            Text("More games coming soon.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private val Wood = Color(0xFFB9824A)
private val WoodDark = Color(0xFF7A4E26)
private val WoodLight = Color(0xFFD6A46C)
private val StoneColors = listOf(
    Color(0xFF3F7FD9), Color(0xFFE4572E), Color(0xFF2E9E5B), Color(0xFFF2B705),
    Color(0xFF8E5BD0), Color(0xFF1FA6A6), Color(0xFFE85D9C), Color(0xFFF1F1F1),
)

@Composable
private fun MancalaScreen(fid: String, people: People, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val flow = remember(fid) { MancalaRepo.game(fid) }
    val game by flow.collectAsState(initial = null)
    var busy by remember { mutableStateOf(false) }
    var showRules by rememberSaveable { mutableStateOf(false) }
    var confirmNew by remember { mutableStateOf(false) }
    val partner = people.partner

    fun startNew() {
        val other = partner ?: return
        scope.launch {
            busy = true
            try { MancalaRepo.newGame(fid, people.me, other) } catch (e: Exception) {
                Toast.makeText(ctx, e.localizedMessage ?: "Couldn't start a game", Toast.LENGTH_SHORT).show()
            }
            busy = false
        }
    }

    fun play(pit: Int) {
        if (busy) return
        scope.launch {
            busy = true
            try { MancalaRepo.play(fid, people.me, pit) } catch (e: Exception) {
                Toast.makeText(ctx, e.cause?.localizedMessage ?: e.localizedMessage ?: "Couldn't move", Toast.LENGTH_SHORT).show()
            }
            busy = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Mancala", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            IconButton(onClick = { showRules = true }) { Icon(Icons.AutoMirrored.Filled.HelpOutline, "How to play") }
        }

        val g = game
        val me = g?.playerIndex(people.me) ?: -1
        when {
            partner == null -> Centered("Mancala needs two players. Have your wife join the family first.")
            g == null || me < 0 -> Column(
                Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Play Mancala with ${people.name(partner)}", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text("You'll each play from your own phone. You get a notification when it's your turn.", textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(20.dp))
                Button(onClick = { startNew() }, enabled = !busy) { Text("Start a game") }
            }
            else -> {
                val them = 1 - me
                val themId = g.players[them]
                val myTurn = !g.over && g.turn == me
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    // Score line
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${people.name(themId)}: ${g.wins[themId] ?: 0} wins", color = people.color(themId), fontWeight = FontWeight.Medium)
                        Text("You: ${g.wins[people.me] ?: 0} wins", color = people.color(people.me), fontWeight = FontWeight.Medium)
                    }
                    Spacer(Modifier.height(6.dp))
                    StatusBanner(g, me, people)
                    Spacer(Modifier.height(6.dp))
                    // 3D board; the flat board is the backup if 3D can't start on this phone
                    GameWebView(
                        asset = "mancala",
                        stateJson = g.toJs(people.me, people.name(people.me), people.name(themId)),
                        onMove = { json -> MancalaRepo.play(fid, people.me, JSONObject(json).getInt("pit")) },
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        fallback = {
                            Column(
                                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Board(
                                    board = g.board, me = me,
                                    myColor = people.color(people.me), theirColor = people.color(themId),
                                    theirName = people.name(themId),
                                    lastPit = g.lastPit, canPlay = myTurn && !busy,
                                    onPit = { play(it) }
                                )
                            }
                        },
                    )
                    if (g.over) {
                        Button(onClick = { startNew() }, enabled = !busy, modifier = Modifier.padding(8.dp)) { Text("Rematch") }
                    } else {
                        TextButton(onClick = { confirmNew = true }, modifier = Modifier.padding(4.dp)) { Text("Start over") }
                    }
                }
            }
        }
    }

    if (confirmNew) {
        AlertDialog(
            onDismissRequest = { confirmNew = false },
            title = { Text("Start a new game?") },
            text = { Text("The current game will end without a winner.") },
            confirmButton = { TextButton(onClick = { confirmNew = false; startNew() }) { Text("New game") } },
            dismissButton = { TextButton(onClick = { confirmNew = false }) { Text("Keep playing") } }
        )
    }
    if (showRules) {
        AlertDialog(
            onDismissRequest = { showRules = false },
            title = { Text("How to play") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Your pits are the right-hand column (they glow on your turn); your store is the big one nearest you. Drag to tilt the board.")
                    Text("On your turn, tap one of your pits. Its stones are dropped one at a time, going down your side, into your store, then up the other side. Your opponent's store is skipped.")
                    Text("Last stone in your store: you go again.")
                    Text("Last stone in an empty pit on your side: you capture it plus everything in the pit directly across.")
                    Text("When either side runs out of stones, the game ends and each player keeps the stones left on their side. Most stones in their store wins.")
                }
            },
            confirmButton = { TextButton(onClick = { showRules = false }) { Text("Got it") } }
        )
    }
}

@Composable
private fun Centered(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun StatusBanner(g: MancalaGame, me: Int, people: People) {
    val themId = g.players[1 - me]
    val myStore = g.board[Mancala.store(me)]
    val theirStore = g.board[Mancala.store(1 - me)]
    val (text, color) = when {
        g.over && g.winner == "tie" -> "It's a tie, $myStore to $theirStore" to MaterialTheme.colorScheme.onSurface
        g.over && g.winner == people.me -> "You won, $myStore to $theirStore!" to people.color(people.me)
        g.over -> "${people.name(themId)} won, $theirStore to $myStore" to people.color(themId)
        g.turn == me -> {
            val note = when {
                g.lastBy == people.me && g.lastNote == "extra" -> "Landed in your store, go again!"
                g.lastBy == themId && g.lastNote.startsWith("capture") ->
                    "${people.name(themId)} captured ${g.lastNote.substringAfter(":")}. Your turn"
                g.moves == 0 -> "You go first"
                else -> "Your turn"
            }
            note to people.color(people.me)
        }
        else -> {
            val note = when {
                g.lastBy == people.me && g.lastNote.startsWith("capture") ->
                    "You captured ${g.lastNote.substringAfter(":")}! ${people.name(themId)}'s turn"
                g.lastBy == themId && g.lastNote == "extra" -> "${people.name(themId)} goes again"
                else -> "${people.name(themId)}'s turn"
            }
            note to MaterialTheme.colorScheme.onSurfaceVariant
        }
    }
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = color, textAlign = TextAlign.Center)
}

/**
 * Vertical board for a phone: their store on top, yours at the bottom.
 * Right column = your pits (top to bottom), left column = theirs, so pits that
 * face each other across the board are the ones that capture each other.
 */
@Composable
private fun Board(
    board: List<Int>, me: Int, myColor: Color, theirColor: Color, theirName: String,
    lastPit: Int, canPlay: Boolean, onPit: (Int) -> Unit,
) {
    val them = 1 - me
    val myPits = Mancala.pits(me).toList()
    val theirPits = Mancala.pits(them).toList()
    Column(
        Modifier.widthIn(max = 360.dp).fillMaxWidth()
            .clip(RoundedCornerShape(36.dp))
            .background(Brush.verticalGradient(listOf(WoodLight, Wood, WoodLight)))
            .border(3.dp, WoodDark.copy(alpha = 0.5f), RoundedCornerShape(36.dp))
            .padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(theirName, color = Color.White, fontWeight = FontWeight.SemiBold)
        StoreCell(board[Mancala.store(them)], theirColor, highlight = lastPit == Mancala.store(them))
        for (r in 0..5) {
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                val left = theirPits[5 - r]
                val right = myPits[r]
                PitCell(board[left], theirColor, highlight = lastPit == left, enabled = false) {}
                PitCell(board[right], myColor, highlight = lastPit == right, enabled = canPlay && board[right] > 0) { onPit(right) }
            }
        }
        StoreCell(board[Mancala.store(me)], myColor, highlight = lastPit == Mancala.store(me))
        Text("You", color = Color.White, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun PitCell(count: Int, owner: Color, highlight: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val ring by animateColorAsState(
        when {
            enabled -> owner
            highlight -> Color.White
            else -> Color.Transparent
        }, label = "ring"
    )
    Box(
        Modifier.size(width = 104.dp, height = 62.dp)
            .clip(RoundedCornerShape(31.dp))
            .background(WoodDark.copy(alpha = 0.55f))
            .border(3.dp, ring, RoundedCornerShape(31.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Stones(count, Modifier.fillMaxSize().padding(8.dp))
        Text(
            "$count",
            Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 4.dp),
            color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun StoreCell(count: Int, owner: Color, highlight: Boolean) {
    Box(
        Modifier.fillMaxWidth().height(72.dp)
            .clip(RoundedCornerShape(36.dp))
            .background(WoodDark.copy(alpha = 0.6f))
            .border(3.dp, if (highlight) Color.White else owner.copy(alpha = 0.7f), RoundedCornerShape(36.dp)),
        contentAlignment = Alignment.Center
    ) {
        Stones(count, Modifier.fillMaxSize().padding(10.dp))
        Text(
            "$count",
            Modifier.align(Alignment.CenterEnd).padding(end = 20.dp),
            color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold
        )
    }
}

/** Draws the stones in a loose cluster; the same count always looks the same. */
@Composable
private fun Stones(count: Int, modifier: Modifier) {
    Canvas(modifier) {
        if (count <= 0) return@Canvas
        val shown = count.coerceAtMost(48)
        val r = (size.minDimension / 7f).coerceAtMost(9.dp.toPx())
        val cx = size.width / 2f
        val cy = size.height / 2f
        val spreadX = (size.width / 2f - r)
        val spreadY = (size.height / 2f - r)
        for (k in 0 until shown) {
            // golden-angle spiral, squashed to fit the pit's shape
            val t = sqrt((k + 0.5f) / shown)
            val a = k * 2.39996f
            val x = cx + cos(a) * t * spreadX * (if (shown == 1) 0f else 1f)
            val y = cy + sin(a) * t * spreadY * (if (shown == 1) 0f else 1f)
            val c = StoneColors[(k * 5 + count) % StoneColors.size]
            drawCircle(Color.Black.copy(alpha = 0.25f), r, Offset(x + 1.5f, y + 2f))
            drawCircle(c, r, Offset(x, y))
            drawCircle(Color.White.copy(alpha = 0.45f), r * 0.35f, Offset(x - r * 0.3f, y - r * 0.3f))
        }
    }
}
