package app.aurora.gallery.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.view.LayoutInflater
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem as PlayerItem
import androidx.media3.common.Player
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import app.aurora.gallery.R
import app.aurora.gallery.core.MediaItem
import app.aurora.gallery.core.Motion
import app.aurora.gallery.extra.SphereView
import coil3.ImageLoader
import java.io.FileInputStream
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage

/** The extra ways of looking at one particular photo. */
enum class Special(val button: String) { MOTION("▶ Play motion"), PANORAMA("↔ View panorama"), SPHERE("🌐 360° view") }

private const val HEAD = 128 * 1024
private const val MOTION_LIMIT = 60L * 1024 * 1024

private fun read(context: Context, uri: Uri, from: Long, length: Int): ByteArray =
    context.contentResolver.openFileDescriptor(uri, "r")?.use { file ->
        FileInputStream(file.fileDescriptor).use { stream ->
            val buffer = ByteBuffer.allocate(length)
            val channel = stream.channel.position(from)
            while (buffer.hasRemaining() && channel.read(buffer) >= 0) Unit
            buffer.array().copyOf(buffer.position())
        }
    } ?: ByteArray(0)

/** Looks inside the file, so call off the main thread. */
fun specialViews(context: Context, item: MediaItem): List<Special> = runCatching {
    if (item.isVideo || item.isGif) return emptyList()
    val found = mutableListOf<Special>()
    val uri = Uri.parse(item.uri)
    val head = read(context, uri, 0, minOf(item.size, HEAD.toLong()).toInt())
    if (item.mime in setOf("image/jpeg", "image/heic", "image/heif") && item.size <= MOTION_LIMIT) {
        val tail = read(context, uri, maxOf(0, item.size - 64), 64)
        if (Motion.looksLikeMotion(head, tail)) found += Special.MOTION
    }
    if (Motion.saysSphere(head) || Motion.couldBeSphere(item.width, item.height)) found += Special.SPHERE
    if (Motion.isPanorama(item.width, item.height)) found += Special.PANORAMA
    found.toList()
}.getOrDefault(emptyList())

@Composable
fun SpecialView(kind: Special, item: MediaItem, loader: ImageLoader, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) {
        when (kind) {
            Special.MOTION -> MotionClip(item)
            Special.SPHERE -> SpherePhoto(item)
            Special.PANORAMA -> ZoomableAsyncImage(
                model = Uri.parse(item.uri), contentDescription = item.name, imageLoader = loader, modifier = Modifier.fillMaxSize(),
                // Fill the short side, so the long side can be swept with a finger.
                contentScale = if (item.width >= item.height) ContentScale.FillHeight else ContentScale.FillWidth,
            )
        }
        IconButton(onClose, Modifier.align(Alignment.TopStart).statusBarsPadding().padding(6.dp).background(Color.Black.copy(alpha = 0.55f), LocalLook.current.theme.shape)) {
            Icon(Icons.Rounded.Close, "Close this view", tint = Color.White)
        }
    }
}

@Composable
private fun Note(text: String) = Text(text, Modifier.padding(30.dp), color = Color.White)

/** Plays the clip straight from memory, so no copy is written to disk. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun MotionClip(item: MediaItem) {
    val context = LocalContext.current
    val clip by produceState<Result<ByteArray>?>(null, item.id) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val all = read(context, Uri.parse(item.uri), 0, item.size.toInt())
                val start = Motion.videoStart(all)
                require(start > 0)
                all.copyOfRange(start, all.size)
            }
        }
    }
    val bytes = clip?.getOrNull()
    if (bytes == null) {
        if (clip != null) Note("This photo has no moving part that can be played.")
        return
    }
    var failed by remember { mutableStateOf(false) }
    val player = remember(bytes) {
        ExoPlayer.Builder(context).build().apply {
            val factory = DataSource.Factory { ByteArrayDataSource(bytes) }
            setMediaSource(ProgressiveMediaSource.Factory(factory).createMediaSource(PlayerItem.fromUri(Uri.parse(item.uri))))
            repeatMode = Player.REPEAT_MODE_ONE
            addListener(object : Player.Listener {
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    failed = true
                }
            })
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    if (failed) Note("The moving part of this photo can't be played on this phone.")
    else AndroidView(
        factory = { (LayoutInflater.from(it).inflate(R.layout.player, null) as PlayerView).also { view -> view.player = player } },
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun SpherePhoto(item: MediaItem) {
    val context = LocalContext.current
    val picture by produceState<Result<Bitmap>?>(null, item.id) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, Uri.parse(item.uri))) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val scale = minOf(1f, 4096f / maxOf(info.size.width, info.size.height))
                    decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
                }
            }
        }
    }
    val bitmap = picture?.getOrNull()
    if (bitmap == null) {
        if (picture != null) Note("This photo could not be opened.")
        return
    }
    AndroidView(factory = { SphereView(it, bitmap) }, modifier = Modifier.fillMaxSize(), onRelease = { it.onPause() })
    Text("Drag to look around", Modifier.fillMaxSize().wrapContentSize(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp), color = Color.White.copy(alpha = 0.8f))
}
