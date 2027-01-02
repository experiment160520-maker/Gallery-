package app.aurora.gallery.ui

import app.aurora.gallery.data.TextIndex
import android.content.ContentResolver
import android.content.ContentUris
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.StatFs
import android.provider.MediaStore
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.aurora.gallery.Screen
import app.aurora.gallery.core.Organize
import app.aurora.gallery.core.*
import app.aurora.gallery.data.*
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

@Composable
fun SearchScreen(actions: Actions, library: Library) = Page("Search", actions.activity.state) {
    val prefs = actions.session.prefs
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(Filter.ALL) }
    var includeHidden by remember { mutableStateOf(false) }
    // Words read from inside pictures. Only the main gallery has them.
    val activity = actions.activity
    val job by OpsCenter.status.collectAsState()
    var deleted by remember { mutableIntStateOf(0) }
    val words by produceState(emptyMap<Long, String>(), job?.finished, deleted) {
        value = if (actions.session.primary) withContext(Dispatchers.IO) { TextIndex.texts(activity) } else emptyMap()
    }
    val results by produceState<List<MediaItem>?>(null, query, filter, includeHidden, library.items, prefs.tags.value, words) {
        delay(180)
        val source = if (includeHidden) library.all.sortedByDescending { it.dateMs } else library.items
        val favorites = prefs.favoriteIds()
        val tags = prefs.tagMap()
        value = withContext(Dispatchers.Default) {
            MediaQueries.search(source, query, filter, favorites, System.currentTimeMillis(), tags = tags, text = words)
        }
    }
    LaunchedEffect(query) {
        delay(1500)
        prefs.recordSearch(query)
    }
    OutlinedTextField(
        query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("search"),
        singleLine = true, label = { Text(if (words.isEmpty()) "Name, folder, date or type" else "Name, date, type or words in a photo") },
    )
    if (actions.session.primary) Row(Modifier.padding(horizontal = 8.dp)) {
        TextButton({
            val app = activity.applicationContext
            val items = library.all
            val started = OpsCenter.run(activity, "Reading text in pictures") { cancelled, progress ->
                val (read, failed) = TextIndex.update(app, items, cancelled, progress)
                "Read $read photos" + (if (failed > 0) ", $failed could not be read" else "") to emptyList<String>()
            }
            if (!started) activity.toast("Another job is running")
        }) { Text("Read text in pictures") }
        if (words.isNotEmpty()) TextButton({
            TextIndex.delete(activity)
            deleted++
        }) { Text("Delete text index") }
    }
    if (actions.session.primary) OpsBanner()
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
        for (f in Filter.entries) FilterChip(filter == f, { filter = f }, { Text(f.label) }, Modifier.padding(end = 6.dp))
        if (actions.session.primary && prefs.hiddenAlbums.value.isNotEmpty()) {
            FilterChip(includeHidden, { includeHidden = !includeHidden }, { Text("Include hidden") })
        }
    }
    if (query.isEmpty() && prefs.keepSearchHistory.value) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
        for (past in prefs.searches()) AssistChip({ query = past }, { Text(past) }, Modifier.padding(end = 6.dp))
    }
    val labels = remember(prefs.tags.value) { Organize.labels(prefs.tags.value) }
    if (labels.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
        for (label in labels) AssistChip({ query = label }, { Text("# $label") }, Modifier.padding(end = 6.dp))
    }
    val found = results
    if (found == null) Box(Modifier.fillMaxSize(), Alignment.Center) { Loader() }
    else {
        Text("${found.size} results", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
        Timeline(actions, found, grouped = false)
    }
}

