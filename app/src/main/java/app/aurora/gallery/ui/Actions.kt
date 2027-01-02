package app.aurora.gallery.ui

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import app.aurora.gallery.MainActivity
import app.aurora.gallery.core.MediaItem
import app.aurora.gallery.core.formatSize
import app.aurora.gallery.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

private const val SHARE_LIMIT = 500
private val EXIF_WRITABLE = setOf("image/jpeg", "image/png", "image/webp")

/** Which dialog is open for a set of items. */
sealed interface Ask {
    data class Delete(val items: List<MediaItem>) : Ask
    data class Transfer(val items: List<MediaItem>, val move: Boolean) : Ask
    data class Rename(val item: MediaItem) : Ask
    data class RenameMany(val items: List<MediaItem>) : Ask
    data class Tag(val items: List<MediaItem>) : Ask
    data class Collage(val items: List<MediaItem>) : Ask
    data class Gif(val items: List<MediaItem>, val startMs: Long = 0) : Ask
    data class ToVault(val items: List<MediaItem>) : Ask
    data class TrashOriginals(val items: List<MediaItem>) : Ask
}

class Actions(val activity: MainActivity, val session: Session) {
    var ask by mutableStateOf<Ask?>(null)

    private fun finished() {
        session.selected = emptySet()
        session.reload()
    }

    fun favorite(items: List<MediaItem>) {
        val favorites = session.prefs.favoriteIds()
        session.prefs.setFavorite(items.map { it.id }, !items.all { it.id in favorites })
    }

    suspend fun share(items: List<MediaItem>, removeLocation: Boolean = session.prefs.stripOnShare.value) {
        if (items.isEmpty()) return
        if (items.size > SHARE_LIMIT) return activity.toast("Android can share at most $SHARE_LIMIT at once")
        val uris = if (!removeLocation) items.map { Uri.parse(it.uri) } else {
            // Location is removed from a temporary copy. Types that cannot be cleaned are not shared.
            if (items.any { it.mime !in EXIF_WRITABLE }) {
                return activity.toast("Location can only be removed from JPEG, PNG and WebP. Nothing was shared.")
            }
            runCatching {
                withContext(Dispatchers.IO) {
                    val folder = File(activity.cacheDir, "share").apply {
                        deleteRecursively()
                        mkdirs()
                    }
                    items.map { item ->
                        val copy = File(File(folder, UUID.randomUUID().toString()).apply { mkdirs() }, item.name)
                        activity.contentResolver.openInputStream(Uri.parse(item.uri))!!.use { input ->
                            copy.outputStream().use { input.copyTo(it) }
                        }
                        ExifInterface(copy).apply {
                            listOf(
                                ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
                                ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
                                ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
                                ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
                                ExifInterface.TAG_GPS_PROCESSING_METHOD, ExifInterface.TAG_GPS_DEST_LATITUDE,
                                ExifInterface.TAG_GPS_DEST_LONGITUDE, ExifInterface.TAG_XMP,
                            ).forEach { setAttribute(it, null) }
                            saveAttributes()
                        }
                        FileProvider.getUriForFile(activity, "${activity.packageName}.share", copy)
                    }
                }
            }.getOrElse { return activity.toast("Could not prepare the copy. Nothing was shared.") }
        }
        val type = if (items.map { it.mime }.distinct().size == 1) items[0].mime
        else if (items.all { it.isVideo }) "video/*" else if (items.none { it.isVideo }) "image/*" else "*/*"
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        send.type = type
        send.clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        activity.open(Intent.createChooser(send, "Share"))
    }

    /** Moves to Trash (recoverable). Nothing here deletes permanently. */
    fun trash(items: List<MediaItem>) {
        ask = null
        if (hasAllFiles && items.all { it.path.isNotEmpty() }) {
            if (!FileJobs.trash(activity, items.map { File(it.path) }, ::finished)) activity.toast("Another job is still running")
            else session.selected = emptySet()
        } else trashBatches(items.map { Uri.parse(it.uri) }.chunked(MediaJobs.BATCH))
    }

    private fun trashBatches(batches: List<List<Uri>>) {
        if (batches.isEmpty()) return finished()
        val request = MediaStore.createTrashRequest(activity.contentResolver, batches[0], true)
        activity.askSystem(request.intentSender) { trashBatches(batches.drop(1)) }
    }

    /** [folder] is used with All files access; otherwise [relativePath]. */
    fun transfer(items: List<MediaItem>, move: Boolean, folder: File?, relativePath: String?) {
        ask = null
        val started = if (folder != null) {
            FileJobs.transfer(activity, items.map { File(it.path) }, folder, move, ::finished)
        } else if (!move) {
            MediaJobs.copy(activity, items, relativePath!!, ::finished)
        } else {
            return moveWithPermission(items.map { Uri.parse(it.uri) }.chunked(MediaJobs.BATCH), relativePath!!)
        }
        if (!started) activity.toast("Another job is still running") else session.selected = emptySet()
    }

