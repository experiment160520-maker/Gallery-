package app.aurora.gallery.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.aurora.gallery.Screen
import app.aurora.gallery.core.Album
import app.aurora.gallery.core.MediaItem
import app.aurora.gallery.core.MediaQueries
import app.aurora.gallery.data.Library
import app.aurora.gallery.data.Thumb
import app.aurora.gallery.data.hasAllFiles
import app.aurora.gallery.data.storageRoots
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import java.io.File

/** Where one side can receive files. A new album exists only once something is in it. */
private data class Target(val name: String, val folder: File?, val relativePath: String)

private fun target(album: Album): Target {
    val parent = album.cover.path.takeIf { hasAllFiles && it.isNotEmpty() }?.let { File(it).parentFile }
    return Target(album.name, parent, album.relativePath)
}

/** Two galleries on one screen. Select in one, then copy or move into the album open in the other. */
@Composable
fun DualGalleryScreen(actions: Actions, start: File?) {
    val activity = actions.activity
    val state = activity.state
    val session = actions.session
    val library by session.library.collectAsState()
    var folderView by rememberSaveable { mutableStateOf(false) }
    if (folderView) {
        BackHandler { folderView = false }
        DualPanelScreen(actions, start)
        return
    }
    var first by rememberSaveable {
        mutableStateOf(start?.let { dir -> library.albums.firstOrNull { File(it.cover.path).parentFile == dir }?.id })
    }
    var second by rememberSaveable { mutableStateOf<String?>(null) }
    var newName by rememberSaveable { mutableStateOf<Pair<Int, String>?>(null) }
    var naming by remember { mutableStateOf<Int?>(null) }
    var sideBySide by rememberSaveable { mutableStateOf(activity.resources.configuration.screenWidthDp > 600) }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }

    fun bucket(side: Int) = if (side == 0) first else second
    fun open(side: Int, id: String?) {
        session.selected = emptySet()
        if (side == 0) first = id else second = id
        if (newName?.first == side) newName = null
    }

    /** What the panel [side] can receive into right now, or null. */
    fun destination(side: Int): Target? {
        newName?.let { (at, name) ->
            if (at == side) {
                val folder = if (hasAllFiles) storageRoots(activity).firstOrNull()?.let { File(File(it, "Pictures"), name) } else null
                return Target(name, folder, "Pictures/$name/")
            }
        }
        return library.albums.firstOrNull { it.id == bucket(side) }?.let(::target)
    }

    fun send(from: Int, items: List<MediaItem>, move: Boolean) {
        val other = 1 - from
        val to = destination(other) ?: return activity.toast("Open an album in the other panel first")
        if (newName?.first != other && bucket(from) == bucket(other)) return activity.toast("Both panels show the same album")
        confirm = "${if (move) "Move" else "Copy"} ${items.size} item(s) to “${to.name}”? Existing files are never replaced." to {
            to.folder?.mkdirs()
            actions.transfer(items, move, to.folder, to.relativePath)
        }
    }

    Page("Dual gallery", state, trailing = {
        // Folder view browses files directly, so it stays closed while an album is locked.
        if (hasAllFiles && library.locked.isEmpty()) IconButton({ folderView = true }) { Icon(Icons.Rounded.Folder, "Folder view") }
        IconButton({ sideBySide = !sideBySide }) { Icon(if (sideBySide) Icons.Rounded.HorizontalSplit else Icons.Rounded.VerticalSplit, "Change panel layout") }
    }) {
        @Composable
        fun panel(side: Int, modifier: Modifier) = GalleryPanel(
            actions, library, bucket(side), newName?.takeIf { it.first == side }?.second, modifier,
            arrow = if (sideBySide) (if (side == 0) "→" else "←") else (if (side == 0) "↓" else "↑"),
            open = { open(side, it) }, newAlbum = { naming = side },
            send = { items, move -> send(side, items, move) },
        )
        if (sideBySide) Row(Modifier.weight(1f)) {
            panel(0, Modifier.weight(1f).fillMaxHeight())
            panel(1, Modifier.weight(1f).fillMaxHeight())
        } else Column(Modifier.weight(1f)) {
            panel(0, Modifier.weight(1f).fillMaxWidth())
            panel(1, Modifier.weight(1f).fillMaxWidth())
        }
    }
    confirm?.let { (text, run) ->
        Confirm("Please confirm", text, "Yes", { confirm = null }) {
            confirm = null
            run()
        }
    }
    naming?.let { side ->
        TextEntry("New album name", "", "Create", { naming = null }) { typed ->
            naming = null
            val clean = typed.trim()
            if (clean.isEmpty() || '/' in clean || clean.startsWith(".")) activity.toast("That name cannot be used")
            else {
                open(side, null)
                newName = side to clean
            }
        }
    }
}

