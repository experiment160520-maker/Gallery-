package app.aurora.gallery.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.aurora.gallery.core.*
import app.aurora.gallery.security.SecurityStore
import coil3.ImageLoader
import coil3.gif.AnimatedImageDecoder
import coil3.memory.MemoryCache
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** Everything derived from the library, computed off the main thread. */
data class Library(
    val loading: Boolean = true,
    val all: List<MediaItem> = emptyList(),
    /** Visible items in the chosen order (hidden albums removed). */
    val items: List<MediaItem> = emptyList(),
    val ids: List<Long> = emptyList(),
    val rows: List<Row> = emptyList(),
    val albums: List<Album> = emptyList(),
    val hidden: List<Album> = emptyList(),
)

private data class ViewSettings(
    val sort: SortBy, val ascending: Boolean, val group: GroupBy,
    val hidden: Set<String>, val showHidden: Boolean, val covers: Map<String, Long>,
)

/**
 * One unlocked profile. It is created after a PIN check and destroyed on lock; its media list,
 * image cache and settings are never shared with another profile.
 */
class Session(
    context: Context,
    val profile: Profile,
    private val source: MediaSource,
    val prefs: Prefs,
) {
    val primary = profile == Profile.PRIMARY
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val imageLoader: ImageLoader = ImageLoader.Builder(context)
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.25).build() }
        // No disk cache: thumbnails of private pictures are never written to storage by this app.
        .diskCache(null)
        .components {
            add(ThumbFetcher.Factory(context.contentResolver))
            add(ThumbKeyer())
            add(AnimatedImageDecoder.Factory())
        }
        .build()

    private val raw = MutableStateFlow<List<MediaItem>?>(null)
    private val view = MutableStateFlow(settings())
    private val _library = MutableStateFlow(Library())
    val library: StateFlow<Library> = _library
    private var loadJob: Job? = null
    private var stopWatching: () -> Unit = {}

    var selected by mutableStateOf<Set<Long>>(emptySet())

    init {
        scope.launch {
            combine(raw.filterNotNull(), view) { all, v -> all to v }.collectLatest { (all, v) ->
                _library.value = build(all, v)
            }
        }
        reload()
    }

    private fun settings() = ViewSettings(
        prefs.sortBy.value, prefs.ascending.value, prefs.groupBy.value,
        prefs.hiddenAlbums.value, prefs.showHidden.value, prefs.coverMap(),
    )

    /** Call after a sort, group or hidden-album setting changes. */
    fun refreshView() {
        view.value = settings()
    }

    private fun build(all: List<MediaItem>, v: ViewSettings): Library {
        val visible = if (v.showHidden) all else all.filter { it.bucketId !in v.hidden }
        val sorted = MediaQueries.sort(visible, v.sort, v.ascending)
        return Library(
            loading = false,
            all = all,
            items = sorted,
            ids = sorted.map { it.id },
            rows = MediaQueries.rows(sorted, v.sort, v.group),
            albums = MediaQueries.albums(visible, v.covers),
            hidden = MediaQueries.albums(all.filter { it.bucketId in v.hidden }, v.covers),
        )
    }

    /** Called again when permissions change or bulk work finishes. */
    fun reload() {
        // A job that finishes after the profile was locked must not wake it up again.
        if (!scope.isActive) return
        stopWatching()
        stopWatching = source.watch { if (!OpsCenter.running) load() }
        load()
    }

    private fun load() {
        loadJob?.cancel()
        loadJob = scope.launch(Dispatchers.IO) {
            runCatching {
                // The quick first page is only wanted when nothing is on screen yet.
                source.load(quickFirst = raw.value == null) { list ->
                    ensureActive()
                    raw.value = list
                }
            }.onFailure { if (raw.value == null) raw.value = emptyList() }
        }
    }

    fun selectedItems(): List<MediaItem> = selected.let { s -> library.value.all.filter { it.id in s } }

    fun close() {
        stopWatching()
        scope.cancel()
        selected = emptySet()
        imageLoader.memoryCache?.clear()
        imageLoader.shutdown()
        raw.value = null
        _library.value = Library()
    }

    companion object {
        /** The only place a profile is turned into data access. */
        fun open(context: Context, profile: Profile, security: SecurityStore): Session = when (profile) {
            Profile.PRIMARY -> Session(context, profile, MediaStoreSource(context), Prefs(context, "primary"))
            Profile.DECOY -> Session(context, profile, FolderSource(context, security.decoyFolder!!), Prefs(context, "decoy"))
        }
    }
}
