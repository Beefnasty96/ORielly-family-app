package com.orielly.family.ui

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.orielly.family.BuildConfig
import com.orielly.family.data.Prefs
import com.orielly.family.data.Repo
import com.orielly.family.service.Notifs
import com.orielly.family.service.Reminders
import com.orielly.family.util.Intents
import com.orielly.family.util.Perms
import com.orielly.family.util.Sharing
import kotlinx.coroutines.launch

@Composable
fun App(tabRequest: MutableState<String?>) {
    if (!Repo.isConfigured()) {
        NotConfigured()
        return
    }
    val authFlow = remember { Repo.authState() }
    val user by authFlow.collectAsState(initial = Repo.auth.currentUser)
    val u = user
    if (u == null) {
        AuthScreen()
        return
    }
    val infoFlow = remember(u.uid) { Repo.userInfo(u.uid) }
    val info by infoFlow.collectAsState(initial = com.orielly.family.data.UserInfo())
    val fid = info.familyId
    when {
        !info.loaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        fid == null -> FamilySetupScreen(u.uid, info.name.ifBlank { u.displayName ?: "" })
        else -> {
            val ctx = LocalContext.current
            LaunchedEffect(fid) { Prefs.setFamilyId(ctx, fid) }
            MainScaffold(fid, u.uid, tabRequest)
        }
    }
}

