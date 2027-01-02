package app.aurora.gallery.data

import android.content.Context
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import app.aurora.gallery.core.GroupBy
import app.aurora.gallery.core.Organize
import app.aurora.gallery.core.SortBy

/**
 * Settings for one profile, readable directly by Compose. The primary and decoy profiles each use a
 * separate file, so favorites, history and hidden albums can never cross over.
 */
class Prefs(context: Context, name: String) {
    private val store = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    inner class Value<T>(private val state: MutableState<T>, private val save: (T) -> Unit) {
        var value: T
            get() = state.value
            set(v) {
                state.value = v
                save(v)
            }
    }

    private fun bool(key: String, default: Boolean) =
        Value(mutableStateOf(store.getBoolean(key, default))) { store.edit().putBoolean(key, it).apply() }

    private fun int(key: String, default: Int) =
        Value(mutableStateOf(store.getInt(key, default))) { store.edit().putInt(key, it).apply() }

    private fun string(key: String, default: String) =
        Value(mutableStateOf(store.getString(key, default) ?: default)) { store.edit().putString(key, it).apply() }

    private fun set(key: String) =
        Value(mutableStateOf(store.getStringSet(key, emptySet())!!.toSet())) { store.edit().putStringSet(key, it).apply() }

    private inline fun <reified E : Enum<E>> enum(key: String, default: E): Value<E> =
        Value(mutableStateOf(enumValues<E>().firstOrNull { it.name == store.getString(key, null) } ?: default)) {
            store.edit().putString(key, it.name).apply()
        }

    // Appearance
    val theme = string("theme", "aurora")
    val mode = int("mode", 2) // 0 follow system, 1 light, 2 dark
    val accent = int("accent", 0)
    val layout = string("layout", "classic")
    val motion = int("motion", 2) // 0 off, 1 gentle, 2 full
    val columns = int("columns", 3)
    val listView = bool("listView", false)

    // Gallery
    val sortBy = enum("sortBy", SortBy.DATE)
    val ascending = bool("ascending", false)
    val groupBy = enum("groupBy", GroupBy.DAY)
    val albumSort = int("albumSort", 0)
    val favorites = set("favorites")
    val hiddenAlbums = set("hidden")
    val showHidden = bool("showHidden", false)
    val covers = set("covers") // "bucketId=mediaId"

    val tags = set("tags") // "mediaId<TAB>tag"
    val groups = set("groups") // "bucketId<TAB>group"
    val lockedAlbums = set("locked")

    // Privacy
    val blockScreenshots = bool("blockScreenshots", true)
    val showMetadata = bool("showMetadata", true)
    val showLocation = bool("showLocation", false)
    val stripOnShare = bool("stripOnShare", false)
    val keepViewHistory = bool("viewHistory", false)
    val keepSearchHistory = bool("searchHistory", false)
    val keepVideoPosition = bool("videoPosition", false)
    val lockAfterSeconds = int("lockAfter", 0)
    val confirmWithBiometric = bool("confirmBio", false)
    val allowPip = bool("allowPip", true)

    // Video
    val videoSpeed = int("speed", 100)
    val videoRepeat = bool("repeat", false)
    val holdSpeed = int("holdSpeed", 200)
    val autoNext = bool("autoNext", false)
    val seekSeconds = int("seek", 10)

    // Slideshow
    val slideSeconds = int("slideSeconds", 4)
    val slideEffect = int("slideEffect", 0)

    val viewHistory = string("history", "")
    val searchHistory = string("searches", "")
    private val positions = context.getSharedPreferences("$name.positions", Context.MODE_PRIVATE)

    fun toggleFavorite(id: Long) {
        val key = id.toString()
        favorites.value = if (key in favorites.value) favorites.value - key else favorites.value + key
    }

    fun setFavorite(ids: Collection<Long>, on: Boolean) {
        val keys = ids.map { it.toString() }.toSet()
        favorites.value = if (on) favorites.value + keys else favorites.value - keys
    }

    fun favoriteIds(): Set<Long> = favorites.value.mapNotNullTo(HashSet()) { it.toLongOrNull() }

    fun coverMap(): Map<String, Long> = covers.value.mapNotNull {
        val at = it.lastIndexOf('=')
        val id = it.substring(at + 1).toLongOrNull()
        if (at > 0 && id != null) it.substring(0, at) to id else null
    }.toMap()

    fun setCover(bucket: String, id: Long) {
        covers.value = covers.value.filterNot { it.startsWith("$bucket=") }.toSet() + "$bucket=$id"
    }

    fun tagMap(): Map<Long, Set<String>> =
        Organize.byKey(tags.value).mapNotNull { (key, labels) -> key.toLongOrNull()?.let { it to labels } }.toMap()

    fun tag(ids: Collection<Long>, label: String, on: Boolean) {
        val entries = ids.map { Organize.entry(it.toString(), label) }.toSet()
        tags.value = if (on) tags.value + entries else tags.value - entries
    }

    fun groupOf(bucket: String): String? = Organize.byKey(groups.value)[bucket]?.firstOrNull()

    fun setGroup(bucket: String, group: String?) {
        val others = groups.value.filterNot { it.startsWith("$bucket\t") }.toSet()
        groups.value = if (group == null) others else others + Organize.entry(bucket, group)
    }

    fun recordView(id: Long) {
        if (!keepViewHistory.value) return
        val ids = listOf(id.toString()) + viewHistory.value.split(',').filter { it.isNotEmpty() && it != id.toString() }
        viewHistory.value = ids.take(200).joinToString(",")
    }

    fun recordSearch(text: String) {
        if (!keepSearchHistory.value || text.isBlank()) return
        searchHistory.value = (listOf(text.trim()) + searches().filter { it != text.trim() }).take(10).joinToString("\n")
    }

    fun searches() = searchHistory.value.split('\n').filter { it.isNotBlank() }
    fun history() = viewHistory.value.split(',').mapNotNull { it.toLongOrNull() }

    fun position(id: Long): Long = if (keepVideoPosition.value) positions.getLong(id.toString(), 0) else 0
    fun savePosition(id: Long, ms: Long) {
        if (keepVideoPosition.value) positions.edit().putLong(id.toString(), ms).apply()
    }

    fun clearHistory() {
        viewHistory.value = ""
        searchHistory.value = ""
        positions.edit().clear().apply()
    }
}