@Composable
private fun GalleryPanel(
    actions: Actions, library: Library, bucket: String?, newName: String?, modifier: Modifier, arrow: String,
    open: (String?) -> Unit, newAlbum: () -> Unit, send: (List<MediaItem>, Boolean) -> Unit,
) {
    val session = actions.session
    val prefs = session.prefs
    val scope = rememberCoroutineScope()
    val album = library.albums.firstOrNull { it.id == bucket }
    val items = remember(library.items, bucket) { if (bucket == null) emptyList() else library.items.filter { it.bucketId == bucket } }
    val chosen = if (session.selected.isEmpty()) emptyList() else items.filter { it.id in session.selected }
    // A new album shows up as a normal one as soon as files arrive in it.
    LaunchedEffect(library.albums, newName) {
        if (newName != null) library.albums.firstOrNull { it.relativePath == "Pictures/$newName/" }?.let { open(it.id) }
    }
    BackHandler(bucket != null || newName != null) { if (session.selected.isNotEmpty()) session.selected = emptySet() else open(null) }

    Panel(modifier.padding(4.dp).testTag("pane")) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (bucket != null || newName != null) IconButton({ open(null) }, Modifier.size(40.dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "All albums") }
            else Spacer(Modifier.width(10.dp))
            Text(
                newName ?: album?.name ?: "Albums", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall,
            )
            Text(if (chosen.isNotEmpty()) "${chosen.size} selected" else if (album != null) "${album.count}" else "", style = MaterialTheme.typography.bodySmall)
            if (bucket != null) IconButton({
                session.selected = if (chosen.size == items.size) emptySet() else items.mapTo(HashSet()) { it.id }
            }, Modifier.size(40.dp)) { Icon(Icons.Rounded.SelectAll, "Select all in this panel") }
            else IconButton(newAlbum, Modifier.size(40.dp)) { Icon(Icons.Rounded.CreateNewFolder, "New album here") }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                newName != null -> Empty("New album", "Select in the other panel, then Copy or Move here.")
                bucket == null -> LazyVerticalGrid(
                    GridCells.Adaptive(100.dp), contentPadding = PaddingValues(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(library.albums, key = { it.id }) { found ->
                        Column(Modifier.clickable { open(found.id) }) {
                            AsyncImage(
                                Thumb(found.cover, 384), "Album ${found.name}", session.imageLoader,
                                Modifier.fillMaxWidth().aspectRatio(1f).clip(LocalLook.current.theme.thumbShape), contentScale = ContentScale.Crop,
                            )
                            Text(found.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                            Text("${found.count}", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                items.isEmpty() -> Empty("Nothing here")
                else -> {
                    val rows = remember(items, prefs.groupBy.value, prefs.sortBy.value) { MediaQueries.rows(items, prefs.sortBy.value, prefs.groupBy.value) }
                    MediaGrid(actions, rows, { actions.activity.state.push(Screen.Viewer(items, it)) })
                }
            }
        }
        if (chosen.isNotEmpty()) Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).horizontalScroll(rememberScrollState())) {
            TextButton({ send(chosen, false) }) { Text("Copy $arrow") }
            TextButton({ send(chosen, true) }) { Text("Move $arrow") }
            TextButton({ actions.ask = Ask.Delete(chosen) }) { Text("Trash") }
            TextButton({ scope.launch { actions.share(chosen) } }) { Text("Share") }
            TextButton({ session.selected = emptySet() }) { Text("Clear") }
        }
    }
}
