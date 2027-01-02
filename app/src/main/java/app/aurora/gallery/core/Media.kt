package app.aurora.gallery.core

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** One photo or video. [uri] is a content URI as text; [path] is empty when unknown (decoy folder). */
data class MediaItem(
    val id: Long,
    val uri: String,
    val name: String,
    val mime: String,
    val size: Long,
    val dateMs: Long,
    val modifiedMs: Long,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val bucketId: String,
    val bucketName: String,
    val path: String,
    val relativePath: String,
) {
    val isVideo get() = mime.startsWith("video/")
    val isGif get() = mime == "image/gif"
}

data class Album(val id: String, val name: String, val count: Int, val size: Long, val cover: MediaItem, val newest: Long, val relativePath: String)

enum class SortBy(val label: String) { DATE("Date taken"), MODIFIED("Date changed"), NAME("Name"), SIZE("Size") }
enum class GroupBy(val label: String) { DAY("Day"), MONTH("Month"), YEAR("Year"), NONE("No groups") }

enum class Filter(val label: String) {
    ALL("All"), PHOTOS("Photos"), VIDEOS("Videos"), FAVORITES("Favorites"), RECENT("Recently added"),
    LARGE("Large files"), SCREENSHOTS("Screenshots"), CAMERA("Camera"), DOWNLOADS("Downloads"), GIFS("GIFs"),
}

/** A row in the timeline: either a date header or an item. */
sealed interface Row {
    data class Header(val title: String, val ids: LongArray) : Row
    data class Cell(val item: MediaItem, val index: Int) : Row
}

object MediaQueries {
    const val LARGE_BYTES = 50L * 1024 * 1024
    private const val RECENT_MS = 30L * 24 * 3600 * 1000

    fun matches(item: MediaItem, filter: Filter, favorites: Set<Long>, now: Long): Boolean = when (filter) {
        Filter.ALL -> true
        Filter.PHOTOS -> !item.isVideo
        Filter.VIDEOS -> item.isVideo
        Filter.FAVORITES -> item.id in favorites
        Filter.RECENT -> now - item.modifiedMs <= RECENT_MS
        Filter.LARGE -> item.size >= LARGE_BYTES
        Filter.SCREENSHOTS -> item.bucketName.contains("screenshot", true) || item.name.startsWith("screenshot", true)
        Filter.CAMERA -> item.relativePath.startsWith("DCIM/", true)
        Filter.DOWNLOADS -> item.relativePath.startsWith("Download", true)
        Filter.GIFS -> item.isGif
    }

    /** Every word must appear in the name, folder, type or date (for example "march 2026 video"). */
    fun search(
        items: List<MediaItem>, query: String, filter: Filter, favorites: Set<Long>, now: Long,
        zone: TimeZone = TimeZone.getDefault(),
        tags: Map<Long, Set<String>> = emptyMap(),
        /** Words found inside a picture, lower case. */
        text: Map<Long, String> = emptyMap(),
    ): List<MediaItem> {
        val words = query.lowercase(Locale.ROOT).split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return if (filter == Filter.ALL) items else items.filter { matches(it, filter, favorites, now) }
        val format = SimpleDateFormat("d MMMM yyyy yyyy-MM-dd EEEE", Locale.ENGLISH).apply { timeZone = zone }
        val dates = HashMap<Long, String>()
        return items.filter { item ->
            if (!matches(item, filter, favorites, now)) return@filter false
            val date = dates.getOrPut(item.dateMs / 3_600_000) { format.format(Date(item.dateMs)).lowercase(Locale.ROOT) }
            words.all { w ->
                item.name.lowercase(Locale.ROOT).contains(w) ||
                    item.bucketName.lowercase(Locale.ROOT).contains(w) ||
                    item.relativePath.lowercase(Locale.ROOT).contains(w) ||
                    item.mime.contains(w) || date.contains(w) ||
                    tags[item.id]?.any { it.lowercase(Locale.ROOT).contains(w) } == true ||
                    text[item.id]?.contains(w) == true
            }
        }
    }

