package app.aurora.gallery.ui

import app.aurora.gallery.extra.Disguise
import app.aurora.gallery.extra.PhotoWidget
import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.aurora.gallery.Screen
import app.aurora.gallery.core.PinRules
import app.aurora.gallery.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, Modifier.padding(start = 18.dp, top = 16.dp, bottom = 6.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    Panel(Modifier.fillMaxWidth().padding(horizontal = 10.dp), content = content)
}

@Composable
private fun Toggle(title: String, detail: String, checked: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Switch) { change(!checked) }.padding(14.dp, 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(10.dp))
        Switch(checked, null, enabled = enabled)
    }
}

@Composable
private fun Link(title: String, detail: String, click: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = click).padding(14.dp, 12.dp)) {
        Text(title)
        Text(detail, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun <T> Choice(title: String, options: List<Pair<T, String>>, current: T, pick: (T) -> Unit) {
    Column(Modifier.padding(14.dp, 8.dp)) {
        Text(title)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            for ((value, label) in options) FilterChip(value == current, { pick(value) }, { Text(label) }, Modifier.padding(end = 6.dp))
        }
    }
}

@Composable
private fun Scroll(title: String, actions: Actions, content: @Composable ColumnScope.() -> Unit) = Page(title, actions.activity.state) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 40.dp), content = content)
}

