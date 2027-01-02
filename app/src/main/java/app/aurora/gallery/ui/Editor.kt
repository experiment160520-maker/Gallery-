package app.aurora.gallery.ui

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.exifinterface.media.ExifInterface
import app.aurora.gallery.core.MediaItem
import app.aurora.gallery.data.MediaJobs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class Adjust(
    val brightness: Float = 0f, val contrast: Float = 1f, val saturation: Float = 1f, val warmth: Float = 0f, val filter: Int = 0,
)

private val FILTERS = listOf("None", "Mono", "Noir", "Sepia", "Vivid", "Cool", "Warm", "Fade", "Invert")

private val INKS = listOf(0xFFFF3B30.toInt(), 0xFFFFCC00.toInt(), 0xFF34C759.toInt(), 0xFF0A84FF.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt())
private val INK_NAMES = listOf("Red", "Yellow", "Green", "Blue", "White", "Black")
private val WIDTHS = listOf(0.005f, 0.01f, 0.02f)

private fun colorMatrix(a: Adjust): ColorMatrix {
    val result = ColorMatrix().apply { setSaturation(a.saturation) }
    val c = a.contrast
    val t = (1 - c) * 128 + a.brightness
    result.postConcat(
        ColorMatrix(
            floatArrayOf(
                c, 0f, 0f, 0f, t + a.warmth,
                0f, c, 0f, 0f, t,
                0f, 0f, c, 0f, t - a.warmth,
                0f, 0f, 0f, 1f, 0f,
            )
        )
    )
    fun matrix(vararg v: Float) = ColorMatrix(v)
    val filter = when (FILTERS[a.filter]) {
        "Mono" -> ColorMatrix().apply { setSaturation(0f) }
        "Noir" -> ColorMatrix().apply {
            setSaturation(0f)
            postConcat(matrix(1.5f, 0f, 0f, 0f, -60f, 0f, 1.5f, 0f, 0f, -60f, 0f, 0f, 1.5f, 0f, -60f, 0f, 0f, 0f, 1f, 0f))
        }
        "Sepia" -> matrix(0.393f, 0.769f, 0.189f, 0f, 0f, 0.349f, 0.686f, 0.168f, 0f, 0f, 0.272f, 0.534f, 0.131f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
        "Vivid" -> ColorMatrix().apply { setSaturation(1.5f) }
        "Cool" -> matrix(0.9f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1.15f, 0f, 8f, 0f, 0f, 0f, 1f, 0f)
        "Warm" -> matrix(1.12f, 0f, 0f, 0f, 8f, 0f, 1.02f, 0f, 0f, 0f, 0f, 0f, 0.88f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
        "Fade" -> matrix(0.82f, 0f, 0f, 0f, 36f, 0f, 0.82f, 0f, 0f, 36f, 0f, 0f, 0.82f, 0f, 40f, 0f, 0f, 0f, 1f, 0f)
        "Invert" -> matrix(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f)
        else -> null
    }
    if (filter != null) result.postConcat(filter)
    return result
}

private fun decode(activity: android.content.Context, uri: Uri, maxPixels: Long): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(activity.contentResolver, uri)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        var sample = 1
        while (info.size.width.toLong() * info.size.height / (sample * sample) > maxPixels) sample++
        decoder.setTargetSampleSize(sample)
    }

private fun turn(source: Bitmap, quarters: Int, flip: Boolean): Bitmap {
    if (quarters % 4 == 0 && !flip) return source
    val matrix = Matrix()
    if (flip) matrix.postScale(-1f, 1f)
    matrix.postRotate(90f * (quarters % 4))
    return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
}

/** Edits are always saved as a new picture. The original is never changed. */
@Composable
fun EditorScreen(actions: Actions, item: MediaItem) {
    val activity = actions.activity
    val scope = rememberCoroutineScope()
    var quarters by remember { mutableIntStateOf(0) }
    var flip by remember { mutableStateOf(false) }
    var adjust by remember { mutableStateOf(Adjust()) }
    var crop by remember { mutableStateOf(Rect(0f, 0f, 1f, 1f)) }
    var tool by remember { mutableIntStateOf(0) }
    var marks by remember { mutableStateOf(emptyList<Mark>()) }
    var kind by remember { mutableStateOf(MarkKind.PEN) }
    var ink by remember { mutableIntStateOf(0) }
    var thickness by remember { mutableIntStateOf(1) }
    var textAt by remember { mutableStateOf<Offset?>(null) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val base by produceState<Bitmap?>(null, item.id) {
        value = withContext(Dispatchers.IO) {
            runCatching { decode(activity, Uri.parse(item.uri), 2_500_000) }.onFailure { failed = true }.getOrNull()
        }
    }
    val preview = remember(base, quarters, flip) { base?.let { turn(it, quarters, flip) } }

    fun save() {
        saving = true
        val q = quarters
        val f = flip
        val a = adjust
        val c = crop
        val drawn = marks
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val full = turn(decode(activity, Uri.parse(item.uri), 24_000_000), q, f)
                    val x = (c.left * full.width).toInt().coerceIn(0, full.width - 1)
                    val y = (c.top * full.height).toInt().coerceIn(0, full.height - 1)
                    val w = (c.width * full.width).toInt().coerceIn(1, full.width - x)
                    val h = (c.height * full.height).toInt().coerceIn(1, full.height - y)
                    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(colorMatrix(a)) }
                    val canvas = AndroidCanvas(out)
                    canvas.drawBitmap(full, -x.toFloat(), -y.toFloat(), paint)
                    drawMarks(canvas, drawn, -x.toFloat(), -y.toFloat(), full.width.toFloat(), full.height.toFloat())
                    val png = item.mime == "image/png"
                    val name = item.name.substringBeforeLast('.') + "_edited" + if (png) ".png" else ".jpg"
                    val uri = MediaJobs.insertCopy(activity, name, if (png) "image/png" else "image/jpeg", "Pictures/Aurora Edits/", item.dateMs) {
                        out.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 95, it)
                    }
                    // Keep the capture date and camera. Location is deliberately not copied.
                    runCatching {
                        val from = activity.contentResolver.openInputStream(Uri.parse(item.uri))!!.use { ExifInterface(it) }
                        activity.contentResolver.openFileDescriptor(uri, "rw")!!.use { fd ->
                            val to = ExifInterface(fd.fileDescriptor)
                            listOf(ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL)
                                .forEach { tag -> from.getAttribute(tag)?.let { to.setAttribute(tag, it) } }
                            to.saveAttributes()
                        }
                    }
                }.isSuccess
            }
            saving = false
            if (result) {
                activity.toast("Saved as a new picture in Aurora Edits")
                actions.session.reload()
                activity.state.pop()
            } else activity.toast("Could not save. Your original is unchanged.")
        }
    }

    Page("Edit", activity.state, trailing = {
        TextButton({ quarters = 0; flip = false; adjust = Adjust(); crop = Rect(0f, 0f, 1f, 1f); marks = emptyList() }) { Text("Reset") }
        TextButton(::save, enabled = preview != null && !saving) { Text("Save copy") }
    }) {
        Box(Modifier.weight(1f).fillMaxWidth().padding(12.dp), Alignment.Center) {
            val bitmap = preview
            if (bitmap == null) {
                if (failed) Text("This picture can't be opened for editing") else Loader()
            } else {
                val filter = remember(adjust) { ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(colorMatrix(adjust).array)) }
                val accent = MaterialTheme.colorScheme.primary
                val image = remember(bitmap) { bitmap.asImageBitmap() }
                Canvas(
                    Modifier.fillMaxSize().pointerInput(bitmap, tool, kind, ink, thickness) {
                        fun spot(at: Offset): Offset {
                            val s = minOf(size.width / bitmap.width.toFloat(), size.height / bitmap.height.toFloat())
                            return Offset(
                                ((at.x - (size.width - bitmap.width * s) / 2) / (bitmap.width * s)).coerceIn(0f, 1f),
                                ((at.y - (size.height - bitmap.height * s) / 2) / (bitmap.height * s)).coerceIn(0f, 1f),
                            )
                        }
                        if (tool == 3) {
                            if (kind == MarkKind.TEXT) detectTapGestures { textAt = spot(it) }
                            else detectDragGestures(onDragStart = {
                                marks = marks + Mark(kind, listOf(spot(it)), INKS[ink], WIDTHS[thickness])
                            }) { change, _ ->
                                change.consume()
                                marks.lastOrNull()?.let { marks = marks.dropLast(1) + it.copy(points = it.points + spot(change.position)) }
                            }
                        }
                        if (tool != 0) return@pointerInput
                        var corner = 4
                        fun area(): Rect {
                            val s = minOf(size.width / bitmap.width.toFloat(), size.height / bitmap.height.toFloat())
                            val w = bitmap.width * s
                            val h = bitmap.height * s
                            return Rect(Offset((size.width - w) / 2, (size.height - h) / 2), Size(w, h))
                        }
                        detectDragGestures(onDragStart = { at ->
                            val r = area()
                            val x = (at.x - r.left) / r.width
                            val y = (at.y - r.top) / r.height
                            val corners = listOf(crop.topLeft, crop.topRight, crop.bottomLeft, crop.bottomRight)
                            val near = corners.indices.minBy { (corners[it] - Offset(x, y)).getDistance() }
                            corner = if ((corners[near] - Offset(x, y)).getDistance() < 0.18f) near else 4
                        }) { change, amount ->
                            change.consume()
                            val r = area()
                            val dx = amount.x / r.width
                            val dy = amount.y / r.height
                            var (l, t, rr, b) = listOf(crop.left, crop.top, crop.right, crop.bottom)
                            if (corner == 4) {
                                val mx = dx.coerceIn(-l, 1 - rr)
                                val my = dy.coerceIn(-t, 1 - b)
                                l += mx; rr += mx; t += my; b += my
                            } else {
                                if (corner % 2 == 0) l = (l + dx).coerceIn(0f, rr - 0.1f) else rr = (rr + dx).coerceIn(l + 0.1f, 1f)
                                if (corner < 2) t = (t + dy).coerceIn(0f, b - 0.1f) else b = (b + dy).coerceIn(t + 0.1f, 1f)
                            }
                            crop = Rect(l, t, rr, b)
                        }
                    },
                ) {
                    val s = minOf(size.width / bitmap.width, size.height / bitmap.height)
                    val w = bitmap.width * s
                    val h = bitmap.height * s
                    val left = (size.width - w) / 2
                    val top = (size.height - h) / 2
                    drawImage(image, dstOffset = IntOffset(left.toInt(), top.toInt()), dstSize = IntSize(w.toInt(), h.toInt()), colorFilter = filter)
                    drawContext.canvas.nativeCanvas.let { native ->
                        val saved = native.save()
                        native.clipRect(left, top, left + w, top + h)
                        drawMarks(native, marks, left, top, w, h)
                        native.restoreToCount(saved)
                    }
                    val box = Rect(left + crop.left * w, top + crop.top * h, left + crop.right * w, top + crop.bottom * h)
                    val shade = Color.Black.copy(alpha = 0.6f)
                    drawRect(shade, Offset(left, top), Size(w, box.top - top))
                    drawRect(shade, Offset(left, box.bottom), Size(w, top + h - box.bottom))
                    drawRect(shade, Offset(left, box.top), Size(box.left - left, box.height))
                    drawRect(shade, Offset(box.right, box.top), Size(left + w - box.right, box.height))
                    if (tool == 0) {
                        drawRect(accent, box.topLeft, box.size, style = Stroke(2.dp.toPx()))
                        for (c in listOf(box.topLeft, box.topRight, box.bottomLeft, box.bottomRight)) drawCircle(accent, 10.dp.toPx(), c)
                    }
                }
            }
            if (saving) Loader()
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
            listOf("Crop", "Adjust", "Filters", "Draw").forEachIndexed { i, label -> FilterChip(tool == i, { tool = i }, { Text(label) }) }
        }
        Panel(Modifier.fillMaxWidth().padding(8.dp).height(200.dp)) {
            Column(Modifier.padding(10.dp)) {
                when (tool) {
                    0 -> {
                        Text("Drag the corners to crop. Drag inside to move the frame.")
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            TextButton({ quarters = (quarters + 1) % 4; crop = Rect(0f, 0f, 1f, 1f); marks = emptyList() }) { Text("Rotate 90°") }
                            TextButton({ flip = !flip; crop = Rect(0f, 0f, 1f, 1f); marks = emptyList() }) { Text("Flip") }
                            for ((label, ratio) in listOf("Square" to 1f, "4:3" to 4f / 3, "16:9" to 16f / 9)) TextButton({
                                val bitmap = preview ?: return@TextButton
                                val image = bitmap.width.toFloat() / bitmap.height
                                val w = if (ratio > image) 1f else ratio / image
                                val h = if (ratio > image) image / ratio else 1f
                                crop = Rect((1 - w) / 2, (1 - h) / 2, (1 + w) / 2, (1 + h) / 2)
                            }) { Text(label) }
                        }
                    }
                    1 -> {
                        @Composable
                        fun Control(label: String, value: Float, range: ClosedFloatingPointRange<Float>, set: (Float) -> Unit) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(label, Modifier.width(92.dp), style = MaterialTheme.typography.bodySmall)
                                Slider(value, set, valueRange = range, modifier = Modifier.height(42.dp))
                            }
                        }
                        Control("Brightness", adjust.brightness, -80f..80f) { adjust = adjust.copy(brightness = it) }
                        Control("Contrast", adjust.contrast, 0.5f..1.6f) { adjust = adjust.copy(contrast = it) }
                        Control("Saturation", adjust.saturation, 0f..2f) { adjust = adjust.copy(saturation = it) }
                        Control("Warmth", adjust.warmth, -40f..40f) { adjust = adjust.copy(warmth = it) }
                    }
                    3 -> {
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            for (k in MarkKind.entries) FilterChip(kind == k, { kind = k }, { Text(k.label) }, Modifier.padding(end = 6.dp))
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
                            INKS.forEachIndexed { i, color ->
                                Box(
                                    Modifier.padding(end = 10.dp).size(34.dp).clip(CircleShape).background(Color(color))
                                        .border(if (ink == i) 3.dp else 1.dp, MaterialTheme.colorScheme.primary, CircleShape)
                                        .clickable { ink = i }.semantics { contentDescription = INK_NAMES[i] },
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            listOf("Thin", "Medium", "Thick").forEachIndexed { i, label ->
                                FilterChip(thickness == i, { thickness = i }, { Text(label) }, Modifier.padding(end = 6.dp))
                            }
                            TextButton({ marks = marks.dropLast(1) }, enabled = marks.isNotEmpty()) { Text("Undo") }
                        }
                        if (kind == MarkKind.TEXT) Text("Tap the picture where the text should start.", style = MaterialTheme.typography.bodySmall)
                    }
                    else -> Row(Modifier.horizontalScroll(rememberScrollState())) {
                        FILTERS.forEachIndexed { i, name ->
                            FilterChip(adjust.filter == i, { adjust = adjust.copy(filter = i) }, { Text(name) }, Modifier.padding(end = 6.dp))
                        }
                    }
                }
            }
        }
    }
    textAt?.let { at ->
        TextEntry("Text", "", "Add", { textAt = null }) {
            marks = marks + Mark(MarkKind.TEXT, listOf(at), INKS[ink], WIDTHS[thickness], it)
            textAt = null
        }
    }
}
