package app.aurora.gallery

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.aurora.gallery.core.*
import app.aurora.gallery.data.*
import app.aurora.gallery.security.SecurityStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

internal val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

internal fun shell(command: String): String =
    ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command))
        .use { String(it.readBytes()) }

/** PIN security using the real Android Keystore. */
@RunWith(AndroidJUnit4::class)
class SecurityDeviceTest {
    private lateinit var store: SecurityStore
    private val folder = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3APictures%2FDecoy")

    @Before
    fun fresh() {
        context.getSharedPreferences("security_test", 0).edit().clear().commit()
        store = SecurityStore(context, "security_test")
    }

    private fun profile(pin: String) = (store.unlock(pin) as? SecurityStore.Attempt.Success)?.profile

    @Test
    fun twoPinsOpenTwoProfiles() {
        store.createPrimary("246810")
        assertNull(store.setDecoy("135790", folder))
        assertEquals(Profile.PRIMARY, profile("246810"))
        assertEquals(Profile.DECOY, profile("135790"))
        assertTrue(store.unlock("000000") is SecurityStore.Attempt.Wrong)
    }

    @Test
    fun pinsCannotMatch() {
        store.createPrimary("246810")
        assertNotNull(store.setDecoy("246810", folder))
        assertNull(store.setDecoy("135790", folder))
        assertNotNull(store.changePrimary("246810", "135790"))
        assertNull(store.changePrimary("246810", "999999"))
        assertEquals(Profile.PRIMARY, profile("999999"))
    }

    @Test
    fun pinsAreNotStoredAndAttemptsAreLimited() {
        store.createPrimary("246810")
        store.setDecoy("135790", folder)
        val stored = context.getSharedPreferences("security_test", 0).all.values.joinToString()
        assertFalse(stored.contains("246810"))
        assertFalse(stored.contains("135790"))
        repeat(5) { store.unlock("000000") }
        assertTrue(store.unlock("246810") is SecurityStore.Attempt.Wait)
        // A new instance, as after an app restart, still waits.
        assertTrue(SecurityStore(context, "security_test").waitMs() > 0)
    }

    @Test
    fun decoyPinDoesNotResetTheGuessCounter() {
        store.createPrimary("246810")
        store.setDecoy("135790", folder)
        repeat(4) { store.unlock("000000") }
        assertEquals(Profile.DECOY, profile("135790"))
        store.unlock("000000")
        assertTrue(store.waitMs() > 0)
    }

    @Test
    fun vaultKeyNeedsTheMainPinAndSurvivesRecovery() {
        val code = store.createPrimary("246810")
        store.setDecoy("135790", folder)
        val key = store.vaultKey("246810").first!!
        assertNull(store.vaultKey("135790").first)
        assertTrue(store.recover(code, "112233") is SecurityStore.Attempt.Success)
        assertArrayEquals(key, store.vaultKey("112233").first)
    }
}

@RunWith(AndroidJUnit4::class)
class VaultDeviceTest {
    @Test
    fun importVerifyRestoreDelete() = runBlocking {
        val data = VaultCrypto.randomBytes(3 * 1024 * 1024 + 17)
        val uri = MediaJobs.insertCopy(context, "vault_source.jpg", "image/jpeg", "Pictures/VaultTest/", 1000) { it.write(data) }
        val item = MediaItem(1, uri.toString(), "vault_source.jpg", "image/jpeg", data.size.toLong(), 1000, 1000, 1, 1, 0, "t", "t", "", "Pictures/VaultTest/")
        val dir = File(context.cacheDir, "vault_test").apply { deleteRecursively() }
        val key = VaultCrypto.randomBytes(32)
        val vault = Vault(context, key, dir)
        vault.import(item)
        val entry = vault.list().single()
        assertArrayEquals(data, vault.bytes(entry))
        // The original is untouched and nothing readable is stored.
        assertArrayEquals(data, context.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
        assertTrue(dir.listFiles()!!.none { String(it.readBytes(), Charsets.ISO_8859_1).contains("vault_source") })
        // A wrong key sees nothing.
        assertTrue(Vault(context, VaultCrypto.randomBytes(32), dir).list().isEmpty())
        vault.restore(entry)
        vault.delete(entry)
        assertTrue(vault.list().isEmpty())
        // An interrupted import leaves only a .part file, which is cleared on the next unlock.
        File(dir, "half.enc.part").writeText("x")
        Vault(context, key, dir)
        assertFalse(File(dir, "half.enc.part").exists())
        context.contentResolver.delete(uri, null, null)
        Unit
    }
}

/** Real shared storage on the device, with timing. */
@RunWith(AndroidJUnit4::class)
class FileOpsDeviceTest {
    @Test
    fun moveCopyTrashRestoreManyFiles() {
        shell("appops set ${context.packageName} MANAGE_EXTERNAL_STORAGE allow")
        Thread.sleep(1000)
        assertTrue(Environment.isExternalStorageManager())
        val root = File(Environment.getExternalStorageDirectory(), "AuroraTest").apply { deleteRecursively() }
        val source = File(root, "source").apply { mkdirs() }
        val target = File(root, "target").apply { mkdirs() }
        val count = 3000
        val files = (1..count).map { File(source, "file$it.jpg").apply { writeText("content $it") } }
        val engine = fileEngine(context)

        fun <T> timed(label: String, block: () -> T): T {
            val start = System.nanoTime()
            val result = block()
            Log.i("AURORA_PERF", "$label $count files: ${(System.nanoTime() - start) / 1_000_000} ms")
            return result
        }
        assertEquals(count, timed("move") { engine.transfer(files, target, move = true) }.succeeded)
        assertEquals(count, target.list()!!.size)
        assertEquals(count, timed("copy") { engine.transfer(target.listFiles()!!.toList(), source, move = false) }.succeeded)
        assertEquals(count, timed("trash") { engine.trash(target.listFiles()!!.toList()) }.succeeded)
        val entries = engine.listTrash().filter { it.original.startsWith(target.path) }
        assertEquals(count, entries.size)
        assertEquals(count, timed("restore") { engine.restore(entries) }.succeeded)
        assertEquals("content 7", File(target, "file7.jpg").readText())
        assertEquals(count, timed("trash-again") { engine.trash(target.listFiles()!!.toList()) }.succeeded)
        engine.purge(engine.listTrash().filter { it.original.startsWith(root.path) })
        root.deleteRecursively()
    }

