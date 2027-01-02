package app.aurora.gallery.ui

import app.aurora.gallery.extra.PhotoWidget
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.exifinterface.media.ExifInterface
import app.aurora.gallery.MainActivity
import app.aurora.gallery.Screen
import app.aurora.gallery.core.MediaItem
import app.aurora.gallery.core.formatDuration
import app.aurora.gallery.core.formatSize
import app.aurora.gallery.data.MediaJobs
import app.aurora.gallery.data.Thumb
import app.aurora.gallery.data.hasAllFiles
import app.aurora.gallery.data.loadThumbnail
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import java.text.DateFormat
import java.util.Date

/** Hides the system bars while [immersive] is true. */
@Composable
fun SystemBars(activity: MainActivity, immersive: Boolean) {
    DisposableEffect(immersive) {
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (immersive) controller.hide(WindowInsetsCompat.Type.systemBars()) else controller.show(WindowInsetsCompat.Type.systemBars())
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}

private enum class SlideEffect(val label: String) { FADE("Fade"), SLIDE("Slide"), ZOOM("Zoom"), KENBURNS("Ken Burns"), FLIP("Flip") }

@Composable
fun ViewerScreen(actions: Actions, initial: List<MediaItem>, start: Int) {
    if (initial.isEmpty()) return
    val activity = actions.activity
    val session = actions.session
    val state = activity.state
    val library by session.library.collectAsState()
    // Items removed or moved elsewhere disappear from the viewer too.
    val existing = remember(library.all) { library.all.associateBy { it.id } }
    val items = remember(existing) { if (library.loading) initial else initial.mapNotNull { existing[it.id] } }
    if (items.isEmpty()) {
        LaunchedEffect(Unit) { state.pop() }
        return
    }
    val pager = rememberPagerState(start.coerceIn(0, items.lastIndex)) { items.size }
    val item = items[pager.currentPage.coerceIn(0, items.lastIndex)]
    val scope = rememberCoroutineScope()
    var chrome by remember { mutableStateOf(true) }
    var locked by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var slideshow by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var rotation by remember(item.id) { mutableIntStateOf(0) }
    var mirrored by remember(item.id) { mutableStateOf(false) }
    var flipped by remember(item.id) { mutableStateOf(false) }
    var bright by remember { mutableStateOf(false) }
    var sideways by remember { mutableStateOf(false) }
    var comparing by remember { mutableStateOf(false) }
    var jumping by remember { mutableStateOf(false) }
    var converting by remember { mutableStateOf(false) }
    var widget by remember { mutableStateOf(false) }
    var special by remember(item.id) { mutableStateOf<Special?>(null) }
    val specials by produceState(emptyList<Special>(), item.id) {
        value = emptyList()
        value = withContext(Dispatchers.IO) { specialViews(activity, item) }
    }

    DisposableEffect(bright) {
        val before = activity.window.attributes.screenBrightness
        if (bright) activity.window.attributes = activity.window.attributes.apply { screenBrightness = 1f }
        onDispose { if (bright) activity.window.attributes = activity.window.attributes.apply { screenBrightness = before } }
    }
    DisposableEffect(sideways) {
        val before = activity.requestedOrientation
        if (sideways) activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose { if (sideways) activity.requestedOrientation = before }
    }

    LaunchedEffect(item.id) { session.prefs.recordView(item.id) }
    SystemBars(activity, !chrome || slideshow || playing)

    if (slideshow) {
        Slideshow(actions, items, pager.currentPage) { last ->
            slideshow = false
            scope.launch { pager.scrollToPage(last) }
        }
        return
    }
    if (playing && item.isVideo) {
        val index = items.indexOf(item)
        fun videoFrom(from: Int, step: Int): Int? =
            generateSequence(from + step) { it + step }.takeWhile { it in items.indices }.firstOrNull { items[it].isVideo }
        key(item.id) {
            VideoPlayer(
                actions, PlayItem(item.id, item.name, Uri.parse(item.uri), item),
                onClose = { playing = false },
                onPrevious = videoFrom(index, -1)?.let { i -> { scope.launch { pager.scrollToPage(i) }; Unit } },
                onNext = videoFrom(index, 1)?.let { i -> { scope.launch { pager.scrollToPage(i) }; Unit } },
                playlist = items.filter { it.isVideo },
                onSelect = { chosen -> scope.launch { pager.scrollToPage(items.indexOf(chosen).coerceAtLeast(0)) } },
            )
        }
        return
    }

    if (comparing) {
        Compare(actions, item, items.getOrNull(pager.currentPage + 1) ?: items[(pager.currentPage - 1).coerceAtLeast(0)]) { comparing = false }
        return
    }

    special?.let {
        SpecialView(it, item, session.imageLoader) { special = null }
        return
    }

    BackHandler(locked) { activity.toast("Touch lock is on. Hold the lock button.") }

    Box(Modifier.fillMaxSize().background(Color.Black).testTag("viewer")) {
        HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !locked, beyondViewportPageCount = 1, key = { items.getOrNull(it)?.id ?: it }) { page ->
            val shown = items.getOrNull(page) ?: return@HorizontalPager
            val turned = if (shown.id == item.id) rotation else 0
            BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
                val ratio = if (maxWidth < maxHeight) maxWidth / maxHeight else maxHeight / maxWidth
                val transform = Modifier.fillMaxSize().graphicsLayer {
                    rotationZ = turned.toFloat()
                    val fit = if (turned % 180 != 0) ratio else 1f
                    scaleX = fit * if (mirrored && shown.id == item.id) -1f else 1f
                    scaleY = fit * if (flipped && shown.id == item.id) -1f else 1f
                }
                if (shown.isVideo) Box(transform.clickable { chrome = !chrome }, Alignment.Center) {
                    AsyncImage(Thumb(shown, 1024), shown.name, session.imageLoader, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    FilledIconButton({ playing = true }, Modifier.size(84.dp)) { Icon(Icons.Rounded.PlayArrow, "Play video", Modifier.size(48.dp)) }
                } else ZoomableAsyncImage(
                    model = Uri.parse(shown.uri),
                    contentDescription = shown.name,
                    imageLoader = session.imageLoader,
                    modifier = transform,
                    onClick = { if (!locked) chrome = !chrome },
                )
            }
        }

        AnimatedVisibility(chrome && !locked, Modifier.align(Alignment.TopCenter), enter = fadeIn() + slideInVertically { -it }, exit = fadeOut() + slideOutVertically { -it }) {
            Row(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).statusBarsPadding(), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ state.pop() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(item.name, color = Color.White, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    Text(
                        "${pager.currentPage + 1} of ${items.size} · " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(item.dateMs)),
                        color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall,
                    )
                }
                IconButton({ rotation = (rotation + 90) % 360 }) { Icon(Icons.AutoMirrored.Rounded.RotateRight, "Rotate view", tint = Color.White) }
                IconButton({ slideshow = true }) { Icon(Icons.Rounded.Slideshow, "Slideshow", tint = Color.White) }
                Box {
                    IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "More options", tint = Color.White) }
                    DropdownMenu(menu, { menu = false }) {
                        @Composable
                        fun entry(label: String, run: () -> Unit) = DropdownMenuItem({ Text(label) }, { menu = false; run() })
                        entry("Details") { info = true }
                        entry("Mirror view") { mirrored = !mirrored }
                        entry("Flip upside down") { flipped = !flipped }
                        entry("Touch lock") { locked = true }
                        entry(if (bright) "Normal brightness" else "Full brightness") { bright = !bright }
                        entry(if (sideways) "Screen: normal" else "Screen: sideways") { sideways = !sideways }
                        if (!item.isVideo && items.size > 1) entry("Compare with next") { comparing = true }
                        if (items.size > 1) entry("Go to number") { jumping = true }
                        if (items.size > 1) entry("Random") { scope.launch { pager.scrollToPage(items.indices.random()) } }
                        entry("Go to album") {
                            state.pop()
                            state.push(Screen.AlbumView(item.bucketId, item.bucketName))
                        }
                        entry("Copy file name") {
                            activity.getSystemService(android.content.ClipboardManager::class.java)
                                .setPrimaryClip(android.content.ClipData.newPlainText("File name", item.name))
                        }
                        entry("Share without location") { scope.launch { actions.share(listOf(item), true) } }
                        if (item.isVideo && session.primary) entry("Make GIF from the start") { actions.ask = Ask.Gif(listOf(item)) }
                        entry("Open with another app") {
                            activity.open(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(item.uri), item.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        }
                        if (!item.isVideo) entry("Set as wallpaper or contact photo") {
                            activity.open(Intent.createChooser(Intent(Intent.ACTION_ATTACH_DATA).setDataAndType(Uri.parse(item.uri), item.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Set as"))
                        }
                        if (session.primary) {
                            entry("Tags") { actions.ask = Ask.Tag(listOf(item)) }
                            if (!item.isVideo) entry("Show on home screen widget") { widget = true }
                            entry("Rename") { actions.ask = Ask.Rename(item) }
                            if (!item.isVideo && !item.isGif) entry("Save as another format or size") { converting = true }
                            entry("Move") { actions.ask = Ask.Transfer(listOf(item), true) }
                            entry("Copy") { actions.ask = Ask.Transfer(listOf(item), false) }
                            if (state.security.hasPin) entry("Add to private vault") { actions.ask = Ask.ToVault(listOf(item)) }
                            entry("Use as album cover") {
                                session.prefs.setCover(item.bucketId, item.id)
                                session.refreshView()
                            }
                            if (hasAllFiles && item.path.isNotEmpty()) entry("Show in dual gallery") { state.push(Screen.Files(java.io.File(item.path).parentFile)) }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(chrome && !locked, Modifier.align(Alignment.BottomCenter), enter = fadeIn() + slideInVertically { it }, exit = fadeOut() + slideOutVertically { it }) {
            Column(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).navigationBarsPadding()) {
                if (specials.isNotEmpty()) Row(Modifier.fillMaxWidth(), Arrangement.Center) {
                    for (kind in specials) TextButton({ special = kind }) { Text(kind.button, color = Color.White) }
                }
                Filmstrip(actions, items, pager.currentPage) { scope.launch { pager.scrollToPage(it) } }
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                    val favorite = item.id.toString() in session.prefs.favorites.value
                    IconButton({ session.prefs.toggleFavorite(item.id) }) {
                        Icon(if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (favorite) "Remove favorite" else "Add favorite", tint = if (favorite) Color(0xFFFF5C8A) else Color.White)
                    }
                    IconButton({ scope.launch { actions.share(listOf(item)) } }) { Icon(Icons.Rounded.Share, "Share", tint = Color.White) }
                    IconButton({ info = true }) { Icon(Icons.Rounded.Info, "Details", tint = Color.White) }
                    if (session.primary) {
                        if (!item.isVideo && !item.isGif) IconButton({ state.push(Screen.Editor(item)) }) { Icon(Icons.Rounded.Edit, "Edit", tint = Color.White) }
                        IconButton({ actions.ask = Ask.Delete(listOf(item)) }) { Icon(Icons.Rounded.Delete, "Move to Trash", tint = Color.White) }
                    }
                }
            }
        }

        if (locked) Box(
            Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp).size(52.dp)
                .background(MaterialTheme.colorScheme.primary, LocalLook.current.theme.shape)
                .semantics { contentDescription = "Hold to unlock touch" }
                .pointerHold { locked = false },
            Alignment.Center,
        ) { Icon(Icons.Rounded.Lock, null, tint = MaterialTheme.colorScheme.onPrimary) }
    }
    if (info) InfoSheet(actions, item) { info = false }
    if (jumping) TextEntry("Go to number (1 to ${items.size})", "${pager.currentPage + 1}", "Go", { jumping = false }) { text ->
        jumping = false
        text.trim().toIntOrNull()?.let { n -> scope.launch { pager.scrollToPage((n - 1).coerceIn(0, items.lastIndex)) } }
    }
    if (converting) ConvertDialog(actions, item) { converting = false }
    if (widget) Confirm(
        "Show on your home screen?",
        "A small copy of this photo will be visible to anyone who sees your home screen, without the PIN.",
        "Show it", { widget = false },
    ) {
        widget = false
        scope.launch {
            val done = withContext(Dispatchers.IO) { runCatching { PhotoWidget.choose(activity, Uri.parse(item.uri)) }.isSuccess }
            if (!done) activity.toast("Could not use this photo")
            else if (!PhotoWidget.isPlaced(activity) && !PhotoWidget.place(activity)) {
                activity.toast("Add the “Favorite photo” widget from your home screen")
            } else activity.toast("Widget updated")
        }
    }
}

/** Two photos at once, each zoomed on its own. */
@Composable
private fun Compare(actions: Actions, first: MediaItem, second: MediaItem, onClose: () -> Unit) {
    BackHandler { onClose() }
    Box(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()) {
        Column(Modifier.fillMaxSize()) {
            for (photo in listOf(first, second)) Box(Modifier.weight(1f).fillMaxWidth().padding(2.dp)) {
                ZoomableAsyncImage(Uri.parse(photo.uri), photo.name, Modifier.fillMaxSize(), imageLoader = actions.session.imageLoader)
                Text(
                    "${photo.name} · ${formatSize(photo.size)}" + if (photo.width > 0) " · ${photo.width}×${photo.height}" else "",
                    color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                    modifier = Modifier.align(Alignment.BottomStart).background(Color.Black.copy(alpha = 0.6f)).padding(4.dp),
                )
            }
        }
        IconButton(onClose, Modifier.align(Alignment.TopEnd)) { Icon(Icons.Rounded.Close, "Stop comparing", tint = Color.White) }
    }
}

private val FORMATS = listOf("JPEG" to Bitmap.CompressFormat.JPEG, "PNG" to Bitmap.CompressFormat.PNG, "WebP" to Bitmap.CompressFormat.WEBP_LOSSY)
private val SIZES = listOf("Full size" to 0, "2048 px" to 2048, "1080 px" to 1080)

@Composable
private fun ConvertDialog(actions: Actions, item: MediaItem, onClose: () -> Unit) {
    val activity = actions.activity
    var format by remember { mutableIntStateOf(0) }
    var size by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("Save a copy") },
        text = {
            Column {
                Text("The original is not changed. The copy has no location or camera details. It goes to Pictures/Aurora Edits.")
                Row { FORMATS.forEachIndexed { i, f -> FilterChip(format == i, { format = i }, { Text(f.first) }, Modifier.padding(end = 6.dp)) } }
                Row { SIZES.forEachIndexed { i, s -> FilterChip(size == i, { size = i }, { Text(s.first) }, Modifier.padding(end = 6.dp)) } }
                if (busy) Loader(Modifier.align(Alignment.CenterHorizontally))
            }
        },
        confirmButton = {
            TextButton({
                busy = true
                scope.launch {
                    val saved = withContext(Dispatchers.IO) { runCatching { convert(activity, item, FORMATS[format].second, SIZES[size].second) }.isSuccess }
                    activity.toast(if (saved) "Copy saved" else "Could not save the copy. The picture may be too large.")
                    onClose()
                }
            }, enabled = !busy) { Text("Save") }
        },
        dismissButton = { TextButton(onClose, enabled = !busy) { Text("Cancel") } },
    )
}