@Composable
fun HiddenScreen(actions: Actions, library: Library) = Page("Hidden albums", actions.activity.state) {
    val prefs = actions.session.prefs
    if (library.hidden.isEmpty()) Empty("No hidden albums", "Long-press an album and choose Hide. Hiding only affects this app; it does not encrypt anything.")
    else LazyColumn {
        items(library.hidden, key = { it.id }) { album ->
            ListItem(
                headlineContent = { Text(album.name) },
                supportingContent = { Text("${album.count} items") },
                leadingContent = { AsyncImage(Thumb(album.cover, 128), null, actions.session.imageLoader, Modifier.size(52.dp), contentScale = ContentScale.Crop) },
                trailingContent = {
                    TextButton({
                        prefs.hiddenAlbums.value = prefs.hiddenAlbums.value - album.id
                        actions.session.refreshView()
                    }) { Text("Unhide") }
                },
                modifier = Modifier.clickable {
                    val items = library.all.filter { it.bucketId == album.id }
                    actions.activity.state.push(Screen.Viewer(items, 0))
                },
            )
        }
    }
}

/** Items in Android's own trash (used when All files access is off). */
private fun systemTrash(resolver: ContentResolver): List<Pair<Uri, String>> {
    val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
    val args = Bundle().apply {
        putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
        putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "media_type IN (1,3)")
    }
    val out = mutableListOf<Pair<Uri, String>>()
    resolver.query(collection, arrayOf("_id", "_display_name", "media_type"), args, null)?.use { c ->
        while (c.moveToNext()) {
            val base = if (c.getInt(2) == 3) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            out += ContentUris.withAppendedId(base, c.getLong(0)) to (c.getString(1) ?: "")
        }
    }
    return out
}

private data class TrashRow(val key: String, val name: String, val detail: String, val entry: FileEngine.TrashEntry?, val uri: Uri?)

@Composable
fun TrashScreen(actions: Actions) = Page("Trash", actions.activity.state) {
    val activity = actions.activity
    val status by OpsCenter.status.collectAsState()
    var version by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirming by remember { mutableStateOf(false) }
    val rows by produceState<List<TrashRow>?>(null, version, status?.finished, activity.permissionTick) {
        value = withContext(Dispatchers.IO) {
            val own = if (hasAllFiles) fileEngine(activity).listTrash().map {
                TrashRow("f" + it.file.path, File(it.original).name, it.original.substringBeforeLast('/'), it, null)
            } else emptyList()
            val system = runCatching { systemTrash(activity.contentResolver) }.getOrDefault(emptyList()).map {
                TrashRow("s" + it.first, it.second, "Android trash (removed automatically after about 30 days)", null, it.first)
            }
            own + system
        }
    }
    val all = rows.orEmpty()
    val chosen = all.filter { it.key in selected }

    fun done() {
        selected = emptySet()
        version++
        actions.session.reload()
    }

    fun restore() {
        val own = chosen.mapNotNull { it.entry }
        val system = chosen.mapNotNull { it.uri }.take(MediaJobs.BATCH)
        if (own.isNotEmpty()) FileJobs.restore(activity, own, ::done)
        if (system.isNotEmpty()) {
            activity.askSystem(MediaStore.createTrashRequest(activity.contentResolver, system, false).intentSender, ::done)
        }
    }

    fun deleteForever() {
        val own = chosen.mapNotNull { it.entry }
        val system = chosen.mapNotNull { it.uri }.take(MediaJobs.BATCH)
        if (own.isNotEmpty()) FileJobs.purge(activity, own, ::done)
        if (system.isNotEmpty()) activity.askSystem(MediaStore.createDeleteRequest(activity.contentResolver, system).intentSender, ::done)
    }

    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("${selected.size} of ${all.size}")
        TextButton({ selected = all.mapTo(HashSet()) { it.key } }) { Text("Select all") }
        TextButton({ selected = emptySet() }) { Text("Clear") }
        TextButton(::restore, enabled = chosen.isNotEmpty()) { Text("Restore") }
        TextButton({ confirming = true }, enabled = chosen.isNotEmpty()) { Text("Delete forever") }
    }
    when {
        rows == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { Loader() }
        all.isEmpty() -> Empty("Trash is empty", "This app never empties it by itself.")
        else -> LazyColumn {
            items(all, key = { it.key }) { row ->
                val checked = row.key in selected
                ListItem(
                    headlineContent = { Text(row.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) },
                    supportingContent = { Text(row.detail, maxLines = 1, overflow = TextOverflow.StartEllipsis) },
                    trailingContent = { Checkbox(checked, null) },
                    modifier = Modifier.clickable { selected = if (checked) selected - row.key else selected + row.key },
                )
            }
        }
    }
    if (confirming) Confirm(
        "Delete ${chosen.size} forever?",
        "This cannot be undone. The files are removed from your phone.",
        "Delete forever",
        { confirming = false },
    ) {
        confirming = false
        if (actions.session.prefs.confirmWithBiometric.value && activity.canUseBiometric) {
            activity.biometric("Confirm permanent delete") { deleteForever() }
        } else deleteForever()
    }
}