@Composable
fun SettingsScreen(actions: Actions) = Scroll("Settings", actions) {
    val prefs = actions.session.prefs
    val state = actions.activity.state
    Section("General") {
        Link("Themes and layout", "Look, motion and navigation style") { state.push(Screen.Appearance) }
        if (actions.session.primary) {
            Link("Privacy dashboard", "What is shown, remembered and allowed") { state.push(Screen.Privacy) }
            Link("Security", "PIN, lock, fingerprint, decoy gallery and file access") { state.push(Screen.Security) }
        }
    }
    Section("Video and slideshow") {
        Choice("Double-tap skips", listOf(5 to "5 s", 10 to "10 s", 30 to "30 s"), prefs.seekSeconds.value) { prefs.seekSeconds.value = it }
        Toggle("Repeat videos", "Play the same video again when it ends", prefs.videoRepeat.value) { prefs.videoRepeat.value = it }
        Choice("Slideshow speed", listOf(2 to "2 s", 4 to "4 s", 7 to "7 s", 12 to "12 s"), prefs.slideSeconds.value) { prefs.slideSeconds.value = it }
    }
    Section("About") {
        Text(
            "Aurora Gallery works fully offline. It has no ads, no accounts, no analytics and no internet permission.",
            Modifier.padding(14.dp), style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
fun AppearanceScreen(actions: Actions) = Scroll("Themes and layout", actions) {
    val prefs = actions.session.prefs
    Text("Themes", Modifier.padding(18.dp, 8.dp), style = MaterialTheme.typography.titleSmall)
    for (pair in Themes.chunked(2)) Row(Modifier.padding(horizontal = 6.dp)) {
        for (theme in pair) {
            val selected = prefs.theme.value == theme.id
            val look = LocalLook.current
            val palette = if (look.dark) theme.dark else theme.light
            Box(
                Modifier.weight(1f).padding(6.dp).height(170.dp).clip(theme.shape)
                    .clickable { prefs.theme.value = theme.id; prefs.accent.value = 0 }
                    .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, theme.shape) else Modifier)
                    .semantics { contentDescription = "Theme ${theme.title}" },
            ) {
                // Each card is a live preview drawn with that theme's own colours and animation.
                val colors = MaterialTheme.colorScheme.copy(
                    primary = Color(palette.primary), secondary = Color(palette.secondary), background = Color(palette.background),
                )
                MaterialTheme(colorScheme = colors) {
                    ThemeBackdrop(Modifier.fillMaxSize(), theme)
                }
                Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color(palette.surface).copy(alpha = 0.85f)).padding(10.dp)) {
                    Text(theme.title, color = Color(palette.text), style = MaterialTheme.typography.titleSmall)
                    Text(theme.tagline, color = Color(palette.text), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    Row(Modifier.padding(top = 4.dp)) {
                        for (i in 0..3) Box(Modifier.padding(end = 3.dp).size(18.dp).clip(theme.thumbShape).background(Color(if (i % 2 == 0) palette.primary else palette.secondary)))
                    }
                }
            }
        }
    }
    Section("Colour and light") {
        Choice("Mode", listOf(0 to "Follow phone", 1 to "Light", 2 to "Dark"), prefs.mode.value) { prefs.mode.value = it }
        Text("Accent colour", Modifier.padding(start = 14.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(14.dp, 8.dp)) {
            Accents.forEachIndexed { i, value ->
                Box(
                    Modifier.padding(end = 10.dp).size(40.dp).clip(CircleShape)
                        .background(if (value == 0L) MaterialTheme.colorScheme.surfaceVariant else Color(value))
                        .then(if (prefs.accent.value == i) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier)
                        .clickable { prefs.accent.value = i }
                        .semantics { contentDescription = if (i == 0) "Theme colour" else "Accent $i" },
                    Alignment.Center,
                ) { if (i == 0) Text("A") }
            }
        }
    }
    Section("Motion") {
        Choice("Animation strength", listOf(0 to "Off", 1 to "Gentle", 2 to "Full"), prefs.motion.value) { prefs.motion.value = it }
        Text(
            "Backgrounds pause while you scroll. Battery saver lowers motion, and Android's “Remove animations” setting turns it off.",
            Modifier.padding(14.dp, 6.dp), style = MaterialTheme.typography.bodySmall,
        )
    }
    Section("Layout") {
        for ((id, title, detail) in Layouts) Row(
            Modifier.fillMaxWidth().clickable(role = Role.RadioButton) { prefs.layout.value = id }.padding(14.dp, 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(prefs.layout.value == id, null)
            Column(Modifier.padding(start = 12.dp)) {
                Text(title)
                Text(detail, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    Section("Grid") {
        Choice("Columns (or pinch in the gallery)", (2..8).map { it to "$it" }, prefs.columns.value) { prefs.columns.value = it }
        Toggle("List view", "Show names, sizes and dates", prefs.listView.value) { prefs.listView.value = it }
    }
}

@Composable
fun PrivacyScreen(actions: Actions) = Scroll("Privacy dashboard", actions) {
    val prefs = actions.session.prefs
    val activity = actions.activity
    val tick = activity.permissionTick
    Section("On screen") {
        Toggle("Block screenshots and hide in recent apps", "Recommended. Stops screenshots, screen recording and the app-switcher preview.", prefs.blockScreenshots.value) { prefs.blockScreenshots.value = it }
        Toggle("Show camera details (EXIF)", "Show camera and exposure data in Details.", prefs.showMetadata.value) { prefs.showMetadata.value = it }
        Toggle("Show location in Details", "Needs Android's media location permission. Coordinates are never sent anywhere.", prefs.showLocation.value) {
            prefs.showLocation.value = it
            if (it && tick >= 0 && activity.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                activity.requestPermission(Manifest.permission.ACCESS_MEDIA_LOCATION)
            }
        }
    }
    Section("Home screen widget") {
        Link("Remove the widget picture", "Deletes the copy the widget shows") {
            PhotoWidget.clear(activity)
            activity.toast("Widget picture removed")
        }
    }
    Section("Sharing") {
        Toggle("Remove location when sharing", "Shares a cleaned copy. Works for JPEG, PNG and WebP; other types are not shared while this is on.", prefs.stripOnShare.value) { prefs.stripOnShare.value = it }
        Toggle("Allow pop-out video (picture in picture)", "A popped-out video stays visible over other apps, outside the app lock.", prefs.allowPip.value) { prefs.allowPip.value = it }
    }
    Section("History (all off by default)") {
        Toggle("Remember recently viewed", "Powers the Recently viewed screen.", prefs.keepViewHistory.value) {
            prefs.keepViewHistory.value = it
            if (!it) prefs.viewHistory.value = ""
        }
        Toggle("Remember searches", "Keeps your last 10 searches.", prefs.keepSearchHistory.value) {
            prefs.keepSearchHistory.value = it
            if (!it) prefs.searchHistory.value = ""
        }
        Toggle("Remember video position", "Continue videos where you stopped.", prefs.keepVideoPosition.value) { prefs.keepVideoPosition.value = it }
        Link("Clear all history", "Viewed items, searches and video positions") {
            prefs.clearHistory()
            activity.toast("History cleared")
        }
    }
    Section("Caution") {
        Toggle("Fingerprint before moving to Trash", "An extra check against accidents.", prefs.confirmWithBiometric.value, activity.canUseBiometric) { prefs.confirmWithBiometric.value = it }
        Toggle("Show hidden albums", "Temporarily include hidden albums in normal browsing.", prefs.showHidden.value) {
            prefs.showHidden.value = it
            actions.session.refreshView()
        }
    }
    Section("What is protected, honestly") {
        Text(
            "The app lock and hidden albums only control what this app shows. Your ordinary photos are NOT encrypted: a computer, file manager or another app with permission can still read them. Only items added to the private vault are encrypted.\n\n" +
                "Thumbnails are kept in memory only. Android itself may keep its own thumbnails of ordinary photos. The app sends one generic notification during file jobs, with no file names.",
            Modifier.padding(14.dp), style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
fun SecurityScreen(actions: Actions) = Scroll("Security", actions) {
    val activity = actions.activity
    val security = activity.state.security
    val prefs = actions.session.prefs
    var changed by remember { mutableIntStateOf(0) }
    var creating by remember { mutableStateOf(false) }
    var changing by remember { mutableStateOf(false) }
    var renewing by remember { mutableStateOf(false) }
    val tick = activity.permissionTick
    if (creating) {
        Box(Modifier.height(720.dp)) { CreatePinFlow { creating = false; changed++ } }
        return@Scroll
    }
    if (changing) {
        ChangePin(actions) { changing = false }
        return@Scroll
    }
    if (renewing) {
        NewRecoveryCode(actions) { renewing = false }
        return@Scroll
    }
    key(changed, tick) {
        Section("PIN and lock") {
            if (!security.hasPin) Link("Create a PIN", "Turns on app lock, private vault and decoy gallery") { creating = true }
            else {
                Link("Change main PIN", "You need the current PIN") { changing = true }
                Link("New recovery code", "If you lost the old one. The old code stops working.") { renewing = true }
                Toggle(
                    "Lock the app", if (security.hasDecoy) "Always on while the decoy gallery is enabled." else "Ask for the PIN when opening the app.",
                    security.appLock, enabled = !security.hasDecoy,
                ) { security.setAppLock(it); changed++ }
                Toggle(
                    "Unlock with fingerprint",
                    if (security.hasDecoy) "A fingerprint always opens your MAIN gallery, never the decoy. Someone could make you touch the sensor."
                    else "Anyone whose fingerprint is on this phone can open the main gallery.",
                    security.biometricUnlock, enabled = activity.canUseBiometric,
                ) { security.setBiometricUnlock(it); changed++ }
                Choice("Lock after leaving the app", listOf(0 to "Immediately", 30 to "30 s", 120 to "2 min", 600 to "10 min"), prefs.lockAfterSeconds.value) { prefs.lockAfterSeconds.value = it }
            }
        }
        Section("Home screen icon (optional)") {
            var icon by remember { mutableStateOf(Disguise.current(activity)) }
            Choice("Show this app as", Disguise.choices, icon) {
                Disguise.set(activity, it)
                icon = it
                activity.toast("The icon changes in a few seconds")
            }
            Text(
                "Only the home screen icon and name change. Android's settings still say Aurora Gallery, and opening it still shows the gallery's lock screen. You may need to add the new icon to your home screen again.",
                Modifier.padding(14.dp, 0.dp, 14.dp, 12.dp), style = MaterialTheme.typography.bodySmall,
            )
        }
        Section("Decoy gallery") {
            Link(
                if (security.hasDecoy) "Decoy gallery is on" else "Set up a decoy gallery",
                "A second PIN that shows only the folders you choose",
            ) { if (security.hasPin) activity.state.push(Screen.Decoy) else activity.toast("Create a main PIN first") }
        }
        Section("Access to your files") {
            Link("Photos and videos", if (activity.hasMediaAccess) "Allowed" else "Not allowed — tap to allow") { activity.requestMediaAccess() }
            Link(
                "All files access (optional)",
                if (hasAllFiles) "On: instant moves, restorable Trash and folder view. Tap to turn off."
                else "Off. Tap to turn on for instant moves, a restorable Trash and folder view.",
            ) { activity.openAllFilesSettings() }
            Link("Notifications", "Lets long file jobs show progress") { requestNotifications(activity) }
        }
        Section("Limits of this protection") {
            Text(
                "A short PIN can be guessed by someone who fully controls your phone. This app slows guessing and ties the check to the phone's security chip, but it cannot protect against spyware, a rooted phone or forensic tools. The decoy gallery hides things inside this app only.",
                Modifier.padding(14.dp), style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun NewRecoveryCode(actions: Actions, onDone: () -> Unit) {
    val security = actions.activity.state.security
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val shown = code
        if (shown == null) PinPad("Current PIN", error = error, busy = busy) { pin ->
            busy = true
            scope.launch {
                val (result, wait) = withContext(Dispatchers.Default) { security.newRecoveryCode(pin) }
                busy = false
                code = result
                if (result == null) error = if (wait > 0) "Too many attempts. Wait ${waitText(wait)}." else "Wrong PIN"
            }
        } else {
            Text("Write this on paper now. It is shown only once.")
            Spacer(Modifier.height(12.dp))
            Text(shown.chunked(4).joinToString("  "), style = MaterialTheme.typography.headlineSmall)
        }
        TextButton(onDone) { Text(if (code == null) "Cancel" else "I have written it down") }
    }
}

@Composable
private fun ChangePin(actions: Actions, onDone: () -> Unit) {
    val security = actions.activity.state.security
    val scope = rememberCoroutineScope()
    var old by remember { mutableStateOf<String?>(null) }
    var first by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        when {
            old == null -> PinPad("Current PIN", error = error) { old = it; error = "" }
            first == null -> PinPad("New PIN", "4 to 12 digits", error) { first = it; error = "" }
            else -> PinPad("Repeat new PIN", busy = busy) { pin ->
                if (pin != first) {
                    first = null
                    error = "The PINs did not match"
                } else {
                    busy = true
                    scope.launch {
                        val problem = withContext(Dispatchers.Default) { security.changePrimary(old!!, pin) }
                        busy = false
                        if (problem == null) {
                            actions.activity.toast("PIN changed. Your recovery code stays the same.")
                            onDone()
                        } else {
                            error = problem
                            old = null
                            first = null
                        }
                    }
                }
            }
        }
        TextButton(onDone) { Text("Cancel") }
    }
}

/** Guided setup: PIN, confirm, folder, review, save, test. */
@Composable
fun DecoyScreen(actions: Actions) = Scroll("Decoy gallery", actions) {
    val activity = actions.activity
    val security = activity.state.security
    val scope = rememberCoroutineScope()
    var step by remember { mutableIntStateOf(if (security.hasDecoy) 6 else 0) }
    var pin by remember { mutableStateOf("") }
    var folders by remember { mutableStateOf(security.decoyFolders) }
    var editing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val count by produceState<Int?>(null, folders) {
        value = null
        if (folders.isEmpty()) return@produceState
        val chosen = folders
        value = withContext(Dispatchers.IO) {
            var n = 0
            FolderSource(activity, chosen).load(false) { n = it.size }
            n
        }
    }
    fun name(folder: Uri) = Uri.decode(folder.lastPathSegment.orEmpty()).substringAfter(':').ifEmpty { "Storage" }
    Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        when (step) {
            0 -> {
                Text("A second PIN opens a normal-looking gallery that contains only the folders you choose. It is read-only: nothing in it can be deleted or changed.")
                Spacer(Modifier.height(10.dp))
                Text("It hides things inside this app. It does not hide files from other apps, a computer or forensic tools. Fingerprint unlock will be switched off.")
                Spacer(Modifier.height(16.dp))
                ActionButton("Start", { step = 1 })
            }
            1 -> PinPad(
                "Create the decoy PIN",
                if (security.primaryLength > 0) "${security.primaryLength} digits, different from your main PIN" else "Different from your main PIN",
                error,
            ) { pin = it; error = ""; step = 2 }
            2 -> PinPad("Repeat the decoy PIN") { again ->
                if (again == pin && PinRules.isValid(again)) step = 3
                else {
                    error = "The PINs did not match"
                    step = 1
                }
            }
            3 -> {
                Text("Choose the folders the decoy gallery may show. Their subfolders are included, so pick folders that hold nothing private.")
                Spacer(Modifier.height(12.dp))
                for (folder in folders) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(name(folder), Modifier.weight(1f))
                    TextButton({ folders = folders - folder }) { Text("Remove") }
                }
                Spacer(Modifier.height(8.dp))
                ActionButton("Add a folder", { activity.pickFolder { if (it !in folders) folders = folders + it } })
                if (folders.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    ActionButton("Continue", { step = 4 })
                }
            }
            4 -> {
                Text("Review", style = MaterialTheme.typography.titleLarge)
                for (folder in folders) Text("Folder: ${name(folder)}")
                Text(count?.let { "$it photos and videos will be visible" } ?: "Counting…")
                Spacer(Modifier.height(16.dp))
                Text(error, color = MaterialTheme.colorScheme.error)
                ActionButton("Save", {
                    if (editing) {
                        security.setDecoyFolders(folders)
                        editing = false
                        step = 6
                    } else {
                        busy = true
                        scope.launch {
                            val problem = withContext(Dispatchers.Default) { security.setDecoy(pin, folders) }
                            busy = false
                            if (problem == null) {
                                pin = ""
                                error = ""
                                step = 5
                            } else {
                                error = problem
                                step = 1
                            }
                        }
                    }
                }, enabled = !busy && count != null)
                TextButton({ step = 3 }) { Text("Add or remove folders") }
            }
            5 -> PinPad("Test: enter the decoy PIN", error = error, busy = busy) { entered ->
                busy = true
                scope.launch {
                    val ok = withContext(Dispatchers.Default) { security.testDecoy(entered) }
                    busy = false
                    if (ok) {
                        error = ""
                        step = 6
                    } else error = "That is not the decoy PIN"
                }
            }
            else -> {
                Text("The decoy gallery is on", style = MaterialTheme.typography.titleLarge)
                Text("Lock the app and enter the decoy PIN to see it. Its favorites and settings are completely separate from yours.")
                Spacer(Modifier.height(16.dp))
                ActionButton("Lock now and try it", { activity.state.lock() })
                for (folder in folders) Text("Shows: ${name(folder)}")
                TextButton({ editing = true; step = 3 }) { Text("Add or remove folders") }
                TextButton({ editing = false; step = 1 }) { Text("Change decoy PIN") }
                TextButton({
                    security.disableDecoy()
                    activity.toast("Decoy gallery turned off. No files were changed.")
                    activity.state.pop()
                }) { Text("Turn off the decoy gallery") }
            }
        }
    }
}