    private fun moveWithPermission(batches: List<List<Uri>>, relativePath: String) {
        if (batches.isEmpty()) return finished()
        val request = MediaStore.createWriteRequest(activity.contentResolver, batches[0])
        activity.askSystem(request.intentSender) {
            session.imageLoader.memoryCache?.clear()
            val moved = MediaJobs.update(activity, batches[0], MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            if (moved != batches[0].size) activity.toast("${batches[0].size - moved} could not be moved")
            moveWithPermission(batches.drop(1), relativePath)
        }
    }

    fun rename(item: MediaItem, newName: String) {
        ask = null
        if (hasAllFiles && item.path.isNotEmpty()) {
            runCatching {
                val renamed = fileEngine(activity).rename(File(item.path), newName)
                rescan(activity, listOf(item.path, renamed.path))
            }.onSuccess { finished() }.onFailure { activity.toast(it.message ?: "Could not rename") }
        } else {
            val uri = Uri.parse(item.uri)
            val request = MediaStore.createWriteRequest(activity.contentResolver, listOf(uri))
            activity.askSystem(request.intentSender) {
                if (MediaJobs.update(activity, listOf(uri), MediaStore.MediaColumns.DISPLAY_NAME, newName) == 0) {
                    activity.toast("Could not rename")
                }
                finished()
            }
        }
    }

    /** [names] match [items] one to one. A taken name is reported, never overwritten. */
    fun renameMany(items: List<MediaItem>, names: List<String>) {
        ask = null
        if (hasAllFiles && items.all { it.path.isNotEmpty() }) {
            val started = OpsCenter.run(activity, "Renaming", ::finished) { cancelled, progress ->
                val engine = fileEngine(activity)
                val problems = mutableListOf<String>()
                val changed = mutableListOf<String>()
                var done = 0
                for ((i, item) in items.withIndex()) {
                    if (cancelled()) break
                    progress(i, items.size, item.name)
                    runCatching { engine.rename(File(item.path), names[i]) }
                        .onSuccess { done++; changed += item.path; changed += it.path }
                        .onFailure { problems += "${item.name}: ${it.message}" }
                }
                rescan(activity, changed)
                "Renamed $done" to problems
            }
            if (!started) activity.toast("Another job is still running") else session.selected = emptySet()
        } else renameBatches(items.map { Uri.parse(it.uri) }.zip(names).chunked(MediaJobs.BATCH))
    }

    private fun renameBatches(batches: List<List<Pair<Uri, String>>>) {
        if (batches.isEmpty()) return finished()
        val request = MediaStore.createWriteRequest(activity.contentResolver, batches[0].map { it.first })
        activity.askSystem(request.intentSender) {
            val failed = batches[0].count { (uri, name) ->
                MediaJobs.update(activity, listOf(uri), MediaStore.MediaColumns.DISPLAY_NAME, name) == 0
            }
            if (failed > 0) activity.toast("$failed could not be renamed")
            renameBatches(batches.drop(1))
        }
    }

    fun importToVault(items: List<MediaItem>, vault: Vault) {
        val done = java.util.Collections.synchronizedList(mutableListOf<MediaItem>())
        val started = OpsCenter.run(activity, "Encrypting into vault", {
            vault.close()
            session.selected = emptySet()
            if (done.isNotEmpty()) ask = Ask.TrashOriginals(done.toList())
        }) { cancelled, progress ->
            val problems = mutableListOf<String>()
            for ((i, item) in items.withIndex()) {
                if (cancelled()) break
                progress(i, items.size, item.name)
                runCatching { vault.import(item) }.onSuccess { done.add(item) }
                    .onFailure { problems += "${item.name}: ${it.message}" }
            }
            "Encrypted and verified ${done.size}" to problems
        }
        ask = null
        if (!started) {
            vault.close()
            activity.toast("Another job is still running")
        }
    }
}

@Composable
fun ActionDialogs(actions: Actions) {
    val scope = rememberCoroutineScope()
    when (val ask = actions.ask) {
        null -> {}
        is Ask.Delete -> Confirm(
            title = "Move ${ask.items.size} to Trash?",
            text = "${formatSize(ask.items.sumOf { it.size })}. " +
                if (hasAllFiles) "They stay in the Trash until you empty it, and can be restored."
                else "Android keeps them for about 30 days, then removes them.",
            confirm = "Move to Trash",
            onDismiss = { actions.ask = null },
        ) {
            val prefs = actions.session.prefs
            if (prefs.confirmWithBiometric.value && actions.activity.canUseBiometric) {
                actions.activity.biometric("Confirm moving to Trash") { actions.trash(ask.items) }
            } else actions.trash(ask.items)
        }
        is Ask.TrashOriginals -> Confirm(
            title = "Remove the originals?",
            text = "${ask.items.size} encrypted copies are safely in the vault. The unencrypted originals are still in your gallery. Move the originals to Trash? Until the Trash is emptied, they remain readable there.",
            confirm = "Move originals to Trash",
            dismiss = "Keep originals",
            onDismiss = { actions.ask = null },
        ) { actions.trash(ask.items) }
        is Ask.Rename -> TextEntry("Rename", ask.item.name, "Rename", { actions.ask = null }) { actions.rename(ask.item, it.trim()) }
        is Ask.Transfer -> DestinationDialog(actions, ask)
        is Ask.RenameMany -> BatchRenameDialog(ask.items, { actions.ask = null }) { actions.renameMany(ask.items, it) }
        is Ask.Tag -> TagDialog(actions, ask.items) { actions.ask = null }
        is Ask.Collage -> CollageDialog(actions, ask.items) { actions.ask = null }
        is Ask.Gif -> GifDialog(actions, ask.items, ask.startMs) { actions.ask = null }
        is Ask.ToVault -> VaultUnlockDialog(onDismiss = { actions.ask = null }) { vault -> actions.importToVault(ask.items, vault) }
    }
}

@Composable
fun Confirm(
    title: String,
    text: String,
    confirm: String,
    onDismiss: () -> Unit,
    dismiss: String = "Cancel",
    onConfirm: () -> Unit,
) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = { TextButton(onConfirm) { Text(confirm) } },
    dismissButton = { TextButton(onDismiss) { Text(dismiss) } },
)