private fun contentHash(resolver: ContentResolver, item: MediaItem, full: Boolean): String? = runCatching {
    val digest = MessageDigest.getInstance("SHA-256")
    resolver.openFileDescriptor(Uri.parse(item.uri), "r")!!.use { fd ->
        FileInputStream(fd.fileDescriptor).use { input ->
            val buffer = ByteArray(1 shl 16)
            var read = 0L
            while (full || read < (1 shl 16)) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
                read += n
            }
        }
    }
    digest.digest().toHex()
}.getOrNull()

private suspend fun visualHash(resolver: ContentResolver, item: MediaItem): Long? = runCatching {
    val thumb = loadThumbnail(resolver, item, 96)
    val soft = if (thumb.config == Bitmap.Config.HARDWARE) thumb.copy(Bitmap.Config.ARGB_8888, false) else thumb
    val small = Bitmap.createScaledBitmap(soft, 9, 8, true)
    val pixels = IntArray(72)
    small.getPixels(pixels, 0, 9, 0, 0, 9, 8)
    Duplicates.differenceHash(IntArray(72) { i ->
        val p = pixels[i]
        ((p shr 16 and 255) * 299 + (p shr 8 and 255) * 587 + (p and 255) * 114) / 1000
    })
}.getOrNull()

@Composable
fun DuplicatesScreen(actions: Actions, library: Library) = Page("Duplicate and similar photos", actions.activity.state) {
    val activity = actions.activity
    val session = actions.session
    var mode by remember { mutableIntStateOf(0) }
    var groups by remember { mutableStateOf<List<List<MediaItem>>?>(null) }
    var progress by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun scan(kind: Int) {
        mode = kind
        groups = null
        session.selected = emptySet()
        progress = "Starting…"
        scope.launch {
            groups = withContext(Dispatchers.IO) {
                val job = currentCoroutineContext()
                if (kind == 1) Duplicates.exact(
                    library.items,
                    { item, full -> contentHash(activity.contentResolver, item, full) },
                    cancelled = { !job.isActive },
                ) { done, total -> progress = "Comparing $done of $total" }
                else {
                    val photos = library.items.filter { !it.isVideo }
                    val hashes = ArrayList<Pair<Long, Long>>()
                    for ((i, item) in photos.withIndex()) {
                        if (!job.isActive) break
                        if (i % 25 == 0) progress = "Looking at $i of ${photos.size}"
                        visualHash(activity.contentResolver, item)?.let { hashes += item.id to it }
                    }
                    val byId = photos.associateBy { it.id }
                    Duplicates.similar(hashes).map { ids -> ids.mapNotNull { byId[it] } }
                }
            }
            progress = ""
        }
    }

    Row(Modifier.padding(horizontal = 12.dp)) {
        FilterChip(mode == 1, { scan(1) }, { Text("Find identical files") })
        Spacer(Modifier.width(8.dp))
        FilterChip(mode == 2, { scan(2) }, { Text("Find similar photos") })
    }
    Text("Nothing is removed automatically. Look at each group and choose.", Modifier.padding(12.dp, 4.dp), style = MaterialTheme.typography.bodySmall)
    val found = groups
    // Drop items that have since been moved to Trash.
    val present = remember(library.all) { library.all.mapTo(HashSet()) { it.id } }
    val shown = found?.map { g -> g.filter { it.id in present } }?.filter { it.size > 1 }
    when {
        mode == 0 -> Empty("Choose a scan", "Scans run on your phone only while this screen is open.")
        shown == null -> Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            Loader()
            Text(progress)
        }
        shown.isEmpty() -> Empty("No matches found")
        else -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton({
                    session.selected = shown.flatMapTo(HashSet()) { group -> group.drop(1).map { it.id } }
                }) { Text(if (mode == 1) "Select all but one of each" else "Select all but the first of each") }
                TextButton({ session.selected = emptySet() }) { Text("Clear") }
            }
            if (session.selected.isNotEmpty()) ActionButton(
                "Move ${session.selected.size} to Trash…",
                { actions.ask = Ask.Delete(session.selectedItems()) },
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
            LazyColumn {
                items(shown.size) { g ->
                    val group = shown[g]
                    Text("${group.size} items · ${formatSize(group.sumOf { it.size })}", Modifier.padding(12.dp, 10.dp, 12.dp, 4.dp))
                    LazyRow(contentPadding = PaddingValues(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(group, key = { it.id }) { item ->
                            val checked = item.id in session.selected
                            Column(Modifier.width(130.dp)) {
                                AsyncImage(
                                    Thumb(item, 256), item.name, session.imageLoader,
                                    Modifier.size(130.dp).clip(LocalLook.current.theme.thumbShape)
                                        .then(if (checked) Modifier.border(3.dp, MaterialTheme.colorScheme.error) else Modifier)
                                        .clickable { activity.state.push(Screen.Viewer(group, group.indexOf(item))) },
                                    contentScale = ContentScale.Crop,
                                )
                                Text(item.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.bodySmall)
                                Text("${item.bucketName} · ${formatSize(item.size)}", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                                Checkbox(checked, { session.selected = Selection.toggle(session.selected, item.id) })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun StorageScreen(actions: Actions, library: Library) = Page("Storage", actions.activity.state) {
    val activity = actions.activity
    val volumes = remember { storageRoots(activity).map { it to StatFs(it.path) } }
    val items = library.all
    val state = activity.state
    LazyColumn(contentPadding = PaddingValues(12.dp)) {
        items(volumes) { (root, stat) ->
            val used = stat.totalBytes - stat.availableBytes
            Panel(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                Column(Modifier.padding(14.dp)) {
                    Text(if (root.path.contains("emulated")) "Phone storage" else "SD card / USB")
                    LinearProgressIndicator({ used.toFloat() / stat.totalBytes.coerceAtLeast(1) }, Modifier.fillMaxWidth().padding(vertical = 8.dp))
                    Text("${formatSize(used)} used · ${formatSize(stat.availableBytes)} free of ${formatSize(stat.totalBytes)}")
                }
            }
        }
        item {
            val photos = items.filter { !it.isVideo }
            val videos = items.filter { it.isVideo }
            Panel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("Photos: ${photos.size} · ${formatSize(photos.sumOf { it.size })}")
                    Text("Videos: ${videos.size} · ${formatSize(videos.sumOf { it.size })}")
                    TextButton({
                        val large = items.filter { it.size >= MediaQueries.LARGE_BYTES }.sortedByDescending { it.size }
                        if (large.isEmpty()) activity.toast("No files over 50 MB") else state.push(Screen.Viewer(large, 0))
                    }) { Text("Browse large files (over 50 MB)") }
                }
            }
            Text("Biggest albums", Modifier.padding(vertical = 10.dp), style = MaterialTheme.typography.titleMedium)
        }
        items(MediaQueries.albums(items).sortedByDescending { it.size }.take(20), key = { it.id }) { album ->
            ListItem(
                headlineContent = { Text(album.name) },
                supportingContent = { Text("${album.count} items") },
                trailingContent = { Text(formatSize(album.size)) },
                modifier = Modifier.clickable { state.push(Screen.AlbumView(album.id, album.name)) },
            )
        }
    }
}
