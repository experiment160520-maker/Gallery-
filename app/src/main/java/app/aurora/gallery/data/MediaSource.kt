package app.aurora.gallery.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import app.aurora.gallery.core.FolderWalker
import app.aurora.gallery.core.MediaItem

/** Where a profile's pictures come from. Each profile gets its own instance and nothing else. */
interface MediaSource {
    /** Calls [emit] with the complete list, optionally preceded by a quick first page. */
    suspend fun load(quickFirst: Boolean, emit: (List<MediaItem>) -> Unit)

    /** Returns a function that stops watching. */
    fun watch(onChange: () -> Unit): () -> Unit
}

/** The whole device library, used by the primary profile only. */
class MediaStoreSource(private val context: Context) : MediaSource {
    private val collection: Uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)

    override suspend fun load(quickFirst: Boolean, emit: (List<MediaItem>) -> Unit) {
        if (quickFirst) {
            val first = query(FIRST_PAGE)
            emit(first)
            if (first.size < FIRST_PAGE) return
        }
        emit(query(0))
    }

    private fun query(limit: Int): List<MediaItem> {
        val projection = arrayOf(
            "_id", "_display_name", "mime_type", "_size", "datetaken", "date_modified", "date_added",
            "width", "height", "duration", "bucket_id", "bucket_display_name", "_data", "relative_path",
            MediaStore.Files.FileColumns.MEDIA_TYPE,
        )
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "media_type IN (1,3)")
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "COALESCE(datetaken, date_modified * 1000) DESC")
            if (limit > 0) putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
        }
        val out = ArrayList<MediaItem>()
        context.contentResolver.query(collection, projection, args, null)?.use { c ->
            // Repeated folder names share one String, which saves memory with very large libraries.
            val strings = HashMap<String, String>()
            fun shared(s: String) = strings.getOrPut(s) { s }
            out.ensureCapacity(c.count)
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val isVideo = c.getInt(14) == 3
                val base = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val modified = c.getLong(5) * 1000
                val taken = c.getLong(4).takeIf { it > 0 } ?: modified.takeIf { it > 0 } ?: (c.getLong(6) * 1000)
                out.add(
                    MediaItem(
                        id = id,
                        uri = ContentUris.withAppendedId(base, id).toString(),
                        name = c.getString(1) ?: "",
                        mime = shared(c.getString(2) ?: if (isVideo) "video/*" else "image/*"),
                        size = c.getLong(3),
                        dateMs = taken,
                        modifiedMs = modified,
                        width = c.getInt(7),
                        height = c.getInt(8),
                        durationMs = c.getLong(9),
                        bucketId = shared(c.getString(10) ?: "root"),
                        bucketName = shared(c.getString(11) ?: "Internal storage"),
                        path = c.getString(12) ?: "",
                        relativePath = shared(c.getString(13) ?: ""),
                    )
                )
            }
        }
        return out
    }

    override fun watch(onChange: () -> Unit): () -> Unit {
        val handler = Handler(Looper.getMainLooper())
        val run = Runnable { onChange() }
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                // Many changes arrive together during bulk work; reload once they settle.
                handler.removeCallbacks(run)
                handler.postDelayed(run, 800)
            }
        }
        context.contentResolver.registerContentObserver(collection, true, observer)
        return {
            handler.removeCallbacks(run)
            context.contentResolver.unregisterContentObserver(observer)
        }
    }

    private companion object {
        const val FIRST_PAGE = 600
    }
}

/**
 * The decoy gallery. It can only read the folder trees the owner granted through the system
 * folder picker. It never queries MediaStore.
 */
class FolderSource(private val context: Context, private val trees: List<Uri>) : MediaSource {
    override suspend fun load(quickFirst: Boolean, emit: (List<MediaItem>) -> Unit) {
        // A folder that was deleted or lost access does not hide the others. Overlapping choices count once.
        val all = trees.flatMap { tree -> runCatching { read(tree) }.getOrDefault(emptyList()) }
        emit(all.distinctBy { it.id }.sortedByDescending { it.dateMs })
    }

    private fun read(tree: Uri): List<MediaItem> {
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val rootName = rootId.substringAfterLast(':').substringAfterLast('/').ifBlank { "Pictures" }
        val cancel = CancellationSignal()
        val found = FolderWalker.walk(rootId, rootName, { parent ->
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
            val nodes = ArrayList<FolderWalker.Node>()
            context.contentResolver.query(
                children,
                arrayOf("document_id", "_display_name", "mime_type", "_size", "last_modified"),
                null, null, null, cancel,
            )?.use { c ->
                while (c.moveToNext()) {
                    val mime = c.getString(2) ?: ""
                    nodes.add(
                        FolderWalker.Node(
                            c.getString(0), c.getString(1) ?: "", mime, c.getLong(3), c.getLong(4),
                            mime == DocumentsContract.Document.MIME_TYPE_DIR,
                        )
                    )
                }
            }
            nodes
        })
        return found.map { (node, folder) ->
            val uri = DocumentsContract.buildDocumentUriUsingTree(tree, node.id)
            MediaItem(
                // Stable id from the document id.
                id = node.id.fold(1125899906842597L) { h, ch -> h * 31 + ch.code },
                uri = uri.toString(), name = node.name, mime = node.mime, size = node.size,
                dateMs = node.modified, modifiedMs = node.modified, width = 0, height = 0, durationMs = 0,
                bucketId = folder.first, bucketName = folder.second, path = "", relativePath = folder.second + "/",
            )
        }
    }

    override fun watch(onChange: () -> Unit): () -> Unit = {}
}
