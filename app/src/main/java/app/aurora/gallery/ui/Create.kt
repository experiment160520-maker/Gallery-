package app.aurora.gallery.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import app.aurora.gallery.core.Collage
import app.aurora.gallery.core.GifEncoder
import app.aurora.gallery.core.MediaItem
import app.aurora.gallery.data.MediaJobs
import app.aurora.gallery.data.OpsCenter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

const val MAX_COLLAGE = 9
const val MAX_GIF_PHOTOS = 40
private const val FOLDER = "Pictures/Aurora Edits/"

/** A software bitmap whose shorter side is about [side] pixels. */
private fun load(context: Context, uri: String, side: Int): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, Uri.parse(uri))) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val short = minOf(info.size.width, info.size.height)
        val long = maxOf(info.size.width, info.size.height)
        val scale = minOf(1f, side.toFloat() / short, side * 4f / long)
        decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
    }

/** Draws [bitmap] so it fills [target], cutting the overflow evenly. */
private fun Canvas.fill(bitmap: Bitmap, target: RectF) {
    val scale = maxOf(target.width() / bitmap.width, target.height() / bitmap.height)
    val w = (target.width() / scale).toInt().coerceIn(1, bitmap.width)
    val h = (target.height() / scale).toInt().coerceIn(1, bitmap.height)
    val x = (bitmap.width - w) / 2
    val y = (bitmap.height - h) / 2
    drawBitmap(bitmap, Rect(x, y, x + w, y + h), target, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
}

fun drawCollage(context: Context, items: List<MediaItem>, style: Collage.Style, gap: Int, background: Int, shrink: Int = 1): Bitmap {
    val (width, height) = Collage.size(items.size, style)
    val out = Bitmap.createBitmap(width / shrink, height / shrink, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    canvas.drawColor(background)
    val half = gap.toFloat() / shrink / 2
    Collage.cells(items.size, style).forEachIndexed { i, c ->
        val target = RectF(c[0] * out.width, c[1] * out.height, c[2] * out.width, c[3] * out.height).apply { inset(half, half) }
        val bitmap = load(context, items[i].uri, maxOf(target.width(), target.height()).toInt())
        canvas.fill(bitmap, target)
        bitmap.recycle()
    }
    return out
}

fun saveCollage(context: Context, items: List<MediaItem>, style: Collage.Style, gap: Int, background: Int): Uri {
    val bitmap = drawCollage(context, items, style, gap, background)
    return MediaJobs.insertCopy(context, "Collage_${System.currentTimeMillis()}.jpg", "image/jpeg", FOLDER, System.currentTimeMillis()) {
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it))
    }
}

/** A GIF from photos, all fitted to the shape of the first one. */
fun savePhotoGif(context: Context, items: List<MediaItem>, delayMs: Int, cancelled: () -> Boolean, progress: (Int) -> Unit): Uri {
    val first = load(context, items[0].uri, 480)
    val scale = 480f / maxOf(first.width, first.height)
    val width = (first.width * scale).toInt().coerceAtLeast(1)
    val height = (first.height * scale).toInt().coerceAtLeast(1)
    first.recycle()
    return writeGif(context, "Animation_${System.currentTimeMillis()}.gif", width, height) { encoder ->
        val frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(frame)
        val pixels = IntArray(width * height)
        for ((i, item) in items.withIndex()) {
            if (cancelled()) break
            progress(i)
            val photo = load(context, item.uri, maxOf(width, height))
            canvas.drawColor(Color.BLACK)
            canvas.fill(photo, RectF(0f, 0f, width.toFloat(), height.toFloat()))
            photo.recycle()
            frame.getPixels(pixels, 0, width, 0, 0, width, height)
            encoder.frame(pixels, delayMs)
        }
    }
}

private const val GIF_FRAME_MS = 125

/** [seconds] of a video as a GIF at 8 frames a second. */
fun saveVideoGif(context: Context, item: MediaItem, startMs: Long, seconds: Int, cancelled: () -> Boolean, progress: (Int, Int) -> Unit): Uri =
    MediaMetadataRetriever().use { retriever ->
        context.contentResolver.openFileDescriptor(Uri.parse(item.uri), "r")!!.use { retriever.setDataSource(it.fileDescriptor) }
        val length = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: item.durationMs
        val start = startMs.coerceIn(0, maxOf(0, length - 500))
        val count = (minOf(seconds * 1000L, length - start) / GIF_FRAME_MS).toInt().coerceAtLeast(1)
        fun frameAt(ms: Long) = retriever.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST, 360, 360)
        val first = requireNotNull(frameAt(start)) { "This video cannot be read" }
        val width = first.width
        val height = first.height
        writeGif(context, item.name.substringBeforeLast('.') + "_${System.currentTimeMillis()}.gif", width, height) { encoder ->
            val pixels = IntArray(width * height)
            var shown = first
            for (i in 0 until count) {
                if (cancelled()) break
                progress(i, count)
                if (i > 0) shown = frameAt(start + i * GIF_FRAME_MS)?.takeIf { it.width == width && it.height == height } ?: shown
                shown.getPixels(pixels, 0, width, 0, 0, width, height)
                encoder.frame(pixels, GIF_FRAME_MS)
            }
        }
    }