    @Test
    fun loadLargeLibraryFromMediaStore() = runBlocking {
        val resolver = context.contentResolver
        val values = Array(2000) { i ->
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "bulk$i.jpg")
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Bulk/")
                // Same as the app: a pending row cannot be touched by the media scanner while it is written.
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val uris = values.map { resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, it)!! }
        val published = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        uris.forEach { uri ->
            resolver.openOutputStream(uri)!!.use { it.write(1) }
            assertEquals("could not publish $uri", 1, resolver.update(uri, published, null, null))
        }
        // The app must list exactly what Android itself calls a photo or video. The emulator now and
        // then files one of these tiny test rows as something else, so log any such row.
        val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        resolver.query(
            files, arrayOf("_display_name", "media_type", "mime_type", "_size"),
            "relative_path = 'Pictures/Bulk/' AND media_type != 1", null, null,
        )?.use { c ->
            while (c.moveToNext()) Log.w("AURORA_PERF", "not a photo to Android: ${c.getString(0)} type=${c.getInt(1)} mime=${c.getString(2)} size=${c.getLong(3)}")
        }
        val expected = resolver.query(files, arrayOf("_id"), "media_type IN (1,3)", null, null)!!.use { it.count }
        var listed = emptyList<MediaItem>()
        val start = System.nanoTime()
        MediaStoreSource(context).load(false) { listed = it }
        val found = listed.size
        Log.i("AURORA_PERF", "MediaStore load of $found items: ${(System.nanoTime() - start) / 1_000_000} ms")
        assertEquals(expected, found)
        assertTrue("only $found of 2000 listed", found >= 1990)

        // A refresh after deleting must shrink the list in a library larger than one page.
        val session = Session(context, Profile.PRIMARY, MediaStoreSource(context), Prefs(context, "reload_test"))
        fun await(size: Int) {
            val end = System.currentTimeMillis() + 20_000
            while (session.library.value.all.size != size && System.currentTimeMillis() < end) Thread.sleep(100)
            assertEquals(size, session.library.value.all.size)
        }
        await(found)
        // Only rows this test still owns: the emulator can re-file one under no owner.
        val ours = uris.map { android.content.ContentUris.parseId(it) }.toSet()
        val gone = listed.filter { it.id in ours }.take(100)
        assertEquals(100, gone.size)
        gone.forEach { resolver.delete(Uri.parse(it.uri), null, null) }
        session.reload()
        await(found - 100)
        session.close()
        uris.forEach { runCatching { resolver.delete(it, null, null) } }
    }
}

@RunWith(AndroidJUnit4::class)
class ThumbnailDeviceTest {
    private fun item(uri: Uri, mime: String, width: Int, height: Int) = MediaItem(
        id = 1, uri = uri.toString(), name = "thumb", mime = mime, size = 1, dateMs = 0, modifiedMs = 0,
        width = width, height = height, durationMs = 0, bucketId = "t", bucketName = "t", path = "", relativePath = "",
    )

    @Test
    fun thumbnailsAreAsSharpAsTheTile() = runBlocking {
        shell("pm grant ${context.packageName} android.permission.READ_MEDIA_IMAGES")
        shell("pm grant ${context.packageName} android.permission.READ_MEDIA_VIDEO")
        val photo = MediaJobs.insertCopy(context, "sharp.jpg", "image/jpeg", "Pictures/Sharp/", System.currentTimeMillis()) {
            android.graphics.Bitmap.createBitmap(3000, 4000, android.graphics.Bitmap.Config.ARGB_8888)
                .compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it)
        }
        val video = MediaJobs.insertCopy(context, "sharp.mp4", "video/mp4", "Movies/Sharp/", System.currentTimeMillis()) { out ->
            InstrumentationRegistry.getInstrumentation().context.assets.open("sample_clip.mp4").use { it.copyTo(out) }
        }
        try {
            for (px in listOf(384, 720)) {
                val bitmap = loadThumbnail(context.contentResolver, item(photo, "image/jpeg", 3000, 4000), px)
                assertTrue("${bitmap.width}x${bitmap.height} for a $px tile", minOf(bitmap.width, bitmap.height) >= px * 3 / 4)
            }
            assertTrue(loadThumbnail(context.contentResolver, item(video, "video/mp4", 0, 0), 384).width > 0)
        } finally {
            context.contentResolver.delete(photo, null, null)
            context.contentResolver.delete(video, null, null)
        }
    }
}