@Composable
fun TextEntry(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, singleLine = true) },
        confirmButton = { TextButton({ onConfirm(text) }, enabled = text.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

/** Choose where to copy or move: any folder with All files access, otherwise the media folders. */
@Composable
private fun DestinationDialog(actions: Actions, ask: Ask.Transfer) {
    val verb = if (ask.move) "Move" else "Copy"
    val library by actions.session.library.collectAsState()
    val useFiles = hasAllFiles && ask.items.all { it.path.isNotEmpty() }
    var newFolder by remember { mutableStateOf(false) }
    Dialog({ actions.ask = null }) {
        Surface(shape = LocalLook.current.theme.shape, color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(16.dp)) {
                Text("$verb ${ask.items.size} to…", style = MaterialTheme.typography.titleLarge)
                if (useFiles) {
                    FolderChooser(actions.activity, Modifier.height(380.dp), "$verb here") { folder ->
                        actions.transfer(ask.items, ask.move, folder, null)
                    }
                } else {
                    TextButton({ newFolder = true }) { Text("+ New album in Pictures") }
                    LazyColumn(Modifier.height(340.dp)) {
                        items(library.albums.filter { MediaJobs.isAllowedRelativePath(it.relativePath) }) { album ->
                            ListItem(
                                headlineContent = { Text(album.name) },
                                supportingContent = { Text(album.relativePath) },
                                leadingContent = { Icon(Icons.Rounded.Folder, null) },
                                modifier = Modifier.clickable { actions.transfer(ask.items, ask.move, null, album.relativePath) },
                            )
                        }
                    }
                }
                TextButton({ actions.ask = null }, Modifier.align(Alignment.End)) { Text("Cancel") }
            }
        }
    }
    if (newFolder) TextEntry("New album", "", verb, { newFolder = false }) { name ->
        newFolder = false
        val safe = name.trim().replace('/', ' ').replace("..", " ")
        actions.transfer(ask.items, ask.move, null, "Pictures/$safe/")
    }
}

@Composable
fun FolderChooser(activity: MainActivity, modifier: Modifier, confirm: String, onChosen: (File) -> Unit) {
    val roots = remember { storageRoots(activity) }
    var folder by remember { mutableStateOf(roots.firstOrNull() ?: Environment.getExternalStorageDirectory()) }
    var creating by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    val children by produceState(emptyList<File>(), folder, version) {
        value = withContext(Dispatchers.IO) {
            folder.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }?.sortedBy { it.name.lowercase() }.orEmpty()
        }
    }
    Column(modifier) {
        Text(folder.path, style = MaterialTheme.typography.bodySmall)
        Row {
            if (folder !in roots) TextButton({ folder = folder.parentFile ?: folder }) { Text("Up") }
            if (roots.size > 1) TextButton({ folder = roots[(roots.indexOf(folder).coerceAtLeast(0) + 1) % roots.size] }) { Text("Drive") }
            TextButton({ creating = true }) { Text("New folder") }
        }
        LazyColumn(Modifier.weight(1f)) {
            items(children) { child ->
                ListItem(
                    headlineContent = { Text(child.name) },
                    leadingContent = { Icon(Icons.Rounded.Folder, null) },
                    modifier = Modifier.clickable { folder = child },
                )
            }
        }
        ActionButton(confirm, { onChosen(folder) }, Modifier.fillMaxWidth())
    }
    if (creating) TextEntry("New folder", "", "Create", { creating = false }) { name ->
        creating = false
        val clean = name.trim()
        if ('/' in clean || clean == ".." || clean == "." || !File(folder, clean).mkdir()) activity.toast("Could not create that folder")
        else {
            folder = File(folder, clean)
            version++
        }
    }
}

/** Asks for notification permission once, so long jobs can show progress outside the app. */
fun requestNotifications(activity: MainActivity) {
    if (android.os.Build.VERSION.SDK_INT >= 33) activity.requestPermission(Manifest.permission.POST_NOTIFICATIONS)
}