private fun writeGif(context: Context, name: String, width: Int, height: Int, frames: (GifEncoder) -> Unit): Uri =
    MediaJobs.insertCopy(context, name, "image/gif", FOLDER, System.currentTimeMillis()) { out ->
        val buffered = out.buffered()
        val encoder = GifEncoder(buffered, width, height)
        frames(encoder)
        encoder.finish()
    }

@Composable
private fun Chips(options: List<String>, chosen: Int, pick: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        options.forEachIndexed { i, label -> FilterChip(chosen == i, { pick(i) }, { Text(label) }, Modifier.padding(end = 6.dp)) }
    }
}

@Composable
fun CollageDialog(actions: Actions, items: List<MediaItem>, onClose: () -> Unit) {
    val activity = actions.activity
    var style by remember { mutableIntStateOf(0) }
    var gap by remember { mutableIntStateOf(1) }
    var background by remember { mutableIntStateOf(0) }
    val styleChosen = Collage.Style.entries[style]
    val gapChosen = listOf(0, 16, 48)[gap]
    val colorChosen = listOf(Color.WHITE, Color.BLACK)[background]
    val preview by produceState<Bitmap?>(null, style, gap, background) {
        value = null
        value = withContext(Dispatchers.IO) { runCatching { drawCollage(activity, items, styleChosen, gapChosen, colorChosen, 4) }.getOrNull() }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Collage of ${items.size}") },
        text = {
            Column {
                Box(Modifier.fillMaxWidth().height(240.dp), Alignment.Center) {
                    val shown = preview
                    if (shown == null) Loader()
                    else androidx.compose.foundation.Image(shown.asImageBitmap(), "Collage preview", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                }
                Chips(Collage.Style.entries.map { it.label }, style) { style = it }
                Chips(listOf("No gap", "Thin gap", "Wide gap"), gap) { gap = it }
                Chips(listOf("White", "Black"), background) { background = it }
            }
        },
        confirmButton = {
            TextButton({
                onClose()
                val started = OpsCenter.run(activity, "Making collage", { actions.session.reload() }) { _, _ ->
                    saveCollage(activity, items, styleChosen, gapChosen, colorChosen)
                    "Collage saved to Pictures/Aurora Edits" to emptyList<String>()
                }
                if (started) actions.session.selected = emptySet() else activity.toast("Another job is still running")
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

/** [videoStartMs] is used when [items] is one video. */
@Composable
fun GifDialog(actions: Actions, items: List<MediaItem>, videoStartMs: Long, onClose: () -> Unit) {
    val activity = actions.activity
    val video = items.singleOrNull()?.takeIf { it.isVideo }
    var choice by remember { mutableIntStateOf(1) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Make a GIF") },
        text = {
            Column {
                if (video != null) {
                    Text("Starts at ${app.aurora.gallery.core.formatDuration(videoStartMs)}. GIFs have no sound.")
                    Chips(listOf("2 seconds", "3 seconds", "5 seconds"), choice) { choice = it }
                } else {
                    Text("${items.size} photos, in the order shown.")
                    Chips(listOf("Fast", "Medium", "Slow"), choice) { choice = it }
                }
            }
        },
        confirmButton = {
            TextButton({
                onClose()
                val picked = choice
                val started = OpsCenter.run(activity, "Making GIF", { actions.session.reload() }) { cancelled, progress ->
                    if (video != null) saveVideoGif(activity, video, videoStartMs, listOf(2, 3, 5)[picked], cancelled) { i, n -> progress(i, n, video.name) }
                    else savePhotoGif(activity, items, listOf(200, 500, 1000)[picked], cancelled) { progress(it, items.size, items[it].name) }
                    "GIF saved to Pictures/Aurora Edits" to emptyList<String>()
                }
                if (started) actions.session.selected = emptySet() else activity.toast("Another job is still running")
            }) { Text("Create") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}
