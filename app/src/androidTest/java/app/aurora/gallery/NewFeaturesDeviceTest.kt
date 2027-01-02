package app.aurora.gallery

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import app.aurora.gallery.core.*
import app.aurora.gallery.data.*
import app.aurora.gallery.extra.Disguise
import app.aurora.gallery.extra.PhotoWidget
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

@RunWith(AndroidJUnit4::class)
class NewFeaturesDeviceTest {
    @Before
    fun allow() {
        shell("pm grant ${context.packageName} android.permission.READ_MEDIA_IMAGES")
        shell("pm grant ${context.packageName} android.permission.READ_MEDIA_VIDEO")
    }

    private fun words(text: String) = Bitmap.createBitmap(1200, 500, Bitmap.Config.ARGB_8888).also { bitmap ->
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        canvas.drawText(text, 60f, 290f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 110f })
    }

    private fun insert(folder: String, name: String, text: String = "x"): Uri = runBlocking {
        MediaJobs.insertCopy(context, name, "image/jpeg", "Pictures/$folder/", System.currentTimeMillis()) {
            words(text).compress(Bitmap.CompressFormat.JPEG, 95, it)
        }
    }

    private fun item(uri: Uri) = MediaItem(
        id = android.content.ContentUris.parseId(uri), uri = uri.toString(), name = "words.jpg", mime = "image/jpeg", size = 1,
        dateMs = 0, modifiedMs = 1, width = 1200, height = 500, durationMs = 0, bucketId = "t", bucketName = "t",
        path = "", relativePath = "",
    )

    @Test
    fun textInsidePicturesIsReadAndStoredEncrypted() {
        val uri = insert("Words", "words.jpg", "HELLO AURORA 2027")
        try {
            TextIndex.delete(context)
            val (read, failed) = TextIndex.update(context, listOf(item(uri)), { false }) { _, _, _ -> }
            assertEquals(1 to 0, read to failed)
            val text = TextIndex.texts(context).values.single()
            assertTrue("read: $text", text.contains("aurora"))
            val stored = context.filesDir.resolve("textindex.bin").readBytes()
            assertFalse(String(stored, Charsets.ISO_8859_1).contains("aurora"))
            // A photo that no longer exists is forgotten.
            TextIndex.update(context, emptyList(), { false }) { _, _, _ -> }
            assertTrue(TextIndex.texts(context).isEmpty())
        } finally {
            TextIndex.delete(context)
            context.contentResolver.delete(uri, null, null)
        }
    }

    @Test
    fun savedGifDecodes() {
        val out = ByteArrayOutputStream()
        val gif = GifEncoder(out, 64, 48)
        gif.frame(IntArray(64 * 48) { Color.RED }, 100)
        gif.frame(IntArray(64 * 48) { Color.BLUE }, 100)
        gif.finish()
        val drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(out.toByteArray())))
        assertTrue(drawable is android.graphics.drawable.AnimatedImageDrawable)
        assertEquals(64, drawable.intrinsicWidth)
    }

    @Test
    fun lockedAlbumStaysOutOfTheLibraryUntilUnlocked() {
        val secret = insert("LockedOne", "secret.jpg")
        val open = insert("OpenOne", "open.jpg")
        val prefs = Prefs(context, "lock_test")
        var session: Session? = null
        try {
            val resolver = context.contentResolver
            val bucket = resolver.query(secret, arrayOf("bucket_id"), null, null, null)!!.use { it.moveToFirst(); it.getString(0) }
            prefs.lockedAlbums.value = setOf(bucket)
            val opened = Session(context, Profile.PRIMARY, MediaStoreSource(context), prefs)
            session = opened
            fun await(shown: Boolean) {
                val end = System.currentTimeMillis() + 20_000
                fun ready() = !opened.library.value.loading && opened.library.value.all.any { it.bucketId == bucket } == shown
                while (!ready() && System.currentTimeMillis() < end) Thread.sleep(100)
                assertTrue(ready())
            }
            await(false)
            assertTrue(opened.library.value.items.none { it.bucketId == bucket })
            assertTrue(opened.library.value.locked.any { it.id == bucket })
            opened.unlockAlbum(bucket)
            await(true)
            opened.relockAlbums()
            await(false)
        } finally {
            session?.close()
            prefs.lockedAlbums.value = emptySet()
            context.contentResolver.delete(secret, null, null)
            context.contentResolver.delete(open, null, null)
        }
    }

    @Test
    fun otherAppsCanOpenOnePhoto() {
        val uri = insert("OpenWith", "shared.jpg")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        try {
            val activity = instrumentation.startActivitySync(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/jpeg").setPackage(context.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
            assertEquals("app.aurora.gallery.extra.ViewActivity", activity.javaClass.name)
            assertNotNull(UiDevice.getInstance(instrumentation).wait(Until.findObject(By.desc("Share")), 10_000))
            activity.finish()
        } finally {
            context.contentResolver.delete(uri, null, null)
        }
    }

    @Test
    fun exactlyOneHomeScreenIconAtATime() {
        fun entries() = context.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName), 0,
        ).map { it.activityInfo.name.substringAfterLast('.') }
        assertEquals(listOf("LauncherDefault"), entries())
        try {
            Disguise.set(context, "LauncherCalculator")
            assertEquals(listOf("LauncherCalculator"), entries())
            assertEquals("LauncherCalculator", Disguise.current(context))
        } finally {
            Disguise.set(context, "LauncherDefault")
        }
        assertEquals(listOf("LauncherDefault"), entries())
    }

    @Test
    fun widgetKeepsOnlyASmallCopy() {
        val uri = insert("Widget", "widget.jpg")
        try {
            PhotoWidget.choose(context, uri)
            assertTrue(PhotoWidget.hasPicture(context))
            val copy = android.graphics.BitmapFactory.decodeFile(context.filesDir.resolve("widget.jpg").path)
            assertEquals(600, copy.width)
            PhotoWidget.clear(context)
            assertFalse(PhotoWidget.hasPicture(context))
        } finally {
            context.contentResolver.delete(uri, null, null)
        }
    }
}
