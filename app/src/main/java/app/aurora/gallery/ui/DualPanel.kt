package app.aurora.gallery.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.aurora.gallery.MainActivity
import app.aurora.gallery.Screen
import app.aurora.gallery.core.MediaItem
import app.aurora.gallery.core.formatSize
import app.aurora.gallery.data.*
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private data class FileRow(val file: File, val name: String, val isDirectory: Boolean, val size: Long)

private class Pane(start: File) {
    var folder by mutableStateOf(start)
    var selected by mutableStateOf<Set<String>>(emptySet())
    var rows by mutableStateOf<List<FileRow>?>(null)
    var anchor = -1

    fun open(dir: File) {
        folder = dir
        selected = emptySet()
        rows = null
        anchor = -1
    }

    fun chosen(): List<File> = rows.orEmpty().filter { it.name in selected }.map { it.file }
}

private fun listFolder(dir: File, showHidden: Boolean): List<FileRow> =
    dir.listFiles().orEmpty()
        .filter { showHidden || !it.name.startsWith(".") }
        .map { f ->
            val directory = f.isDirectory
            FileRow(f, f.name, directory, if (directory) 0 else f.length())
        }
        .sortedWith(compareBy<FileRow> { !it.isDirectory }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })

/** Two folders at once. Actions apply from the highlighted panel to the other one. */
@Composable
fun DualPanelScreen(actions: Actions, start: File?) {
    val activity = actions.activity
    if (!hasAllFiles) {
        Page("Folder view", activity.state) { AllFilesNotice(activity) }
        return
    }
    val roots = remember { storageRoots(activity) }
    val home = roots.firstOrNull() ?: return
    val first = remember { Pane(start ?: File(home, "DCIM").takeIf { it.isDirectory } ?: home) }
    val second = remember { Pane(File(home, "Pictures").takeIf { it.isDirectory } ?: home) }
    var active by remember { mutableIntStateOf(0) }
    var sideBySide by remember { mutableStateOf(activity.resources.configuration.screenWidthDp > 600) }
    var showHidden by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<File?>(null) }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    val from = if (active == 0) first else second
    val to = if (active == 0) second else first
    val library by actions.session.library.collectAsState()
    val byPath = remember(library.all) { library.all.associateBy { it.path } }
    val status by OpsCenter.status.collectAsState()
    LaunchedEffect(status?.finished) { version++ }

    fun done() {
        first.selected = emptySet()
        second.selected = emptySet()
        version++
        actions.session.reload()
    }

    fun transfer(move: Boolean) {
        val files = from.chosen()
        val target = to.folder
        if (files.isEmpty()) return activity.toast("Select something in the highlighted panel first")
        if (target.canonicalPath == from.folder.canonicalPath) return activity.toast("Both panels show the same folder")
        confirm = "${if (move) "Move" else "Copy"} ${files.size} item(s) to ${target.path}? Existing files are never replaced." to {
            if (!FileJobs.transfer(activity, files, target, move, ::done)) activity.toast("Another job is still running")
        }
    }

    Page("Folder view", activity.state, trailing = {
        IconButton({ showHidden = !showHidden; version++ }) { Icon(if (showHidden) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff, "Show hidden files") }
        IconButton({ sideBySide = !sideBySide }) { Icon(if (sideBySide) Icons.Rounded.HorizontalSplit else Icons.Rounded.VerticalSplit, "Change panel layout") }
    }) {
        @Composable
        fun panel(index: Int, pane: Pane, modifier: Modifier) =
            PanelList(actions, pane, index == active, showHidden, version, roots, byPath, modifier) { active = index }
        if (sideBySide) Row(Modifier.weight(1f)) {
            panel(0, first, Modifier.weight(1f).fillMaxHeight())
            panel(1, second, Modifier.weight(1f).fillMaxHeight())
        } else Column(Modifier.weight(1f)) {
            panel(0, first, Modifier.weight(1f).fillMaxWidth())
            panel(1, second, Modifier.weight(1f).fillMaxWidth())
        }
        Panel(Modifier.fillMaxWidth().padding(6.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton({ transfer(false) }) { Text("Copy →") }
                TextButton({ transfer(true) }) { Text("Move →") }
                TextButton({
                    val files = from.chosen()
                    if (files.isNotEmpty()) confirm = "Move ${files.size} item(s) to Trash? You can restore them." to {
                        if (!FileJobs.trash(activity, files, ::done)) activity.toast("Another job is still running")
                    }
                }) { Text("Trash") }
                TextButton({ from.chosen().singleOrNull()?.let { renaming = it } ?: activity.toast("Select exactly one item") }) { Text("Rename") }
                TextButton({ creating = true }) { Text("New folder") }
                TextButton({ from.selected = from.rows.orEmpty().mapTo(HashSet()) { it.name } }) { Text("Select all") }
                TextButton({ from.selected = from.rows.orEmpty().map { it.name }.filterTo(HashSet()) { it !in from.selected } }) { Text("Invert") }
                TextButton({ from.selected = emptySet() }) { Text("Clear") }
                TextButton({ to.open(from.folder) }) { Text("Same folder") }
                TextButton({
                    val other = first.folder
                    first.open(second.folder)
                    second.open(other)
                }) { Text("Swap") }
            }
        }
    }
    confirm?.let { (text, run) ->
        Confirm("Please confirm", text, "Yes", { confirm = null }) {
            confirm = null
            run()
        }
    }
    if (creating) TextEntry("New folder", "", "Create", { creating = false }) { name ->
        creating = false
        val clean = name.trim()
        if ('/' in clean || clean == "." || clean == ".." || !File(from.folder, clean).mkdir()) activity.toast("Could not create that folder")
        version++
    }
    renaming?.let { file ->
        TextEntry("Rename", file.name, "Rename", { renaming = null }) { name ->
            renaming = null
            runCatching {
                val renamed = fileEngine(activity).rename(file, name.trim())
                rescan(activity, listOf(file.path, renamed.path))
            }.onFailure { activity.toast(it.message ?: "Could not rename") }
            done()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PanelList(
    actions: Actions, pane: Pane, active: Boolean, showHidden: Boolean, version: Int, roots: List<File>,
    byPath: Map<String, MediaItem>, modifier: Modifier, activate: () -> Unit,
) {
    LaunchedEffect(pane.folder, showHidden, version) {
        val rows = withContext(Dispatchers.IO) { listFolder(pane.folder, showHidden) }
        pane.rows = rows
        pane.selected = pane.selected.intersect(rows.mapTo(HashSet()) { it.name })
    }
    val colors = MaterialTheme.colorScheme
    Panel(
        modifier.padding(4.dp).testTag("pane")
            .then(if (active) Modifier.border(2.dp, colors.primary, LocalLook.current.theme.shape) else Modifier),
    ) {
        Row(Modifier.fillMaxWidth().clickable { activate() }.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({
                activate()
                if (pane.folder !in roots) pane.folder.parentFile?.let { pane.open(it) }
            }, Modifier.size(40.dp)) { Icon(Icons.Rounded.ArrowUpward, "Up one folder") }
            Column(Modifier.weight(1f)) {
                Text(pane.folder.name.takeIf { pane.folder !in roots } ?: "Storage", maxLines = 1, style = MaterialTheme.typography.titleSmall)
                Text(
                    if (pane.selected.isEmpty()) pane.folder.path else "${pane.selected.size} selected",
                    maxLines = 1, overflow = TextOverflow.StartEllipsis, style = MaterialTheme.typography.bodySmall,
                )
            }
            if (roots.size > 1) IconButton({
                activate()
                val current = roots.indexOfFirst { pane.folder.path.startsWith(it.path) }
                pane.open(roots[(current + 1) % roots.size])
            }, Modifier.size(40.dp)) { Icon(Icons.Rounded.SdStorage, "Switch drive") }
        }
        val rows = pane.rows
        if (rows == null) Box(Modifier.fillMaxSize(), Alignment.Center) { Loader() }
        else if (rows.isEmpty()) Box(Modifier.fillMaxSize().clickable { activate() }, Alignment.Center) { Text("Empty folder") }
        else LazyColumn(Modifier.fillMaxSize()) {
            items(rows.size, key = { rows[it].name }) { i ->
                val row = rows[i]
                val selected = row.name in pane.selected
                fun toggle() {
                    pane.selected = if (selected) pane.selected - row.name else pane.selected + row.name
                    pane.anchor = i
                }
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (selected) colors.primary.copy(alpha = 0.22f) else Color.Transparent)
                        .combinedClickable(
                            onClick = {
                                activate()
                                when {
                                    pane.selected.isNotEmpty() -> toggle()
                                    row.isDirectory -> pane.open(row.file)
                                    else -> byPath[row.file.path]?.let { actions.activity.state.push(Screen.Viewer(listOf(it), 0)) }
                                        ?: actions.activity.toast("Only photos and videos open here")
                                }
                            },
                            // Long-press selects; long-press again further down to select the whole range.
                            onLongClick = {
                                activate()
                                val anchor = pane.anchor
                                if (pane.selected.isNotEmpty() && anchor in rows.indices) {
                                    pane.selected = pane.selected + (minOf(anchor, i)..maxOf(anchor, i)).map { rows[it].name }
                                } else toggle()
                            },
                        ).padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val media = byPath[row.file.path]
                    if (media != null) AsyncImage(
                        Thumb(media, 128), null, actions.session.imageLoader,
                        Modifier.size(38.dp).clip(LocalLook.current.theme.thumbShape), contentScale = ContentScale.Crop,
                    ) else Icon(
                        if (row.isDirectory) Icons.Rounded.Folder else Icons.AutoMirrored.Rounded.InsertDriveFile, null,
                        Modifier.size(38.dp).padding(5.dp), tint = if (row.isDirectory) colors.primary else colors.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(row.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.bodyMedium)
                    if (!row.isDirectory) Text(formatSize(row.size), style = MaterialTheme.typography.bodySmall)
                    Checkbox(selected, { activate(); toggle() })
                }
            }
        }
    }
}

@Composable
fun AllFilesNotice(activity: MainActivity) {
    Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Icon(Icons.Rounded.Folder, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        Text("This needs “All files access”", style = MaterialTheme.typography.titleLarge)
        Text(
            "It lets the app move files instantly, keep a restorable Trash and show two folder panels. " +
                "It is powerful: the app can then read and change every file in your shared storage. " +
                "The app has no internet permission, and you can switch this off again at any time.",
        )
        Spacer(Modifier.height(16.dp))
        ActionButton("Open Android setting", { activity.openAllFilesSettings() })
    }
}
