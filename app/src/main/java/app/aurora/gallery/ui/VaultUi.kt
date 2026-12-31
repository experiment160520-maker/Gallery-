@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.aurora.gallery.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import app.aurora.gallery.data.OpsCenter
import app.aurora.gallery.data.Vault
import app.aurora.gallery.data.VaultEntry
import app.aurora.gallery.security.Keystore
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage

/** Feeds the video player straight from the encrypted file; nothing decrypted touches the disk. */
private class VaultDataSource(private val vault: Vault, private val entry: VaultEntry) : BaseDataSource(false) {
    private var reader: app.aurora.gallery.core.VaultCrypto.Reader? = null
    private var position = 0L
    private var remaining = 0L

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val opened = vault.reader(entry)
        reader = opened
        position = dataSpec.position
        remaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) opened.length - position else dataSpec.length
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining <= 0 || vault.closed) return C.RESULT_END_OF_INPUT
        val n = reader!!.read(position, buffer, offset, minOf(length.toLong(), remaining).toInt())
        if (n < 0) return C.RESULT_END_OF_INPUT
        position += n
        remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri = Uri.parse("vault://${entry.id}")

    override fun close() {
        reader?.close()
        reader = null
    }
}

/** Asks for the main PIN (or fingerprint) and hands back an open vault. */
@Composable
private fun VaultUnlock(onOpen: (Vault) -> Unit) {
    val activity = LocalActivity.current
    val security = activity.state.security
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    if (!security.hasPin) {
        var creating by remember { mutableStateOf(false) }
        if (creating) CreatePinFlow { creating = false }
        else Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("The vault needs a PIN first.")
            ActionButton("Create a PIN", { creating = true })
        }
        return
    }
    fun open(key: ByteArray) {
        onOpen(Vault(activity.applicationContext, key))
        key.fill(0)
    }
    val bio: (() -> Unit)? = if (security.vaultBiometric && activity.canUseBiometric) {
        {
            val data = security.vaultBiometricData()!!
            runCatching { Keystore.biometricDecryptCipher(data.first) }.onSuccess { cipher ->
                activity.biometric("Open private vault", cipher) { unlocked ->
                    runCatching { open(unlocked!!.doFinal(data.second)) }.onFailure { error = "Fingerprint unlock failed. Use your PIN." }
                }
            }.onFailure {
                // Fingerprints were changed, so the old key is no longer valid.
                security.clearVaultBiometric()
                error = "Fingerprints changed. Use your PIN."
            }
        }
    } else null
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        PinPad("Private vault", "Enter your main PIN", error, busy, bio) { pin ->
            busy = true
            scope.launch {
                val (key, wait) = withContext(Dispatchers.Default) { security.vaultKey(pin) }
                busy = false
                if (key != null) open(key)
                else error = if (wait > 0) "Too many attempts. Wait ${waitText(wait)}." else "Wrong PIN"
            }
        }
    }
}

