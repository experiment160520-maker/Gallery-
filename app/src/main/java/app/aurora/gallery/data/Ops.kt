package app.aurora.gallery.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import android.os.storage.StorageManager
import android.provider.MediaStore
import app.aurora.gallery.core.FileEngine
import app.aurora.gallery.core.MediaItem
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/** True when the user has granted "All files access". */
val hasAllFiles: Boolean get() = Environment.isExternalStorageManager()

fun storageRoots(context: Context): List<File> =
    context.getSystemService(StorageManager::class.java).storageVolumes.mapNotNull { it.directory }

fun fileEngine(context: Context) = FileEngine(storageRoots(context))

/** Runs one bulk file job at a time, surviving screen changes and app lock. */
object OpsCenter {
    data class Status(
        val title: String = "",
        val done: Int = 0,
        val total: Int = 0,
        val current: String = "",
        val finished: String? = null,
        val problems: List<String> = emptyList(),
    )

    val status = MutableStateFlow<Status?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    @Volatile
    var running = false
        private set

    @Volatile
    private var cancelRequested = false

    fun cancel() {
        cancelRequested = true
    }

    fun dismiss() {
        if (!running) status.value = null
    }

    /**
     * [work] receives a cancel check and a progress callback. Returns false if another job is running.
     */
    @Synchronized
    fun run(
        context: Context,
        title: String,
        onDone: () -> Unit = {},
        work: suspend (cancelled: () -> Boolean, progress: (Int, Int, String) -> Unit) -> Pair<String, List<String>>,
    ): Boolean {
        if (running) return false
        running = true
        cancelRequested = false
        val app = context.applicationContext
        status.value = Status(title)
        runCatching { app.startForegroundService(Intent(app, OpsService::class.java)) }
        job = scope.launch {
            val wake = app.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aurora:files")
            var last = 0L
            try {
                wake.acquire(6 * 3600 * 1000L)
                val (summary, problems) = work({ cancelRequested }) { done, total, name ->
                    val now = System.currentTimeMillis()
                    // Limit screen updates so progress reporting never slows the work down.
                    if (now - last > 100 || done == total) {
                        last = now
                        status.value = Status(title, done, total, name)
                    }
                }
                status.value = Status(title, finished = summary, problems = problems.take(100))
            } catch (e: Exception) {
                status.value = Status(title, finished = "Stopped: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                if (wake.isHeld) wake.release()
                running = false
                OpsService.active?.stopSelf()
                withContext(Dispatchers.Main) { onDone() }
            }
        }
        return true
    }
}

/** Keeps the process alive during long jobs. The notification never shows file names. */
class OpsService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        active = null
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("files", "File operations", NotificationManager.IMPORTANCE_LOW))
        val notification = Notification.Builder(this, "files")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Working on your files")
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setOngoing(true)
            .build()
        startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        active = this
        if (!OpsCenter.running) stopSelf()
        return START_NOT_STICKY
    }

    companion object {
        @Volatile
        var active: OpsService? = null
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        OpsCenter.cancel()
        stopSelf()
    }
}

private fun summary(verb: String, report: FileEngine.Report): Pair<String, List<String>> {
    val parts = mutableListOf("$verb ${report.succeeded}")
    if (report.skipped > 0) parts += "${report.skipped} already there"
    if (report.failures.isNotEmpty()) parts += "${report.failures.size} not changed"
    if (report.cancelled) parts += "stopped by you"
    return parts.joinToString(" · ") to report.failures.map { "${File(it.first).name}: ${it.second}" }
}

/**
 * The exact bytes of a library item. Without this, Android hands out a copy with the location
 * data removed, which would silently lose it in a vault import or a copy.
 */
fun openOriginal(context: Context, item: MediaItem): java.io.InputStream {
    if (item.path.isNotEmpty() && hasAllFiles) return File(item.path).inputStream()
    var uri = Uri.parse(item.uri)
    val allowed = context.checkSelfPermission(android.Manifest.permission.ACCESS_MEDIA_LOCATION) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED
    if (allowed && uri.authority == MediaStore.AUTHORITY) uri = MediaStore.setRequireOriginal(uri)
    return context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("Cannot read the file")
}