@Composable
private fun NotConfigured() {
    Column(
        Modifier.fillMaxSize().systemBarsPadding().padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text("Almost there", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Text(
            "This copy of the app was built before Firebase was connected. Add the " +
                "GOOGLE_SERVICES_JSON secret to the GitHub repo (see the README), let GitHub " +
                "rebuild, then install the new version."
        )
    }
}

@Composable
private fun AuthScreen() {
    var signUp by rememberSaveable { mutableStateOf(true) }
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var pw by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current

    Column(
        Modifier.fillMaxSize().systemBarsPadding().imePadding()
            .verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text("O'Rielly Family", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(6.dp))
        Text("Where you both are, what's coming up, and a place to talk.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(28.dp))
        if (signUp) {
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Your first name") }, singleLine = true)
            Spacer(Modifier.height(10.dp))
        }
        OutlinedTextField(
            email, { email = it }, Modifier.fillMaxWidth(), label = { Text("Email") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            pw, { pw = it }, Modifier.fillMaxWidth(),
            label = { Text(if (signUp) "Password (6+ characters)" else "Password") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
        )
        error?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = {
                error = when {
                    signUp && name.isBlank() -> "Add your name"
                    email.isBlank() -> "Add your email"
                    pw.length < 6 -> "Password needs at least 6 characters"
                    else -> null
                }
                if (error != null) return@Button
                scope.launch {
                    busy = true
                    try {
                        if (signUp) Repo.signUp(email.trim(), pw, name.trim()) else Repo.signIn(email.trim(), pw)
                    } catch (e: Exception) {
                        error = e.localizedMessage ?: "Something went wrong"
                    }
                    busy = false
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().height(52.dp)
        ) { Text(if (signUp) "Create account" else "Sign in") }
        TextButton(onClick = { signUp = !signUp; error = null }, modifier = Modifier.fillMaxWidth()) {
            Text(if (signUp) "Already have an account? Sign in" else "New here? Create an account")
        }
        if (!signUp) {
            TextButton(onClick = {
                if (email.isBlank()) error = "Type your email first"
                else Repo.auth.sendPasswordResetEmail(email.trim())
                    .addOnSuccessListener { Toast.makeText(ctx, "Reset email sent", Toast.LENGTH_SHORT).show() }
                    .addOnFailureListener { error = it.localizedMessage }
            }, modifier = Modifier.fillMaxWidth()) { Text("Forgot password") }
        }
    }
}

@Composable
private fun FamilySetupScreen(uid: String, initialName: String) {
    var name by rememberSaveable { mutableStateOf(initialName) }
    var code by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun run(block: suspend () -> Unit) {
        if (name.isBlank()) { error = "Add your name first"; return }
        scope.launch {
            busy = true; error = null
            try { block() } catch (e: Exception) { error = e.localizedMessage ?: "Something went wrong" }
            busy = false
        }
    }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().imePadding()
            .verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text("Connect your phones", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "One of you starts the family and gets a 6-letter code. The other types that code to join.",
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(20.dp))
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Your name") }, singleLine = true)
        Spacer(Modifier.height(20.dp))
        ElevatedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("First phone", fontWeight = FontWeight.SemiBold)
                Text("Start the family and share the code.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Button(onClick = { run { Repo.createFamily(uid, name.trim()) } }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text("Start our family")
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        ElevatedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Second phone", fontWeight = FontWeight.SemiBold)
                Text("Enter the code from the first phone.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    code, { code = it.uppercase().take(6) }, Modifier.fillMaxWidth(),
                    label = { Text("Family code") }, singleLine = true
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = { run { Repo.joinFamily(uid, name.trim(), code) } }, enabled = !busy && code.length == 6, modifier = Modifier.fillMaxWidth()) {
                    Text("Join")
                }
            }
        }
        error?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(12.dp))
        TextButton(onClick = { Repo.auth.signOut() }) { Text("Sign out") }
    }
}

@Composable
fun OnResume(block: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val latest by rememberUpdatedState(block)
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) latest() }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun MainScaffold(fid: String, me: String, tabRequest: MutableState<String?>) {
    val ctx = LocalContext.current
    val familyFlow = remember(fid) { Repo.family(fid) }
    val locationsFlow = remember(fid) { Repo.locations(fid) }
    val eventsFlow = remember(fid) { Repo.events(fid) }
    val messagesFlow = remember(fid) { Repo.messages(fid) }
    val family by familyFlow.collectAsState(initial = null)
    val locations by locationsFlow.collectAsState(initial = emptyList())
    val loadedEvents by eventsFlow.collectAsState(initial = null)
    val events = loadedEvents ?: emptyList()
    val messages by messagesFlow.collectAsState(initial = emptyList())
    val people = remember(family, me) { People(family, me) }

    // Keep this phone's event alarms in step with the shared calendar
    LaunchedEffect(loadedEvents) { loadedEvents?.let { Reminders.sync(ctx, it) } }

    var tab by rememberSaveable { mutableStateOf("map") }
    var openGame by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(tabRequest.value) {
        tabRequest.value?.let {
            if (it.startsWith("games")) {
                tab = "games"
                openGame = it.substringAfter(":", "").ifBlank { null }
            } else {
                tab = it
            }
            tabRequest.value = null
        }
    }
    var showSettings by remember { mutableStateOf(false) }

    // ----- unread messages badge -----
    var lastSeen by remember { mutableLongStateOf(Prefs.lastSeenChat(ctx)) }
    val unread = messages.count { it.from != me && (it.at?.time ?: 0L) > lastSeen }
    LaunchedEffect(tab, messages.size) {
        if (tab == "chat") {
            val newest = messages.maxOfOrNull { it.at?.time ?: 0L } ?: 0L
            if (newest > lastSeen) { lastSeen = newest; Prefs.setLastSeenChat(ctx, newest) }
            NotificationManagerCompat.from(ctx).cancel(Notifs.MESSAGE_ID)
        }
    }

    // ----- location sharing + permissions -----
    var sharingOn by remember { mutableStateOf(Prefs.sharing(ctx)) }
    var hasBg by remember { mutableStateOf(Perms.background(ctx)) }
    var showBgExplain by remember { mutableStateOf(false) }

    OnResume {
        hasBg = Perms.background(ctx)
        if (sharingOn && Perms.fine(ctx)) Sharing.start(ctx)
    }

    fun turnOn() {
        Sharing.start(ctx)
        sharingOn = true
        if (!Perms.background(ctx)) showBgExplain = true
    }

    val bgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasBg = Perms.background(ctx)
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { turnOn() }
    val fgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (Perms.fine(ctx)) {
            if (Build.VERSION.SDK_INT >= 33 && !Perms.notifications(ctx)) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else turnOn()
        } else {
            Toast.makeText(ctx, "Choose \"Precise\" location so your family can find you", Toast.LENGTH_LONG).show()
        }
    }
    val enableSharing: () -> Unit = {
        when {
            !Perms.fine(ctx) -> fgLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            Build.VERSION.SDK_INT >= 33 && !Perms.notifications(ctx) -> notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else -> turnOn()
        }
    }
    val disableSharing: () -> Unit = {
        Sharing.stop(ctx, fid, me)
        sharingOn = false
    }
    val fixBackground: () -> Unit = { showBgExplain = true }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (tab) { "calendar" -> "Our calendar"; "games" -> "Games"; "chat" -> people.partner?.let { people.name(it) } ?: "Messages"; else -> "Where we are" },
                        fontWeight = FontWeight.SemiBold
                    )
                },
                actions = {
                    IconButton(onClick = { showSettings = true }) { Icon(Icons.Default.Settings, contentDescription = "Settings") }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == "map", onClick = { tab = "map" },
                    icon = { Icon(Icons.Default.Map, null) }, label = { Text("Location") }
                )
                NavigationBarItem(
                    selected = tab == "calendar", onClick = { tab = "calendar" },
                    icon = { Icon(Icons.Default.CalendarMonth, null) }, label = { Text("Calendar") }
                )
                NavigationBarItem(
                    selected = tab == "chat", onClick = { tab = "chat" },
                    icon = {
                        BadgedBox(badge = { if (unread > 0) Badge { Text("$unread") } }) {
                            Icon(Icons.AutoMirrored.Filled.Chat, null)
                        }
                    },
                    label = { Text("Messages") }
                )
                NavigationBarItem(
                    selected = tab == "games", onClick = { tab = "games" },
                    icon = { Icon(Icons.Default.SportsEsports, null) }, label = { Text("Games") }
                )
            }
        }
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad)) {
            when (tab) {
                "calendar" -> CalendarScreen(events, people, fid)
                "chat" -> ChatScreen(messages, people, fid)
                "games" -> GamesScreen(fid, people, openGame) { openGame = it }
                else -> MapScreen(
                    locations = locations, people = people, fid = fid,
                    sharingOn = sharingOn, hasBackground = hasBg,
                    onEnableSharing = enableSharing, onFixBackground = fixBackground
                )
            }
        }
    }

    if (showBgExplain) {
        AlertDialog(
            onDismissRequest = { showBgExplain = false },
            title = { Text("Keep sharing when the app is closed") },
            text = {
                Text(
                    "On the next screen, tap \"Allow all the time\". Without it, your location only " +
                        "updates while this app is open."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showBgExplain = false
                    if (Build.VERSION.SDK_INT >= 29) bgLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                }) { Text("Continue") }
            },
            dismissButton = { TextButton(onClick = { showBgExplain = false }) { Text("Not now") } }
        )
    }

    if (showSettings) {
        SettingsDialog(
            fid = fid, me = me, people = people,
            sharingOn = sharingOn, hasBackground = hasBg,
            onEnableSharing = enableSharing, onDisableSharing = disableSharing,
            onFixBackground = fixBackground,
            onDismiss = { showSettings = false }
        )
    }
}