    fun sort(items: List<MediaItem>, by: SortBy, ascending: Boolean): List<MediaItem> {
        val comparator: Comparator<MediaItem> = when (by) {
            SortBy.DATE -> compareBy { it.dateMs }
            SortBy.MODIFIED -> compareBy { it.modifiedMs }
            SortBy.NAME -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            SortBy.SIZE -> compareBy { it.size }
        }
        return items.sortedWith(if (ascending) comparator else comparator.reversed())
    }

    /** Builds timeline rows from an already sorted list. */
    fun rows(sorted: List<MediaItem>, by: SortBy, group: GroupBy, zone: TimeZone = TimeZone.getDefault()): List<Row> {
        val dated = group != GroupBy.NONE && (by == SortBy.DATE || by == SortBy.MODIFIED)
        if (!dated) return sorted.mapIndexed { i, item -> Row.Cell(item, i) }
        val pattern = when (group) {
            GroupBy.DAY -> "EEEE, d MMMM yyyy"
            GroupBy.MONTH -> "MMMM yyyy"
            else -> "yyyy"
        }
        val format = SimpleDateFormat(pattern, Locale.getDefault()).apply { timeZone = zone }
        val calendar = Calendar.getInstance(zone)
        fun key(ms: Long): Int {
            calendar.timeInMillis = ms
            val year = calendar.get(Calendar.YEAR)
            return when (group) {
                GroupBy.DAY -> year * 1000 + calendar.get(Calendar.DAY_OF_YEAR)
                GroupBy.MONTH -> year * 1000 + calendar.get(Calendar.MONTH)
                else -> year
            }
        }
        fun time(item: MediaItem) = if (by == SortBy.DATE) item.dateMs else item.modifiedMs
        val out = ArrayList<Row>(sorted.size + 256)
        var start = 0
        while (start < sorted.size) {
            val k = key(time(sorted[start]))
            var end = start + 1
            while (end < sorted.size && key(time(sorted[end])) == k) end++
            out.add(Row.Header(format.format(Date(time(sorted[start]))), LongArray(end - start) { sorted[start + it].id }))
            for (i in start until end) out.add(Row.Cell(sorted[i], i))
            start = end
        }
        return out
    }

    fun albums(items: List<MediaItem>, covers: Map<String, Long> = emptyMap()): List<Album> =
        items.groupBy { it.bucketId }.map { (id, list) ->
            val newest = list.maxBy { it.dateMs }
            val cover = covers[id]?.let { wanted -> list.firstOrNull { it.id == wanted } } ?: newest
            Album(id, newest.bucketName, list.size, list.sumOf { it.size }, cover, newest.dateMs, newest.relativePath)
        }
}

object Selection {
    /** Drag selection: everything between [anchor] and [current] is added or removed from [base]. */
    fun range(order: List<Long>, base: Set<Long>, anchor: Int, current: Int, select: Boolean): Set<Long> {
        if (anchor !in order.indices || current !in order.indices) return base
        val out = HashSet(base)
        for (i in minOf(anchor, current)..maxOf(anchor, current)) if (select) out.add(order[i]) else out.remove(order[i])
        return out
    }

    fun toggle(selected: Set<Long>, id: Long): Set<Long> = if (id in selected) selected - id else selected + id

    fun toggleGroup(selected: Set<Long>, ids: LongArray): Set<Long> {
        val all = ids.all { it in selected }
        val out = HashSet(selected)
        for (id in ids) if (all) out.remove(id) else out.add(id)
        return out
    }

    fun invert(all: List<Long>, selected: Set<Long>): Set<Long> = all.filterTo(HashSet()) { it !in selected }

    /** Fill the gap between the first and last selected items. */
    fun fillRange(order: List<Long>, selected: Set<Long>): Set<Long> {
        val first = order.indexOfFirst { it in selected }
        if (first < 0) return selected
        val last = order.indexOfLast { it in selected }
        return range(order, selected, first, last, true)
    }
}

