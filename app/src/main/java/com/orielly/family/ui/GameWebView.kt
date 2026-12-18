package com.orielly.family.ui

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Hosts one of the 3D game pages in app/src/main/assets/<asset>/index.html.
 * Sends it [stateJson] (window.applyState) whenever that changes, and passes taps/moves
 * from the page to [onMove]. If [onMove] throws, the error is shown and the page is
 * re-sent the current state so it snaps back.
 * If the 3D view can't start, [fallback] is shown instead (or an error card if there is none).
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GameWebView(
    asset: String,
    stateJson: String?,
    onMove: suspend (String) -> Unit,
    modifier: Modifier = Modifier,
    fallback: (@Composable () -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dark = isSystemInDarkTheme()
    val main = remember { Handler(Looper.getMainLooper()) }
    var ready by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var timedOut by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val latestState by rememberUpdatedState(stateJson)
    val latestOnMove by rememberUpdatedState(onMove)
    val webViewVersion = remember { WebView.getCurrentWebViewPackage()?.versionName ?: "?" }

    val markReady = { main.post { ready = true }; Unit }
    val reportError = { msg: String -> main.post { if (error == null) error = msg }; Unit }

    val webView = remember {
        WebView(ctx).apply {
            // Fill the space Compose gives it (wrap-content made the page 0 px tall on some phones)
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            setBackgroundColor(if (dark) 0xFF15161A.toInt() else 0xFFF3EEE9.toInt())
            webViewClient = object : WebViewClient() {
                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, err: WebResourceError?) {
                    if (request?.isForMainFrame == true) reportError("Couldn't load the game: ${err?.description}")
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                    val text = m.message() ?: return false
                    when {
                        text == "BRIDGE:ready" -> markReady()
                        text.startsWith("BRIDGE:error ") -> reportError(text.removePrefix("BRIDGE:error "))
                        m.messageLevel() == ConsoleMessage.MessageLevel.ERROR && !ready ->
                            reportError("$text (line ${m.lineNumber()})")
                    }
                    return true
                }
            }
        }
    }

    fun push(json: String?) {
        if (json != null && ready) webView.evaluateJavascript("window.applyState($json)", null)
    }

    DisposableEffect(webView) {
        webView.addJavascriptInterface(
            GameBridge(
                onReady = markReady,
                onMove = { json ->
                    main.post {
                        scope.launch {
                            try {
                                latestOnMove(json)
                            } catch (e: Exception) {
                                Toast.makeText(ctx, e.cause?.localizedMessage ?: e.localizedMessage ?: "Couldn't save the move", Toast.LENGTH_SHORT).show()
                                push(latestState)
                            }
                        }
                    }
                },
                onError = reportError,
                onStatus = { line -> main.post { status = line } },
            ),
            "Android"
        )
        webView.loadUrl("file:///android_asset/$asset/index.html?dark=${if (dark) 1 else 0}")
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

    LaunchedEffect(stateJson, ready) { push(stateJson) }
    LaunchedEffect(Unit) {
        delay(15_000)
        if (!ready) timedOut = true
    }

    val failed = error != null || timedOut
    Column(modifier) {
        // clipToBounds: some phones draw the WebView outside its box otherwise
        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
            AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize().clipToBounds())
            if (failed && fallback != null) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { fallback() }
            } else if (failed) {
                Surface(
                    Modifier.align(Alignment.Center).padding(20.dp),
                    shape = MaterialTheme.shapes.large, tonalElevation = 3.dp, shadowElevation = 4.dp
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("The 3D board didn't load", fontWeight = FontWeight.SemiBold)
                        Text(error ?: "It took too long to start.", style = MaterialTheme.typography.bodySmall)
                        Text(
                            "Please send Claude a screenshot of this message.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(onClick = {
                            error = null; timedOut = false; ready = false
                            webView.reload()
                        }) { Text("Try again") }
                    }
                }
            } else if (!ready) {
                CircularProgressIndicator(Modifier.align(Alignment.Center))
            }
        }
        // Diagnostics, only shown if the 3D view ends up with no height again
        if (Regex("""\d+x0/""").containsMatchIn(status)) {
            Text(
                "ready=$ready · WebView $webViewVersion · $status",
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Methods a 3D game page can call as window.Android.*. A named public class so WebView can always reach it. */
class GameBridge(
    private val onReady: () -> Unit,
    private val onMove: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onStatus: (String) -> Unit,
) {
    @JavascriptInterface
    fun ready() = onReady()

    @JavascriptInterface
    fun submitMove(json: String) = onMove(json)

    @JavascriptInterface
    fun error(message: String) = onError(message)

    @JavascriptInterface
    fun status(line: String) = onStatus(line)
}
