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

/** Uses the system's thumbnail service, with a direct decode as the fallback (decoy folder, odd files). */
suspend fun loadThumbnail(resolver: ContentResolver, item: MediaItem, px: Int): Bitmap {
    val uri = Uri.parse(item.uri)
    try {
        return suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            continuation.resumeWith(runCatching { resolver.loadThumbnail(uri, Size(px, px), signal) })
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        if (item.isVideo) {
            return MediaMetadataRetriever().use { retriever ->
                resolver.openFileDescriptor(uri, "r")!!.use { retriever.setDataSource(it.fileDescriptor) }
                retriever.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, px, px)
                    ?: throw java.io.IOException("No frame")
            }
        }
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
            val longest = maxOf(info.size.width, info.size.height)
            decoder.setTargetSampleSize((longest / px).coerceAtLeast(1))
        }
    }
}
