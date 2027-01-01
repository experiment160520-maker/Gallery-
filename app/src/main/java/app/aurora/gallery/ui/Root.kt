package app.aurora.gallery.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.flow.first
import app.aurora.gallery.MainActivity
import app.aurora.gallery.core.PinRules
import app.aurora.gallery.core.Profile
import app.aurora.gallery.data.Prefs
import app.aurora.gallery.security.SecurityStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val LocalActivity = staticCompositionLocalOf<MainActivity> { error("No activity") }

@Composable
fun Root(activity: MainActivity) {
    val state = activity.state
    val session = state.session
    val appPrefs = remember(session) { Prefs(activity, "primary") }
    // The lock screen follows the main look; an open session uses its own settings.
    val prefs = session?.prefs ?: appPrefs
    val scrolling = remember { mutableStateOf(false) }

    LaunchedEffect(session, prefs.blockScreenshots.value) {
        activity.setSecure(session == null || !session.primary || prefs.blockScreenshots.value)
    }

    CompositionLocalProvider(LocalActivity provides activity, LocalScrolling provides scrolling) {
        GalleryMaterial(prefs) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Box {
                    ThemeBackdrop(Modifier.fillMaxSize())
                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
                        when {
                            session == null && state.security.appLock -> LockScreen()
                            session == null -> LaunchedEffect(Unit) { state.openIfUnlocked() }
                            // key() drops all remembered screen state when the profile changes.
                            else -> key(session) { MainScreen(session) }
                        }
                    }
                }
            }
        }
    }
}