/** Tells the media library about changed paths, in chunks. */
fun rescan(context: Context, paths: List<String>) {
    paths.chunked(500).forEach { MediaScannerConnection.scanFile(context, it.toTypedArray(), null, null) }
}

/** Direct file operations (All files access). */
object FileJobs {
    fun transfer(context: Context, files: List<File>, destination: File, move: Boolean, onDone: () -> Unit) =
        OpsCenter.run(context, if (move) "Moving" else "Copying", onDone) { cancelled, progress ->
            val report = fileEngine(context).transfer(files, destination, move, cancelled) { progress(it.done, it.total, it.name) }
            rescan(context, report.changedPaths)
            summary(if (move) "Moved" else "Copied", report)
        }

    fun trash(context: Context, files: List<File>, onDone: () -> Unit) =
        OpsCenter.run(context, "Moving to Trash", onDone) { cancelled, progress ->
            val report = fileEngine(context).trash(files, cancelled) { progress(it.done, it.total, it.name) }
            rescan(context, report.changedPaths)
            summary("Moved to Trash:", report)
        }

    fun restore(context: Context, entries: List<FileEngine.TrashEntry>, onDone: () -> Unit) =
        OpsCenter.run(context, "Restoring", onDone) { _, progress ->
            val report = fileEngine(context).restore(entries) { progress(it.done, it.total, it.name) }
            rescan(context, report.changedPaths)
            summary("Restored", report)
        }

    fun purge(context: Context, entries: List<FileEngine.TrashEntry>, onDone: () -> Unit) =
        OpsCenter.run(context, "Deleting forever", onDone) { _, progress ->
            summary("Deleted forever:", fileEngine(context).purge(entries) { progress(it.done, it.total, it.name) })
        }
}

/** Fallback without All files access: standard MediaStore calls, after the system has asked the user. */
object MediaJobs {
    /** The system dialog cannot accept an unlimited list, so requests are made in batches. */
    const val BATCH = 2000

    fun copy(context: Context, items: List<MediaItem>, relativePath: String, onDone: () -> Unit) =
        OpsCenter.run(context, "Copying", onDone) { cancelled, progress ->
            val problems = mutableListOf<String>()
            var ok = 0
            for ((i, item) in items.withIndex()) {
                if (cancelled()) break
                progress(i, items.size, item.name)
                runCatching {
                    insertCopy(context, item.name, item.mime, relativePath, item.dateMs) { out ->
                        openOriginal(context, item).use { it.copyTo(out, 1 shl 20) }
                    }
                }.onSuccess { ok++ }.onFailure { problems += "${item.name}: ${it.message}" }
            }
            "Copied $ok" to problems
        }

    /** Creates a new library entry. It stays invisible until fully written and is removed on failure. */
    fun insertCopy(
        context: Context, name: String, mime: String, relativePath: String, dateMs: Long,
        write: (java.io.OutputStream) -> Unit,
    ): Uri {
        val video = mime.startsWith("video/")
        val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.DATE_TAKEN, dateMs)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(collection, values) ?: throw java.io.IOException("Could not create the file")
        try {
            resolver.openOutputStream(uri)!!.use(write)
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Throwable) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }

    /** Move or rename after write access has been granted by the user. */
    fun update(context: Context, uris: List<Uri>, column: String, value: String): Int = uris.count { uri ->
        runCatching { context.contentResolver.update(uri, ContentValues().apply { put(column, value) }, null, null) > 0 }
            .getOrDefault(false)
    }

    /** Destination folders must be inside the standard media folders in this mode. */
    fun isAllowedRelativePath(path: String) = listOf("Pictures/", "DCIM/", "Movies/", "Download/").any { path.startsWith(it) }
}
