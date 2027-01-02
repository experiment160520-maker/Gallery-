package app.aurora.gallery

import app.aurora.gallery.core.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.TimeZone

private val hasher = PinHasher(iterations = 1000)

private fun item(id: Long, name: String = "a$id.jpg", size: Long = 10, date: Long = id * 1000, mime: String = "image/jpeg", bucket: String = "Camera") =
    MediaItem(id, "content://x/$id", name, mime, size, date, date, 1, 1, 0, bucket, bucket, "/x/$name", "DCIM/$bucket/")

class PinTest {
    @Test fun eachPinOpensItsOwnProfile() {
        val gate = PinGate(hasher)
        val primary = hasher.create("123456")
        val decoy = hasher.create("654321")
        assertEquals(Profile.PRIMARY, gate.match("123456", primary, decoy))
        assertEquals(Profile.DECOY, gate.match("654321", primary, decoy))
        assertNull(gate.match("000000", primary, decoy))
        assertNull(gate.match("654321", primary, null))
    }

    @Test fun recordNeverContainsThePinAndRoundTrips() {
        val record = hasher.create("987654")
        assertFalse(record.encode().contains("987654"))
        assertTrue(hasher.verify("987654", PinRecord.decode(record.encode())))
        assertNotEquals(record.encode(), hasher.create("987654").encode())
    }

    @Test fun pepperBindsTheRecordToTheDevice() {
        val a = PinHasher(1000) { bytes -> bytes.map { (it + 1).toByte() }.toByteArray() }
        val record = a.create("1234")
        assertTrue(a.verify("1234", record))
        assertFalse(hasher.verify("1234", record))
    }

    @Test fun rules() {
        assertTrue(PinRules.isValid("1234"))
        assertFalse(PinRules.isValid("123"))
        assertFalse(PinRules.isValid("12a4"))
        assertFalse(PinRules.isValid("1234567890123"))
    }

    @Test fun repeatedFailuresDelayMoreAndSurviveReboot() {
        var state = LockoutState()
        repeat(4) { state = LockoutPolicy.onFailure(state, 1000, 1) }
        assertEquals(0, LockoutPolicy.remaining(state, 1000, 1))
        state = LockoutPolicy.onFailure(state, 1000, 1)
        assertEquals(30_000, LockoutPolicy.remaining(state, 1000, 1))
        assertEquals(25_000, LockoutPolicy.remaining(state, 6000, 1))
        assertEquals(20_000, LockoutPolicy.remaining(state, 10_000, 2))
        state = LockoutPolicy.onFailure(state, 40_000, 1)
        assertEquals(60_000, LockoutPolicy.remaining(state, 40_000, 1))
        assertEquals(3_600_000, LockoutPolicy.delayForFailures(500))
    }

    @Test fun lockTiming() {
        assertTrue(LockPolicy.shouldLock(0, 0, false))
        assertFalse(LockPolicy.shouldLock(10_000, 30_000, false))
        assertFalse(LockPolicy.shouldLock(10_000, 0, true))
        assertTrue(LockPolicy.shouldLock(LockPolicy.EXTERNAL_GRACE_MS, 0, true))
    }
}

class VaultCryptoTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = VaultCrypto.randomBytes(32)

    private fun store(data: ByteArray, chunk: Int = 64): File {
        val file = tmp.newFile()
        file.outputStream().use { VaultCrypto.encrypt(key, ByteArrayInputStream(data), it, chunk) }
        return file
    }

    @Test fun roundTripAtChunkBoundaries() {
        for (size in listOf(0, 1, 63, 64, 65, 128, 1000)) {
            val data = VaultCrypto.randomBytes(size)
            val file = store(data)
            VaultCrypto.Reader(file, key).use {
                assertEquals(size.toLong(), it.length)
                val out = ByteArrayOutputStream()
                it.copyTo(out)
                assertArrayEquals(data, out.toByteArray())
            }
        }
    }

    @Test fun seeking() {
        val data = VaultCrypto.randomBytes(500)
        VaultCrypto.Reader(store(data), key).use {
            val buffer = ByteArray(20)
            val n = it.read(130, buffer, 0, 20)
            assertArrayEquals(data.copyOfRange(130, 130 + n), buffer.copyOf(n))
            assertEquals(-1, it.read(500, buffer, 0, 20))
        }
    }

    private fun assertFails(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            return
        }
        fail("Expected failure")
    }

    @Test fun wrongKeyTamperingAndTruncationFail() {
        val data = VaultCrypto.randomBytes(300)
        val file = store(data)
        assertFails { VaultCrypto.Reader(file, VaultCrypto.randomBytes(32)).close() }
        val bytes = file.readBytes()
        file.writeBytes(bytes.copyOf().also { it[it.size - 5] = (it[it.size - 5] + 1).toByte() })
        assertFails { VaultCrypto.Reader(file, key).use { it.copyTo(ByteArrayOutputStream()) } }
        // Cut exactly after a whole chunk.
        file.writeBytes(bytes.copyOf(VaultCrypto.HEADER + 2 * (64 + 16)))
        assertFails { VaultCrypto.Reader(file, key).use { it.copyTo(ByteArrayOutputStream()) } }
    }

    @Test fun keyWrapping() {
        val blob = VaultCrypto.wrapWithSecret("123456", key, 1000)
        assertArrayEquals(key, VaultCrypto.unwrapWithSecret("123456", blob))
        assertFails { VaultCrypto.unwrapWithSecret("123457", blob) }
        val code = VaultCrypto.newRecoveryCode()
        assertEquals(26, code.length)
        assertEquals(code, VaultCrypto.normalizeRecoveryCode(code.lowercase().chunked(4).joinToString("-")))
    }
}

class FileEngineTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun volume(name: String) = File(tmp.root, name).apply { mkdirs() }
    private fun File.file(path: String, text: String = path) = File(this, path).apply { parentFile!!.mkdirs(); writeText(text) }

    @Test fun moveNeverOverwrites() {
        val v = volume("v")
        val a = v.file("a/photo.jpg", "new")
        val existing = v.file("b/photo.jpg", "old")
        val report = FileEngine(listOf(v)).transfer(listOf(a), File(v, "b"), move = true)
        assertEquals(1, report.succeeded)
        assertEquals("old", existing.readText())
        assertEquals("new", File(v, "b/photo (1).jpg").readText())
        assertFalse(a.exists())
    }

    @Test fun copyKeepsSourceAndTime() {
        val v = volume("v")
        val a = v.file("a/photo.jpg", "data")
        a.setLastModified(1_000_000_000_000)
        File(v, "b").mkdirs()
        FileEngine(listOf(v)).transfer(listOf(a), File(v, "b"), move = false)
        assertEquals("data", a.readText())
        assertEquals(1_000_000_000_000, File(v, "b/photo.jpg").lastModified())
        assertTrue(File(v, "b").listFiles()!!.none { it.name.startsWith(FileEngine.PART_PREFIX) })
    }

    @Test fun moveBetweenDrivesVerifiesThenRemoves() {
        val one = volume("one")
        val two = volume("two")
        one.file("dir/x.txt", "x")
        one.file("dir/sub/y.txt", "y")
        val report = FileEngine(listOf(one, two)).transfer(listOf(File(one, "dir")), two, move = true)
        assertEquals(2, report.succeeded)
        assertEquals("y", File(two, "dir/sub/y.txt").readText())
        assertFalse(File(one, "dir").exists())
    }

    @Test fun cancelledMoveLosesNothing() {
        val one = volume("one")
        val two = volume("two")
        val files = (1..5).map { one.file("f$it", "content$it") }
        var checks = 0
        val report = FileEngine(listOf(one, two)).transfer(files, two, move = true, cancelled = { ++checks > 6 })
        assertTrue(report.cancelled)
        for (i in 1..5) assertTrue(File(one, "f$i").exists() xor File(two, "f$i").exists())
        assertTrue(two.listFiles()!!.none { it.name.startsWith(FileEngine.PART_PREFIX) })
    }

    @Test fun refusesDangerousRequests() {
        val v = volume("v")
        val engine = FileEngine(listOf(v))
        v.file("a/b/c.txt")
        assertEquals(1, engine.transfer(listOf(File(v, "a")), File(v, "a/b"), move = true).failures.size)
        v.file("Android/data/z")
        assertEquals(1, engine.trash(listOf(File(v, "Android"))).failures.size)
        assertEquals(1, engine.trash(listOf(v)).failures.size)
        val outside = tmp.newFile("outside")
        assertEquals(1, engine.trash(listOf(outside)).failures.size)
        assertTrue(outside.exists() && File(v, "a/b/c.txt").exists() && File(v, "Android/data/z").exists())
    }

    @Test fun trashRestoreAndPurge() {
        val v = volume("v")
        val engine = FileEngine(listOf(v))
        val a = v.file("pics/one\ttab.jpg", "1")
        val b = v.file("pics/two.jpg", "2")
        assertEquals(2, engine.trash(listOf(a, b)).succeeded)
        assertFalse(a.exists() || b.exists())
        // A new file takes the old name; restoring must not replace it.
        v.file("pics/two.jpg", "newer")
        val entries = engine.listTrash()
        assertEquals(2, entries.size)
        assertEquals(2, engine.restore(entries).succeeded)
        assertEquals("1", a.readText())
        assertEquals("newer", b.readText())
        assertEquals("2", File(v, "pics/two (1).jpg").readText())
        engine.trash(listOf(a))
        assertEquals(1, engine.purge(engine.listTrash()).succeeded)
        assertTrue(engine.listTrash().isEmpty())
        val fake = FileEngine.TrashEntry("x", b.path, 0, b)
        assertEquals(1, engine.purge(listOf(fake)).failures.size)
        assertTrue(b.exists())
    }

    @Test fun tornTrashRecordHidesNothing() {
        val v = volume("v")
        val engine = FileEngine(listOf(v))
        engine.trash(listOf(v.file("a.txt")))
        File(v, "${FileEngine.TRASH}/${FileEngine.INDEX}").appendText("half-written")
        File(v, "${FileEngine.TRASH}/orphan_lost.txt").writeText("x")
        engine.trash(listOf(v.file("b.txt")))
        val names = engine.listTrash().map { File(it.original).name }.sorted()
        assertEquals(listOf("a.txt", "b.txt", "lost.txt"), names)
        assertEquals(3, engine.restore(engine.listTrash()).succeeded)
    }

    @Test fun renameRules() {
        val v = volume("v")
        val engine = FileEngine(listOf(v))
        val a = v.file("a.jpg", "a")
        v.file("b.jpg", "b")
        assertTrue(runCatching { engine.rename(a, "b.jpg") }.isFailure)
        assertTrue(runCatching { engine.rename(a, "../x") }.isFailure)
        assertEquals("a", engine.rename(a, "c.jpg").readText())
        assertEquals("b", File(v, "b.jpg").readText())
    }

    @Test fun manyFiles() {
        val v = volume("v")
        val files = (1..3000).map { v.file("src/$it.jpg", "$it") }
        File(v, "dst").mkdirs()
        val engine = FileEngine(listOf(v))
        assertEquals(3000, engine.transfer(files, File(v, "dst"), move = true).succeeded)
        assertEquals(3000, engine.trash(File(v, "dst").listFiles()!!.toList()).succeeded)
        assertEquals(3000, engine.listTrash().size)
    }
}

class MediaTest {
    private val utc = TimeZone.getTimeZone("UTC")

    @Test fun searchByNameDateAndFilter() {
        val march = 1_772_000_000_000L // 25 February 2026
        val items = listOf(item(1, "beach.jpg", date = march), item(2, "clip.mp4", mime = "video/mp4", date = march))
        assertEquals(listOf(1L), MediaQueries.search(items, "beach 2026", Filter.ALL, emptySet(), march, utc).map { it.id })
        assertEquals(listOf(2L), MediaQueries.search(items, "february", Filter.VIDEOS, emptySet(), march, utc).map { it.id })
        assertEquals(listOf(2L), MediaQueries.search(items, "", Filter.FAVORITES, setOf(2L), march, utc).map { it.id })
    }

    @Test fun sortingAndGrouping() {
        val day = 86_400_000L
        val items = listOf(item(1, "b", date = 0), item(2, "A", date = day), item(3, "c", date = day + 1))
        assertEquals(listOf(2L, 1L, 3L), MediaQueries.sort(items, SortBy.NAME, true).map { it.id })
        val rows = MediaQueries.rows(MediaQueries.sort(items, SortBy.DATE, false), SortBy.DATE, GroupBy.DAY, utc)
        assertEquals(5, rows.size)
        assertArrayEquals(longArrayOf(3, 2), (rows[0] as Row.Header).ids)
    }