/** Numeric pad drawn by the app, so no keyboard app ever sees the PIN. */
@Composable
fun PinPad(
    title: String,
    subtitle: String = "",
    error: String = "",
    busy: Boolean = false,
    onBiometric: (() -> Unit)? = null,
    autoSubmit: Int = 0,
    onDone: (String) -> Unit,
) {
    var pin by remember(title) { mutableStateOf("") }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(12.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Text(
            if (pin.isEmpty()) "· · · ·" else "●".repeat(pin.length),
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { contentDescription = "${pin.length} digits entered" },
        )
        Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        for (row in listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("bio", "0", "del"))) {
            Row {
                for (key in row) {
                    val shape = LocalLook.current.theme.shape
                    Box(Modifier.padding(6.dp).size(72.dp, 60.dp), contentAlignment = Alignment.Center) {
                        when (key) {
                            "bio" -> if (onBiometric != null) IconButton(onBiometric) { Icon(Icons.Rounded.Fingerprint, "Unlock with fingerprint") }
                            "del" -> IconButton({ pin = pin.dropLast(1) }) { Icon(Icons.AutoMirrored.Rounded.Backspace, "Delete digit") }
                            else -> Panel(Modifier.fillMaxSize().clip(shape).clickable(enabled = !busy) {
                                if (pin.length < PinRules.MAX) pin += key
                                if (autoSubmit >= PinRules.MIN && pin.length == autoSubmit) {
                                    val entered = pin
                                    pin = ""
                                    onDone(entered)
                                }
                            }) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text(key, style = MaterialTheme.typography.titleLarge)
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        if (busy) Loader(Modifier.size(40.dp))
        else ActionButton("OK", {
            val entered = pin
            pin = ""
            onDone(entered)
        }, enabled = pin.length >= PinRules.MIN)
    }
}

fun waitText(ms: Long): String = if (ms < 60_000) "${(ms + 999) / 1000} seconds" else "${(ms + 59_999) / 60_000} minutes"

@Composable
private fun LockScreen() {
    val activity = LocalActivity.current
    val state = activity.state
    val security = state.security
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var recovering by remember { mutableStateOf(false) }
    var waiting by remember { mutableLongStateOf(security.waitMs()) }

    LaunchedEffect(waiting > 0) {
        while (waiting > 0) {
            delay(500)
            waiting = security.waitMs()
        }
    }
    val useBiometric = if (security.biometricUnlock && activity.canUseBiometric) {
        { activity.biometric("Unlock gallery") { state.unlock(Profile.PRIMARY) } }
    } else null
    // Asked once, as soon as the app is really in front. A prompt shown earlier would be dropped.
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(Unit) {
        owner.lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
        useBiometric?.invoke()
    }

    if (recovering) {
        RecoveryScreen { recovering = false }
        return
    }
    Column(
        Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Spacer(Modifier.height(32.dp))
        PinPad(
            "Gallery locked",
            error = if (waiting > 0) "Too many attempts. Wait ${waitText(waiting)}." else error,
            busy = busy,
            onBiometric = useBiometric,
            autoSubmit = security.autoSubmitLength,
        ) { pin ->
            busy = true
            scope.launch {
                val result = withContext(Dispatchers.Default) { security.unlock(pin) }
                busy = false
                when (result) {
                    is SecurityStore.Attempt.Success -> state.unlock(result.profile)
                    is SecurityStore.Attempt.Wrong -> {
                        error = "Wrong PIN"
                        waiting = security.waitMs()
                    }
                    is SecurityStore.Attempt.Wait -> waiting = result.waitMs
                }
            }
        }
        TextButton({ recovering = true }) { Text("Forgot PIN?") }
    }
}

@Composable
private fun RecoveryScreen(onClose: () -> Unit) {
    val state = LocalActivity.current.state
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var choosing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    BackHandler { onClose() }
    Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp)) {
        IconButton(onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        if (!choosing) {
            Text("Enter your recovery code", style = MaterialTheme.typography.headlineSmall)
            Text("The 26-character code shown when you created your PIN. There is no other way to reset it.")
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth(), label = { Text("Recovery code") })
            Spacer(Modifier.height(12.dp))
            Text(message, color = MaterialTheme.colorScheme.error)
            ActionButton("Next", { choosing = true }, enabled = code.count { it.isLetterOrDigit() } == 26)
        } else {
            PinPad("Choose a new PIN", busy = busy) { pin ->
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.Default) { state.security.recover(code, pin) }
                    busy = false
                    when (result) {
                        is SecurityStore.Attempt.Success -> state.unlock(Profile.PRIMARY)
                        is SecurityStore.Attempt.Wrong -> {
                            message = "That recovery code is not correct"
                            choosing = false
                        }
                        is SecurityStore.Attempt.Wait -> {
                            message = "Too many attempts. Wait ${waitText(result.waitMs)}."
                            choosing = false
                        }
                    }
                }
            }
        }
    }
}

/** Creates the main PIN: enter twice, then show the recovery code once. */
@Composable
fun CreatePinFlow(onDone: () -> Unit) {
    val security = LocalActivity.current.state.security
    val scope = rememberCoroutineScope()
    var first by remember { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val shown = code
        when {
            shown != null -> {
                Text("Write this recovery code on paper", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                Panel(Modifier.fillMaxWidth()) {
                    Text(
                        shown.chunked(4).joinToString("  "),
                        style = MaterialTheme.typography.headlineSmall,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(20.dp).semantics { contentDescription = "Recovery code" },
                    )
                }
                Spacer(Modifier.height(16.dp))
                Text("It is shown only once. If you forget your PIN and lose this code, the private vault cannot be opened by anyone.")
                Spacer(Modifier.height(16.dp))
                ActionButton("I have written it down", onDone)
            }
            first == null -> PinPad("Create a PIN", "4 to 12 digits. 6 or more is much safer.", error) {
                first = it
                error = ""
            }
            else -> PinPad("Repeat the PIN", busy = busy) { pin ->
                if (pin != first) {
                    first = null
                    error = "The PINs did not match"
                } else {
                    busy = true
                    scope.launch {
                        code = withContext(Dispatchers.Default) { security.createPrimary(pin) }
                        busy = false
                    }
                }
            }
        }
    }
}
