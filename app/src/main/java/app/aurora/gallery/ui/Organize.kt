package app.aurora.gallery.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.aurora.gallery.core.MediaItem
import app.aurora.gallery.core.Organize
import app.aurora.gallery.core.Profile
import app.aurora.gallery.security.SecurityStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Add or remove tags on one or many items. Tags live in this app only; files are not changed. */
@Composable
fun TagDialog(actions: Actions, items: List<MediaItem>, onClose: () -> Unit) {
    val prefs = actions.session.prefs
    val map = remember(prefs.tags.value) { prefs.tagMap() }
    val known = remember(prefs.tags.value) { Organize.labels(prefs.tags.value) }
    var typed by remember { mutableStateOf("") }
    val ids = items.map { it.id }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (items.size == 1) "Tags" else "Tags for ${items.size} items") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (label in known) {
                    val on = ids.all { map[it]?.contains(label) == true }
                    Row(Modifier.fillMaxWidth().clickable { prefs.tag(ids, label, !on) }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, null, Modifier.padding(8.dp))
                        Text(label)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(typed, { typed = it }, Modifier.weight(1f), singleLine = true, label = { Text("New tag") })
                    TextButton({
                        Organize.cleanLabel(typed)?.let { prefs.tag(ids, it, true) }
                        typed = ""
                    }, enabled = Organize.cleanLabel(typed) != null) { Text("Add") }
                }
                Text("Find tagged items with Search.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClose) { Text("Done") } },
    )
}

@Composable
fun BatchRenameDialog(items: List<MediaItem>, onDismiss: () -> Unit, rename: (List<String>) -> Unit) {
    var base by remember { mutableStateOf("") }
    var start by remember { mutableStateOf("1") }
    val names = Organize.batchNames(base, start.toIntOrNull() ?: -1, items.map { it.name })
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename ${items.size} files") },
        text = {
            Column {
                OutlinedTextField(base, { base = it }, singleLine = true, label = { Text("Name") })
                OutlinedTextField(start, { start = it.filter(Char::isDigit).take(6) }, singleLine = true, label = { Text("Start number") })
                Text(
                    if (names == null) "Type a name without slashes." else "${names.first()} … ${names.last()}\nNo existing file is replaced.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton({ rename(names!!) }, enabled = names != null) { Text("Rename all") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun GroupDialog(actions: Actions, bucket: String, onClose: () -> Unit) {
    val prefs = actions.session.prefs
    val known = remember { Organize.labels(prefs.groups.value) }
    var typed by remember { mutableStateOf("") }
    fun choose(name: String) {
        prefs.setGroup(bucket, name)
        onClose()
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Add to album group") },
        text = {
            Column {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    for (name in known) AssistChip({ choose(name) }, { Text(name) }, Modifier.padding(end = 6.dp))
                }
                OutlinedTextField(typed, { typed = it }, singleLine = true, label = { Text("New group name") })
                Text("Groups only change how this app shows albums. No files move.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton({ choose(Organize.cleanLabel(typed)!!) }, enabled = Organize.cleanLabel(typed) != null) { Text("Create") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

/** Asks for the MAIN PIN. The decoy PIN is treated as wrong. */
@Composable
fun PinCheck(actions: Actions, title: String, onDismiss: () -> Unit, onPassed: () -> Unit) {
    val security = actions.activity.state.security
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            PinPad(title, "Enter your main PIN", error, busy, autoSubmit = security.autoSubmitLength) { pin ->
                busy = true
                scope.launch {
                    val attempt = withContext(Dispatchers.Default) { security.unlock(pin) }
                    busy = false
                    when {
                        attempt is SecurityStore.Attempt.Success && attempt.profile == Profile.PRIMARY -> onPassed()
                        attempt is SecurityStore.Attempt.Wait -> error = "Wait ${waitText(attempt.waitMs)}"
                        else -> error = "Wrong PIN"
                    }
                }
            }
            IconButton(onDismiss, Modifier.align(Alignment.TopStart).statusBarsPadding()) { Icon(Icons.Rounded.Close, "Cancel") }
        }
    }
}
