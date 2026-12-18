package com.orielly.family.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.orielly.family.game.BloxRepo
import kotlinx.coroutines.launch

private fun Color.hex() = String.format("#%06X", toArgb() and 0xFFFFFF)

@Composable
fun BloxScreen(fid: String, people: People, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val flow = remember(fid) { BloxRepo.game(fid) }
    val game by flow.collectAsState(initial = null)
    var busy by remember { mutableStateOf(false) }
    var showRules by rememberSaveable { mutableStateOf(false) }
    var confirmNew by remember { mutableStateOf(false) }
    val partner = people.partner

    fun startNew() {
        val other = partner ?: return
        scope.launch {
            busy = true
            try { BloxRepo.newGame(fid, people.me, other) } catch (e: Exception) {
                Toast.makeText(ctx, e.localizedMessage ?: "Couldn't start a game", Toast.LENGTH_SHORT).show()
            }
            busy = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Block Battle", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            IconButton(onClick = { showRules = true }) { Icon(Icons.AutoMirrored.Filled.HelpOutline, "How to play") }
        }

        val g = game
        val meIdx = g?.playerIndex(people.me) ?: -1
        when {
            partner == null -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text("Block Battle needs two players. Have your wife join the family first.", textAlign = TextAlign.Center)
            }
            g == null || meIdx < 0 -> Column(
                Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Block Battle with ${people.name(partner)}", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text(
                    "You each get a block castle with 3 buddies on it. Take turns launching balls and bombs at the other castle. Knock all their buddies off to win.",
                    textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(20.dp))
                Button(onClick = { startNew() }, enabled = !busy) { Text("Start a battle") }
            }
            else -> {
                val themId = g.players[1 - meIdx]
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${people.name(themId)}'s buddies: ${g.buddiesLeft(themId)}", color = people.color(themId), fontWeight = FontWeight.Medium)
                        Text("Yours: ${g.buddiesLeft(people.me)}", color = people.color(people.me), fontWeight = FontWeight.Medium)
                    }
                    val status = when {
                        g.over && g.winner == "tie" -> "Everyone's buddies are gone. It's a tie!"
                        g.over && g.winner == people.me -> "You won the battle!"
                        g.over -> "${people.name(themId)} won this battle"
                        g.turn == meIdx -> if (g.moves == 0) "You fire first" else "Your turn to fire"
                        else -> "${people.name(themId)} is aiming…"
                    }
                    Text(
                        status, Modifier.fillMaxWidth().padding(top = 2.dp), textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        color = if (!g.over && g.turn == meIdx) people.color(people.me) else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        "Wins: you ${g.wins[people.me] ?: 0} · ${people.name(themId)} ${g.wins[themId] ?: 0}",
                        Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // The 3D view only exists while there's a game to show
        val showBoard = partner != null && g != null && meIdx >= 0
        if (showBoard) {
            val themId = g!!.players[1 - meIdx]
            GameWebView(
                asset = "blox",
                stateJson = g.toJs(people.me, people.color(people.me).hex(), people.color(themId).hex()),
                onMove = { json -> BloxRepo.play(fid, people.me, json) },
                modifier = Modifier.fillMaxWidth().weight(1f),
            )

            Row(Modifier.fillMaxWidth().padding(4.dp), horizontalArrangement = Arrangement.Center) {
                if (g!!.over) Button(onClick = { startNew() }, enabled = !busy) { Text("Rematch") }
                else TextButton(onClick = { confirmNew = true }) { Text("Start over") }
            }
        }
    }

    if (confirmNew) {
        AlertDialog(
            onDismissRequest = { confirmNew = false },
            title = { Text("Start a new battle?") },
            text = { Text("The current battle will end without a winner.") },
            confirmButton = { TextButton(onClick = { confirmNew = false; startNew() }) { Text("New battle") } },
            dismissButton = { TextButton(onClick = { confirmNew = false }) { Text("Keep playing") } }
        )
    }
    if (showRules) {
        AlertDialog(
            onDismissRequest = { showRules = false },
            title = { Text("How to play") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Your castle is the one with your colour flag. Tap \"My castle\" to look at it, drag to look around.")
                    Text("On your turn, tap the other castle where you want to hit. The dotted line shows the shot. Slide Power to change how hard and flat it flies, then tap Fire!")
                    Text("Watch the wind: it pushes the ball sideways, and the dotted line doesn't include it.")
                    Text("Ammo: Balls are unlimited. You get 3 Heavy balls (smash through walls) and 1 Bomb (blows up where it lands).")
                    Text("A buddy is out once it falls off its castle. Knock all 3 of theirs off to win.")
                    Text("When it's your turn you'll see the other person's shot replayed first.")
                }
            },
            confirmButton = { TextButton(onClick = { showRules = false }) { Text("Got it") } }
        )
    }
}