@Composable
fun VaultUnlockDialog(onDismiss: () -> Unit, onOpen: (Vault) -> Unit) {
    Dialog(onDismiss) {
        Surface(shape = LocalLook.current.theme.shape, color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(8.dp)) {
                VaultUnlock(onOpen)
                TextButton(onDismiss, Modifier.align(Alignment.End)) { Text("Cancel") }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VaultScreen(actions: Actions) {
    val activity = actions.activity
    val state = activity.state
    val vault = state.vault
    if (vault == null) {
        Page("Private vault", state) { VaultUnlock { state.vault = it } }
        return
    }
    val scope = rememberCoroutineScope()
    val status by OpsCenter.status.collectAsState()
    var version by remember { mutableIntStateOf(0) }
    val entries by produceState<List<VaultEntry>?>(null, vault, version, status?.finished) {
        value = withContext(Dispatchers.IO) { vault.list() }
    }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var album by remember { mutableStateOf("") }
    var viewing by remember { mutableStateOf<Int?>(null) }
    var importing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    val all = entries.orEmpty()
    val albums = all.map { it.album }.filter { it.isNotEmpty() }.distinct().sorted()
    val shown = if (album.isEmpty()) all else all.filter { it.album == album }
    val chosen = shown.filter { it.id in selected }

    viewing?.let { start ->
        VaultViewer(actions, vault, shown, start.coerceIn(0, (shown.size - 1).coerceAtLeast(0))) { viewing = null }
        return
    }
    if (importing) {
        VaultImport(actions) {
            importing = false
            actions.session.selected = emptySet()
        }
        return
    }
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }

    fun restore() {
        val items = chosen
        selected = emptySet()
        val job = vault.fork()
        val started = OpsCenter.run(activity, "Restoring from vault", {
            job.close()
            actions.session.reload()
        }) { cancelled, progress ->
            val problems = mutableListOf<String>()
            var ok = 0
            for ((i, entry) in items.withIndex()) {
                if (cancelled()) break
                progress(i, items.size, entry.name)
                runCatching { job.restore(entry) }.onSuccess { ok++ }.onFailure { problems += "${entry.name}: ${it.message}" }
            }
            "Restored $ok to Pictures/Restored and Movies/Restored" to problems
        }
        if (!started) {
            job.close()
            activity.toast("Another job is still running")
        }
    }

    Page("Private vault", state, trailing = {
        if (activity.canUseBiometric) IconButton({
            if (state.security.vaultBiometric) {
                state.security.clearVaultBiometric()
                activity.toast("Fingerprint unlock for the vault is off")
            } else runCatching { Keystore.biometricEncryptCipher() }.onSuccess { cipher ->
                activity.biometric("Turn on fingerprint for the vault", cipher) {
                    vault.protectWithBiometric(it!!, state.security)
                    activity.toast("Fingerprint unlock for the vault is on")
                }
            }.onFailure { activity.toast("Add a fingerprint in Android settings first") }
        }) { Icon(Icons.Rounded.Fingerprint, "Fingerprint unlock for the vault") }
        IconButton({ state.closeVault() }) { Icon(Icons.Rounded.Lock, "Close the vault") }
    }) {
        if (albums.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
            FilterChip(album.isEmpty(), { album = ""; selected = emptySet() }, { Text("All") })
            for (name in albums) FilterChip(album == name, { album = name; selected = emptySet() }, { Text(name) }, Modifier.padding(start = 6.dp))
        }
        if (selected.isNotEmpty()) Panel(Modifier.fillMaxWidth().padding(6.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                Text("  ${chosen.size} selected", style = MaterialTheme.typography.titleSmall)
                TextButton({ selected = shown.mapTo(HashSet()) { it.id } }) { Text("All") }
                TextButton(::restore) { Text("Restore") }
                TextButton({ naming = true }) { Text("Set album") }
                TextButton({ deleting = true }) { Text("Delete forever") }
                TextButton({ selected = emptySet() }) { Text("Clear") }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (entries == null) Loader(Modifier.align(Alignment.Center))
            else if (shown.isEmpty()) Empty("The vault is empty", "Items you add are encrypted copies. Your originals stay unless you choose to remove them.")
            else LazyVerticalGrid(GridCells.Adaptive(110.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                items(shown, key = { it.id }) { entry ->
                    val thumb by produceState<ByteArray?>(null, entry.id) { value = withContext(Dispatchers.IO) { vault.thumbnail(entry) } }
                    val isSelected = entry.id in selected
                    Box(
                        Modifier.aspectRatio(1f).clip(LocalLook.current.theme.thumbShape).background(MaterialTheme.colorScheme.surfaceVariant)
                            .combinedClickable(
                                onClick = {
                                    if (selected.isEmpty()) viewing = shown.indexOf(entry)
                                    else selected = if (isSelected) selected - entry.id else selected + entry.id
                                },
                                onLongClick = { selected = selected + entry.id },
                            ),
                    ) {
                        AsyncImage(thumb, entry.name, actions.session.imageLoader, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        if (entry.isVideo) Text("▶", color = Color.White, modifier = Modifier.align(Alignment.BottomStart).padding(6.dp))
                        if (isSelected) Icon(Icons.Rounded.CheckCircle, "Selected", Modifier.align(Alignment.TopStart).padding(4.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
        Text("Uninstalling this app destroys the vault. Restore items first.", Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall)
        ActionButton("Add photos and videos", { actions.session.selected = emptySet(); importing = true }, Modifier.fillMaxWidth().padding(12.dp))
    }
    if (deleting) Confirm(
        "Delete ${chosen.size} from the vault forever?",
        "There is no Trash for the vault. Restore first if you want to keep them.",
        "Delete forever",
        { deleting = false },
    ) {
        deleting = false
        val items = chosen
        selected = emptySet()
        scope.launch {
            withContext(Dispatchers.IO) { items.forEach { vault.delete(it) } }
            version++
        }
    }
    if (naming) TextEntry("Vault album", album, "Save", { naming = false }) { name ->
        naming = false
        val items = chosen
        selected = emptySet()
        scope.launch {
            withContext(Dispatchers.IO) { items.forEach { vault.setAlbum(it, name.trim()) } }
            version++
        }
    }
}

/** Pick items from the library to encrypt. */
@Composable
private fun VaultImport(actions: Actions, onClose: () -> Unit) {
    val library by actions.session.library.collectAsState()
    val session = actions.session
    BackHandler { onClose() }
    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Text("${session.selected.size} chosen", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton({ session.selected = library.items.mapTo(HashSet()) { it.id } }) { Text("All") }
            TextButton({
                val items = session.selectedItems()
                val key = actions.activity.state.vault
                if (items.isNotEmpty() && key != null) {
                    actions.importToVault(items, key.fork())
                    onClose()
                }
            }, enabled = session.selected.isNotEmpty()) { Text("Encrypt") }
        }
        Text("Long-press and drag to select many at once.", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
        // Tapping opens nothing here; it starts or extends the selection.
        MediaGrid(actions, library.rows, { index ->
            session.selected = session.selected + library.items[index].id
        }, Modifier.weight(1f))
    }
}

@Composable
private fun VaultViewer(actions: Actions, vault: Vault, entries: List<VaultEntry>, start: Int, onClose: () -> Unit) {
    if (entries.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val pager = rememberPagerState(start) { entries.size }
    var playing by remember { mutableStateOf<VaultEntry?>(null) }
    BackHandler { onClose() }
    playing?.let { entry ->
        val factory = DataSource.Factory { VaultDataSource(vault, entry) }
        VideoPlayer(actions, PlayItem(entry.id.hashCode().toLong(), entry.name, Uri.parse("vault://${entry.id}"), null, factory), onClose = { playing = null })
        return
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
            val entry = entries[page]
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                if (entry.isVideo) FilledIconButton({ playing = entry }, Modifier.size(84.dp)) {
                    Icon(Icons.Rounded.PlayArrow, "Play ${entry.name}", Modifier.size(48.dp))
                } else {
                    val bytes by produceState<Result<ByteArray>?>(null, entry.id) {
                        value = withContext(Dispatchers.IO) { runCatching { vault.bytes(entry) } }
                    }
                    val result = bytes
                    when {
                        result == null -> Loader()
                        result.isFailure -> Text(result.exceptionOrNull()?.message ?: "Cannot open", color = Color.White, modifier = Modifier.padding(24.dp))
                        else -> ZoomableAsyncImage(result.getOrThrow(), entry.name, Modifier.fillMaxSize(), imageLoader = actions.session.imageLoader)
                    }
                }
            }
        }
        IconButton(onClose, Modifier.statusBarsPadding()) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Color.White) }
    }
}