object Duplicates {
    /**
     * Groups identical files. Cheap checks run first: same size, then a hash of the start,
     * then a full hash. [hash] returns null when a file cannot be read.
     */
    fun exact(
        items: List<MediaItem>,
        hash: (MediaItem, full: Boolean) -> String?,
        cancelled: () -> Boolean = { false },
        progress: (Int, Int) -> Unit = { _, _ -> },
    ): List<List<MediaItem>> {
        val candidates = items.filter { it.size > 0 }.groupBy { it.size }.values.filter { it.size > 1 }
        val total = candidates.sumOf { it.size }
        var done = 0
        val out = mutableListOf<List<MediaItem>>()
        for (sameSize in candidates) {
            if (cancelled()) break
            val quick = sameSize.groupBy { hash(it, false) }
            done += sameSize.size
            progress(done, total)
            for ((quickKey, group) in quick) {
                if (quickKey == null || group.size < 2) continue
                group.groupBy { hash(it, true) }.forEach { (key, same) -> if (key != null && same.size > 1) out.add(same) }
            }
        }
        return out.sortedByDescending { it.first().size * (it.size - 1) }
    }

    /** 64-bit difference hash from a 9x8 grid of brightness values. */
    fun differenceHash(gray: IntArray): Long {
        require(gray.size == 72)
        var bits = 0L
        for (y in 0 until 8) for (x in 0 until 8) {
            if (gray[y * 9 + x] > gray[y * 9 + x + 1]) bits = bits or (1L shl (y * 8 + x))
        }
        return bits
    }

    /**
     * Groups pictures whose hashes differ by at most [distance] bits (distance < 8). Two such hashes
     * share at least one whole byte, so only pictures sharing a byte are compared.
     */
    fun similar(hashes: List<Pair<Long, Long>>, distance: Int = 5): List<List<Long>> {
        require(distance < 8)
        val parent = IntArray(hashes.size) { it }
        fun find(a: Int): Int {
            var x = a
            while (parent[x] != x) {
                parent[x] = parent[parent[x]]
                x = parent[x]
            }
            return x
        }
        for (band in 0 until 8) {
            val buckets = HashMap<Long, MutableList<Int>>()
            hashes.forEachIndexed { i, (_, h) -> buckets.getOrPut((h ushr (band * 8)) and 0xff) { mutableListOf() }.add(i) }
            for (bucket in buckets.values) {
                // Cap each bucket so very plain pictures cannot make this quadratic.
                for (i in bucket.indices) for (j in i + 1 until minOf(bucket.size, i + 400)) {
                    val a = bucket[i]
                    val b = bucket[j]
                    if (java.lang.Long.bitCount(hashes[a].second xor hashes[b].second) <= distance) parent[find(a)] = find(b)
                }
            }
        }
        return hashes.indices.groupBy { find(it) }.values.filter { it.size > 1 }.map { g -> g.map { hashes[it].first } }
    }
}

/** Walks only the descendants of one folder. Used by the decoy gallery, which never sees anything else. */
object FolderWalker {
    data class Node(val id: String, val name: String, val mime: String, val size: Long, val modified: Long, val isDirectory: Boolean)

    fun walk(rootId: String, rootName: String, list: (String) -> List<Node>, limit: Int = 200_000): List<Pair<Node, Pair<String, String>>> {
        val out = ArrayList<Pair<Node, Pair<String, String>>>()
        val queue = ArrayDeque<Pair<String, String>>()
        val seen = HashSet<String>()
        queue.add(rootId to rootName)
        while (queue.isNotEmpty() && out.size < limit) {
            val (id, folderName) = queue.removeFirst()
            if (!seen.add(id)) continue
            for (node in list(id)) {
                if (node.name.startsWith(".")) continue
                if (node.isDirectory) queue.add(node.id to node.name)
                else if (node.mime.startsWith("image/") || node.mime.startsWith("video/")) out.add(node to (id to folderName))
            }
        }
        return out
    }
}

fun formatSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.1f MB".format(bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

fun formatDuration(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