@Composable
private fun SettingsDialog(
    fid: String, me: String, people: People,
    sharingOn: Boolean, hasBackground: Boolean,
    onEnableSharing: () -> Unit, onDisableSharing: () -> Unit, onFixBackground: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(people.name(me).takeIf { it != "Me" } ?: "") }
    var batteryOk by remember { mutableStateOf(Perms.ignoringBatteryOptimizations(ctx)) }
    OnResume { batteryOk = Perms.ignoringBatteryOptimizations(ctx) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Settings") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Family code", style = MaterialTheme.typography.labelLarge)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(fid, fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp, modifier = Modifier.weight(1f))
                    IconButton(onClick = {
                        Intents.shareText(ctx, "Join me on our O'Rielly Family app. Our family code is $fid")
                    }) { Icon(Icons.Default.Share, contentDescription = "Share code") }
                }
                HorizontalDivider()
                OutlinedTextField(name, { name = it }, label = { Text("Your name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                TextButton(
                    onClick = { Repo.setName(fid, me, name.trim()); Toast.makeText(ctx, "Saved", Toast.LENGTH_SHORT).show() },
                    enabled = name.isNotBlank()
                ) { Text("Save name") }
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Share my location")
                        Text(
                            if (!sharingOn) "Off" else if (hasBackground) "On, even when the app is closed" else "On, only while the app is open",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = sharingOn, onCheckedChange = { if (it) onEnableSharing() else onDisableSharing() })
                }
                if (sharingOn && !hasBackground) {
                    OutlinedButton(onClick = onFixBackground, modifier = Modifier.fillMaxWidth()) { Text("Allow all the time") }
                }
                if (!batteryOk) {
                    OutlinedButton(onClick = { Intents.batteryOptimization(ctx) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.BatterySaver, null); Spacer(Modifier.width(8.dp)); Text("Stop Samsung pausing the app")
                    }
                }
                TextButton(onClick = { Intents.appSettings(ctx) }) { Text("Notification & permission settings") }
                HorizontalDivider()
                TextButton(onClick = {
                    Sharing.stop(ctx, fid, me)
                    Reminders.cancelAll(ctx)
                    Prefs.clear(ctx)
                    Repo.auth.signOut()
                    onDismiss()
                }) {
                    Icon(Icons.AutoMirrored.Filled.Logout, null); Spacer(Modifier.width(8.dp)); Text("Sign out")
                }
                Text("Version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}
