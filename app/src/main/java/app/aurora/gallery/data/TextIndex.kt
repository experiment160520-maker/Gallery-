package app.aurora.gallery.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import app.aurora.gallery.core.MediaItem
import app.aurora.gallery.core.VaultCrypto
import app.aurora.gallery.security.Keystore
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.nio.ByteBuffer
import java.security.SecureRandom

/**
 * Words found inside pictures, read on the phone. Only the main gallery has this. The index is stored
 * encrypted in the app's private storage, with its key wrapped by Android Keystore.
 */
object TextIndex {
    private class Entry(val modified: Long, val text: String)

    private fun file(context: Context) = File(context.filesDir, "textindex.bin")

    private fun load(context: Context): MutableMap<Long, Entry> {
        val out = mutableMapOf<Long, Entry>()
        runCatching {
            val stored = ByteBuffer.wrap(file(context).readBytes())
            val wrapped = ByteArray(stored.int).also { stored.get(it) }
            val sealed = ByteArray(stored.remaining()).also { stored.get(it) }
            String(VaultCrypto.open(Keystore.open(wrapped), sealed)).lineSequence().forEach { line ->
                val parts = line.split('\t', limit = 3)
                if (parts.size == 3) out[parts[0].toLong()] = Entry(parts[1].toLong(), parts[2])
            }
        }
        return out
    }

    private fun save(context: Context, entries: Map<Long, Entry>) {
        val plain = entries.entries.joinToString("\n") { "${it.key}\t${it.value.modified}\t${it.value.text}" }
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val wrapped = Keystore.seal(key)
        val sealed = VaultCrypto.seal(key, plain.toByteArray())
        val bytes = ByteBuffer.allocate(4 + wrapped.size + sealed.size).putInt(wrapped.size).put(wrapped).put(sealed).array()
        val next = File(context.filesDir, "textindex.new")
        next.writeBytes(bytes)
        next.renameTo(file(context))
    }

    /** Item id to the words in it, in lower case. */
    fun texts(context: Context): Map<Long, String> = load(context).filterValues { it.text.isNotEmpty() }.mapValues { it.value.text }

    fun count(context: Context) = load(context).size

    fun delete(context: Context) {
        file(context).delete()
    }

    private fun prepare(context: Context): File {
        val root = File(context.filesDir, "tesseract")
        val data = File(root, "tessdata/eng.traineddata")
        if (!data.exists()) {
            data.parentFile?.mkdirs()
            // Copied under another name first, so a half-written file is never used.
            val part = File(data.path + ".part")
            context.assets.open("tessdata/eng.traineddata").use { from -> part.outputStream().use { from.copyTo(it) } }
            check(part.renameTo(data)) { "Could not set up the text reader" }
        }
        return root
    }

    private fun picture(context: Context, item: MediaItem): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, Uri.parse(item.uri))) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = true
            val scale = minOf(1f, 1600f / maxOf(info.size.width, info.size.height))
            decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
        }

    /**
     * Reads the photos that are new or changed since last time. Progress is saved as it goes, so
     * stopping loses little. Returns how many were read and how many could not be.
     */
    fun update(
        context: Context,
        items: List<MediaItem>,
        cancelled: () -> Boolean,
        progress: (Int, Int, String) -> Unit,
    ): Pair<Int, Int> {
        val photos = items.filter { !it.isVideo }
        val entries = load(context)
        // Forget words from photos that are gone.
        entries.keys.retainAll(photos.mapTo(HashSet()) { it.id })
        val todo = photos.filter { entries[it.id]?.modified != it.modifiedMs }
        var read = 0
        var failed = 0
        val reader = TessBaseAPI()
        try {
            check(reader.init(prepare(context).absolutePath, "eng")) { "The text reader could not start" }
            for ((n, item) in todo.withIndex()) {
                if (cancelled()) break
                progress(n, todo.size, item.name)
                val text = runCatching {
                    val bitmap = picture(context, item)
                    try {
                        reader.setImage(bitmap)
                        reader.utF8Text.orEmpty()
                    } finally {
                        reader.clear()
                        bitmap.recycle()
                    }
                }.getOrNull()
                if (text == null) failed++ else {
                    entries[item.id] = Entry(item.modifiedMs, text.lowercase().replace(Regex("\\s+"), " ").trim().take(3000))
                    read++
                }
                if (n % 25 == 24) save(context, entries)
            }
        } finally {
            reader.recycle()
            save(context, entries)
        }
        return read to failed
    }
}
