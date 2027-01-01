package app.aurora.gallery.data

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.CancellationSignal
import android.util.Size
import app.aurora.gallery.core.MediaItem
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.key.Keyer
import coil3.request.Options
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** A small preview of an item. The grid never decodes full-size photos. */
data class Thumb(val item: MediaItem, val px: Int = 384)

class ThumbKeyer : Keyer<Thumb> {
    override fun key(data: Thumb, options: Options) = "${data.item.uri}:${data.item.modifiedMs}:${data.px}"
}

class ThumbFetcher(private val data: Thumb, private val resolver: ContentResolver) : Fetcher {
    override suspend fun fetch(): FetchResult = gate.withPermit {
        withContext(Dispatchers.IO) {
            val bitmap = loadThumbnail(resolver, data.item, data.px)
            ImageFetchResult(bitmap.asImage(), isSampled = true, dataSource = DataSource.DISK)
        }
    }

    class Factory(private val resolver: ContentResolver) : Fetcher.Factory<Thumb> {
        override fun create(data: Thumb, options: Options, imageLoader: ImageLoader) = ThumbFetcher(data, resolver)
    }

    private companion object {
        val gate = Semaphore(4)
    }
}

/**
 * Uses the system's thumbnail service when it is sharp enough. Some phones hand back tiny, blurry
 * thumbnails, so those are decoded again from the original at the size the grid really shows.
 */
suspend fun loadThumbnail(resolver: ContentResolver, item: MediaItem, px: Int): Bitmap {
    val uri = Uri.parse(item.uri)
    val system = try {
        suspendCancellableCoroutine<Bitmap> { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            continuation.resumeWith(runCatching { resolver.loadThumbnail(uri, Size(px, px), signal) })
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
    if (system != null && isSharp(system, item, px)) return system
    return try {
        if (item.isVideo) videoFrame(resolver, item, px) else decodeSharp(resolver, uri, px)
    } catch (e: Exception) {
        system ?: throw e
    }
}

/** The tile crops to a square, so the shorter side is the one that has to be big enough. */
private fun isSharp(bitmap: Bitmap, item: MediaItem, px: Int): Boolean {
    val original = minOf(item.width, item.height)
    val wanted = if (original in 1 until px) original else px
    return minOf(bitmap.width, bitmap.height) >= wanted * 3 / 4
}

private fun decodeSharp(resolver: ContentResolver, uri: Uri, px: Int): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
        val shorter = minOf(info.size.width, info.size.height)
        if (shorter > px) {
            // Very long panoramas are limited so that one tile cannot use all the memory.
            val scale = maxOf(px.toFloat() / shorter, 0f).coerceAtMost(px * 4f / maxOf(info.size.width, info.size.height))
            decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
        }
    }

/** Tries several places in the video, because the first frame is often black or unreadable. */
private fun videoFrame(resolver: ContentResolver, item: MediaItem, px: Int): Bitmap =
    MediaMetadataRetriever().use { retriever ->
        resolver.openFileDescriptor(Uri.parse(item.uri), "r")!!.use { retriever.setDataSource(it.fileDescriptor) }
        retriever.embeddedPicture?.let { bytes ->
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { return@use it }
        }
        val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
        for (at in listOf(duration * 100, 1_000_000L, -1L, 0L)) {
            val frame = retriever.getScaledFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, px * 2, px * 2)
            if (frame != null) return@use frame
        }
        throw java.io.IOException("No frame")
    }