    @Test fun hundredThousandItems() {
        val items = (1L..100_000L).map { item(it, date = it * 600_000) }
        val start = System.nanoTime()
        val rows = MediaQueries.rows(MediaQueries.sort(items, SortBy.DATE, false), SortBy.DATE, GroupBy.DAY, utc)
        val all = Selection.invert(items.map { it.id }, emptySet())
        val millis = (System.nanoTime() - start) / 1_000_000
        println("100k sort, group and select-all: $millis ms")
        assertTrue(rows.size > 100_000)
        assertEquals(100_000, all.size)
        assertTrue("too slow: $millis ms", millis < 15_000)
    }

    @Test fun selection() {
        val order = listOf(1L, 2, 3, 4, 5)
        assertEquals(setOf(2L, 3, 4), Selection.range(order, emptySet(), 3, 1, true))
        assertEquals(setOf(1L, 5), Selection.range(order, order.toSet(), 1, 3, false))
        assertEquals(setOf(1L, 2, 3), Selection.fillRange(order, setOf(1, 3)))
        assertEquals(setOf(1L, 2), Selection.toggleGroup(setOf(1), longArrayOf(1, 2)))
        assertEquals(emptySet<Long>(), Selection.toggleGroup(setOf(1, 2), longArrayOf(1, 2)))
    }

    @Test fun duplicatesNeedIdenticalContent() {
        val items = listOf(item(1, size = 5), item(2, size = 5), item(3, size = 5), item(4, size = 6))
        val groups = Duplicates.exact(items, { it, _ -> if (it.id == 3L) "other" else "same" })
        assertEquals(listOf(listOf(1L, 2L)), groups.map { g -> g.map { it.id } })
        assertEquals(listOf(listOf(1L, 2L)), Duplicates.similar(listOf(1L to 0b1111L, 2L to 0b1110L, 3L to -1L)))
    }

    /** The decoy gallery lists only what is under its chosen folder. */
    @Test fun decoyWalkerNeverLeavesItsFolder() {
        fun node(id: String, dir: Boolean = false) = FolderWalker.Node(id, id.substringAfterLast('/'), if (dir) "" else "image/png", 1, 0, dir)
        val tree = mapOf(
            "root" to listOf(node("root/chosen", true), node("root/secret.png")),
            "root/chosen" to listOf(node("root/chosen/a.png"), node("root/chosen/sub", true), node("root/chosen/.hidden")),
            "root/chosen/sub" to listOf(node("root/chosen/sub/b.png"), node("root/chosen", true)),
        )
        val asked = mutableListOf<String>()
        val found = FolderWalker.walk("root/chosen", "chosen", { asked += it; tree[it].orEmpty() })
        assertEquals(listOf("a.png", "b.png"), found.map { it.first.name })
        assertTrue(asked.all { it.startsWith("root/chosen") })
    }

    @Test fun motionPhotoClipIsFound() {
        val still = ByteArray(40) { 1 }
        val clip = byteArrayOf(0, 0, 0, 24) + "ftypmp42".toByteArray() + ByteArray(12)
        assertEquals(40, app.aurora.gallery.core.Motion.videoStart(still + clip))
        assertEquals(-1, app.aurora.gallery.core.Motion.videoStart(ByteArray(200)))
        // A HEIC picture starts with its own "ftyp" box, which is not a clip.
        val heic = byteArrayOf(0, 0, 0, 24) + "ftypheic".toByteArray() + ByteArray(40)
        assertEquals(-1, app.aurora.gallery.core.Motion.videoStart(heic))
    }

    @Test fun wideShapesAreRecognised() {
        assertTrue(app.aurora.gallery.core.Motion.isPanorama(6000, 1500))
        assertFalse(app.aurora.gallery.core.Motion.isPanorama(4000, 3000))
        assertTrue(app.aurora.gallery.core.Motion.couldBeSphere(4096, 2048))
        assertFalse(app.aurora.gallery.core.Motion.couldBeSphere(1920, 1080))
    }
}

