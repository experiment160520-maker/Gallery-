package app.aurora.gallery

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.aurora.gallery.core.LockPolicy
import app.aurora.gallery.core.MediaItem
import app.aurora.gallery.core.Profile
import app.aurora.gallery.data.Session
import app.aurora.gallery.data.Vault
import app.aurora.gallery.security.SecurityStore
import java.io.File

/** Screens stacked above the home screen. */
sealed interface Screen {
    data class Viewer(val items: List<MediaItem>, val start: Int) : Screen
    data class AlbumView(val bucketId: String, val name: String) : Screen
    data class Editor(val item: MediaItem) : Screen
    data object Search : Screen
    data object Videos : Screen
    data object Favorites : Screen
    data object Settings : Screen
    data object Appearance : Screen
    data object Privacy : Screen
    data object Security : Screen
    data object Decoy : Screen
    data object VaultHome : Screen
    data class Files(val start: File? = null) : Screen
    data object Trash : Screen
    data object Duplicates : Screen
    data object Storage : Screen
    data object Hidden : Screen
    data object Recent : Screen
    data class Group(val name: String) : Screen
}

/** Lock state and the unlocked session. It lives only in memory, so a killed app starts locked. */
class AppState(private val context: Context, val security: SecurityStore) {
    var session by mutableStateOf<Session?>(null)
        private set
    val screens = mutableStateListOf<Screen>()
    var vault by mutableStateOf<Vault?>(null)

    private var leftAt = 0L
    private var external = false

    fun unlock(profile: Profile) {
        lock()
        session = Session.open(context, profile, security)
    }

    fun lock() {
        screens.clear()
        vault?.close()
        vault = null
        session?.close()
        session = null
    }

    /** Lock and, if no lock is configured, reopen straight away. */
    fun lockNow() {
        lock()
        openIfUnlocked()
    }

    fun openIfUnlocked() {
        if (session == null && !security.appLock) unlock(Profile.PRIMARY)
    }

    fun push(screen: Screen) {
        if (screen !is Screen.Viewer && screen !is Screen.Editor) session?.selected = emptySet()
        screens.add(screen)
    }

    fun pop() {
        val top = screens.lastOrNull() ?: return
        if (top !is Screen.Viewer && top !is Screen.Editor) session?.selected = emptySet()
        screens.removeAt(screens.lastIndex)
    }

    /** Call before opening a system dialog, picker or another app on purpose. */
    fun expectExternal() {
        external = true
    }

    fun onBackground() {
        leftAt = SystemClock.elapsedRealtime()
        // The vault closes as soon as the app leaves the screen.
        if (!external) closeVault()
    }

    /** Leaving the app closes opened locked albums, unless the app itself opened a system screen. */
    fun relockAlbums() {
        if (external) return
        val current = session ?: return
        if (current.prefs.lockedAlbums.value.isEmpty()) return
        screens.clear()
        current.relockAlbums()
    }

    fun closeVault() {
        if (vault == null && screens.none { it is Screen.VaultHome }) return
        screens.removeAll { it is Screen.VaultHome || (it is Screen.Viewer && vault != null) }
        vault?.close()
        vault = null
    }

    fun onResumed() {
        if (leftAt == 0L) external = false
    }

    fun onForeground() {
        val wasExternal = external
        external = false
        if (leftAt == 0L) return
        val away = SystemClock.elapsedRealtime() - leftAt
        leftAt = 0
        val current = session ?: return
        val timeout = current.prefs.lockAfterSeconds.value * 1000L
        if (!security.appLock) return
        if (LockPolicy.shouldLock(away, timeout, wasExternal)) lock()
    }
}

class GalleryApp : Application() {
    lateinit var state: AppState
        private set

    override fun onCreate() {
        super.onCreate()
        state = AppState(this, SecurityStore(this))
        // Temporary share copies from earlier runs are removed.
        File(cacheDir, "share").deleteRecursively()
    }
}