private fun convert(activity: MainActivity, item: MediaItem, format: Bitmap.CompressFormat, longest: Int) {
    val source = android.graphics.ImageDecoder.createSource(activity.contentResolver, Uri.parse(item.uri))
    val bitmap = android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
        val side = maxOf(info.size.width, info.size.height)
        if (longest in 1 until side) decoder.setTargetSize(
            (info.size.width.toLong() * longest / side).toInt().coerceAtLeast(1),
            (info.size.height.toLong() * longest / side).toInt().coerceAtLeast(1),
        )
    }
    val (extension, mime) = when (format) {
        Bitmap.CompressFormat.PNG -> "png" to "image/png"
        Bitmap.CompressFormat.JPEG -> "jpg" to "image/jpeg"
        else -> "webp" to "image/webp"
    }
    val name = item.name.substringBeforeLast('.') + (if (longest > 0) "_${longest}px" else "_copy") + ".$extension"
    MediaJobs.insertCopy(activity, name, mime, "Pictures/Aurora Edits/", System.currentTimeMillis()) {
        check(bitmap.compress(format, 95, it)) { "Could not encode" }
    }
}

private fun Modifier.pointerHold(onHold: () -> Unit): Modifier =
    pointerInput(Unit) { detectTapGestures(onLongPress = { onHold() }) }

