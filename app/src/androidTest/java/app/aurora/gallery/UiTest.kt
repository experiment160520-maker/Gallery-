package app.aurora.gallery

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import app.aurora.gallery.data.MediaJobs
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

/**
 * Drives the real app like a person would: creates PINs, sets up the decoy folder through the
 * system picker, checks what each profile shows, and saves screenshots of the themes and layouts.
 */
@RunWith(AndroidJUnit4::class)
class UiTest {
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val app get() = context.packageName

    private fun shot(name: String) {
        Thread.sleep(900)
        shell("screencap -p /data/local/tmp/shots/$name.png")
    }

    private fun find(selector: BySelector, timeout: Long = 40_000): UiObject2 {
        val end = System.currentTimeMillis() + timeout
        do {
            device.findObject(By.textContains("isn't responding"))?.let { device.findObject(By.text("Wait"))?.click() }
            device.wait(Until.findObject(selector), 2000)?.let { return it }
        } while (System.currentTimeMillis() < end)
        shot("failure")
        throw AssertionError("Not found: $selector")
    }

    /** Taps a label, scrolling down a little if it is below the screen. */
    private fun tap(text: String) {
        repeat(3) {
            if (device.wait(Until.hasObject(By.text(text)), 5000)) return find(By.text(text)).click()
            device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4, device.displayWidth / 2, device.displayHeight / 3, 30)
        }
        find(By.text(text)).click()
    }
    private fun tapDesc(text: String) = find(By.desc(text)).click()

    private fun enterPin(title: String, pin: String) {
        find(By.text(title))
        for (digit in pin) find(By.text(digit.toString())).click()
        // The lock screen opens by itself once the last digit of the right length is in.
        if (title != "Gallery locked") tap("OK")
    }

    private fun launch() {
        val intent = context.packageManager.getLaunchIntentForPackage(app)!!
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        device.wait(Until.hasObject(By.pkg(app).depth(0)), 15_000)
    }

    private fun picture(name: String, folder: String, a: Int, b: Int, daysAgo: Int) {
        val bitmap = Bitmap.createBitmap(900, 1200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint().apply { shader = LinearGradient(0f, 0f, 900f, 1200f, a, b, Shader.TileMode.CLAMP) }
        canvas.drawRect(0f, 0f, 900f, 1200f, paint)
        canvas.drawCircle(600f, 380f, 170f, Paint().apply { color = 0x66FFFFFF })
        canvas.drawText(name, 60f, 1100f, Paint().apply { color = -1; textSize = 70f })
        MediaJobs.insertCopy(context, "$name.jpg", "image/jpeg", folder, System.currentTimeMillis() - daysAgo * 86_400_000L) {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)
        }
    }

    private fun setting(profile: String, change: android.content.SharedPreferences.Editor.() -> Unit) {
        context.getSharedPreferences(profile, 0).edit().apply(change).commit()
    }

    @Test
    fun fullJourney() {
        // The animated backgrounds never go "idle", so do not wait for that.
        Configurator.getInstance().waitForIdleTimeout = 0
        Configurator.getInstance().waitForSelectorTimeout = 0
        shell("mkdir -p /data/local/tmp/shots")
        shell("settings put secure immersive_mode_confirmations confirmed")
        for (permission in listOf("READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO", "ACCESS_MEDIA_LOCATION", "POST_NOTIFICATIONS")) {
            shell("pm grant $app android.permission.$permission")
        }
        shell("appops set $app MANAGE_EXTERNAL_STORAGE allow")
        shell("settings put global window_animation_scale 0.5")
        context.getSharedPreferences("security", 0).edit().clear().commit()
        setting("primary") { clear().putBoolean("blockScreenshots", false) }
        setting("decoy") { clear() }
        val colors = listOf(0xFF1B4F72, 0xFF117A65, 0xFF922B21, 0xFF6C3483, 0xFFB9770E, 0xFF1F618D).map { it.toInt() }
        for (i in 1..12) picture("SECRET_holiday_$i", "DCIM/Camera/", colors[i % 6], colors[(i + 2) % 6], i)
        for (i in 1..6) picture("public_flower_$i", "Pictures/DecoyFolder/", colors[(i + 3) % 6], colors[i % 6], i * 3)
        for (i in 1..2) picture("public_tree_$i", "Pictures/DecoyTwo/", colors[i % 6], colors[(i + 4) % 6], i * 5)

        // Added by the test itself so the player step does not depend on the emulator's media scanner.
        MediaJobs.insertCopy(context, "ui_clip.mp4", "video/mp4", "Movies/", System.currentTimeMillis()) { out ->
            InstrumentationRegistry.getInstrumentation().context.assets.open("sample_clip.mp4").use { it.copyTo(out) }
        }

        // First run: create the main PIN.
        launch()
        find(By.text("Welcome to Aurora Gallery"))
        shot("01_welcome")
        tap("Create a PIN")
        enterPin("Create a PIN", "246810")
        enterPin("Repeat the PIN", "246810")
        find(By.text("I have written it down"), 30_000).click()
        find(By.desc(Pattern.compile("Album .*")), 20_000)
        shot("02_albums_first")
        tap("Photos")
        find(By.desc(Pattern.compile("Photo .*")), 20_000)
        shot("02_classic_aurora")

        // Multi-select by long press.
        find(By.desc(Pattern.compile("Photo .*"))).longClick()
        find(By.text("1 selected"))
        tapDesc("Select all")
        find(By.text(Pattern.compile("(1[89]|[2-9]\\d|\\d{3,}) selected")))
        shot("03_selection")
        tapDesc("Stop selecting")

        // Viewer and details.
        find(By.desc(Pattern.compile("Photo .*"))).click()
        find(By.desc("Rotate view"))
        shot("04_viewer")
        tapDesc("Details")
        find(By.text("Dimensions"))
        shot("05_details")
        device.pressBack()
        // A second back sent while the panel is still closing is swallowed by its window.
        device.wait(Until.gone(By.text("Dimensions")), 10_000)
        Thread.sleep(1000)
        device.pressBack()
        if (!device.wait(Until.hasObject(By.text("Videos")), 5000)) device.pressBack()

        // Video player.
        tap("Videos")
        find(By.desc(Pattern.compile("Video .*"))).click()
        tapDesc("Play video")
        Thread.sleep(1500)
        if (device.findObject(By.desc("Pause")) == null) device.click(device.displayWidth / 2, device.displayHeight / 3)
        shot("06_video_player")
        // The controls fade out while a video plays; pausing keeps them on screen.
        for (attempt in 1..6) {
            val pause = device.findObject(By.desc("Pause"))
            if (pause != null) {
                // It can fade between being found and being tapped, so look again afterwards.
                runCatching { pause.click() }
            } else if (!device.hasObject(By.desc("Play"))) {
                device.click(device.displayWidth / 2, device.displayHeight / 4)
            }
            if (device.wait(Until.hasObject(By.desc("Play")), 1500)) break
        }
        tapDesc("More video options")
        find(By.text("Jump to time"))
        shot("06_video_options")
        device.pressBack()
        Thread.sleep(800)
        device.pressBack()
        device.wait(Until.hasObject(By.desc("Rotate view")), 5000)
        device.pressBack()

        // Dual gallery: copy the camera album into a new album made in the second panel.
        tap("More")
        tap("Dual gallery")
        find(By.desc("Change panel layout"))
        shot("07_dual_albums")
        device.findObjects(By.desc("New album here")).maxBy { it.visibleBounds.top }.click()
        find(By.clazz("android.widget.EditText")).text = "DualCopy"
        tap("Create")
        find(By.desc("Album Camera")).click()
        tapDesc("Select all in this panel")
        find(By.text("12 selected"))
        shot("07_dual_selected")
        tap("Copy ↓")
        tap("Yes")
        val copied = java.io.File("/sdcard/Pictures/DualCopy")
        val end = System.currentTimeMillis() + 60_000
        while (System.currentTimeMillis() < end && (copied.list()?.count { it.startsWith("SECRET") } ?: 0) < 12) Thread.sleep(500)
        assertEquals("Every selected photo is copied", 12, copied.list()?.count { it.startsWith("SECRET") })
        assertEquals("Copying leaves the originals", 12, java.io.File("/sdcard/DCIM/Camera").list()?.count { it.startsWith("SECRET") })
        Thread.sleep(2000)
        shot("07_dual_copied")
        tapDesc("Back")

        // Decoy setup through the real system folder picker.
        tap("Settings")
        tap("Security")
        tap("Set up a decoy gallery")
        tap("Start")
        enterPin("Create the decoy PIN", "135790")
        enterPin("Repeat the decoy PIN", "135790")
        tap("Add a folder")
        pickDecoyFolder("DecoyFolder")
        find(By.text("Pictures/DecoyFolder"))
        tap("Add a folder")
        pickDecoyFolder("DecoyTwo")
        find(By.text("Pictures/DecoyTwo"))
        tap("Continue")
        find(By.text("Review"), 20_000)
        find(By.text("8 photos and videos will be visible"), 30_000)
        shot("08_decoy_review")
        tap("Save")
        enterPin("Test: enter the decoy PIN", "135790")
        find(By.text("The decoy gallery is on"), 30_000)
        tap("Lock now and try it")

        // The decoy PIN shows only the chosen folders.
        enterPin("Gallery locked", "135790")
        find(By.desc("Album DecoyFolder"), 30_000)
        find(By.desc("Album DecoyTwo"))
        assertNull(device.findObject(By.desc("Album Camera")))
        assertNull(device.findObject(By.desc("Album DualCopy")))
        tap("Photos")
        find(By.desc("Photo public_flower_1.jpg"), 30_000)
        shot("09_decoy_gallery")
        assertNull("A private photo is visible in the decoy gallery", device.findObject(By.desc(Pattern.compile(".*SECRET.*"))))
        tap("More")
        find(By.text("Themes and layout"))
        for (hidden in listOf("Private vault", "Dual gallery", "Trash", "Storage")) {
            assertNull("$hidden must not exist in the decoy gallery", device.findObject(By.text(hidden)))
        }
        tapDesc("Search")
        find(By.text("8 results"))
        device.pressBack()
        tapDesc("Lock now")

        // Wrong PIN is refused, then the main PIN opens everything again.
        enterPin("Gallery locked", "000000")
        find(By.text("Wrong PIN"), 20_000)
        enterPin("Gallery locked", "246810")
        find(By.desc(Pattern.compile("Album .*")), 30_000)
        tap("Photos")
        find(By.desc(Pattern.compile(".*SECRET.*")), 30_000)

        // Vault.
        tap("More")
        tap("Private vault")
        enterPin("Private vault", "246810")
        tap("Add photos and videos")
        find(By.desc(Pattern.compile("Photo SECRET.*"))).click()
        tap("Encrypt")
        find(By.text("Keep originals"), 30_000).click()
        shot("10_vault")

        // Every theme, then every layout.
        context.getSharedPreferences("security", 0).edit().putBoolean("lock.app", true).commit()
        for (theme in listOf("obsidian", "ocean", "cyber", "sakura", "forest", "sunset", "glass", "galaxy", "rain", "lava", "snow", "matrix", "fireworks")) {
            setting("primary") { putString("theme", theme) }
            restart()
            shot("theme_$theme")
        }
        for (layout in listOf("float", "explorer", "cinema")) {
            setting("primary") { putString("theme", "aurora").putString("layout", layout) }
            restart()
            shot("layout_$layout")
        }
    }

    /** Settings written from the test are read when the process state is rebuilt. */
    private fun restart() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            (context.applicationContext as GalleryApp).state.lock()
        }
        launch()
        enterPin("Gallery locked", "246810")
        device.wait(Until.hasObject(By.desc(Pattern.compile("(Photo|Video|Latest item|Album).*"))), 20_000)
    }

    private fun pickDecoyFolder(folder: String) {
        val use = Pattern.compile("(?i)use this folder")
        // A tap made while the screen is still coming back can be lost, so ask again once.
        if (!device.wait(Until.hasObject(By.text(use)), 15_000)) tap("Add a folder")
        device.wait(Until.hasObject(By.text(use)), 15_000)
        // Open Pictures, then the test folder. The picker may start in different places.
        for (name in listOf("Pictures", folder)) {
            var target = device.wait(Until.findObject(By.text(name)), 4000)
            if (target == null && name == "Pictures") {
                device.findObject(By.desc(Pattern.compile("(?i)show roots")))?.click()
                device.wait(Until.findObject(By.textContains("Android SDK")), 4000)?.click()
                target = device.wait(Until.findObject(By.text(name)), 4000)
            }
            (target ?: find(By.text(name))).click()
            Thread.sleep(800)
        }
        find(By.text(use)).click()
        find(By.text(Pattern.compile("(?i)allow"))).click()
    }
}
