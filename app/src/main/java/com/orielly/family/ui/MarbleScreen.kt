package com.orielly.family.ui

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.orielly.family.game.MarbleGame
import com.orielly.family.game.MarbleRepo
import kotlinx.coroutines.launch

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MarbleScreen(fid: String, people: People, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val flow = remember(fid) { MarbleRepo.game(fid) }
    val game by flow.collectAsState(initial = null)
    var busy by remember { mutableStateOf(false) }
    var jsReady by remember { mutableStateOf(false) }
    var showRules by rememberSaveable { mutableStateOf(false) }
    var confirmNew by remember { mutableStateOf(false) }
    val partner = people.partner
    val latestGame by rememberUpdatedState(game)

    fun startNew() {
        val other = partner ?: return
        scope.launch {
            busy = true
            try { MarbleRepo.newGame(fid, people.me, other) } catch (e: Exception) {
                Toast.makeText(ctx, e.localizedMessage ?: "Couldn't start a game", Toast.LENGTH_SHORT).show()
            }
            busy = false
        }
    }

    val main = remember { Handler(Looper.getMainLooper()) }
    val webView = remember {
        WebView(ctx).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = WebViewClient()
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
        }
    }

    fun push(g: MarbleGame?) {
        if (g == null || !jsReady || g.playerIndex(people.me) < 0) return
        webView.evaluateJavascript("window.applyState(${g.toJs(people.me)})", null)
    }

    DisposableEffect(webView) {
        webView.addJavascriptInterface(object {
            @JavascriptInterface
            fun ready() {
                main.post { jsReady = true }
            }

            @JavascriptInterface
            fun submitMove(json: String) {
                main.post {
                    scope.launch {
                        try {
                            MarbleRepo.play(fid, people.me, json)
                        } catch (e: Exception) {
                            Toast.makeText(ctx, e.cause?.localizedMessage ?: e.localizedMessage ?: "Couldn't save the move", Toast.LENGTH_SHORT).show()
                            push(latestGame)
                        }
                    }
                }
            }
        }, "Android")
        webView.loadUrl("file:///android_asset/marbles/index.html")
        onDispose {
            webView.removeJavascriptInterface("Android")
            webView.destroy()
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) webView.onResume()
            if (e == Lifecycle.Event.ON_PAUSE) webView.onPause()
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    LaunchedEffect(game, jsReady) { push(game) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Marble Drop", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            IconButton(onClick = { showRules = true }) { Icon(Icons.AutoMirrored.Filled.HelpOutline, "How to play") }
        }

        val g = game
        val meIdx = g?.playerIndex(people.me) ?: -1
        when {
            partner == null -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text("Marble Drop needs two players. Have your wife join the family first.", textAlign = TextAlign.Center)
            }
            g == null || meIdx < 0 -> Column(
                Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Play Marble Drop with ${people.name(partner)}", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Take turns pulling sticks out of the tube. Every marble that falls on your turn counts against you. Fewest marbles dropped wins.",
                    textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(20.dp))
                Button(onClick = { startNew() }, enabled = !busy) { Text("Start a game") }
            }
            else -> {
                val themId = g.players[1 - meIdx]
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            "${people.name(themId)} dropped ${g.fallenBy[themId] ?: 0}",
                            color = people.color(themId), fontWeight = FontWeight.Medium
                        )
                        Text(
                            "You dropped ${g.fallenBy[people.me] ?: 0}",
                            color = people.color(people.me), fontWeight = FontWeight.Medium
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    val myDrop = g.fallenBy[people.me] ?: 0
                    val theirDrop = g.fallenBy[themId] ?: 0
                    val status = when {
                        g.over && g.winner == "tie" -> "It's a tie!"
                        g.over && g.winner == people.me -> "You won! $myDrop to $theirDrop"
                        g.over -> "${people.name(themId)} won, $theirDrop to $myDrop"
                        g.turn == meIdx -> if (g.moves == 0) "You go first" else "Your turn"
                        else -> "${people.name(themId)}'s turn"
                    }
                    Text(
                        status, Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        color = if (!g.over && g.turn == meIdx) people.color(people.me) else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        "Wins: you ${g.wins[people.me] ?: 0} · ${people.name(themId)} ${g.wins[themId] ?: 0} · " +
                            "${MarbleRepo.STICKS - g.removed.size} sticks left",
                        Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // The 3D view stays in the layout (so it loads once) and fills the rest of the screen
        val showBoard = partner != null && g != null && meIdx >= 0
        Box(Modifier.fillMaxWidth().weight(if (showBoard) 1f else 0.001f)) {
            AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize())
        }
        if (showBoard) {
            Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.Center) {
                if (g!!.over) Button(onClick = { startNew() }, enabled = !busy) { Text("Rematch") }
                else TextButton(onClick = { confirmNew = true }) { Text("Start over") }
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
                    Text("Drag to spin the tube and pinch to zoom, so you can see where the marbles are resting.")
                    Text("On your turn, tap a stick to pick it, then tap Pull. The stick slides out and the marbles settle.")
                    Text("Every marble that falls into the tray on your turn counts against you.")
                    Text("The game ends when all the marbles have fallen or all the sticks are out. Fewest marbles dropped wins.")
                    Text("When it's your turn you'll see the other person's pull replayed first.")
                }
            },
            confirmButton = { TextButton(onClick = { showRules = false }) { Text("Got it") } }
        )
    }
}