@Composable
private fun Filmstrip(actions: Actions, items: List<MediaItem>, current: Int, select: (Int) -> Unit) {
    val list = rememberLazyListState()
    LaunchedEffect(current) { list.animateScrollToItem((current - 3).coerceAtLeast(0)) }
    LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.padding(top = 6.dp)) {
        items(items.size, key = { items[it].id }) { i ->
            AsyncImage(
                Thumb(items[i], 160), "Go to ${items[i].name}", actions.session.imageLoader,
                Modifier.size(if (i == current) 56.dp else 46.dp).clip(LocalLook.current.theme.thumbShape)
                    .then(if (i == current) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, LocalLook.current.theme.thumbShape) else Modifier)
                    .clickable { select(i) },
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
private fun Slideshow(actions: Actions, items: List<MediaItem>, start: Int, onExit: (Int) -> Unit) {
    val prefs = actions.session.prefs
    val photos = remember(items) { items.withIndex().filter { !it.value.isVideo } }
    if (photos.isEmpty()) {
        LaunchedEffect(Unit) {
            actions.activity.toast("A slideshow needs photos")
            onExit(start)
        }
        return
    }
    var position by remember { mutableIntStateOf(photos.indexOfFirst { it.index >= start }.coerceAtLeast(0)) }
    var paused by remember { mutableStateOf(false) }
    var controls by remember { mutableStateOf(false) }
    val effect = SlideEffect.entries[prefs.slideEffect.value.coerceIn(0, SlideEffect.entries.lastIndex)]
    BackHandler { onExit(photos[position % photos.size].index) }
    LaunchedEffect(position, paused, prefs.slideSeconds.value) {
        if (!paused) {
            delay(prefs.slideSeconds.value * 1000L)
            position = (position + 1) % photos.size
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).clickable { controls = !controls }) {
        AnimatedContent(
            position % photos.size,
            transitionSpec = {
                when (effect) {
                    SlideEffect.SLIDE -> slideInHorizontally(tween(700)) { it } togetherWith slideOutHorizontally(tween(700)) { -it }
                    SlideEffect.ZOOM -> (scaleIn(tween(900), 0.6f) + fadeIn(tween(900))) togetherWith (scaleOut(tween(900), 1.4f) + fadeOut(tween(900)))
                    SlideEffect.FLIP -> (expandHorizontally(tween(600, delayMillis = 300), Alignment.CenterHorizontally) + fadeIn(tween(600, 300))) togetherWith
                        (shrinkHorizontally(tween(300), Alignment.CenterHorizontally) + fadeOut(tween(300)))
                    else -> fadeIn(tween(1000)) togetherWith fadeOut(tween(1000))
                }
            },
            label = "slide",
        ) { at ->
            val zoom = remember { Animatable(1f) }
            if (effect == SlideEffect.KENBURNS) LaunchedEffect(Unit) {
                zoom.animateTo(1.18f, tween(prefs.slideSeconds.value * 1000 + 1000, easing = LinearEasing))
            }
            AsyncImage(
                Uri.parse(photos[at].value.uri), photos[at].value.name, actions.session.imageLoader,
                Modifier.fillMaxSize().graphicsLayer {
                    scaleX = zoom.value
                    scaleY = zoom.value
                    translationX = (zoom.value - 1f) * if (at % 2 == 0) 200f else -200f
                },
                contentScale = ContentScale.Fit,
            )
        }
        if (controls) Panel(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton({ paused = !paused }) { Icon(if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, if (paused) "Play" else "Pause") }
                TextButton({ prefs.slideEffect.value = (effect.ordinal + 1) % SlideEffect.entries.size }) { Text(effect.label) }
                TextButton({ prefs.slideSeconds.value = listOf(2, 4, 7, 12).let { l -> l[(l.indexOf(prefs.slideSeconds.value) + 1) % l.size] } }) { Text("${prefs.slideSeconds.value}s") }
                IconButton({ onExit(photos[position % photos.size].index) }) { Icon(Icons.Rounded.Close, "Stop slideshow") }
            }
        }
    }
}

private data class Details(val lines: List<Pair<String, String>>, val histogram: IntArray?)

private fun readDetails(activity: MainActivity, item: MediaItem, showMetadata: Boolean, showLocation: Boolean, thumb: Bitmap?): Details {
    val lines = mutableListOf(
        "Name" to item.name,
        "Type" to item.mime,
        "Size" to formatSize(item.size),
        "Folder" to item.path.substringBeforeLast('/', item.relativePath).ifEmpty { item.bucketName },
        "Taken" to DateFormat.getDateTimeInstance().format(Date(item.dateMs)),
        "Changed" to DateFormat.getDateTimeInstance().format(Date(item.modifiedMs)),
    )
    if (item.width > 0) lines += "Dimensions" to "${item.width} × ${item.height} (${"%.1f".format(item.width * item.height / 1_000_000.0)} MP)"
    if (item.durationMs > 0) lines += "Duration" to formatDuration(item.durationMs)
    var uri = Uri.parse(item.uri)
    val locationAllowed = showLocation && activity.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (locationAllowed && item.path.isNotEmpty()) uri = runCatching { MediaStore.setRequireOriginal(uri) }.getOrDefault(uri)
    if (showMetadata) runCatching {
        if (item.isVideo) MediaMetadataRetriever().use { r ->
            activity.contentResolver.openFileDescriptor(Uri.parse(item.uri), "r")!!.use { r.setDataSource(it.fileDescriptor) }
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.let { w ->
                lines += "Resolution" to "$w × ${r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)}"
            }
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()?.let { lines += "Bit rate" to "${it / 1000} kbps" }
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.let { lines += "Frame rate" to "$it fps" }
        } else activity.contentResolver.openInputStream(uri)?.use { stream ->
            val exif = ExifInterface(stream)
            fun add(label: String, tag: String, format: (String) -> String = { it }) {
                exif.getAttribute(tag)?.let { lines += label to format(it) }
            }
            add("Camera maker", ExifInterface.TAG_MAKE)
            add("Camera model", ExifInterface.TAG_MODEL)
            add("Aperture", ExifInterface.TAG_F_NUMBER) { "f/$it" }
            add("Exposure", ExifInterface.TAG_EXPOSURE_TIME) { v -> v.toDoubleOrNull()?.takeIf { it > 0 && it < 1 }?.let { "1/${(1 / it).toInt()} s" } ?: "$v s" }
            add("ISO", ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)
            add("Focal length", ExifInterface.TAG_FOCAL_LENGTH) { v ->
                val p = v.split('/')
                if (p.size == 2) "%.1f mm".format(p[0].toDouble() / p[1].toDouble()) else "$v mm"
            }
            if (locationAllowed) exif.latLong?.let { lines += "Location" to "%.5f, %.5f".format(it[0], it[1]) }
        }
    }
    val histogram = thumb?.let { bitmap ->
        val bins = IntArray(64)
        val copy = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
        val pixels = IntArray(copy.width * copy.height)
        copy.getPixels(pixels, 0, copy.width, 0, 0, copy.width, copy.height)
        for (p in pixels) bins[((p shr 16 and 255) * 299 + (p shr 8 and 255) * 587 + (p and 255) * 114) / 1000 / 4]++
        bins
    }
    return Details(lines, histogram)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InfoSheet(actions: Actions, item: MediaItem, onDismiss: () -> Unit) {
    val prefs = actions.session.prefs
    val details by produceState<Details?>(null, item.id, prefs.showLocation.value) {
        value = withContext(Dispatchers.IO) {
            val thumb = if (item.isVideo) null else runCatching { loadThumbnail(actions.activity.contentResolver, item, 256) }.getOrNull()
            readDetails(actions.activity, item, prefs.showMetadata.value, prefs.showLocation.value, thumb)
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp)) {
            val data = details
            if (data == null) Loader(Modifier.align(Alignment.CenterHorizontally))
            else {
                SelectionContainer {
                    Column {
                        for ((label, value) in data.lines) Row(Modifier.padding(vertical = 4.dp)) {
                            Text(label, Modifier.width(110.dp), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
                            Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                data.histogram?.let { bins ->
                    Text("Brightness histogram", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
                    val color = MaterialTheme.colorScheme.primary
                    Canvas(Modifier.fillMaxWidth().height(70.dp).padding(top = 6.dp)) {
                        val max = (bins.maxOrNull() ?: 1).coerceAtLeast(1)
                        val w = size.width / bins.size
                        bins.forEachIndexed { i, n ->
                            val h = size.height * n / max
                            drawRect(color, Offset(i * w, size.height - h), Size(w * 0.85f, h))
                        }
                    }
                }
            }
        }
    }
}
