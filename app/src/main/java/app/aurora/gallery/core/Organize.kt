package app.aurora.gallery.core

/** Pure rules for tags, album groups and batch renaming. */
object Organize {
    private val BANNED = charArrayOf('\t', '\n', '\r', '/', '\u0000')

    /** A tag or group name as it will be stored, or null if there is nothing usable. */
    fun cleanLabel(text: String): String? =
        text.filter { it !in BANNED }.trim().take(40).ifEmpty { null }

    /** Stored entries are "key<TAB>label". */
    fun entry(key: String, label: String) = "$key\t$label"

    fun byKey(entries: Set<String>): Map<String, Set<String>> {
        val out = HashMap<String, MutableSet<String>>()
        for (e in entries) {
            val at = e.indexOf('\t')
            if (at > 0) out.getOrPut(e.substring(0, at)) { sortedSetOf() }.add(e.substring(at + 1))
        }
        return out
    }

    fun labels(entries: Set<String>): List<String> =
        entries.mapNotNull { e -> e.substringAfter('\t', "").ifEmpty { null } }.distinct().sortedBy { it.lowercase() }

    /**
     * New names for a batch rename: "Trip_001.jpg", "Trip_002.mp4"… Each file keeps its own
     * extension. Returns null if the base name cannot be used.
     */
    fun batchNames(base: String, start: Int, names: List<String>): List<String>? {
        val clean = base.trim()
        if (clean.isEmpty() || clean.startsWith(".") || clean.any { it in BANNED } || start < 0) return null
        val digits = maxOf(3, (start + names.size - 1).toString().length)
        return names.mapIndexed { i, old ->
            val extension = old.substringAfterLast('.', "")
            val number = (start + i).toString().padStart(digits, '0')
            if (extension.isEmpty()) "${clean}_$number" else "${clean}_$number.$extension"
        }
    }
}
