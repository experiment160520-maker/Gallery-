package app.aurora.gallery.core

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.util.UUID

/**
 * All direct file changes in the app go through this class.
 *
 * Safety rules:
 *  1. An existing file is never overwritten. A clash gets a new name: "photo (1).jpg".
 *  2. A move inside one storage volume is a rename: instant and no data is rewritten.
 *  3. A move between volumes copies, re-reads and compares a SHA-256, and only then removes the source.
 *  4. "Delete" moves into a trash folder. Nothing is ever removed for good without [purge].
 *  5. Symbolic links, storage roots and the Android system folder are refused.
 */
class FileEngine(private val volumeRoots: List<File>) {

    data class Progress(val done: Int, val total: Int, val name: String)

    data class Report(
        val succeeded: Int,
        val skipped: Int,
        val failures: List<Pair<String, String>>,
        val cancelled: Boolean,
        /** Old and new paths, so the media index can be refreshed. */
        val changedPaths: List<String>,
    )

    data class TrashEntry(val id: String, val original: String, val time: Long, val file: File)

    private class Cancelled : RuntimeException()

    private class Tally {
        var ok = 0
        var skipped = 0
        val failures = mutableListOf<Pair<String, String>>()
        val changed = mutableListOf<String>()
        fun report(cancelled: Boolean) = Report(ok, skipped, failures, cancelled, changed)
    }

    private val roots = volumeRoots.map { it.canonicalFile }

    /** Resolving a path is slow on phone storage, so each parent folder is resolved once per job. */
    private val folders = HashMap<String, String>()

    private fun canonical(file: File): File {
        val absolute = file.absoluteFile
        val parent = absolute.parent
        val name = absolute.name
        if (parent == null || name == "." || name == ".." || Files.isSymbolicLink(absolute.toPath())) return absolute.canonicalFile
        return File(folders.getOrPut(parent) { File(parent).canonicalPath }, name)
    }

    fun volumeOf(file: File): File? {
        val path = canonical(file).path
        return roots.firstOrNull { path == it.path || path.startsWith(it.path + File.separator) }
    }

    /** Returns null when the file may be changed, or the reason it may not. */
    fun refusal(file: File): String? {
        if (Files.isSymbolicLink(file.toPath())) return "Links are not changed"
        val canonical = canonical(file)
        val volume = volumeOf(canonical) ?: return "Outside your storage"
        if (canonical == volume) return "This is a whole storage drive"
        val top = canonical.path.removePrefix(volume.path + File.separator).substringBefore(File.separatorChar)
        if (top.equals("Android", ignoreCase = true)) return "Android system folder"
        if (top == TRASH) return "Use the Trash screen for this"
        return null
    }

    private fun exists(file: File) = Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)

    fun freeName(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!exists(candidate)) return candidate
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        var n = 1
        while (exists(candidate)) candidate = File(dir, "${name.substring(0, dot)} (${n++})${name.substring(dot)}")
        return candidate
    }

    private fun isInside(child: File, parent: File): Boolean {
        val c = canonical(child).path.lowercase()
        val p = canonical(parent).path.lowercase()
        return c == p || c.startsWith(p + File.separator)
    }

    fun totalSize(file: File): Long = when {
        Files.isSymbolicLink(file.toPath()) -> 0
        file.isDirectory -> file.listFiles()?.sumOf { totalSize(it) } ?: 0
        else -> file.length()
    }

    fun transfer(
        sources: List<File>,
        destination: File,
        move: Boolean,
        cancelled: () -> Boolean = { false },
        progress: (Progress) -> Unit = {},
    ): Report {
        folders.clear()
        val tally = Tally()
        if (!destination.isDirectory || volumeOf(destination) == null || refusesAsTarget(destination)) {
            return Report(0, 0, listOf(destination.path to "This folder cannot receive files"), false, emptyList())
        }
        val destVolume = volumeOf(destination)
        // Check space before starting, but only for data that really has to be written.
        val needed = sources.filter { !move || volumeOf(it) != destVolume }.sumOf { totalSize(it) }
        if (needed > 0 && needed >= destination.usableSpace) {
            return Report(0, 0, listOf(destination.path to "Not enough free space"), false, emptyList())
        }
        var stopped = false
        for ((index, source) in sources.withIndex()) {
            if (cancelled()) {
                stopped = true
                break
            }
            progress(Progress(index, sources.size, source.name))
            try {
                val reason = if (move) refusal(source) else if (volumeOf(source) == null) "Outside your storage" else null
                when {
                    !exists(source) -> fail(tally, source, "File no longer exists")
                    reason != null -> fail(tally, source, reason)
                    source.isDirectory && isInside(destination, source) ->
                        fail(tally, source, "A folder cannot go inside itself")
                    move && canonical(source).parentFile == canonical(destination) -> tally.skipped++
                    else -> transferOne(source, destination, move, cancelled, tally)
                }
            } catch (e: Cancelled) {
                stopped = true
                break
            } catch (e: Exception) {
                fail(tally, source, e.message ?: e.javaClass.simpleName)
            }
        }
        progress(Progress(sources.size, sources.size, ""))
        return tally.report(stopped)
    }

    private fun refusesAsTarget(dir: File): Boolean {
        val volume = volumeOf(dir) ?: return true
        val canonical = canonical(dir)
        return canonical != volume && refusal(canonical) != null
    }

    private fun fail(tally: Tally, file: File, reason: String) {
        tally.failures += file.path to reason
    }

    private fun transferOne(source: File, destDir: File, move: Boolean, cancelled: () -> Boolean, tally: Tally) {
        if (Files.isSymbolicLink(source.toPath())) return fail(tally, source, "Links are not changed")
        val target = freeName(destDir, source.name)
        if (move && volumeOf(source) == volumeOf(destDir)) {
            try {
                Files.move(source.toPath(), target.toPath())
                tally.ok++
                tally.changed += source.path
                tally.changed += target.path
                return
            } catch (e: FileAlreadyExistsException) {
                return fail(tally, source, "A file with this name appeared; nothing changed")
            } catch (e: IOException) {
                // Some drives refuse a folder rename; fall through to the verified copy.
                if (!source.isDirectory) throw e
            }
        }
        if (source.isDirectory) {
            val children = source.listFiles() ?: throw IOException("Folder cannot be read")
            Files.createDirectory(target.toPath())
            val failuresBefore = tally.failures.size
            for (child in children) {
                if (cancelled()) throw Cancelled()
                transferOne(child, target, move, cancelled, tally)
            }
            // Only an empty folder can be removed this way, so anything left behind is kept.
            if (move && tally.failures.size == failuresBefore) source.delete()
            if (children.isEmpty()) tally.ok++
            return
        }
        copyVerified(source, target, verify = move, cancelled)
        tally.changed += target.path
        if (move) {
            Files.delete(source.toPath())
            tally.changed += source.path
        }
        tally.ok++
    }

    private fun copyVerified(source: File, target: File, verify: Boolean, cancelled: () -> Boolean) {
        val part = File(target.parentFile, "$PART_PREFIX${UUID.randomUUID()}")
        val sizeBefore = source.length()
        val timeBefore = source.lastModified()
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(source).use { input ->
                FileOutputStream(part).use { output ->
                    val buffer = ByteArray(1 shl 20)
                    while (true) {
                        if (cancelled()) throw Cancelled()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        if (verify) digest.update(buffer, 0, n)
                    }
                    output.flush()
                    output.fd.sync()
                }
            }
            if (part.length() != sizeBefore || source.length() != sizeBefore || source.lastModified() != timeBefore) {
                throw IOException("File changed while copying")
            }
            if (verify && !sha256(part).contentEquals(digest.digest())) throw IOException("Copy did not match")
            Files.move(part.toPath(), target.toPath())
            target.setLastModified(timeBefore)
        } finally {
            if (part.exists()) part.delete()
        }
    }

    fun sha256(file: File): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest()
    }

    /** Renames in place. Returns the new file. */
    fun rename(source: File, newName: String): File {
        folders.clear()
        refusal(source)?.let { throw IOException(it) }
        require(newName.isNotBlank() && '/' !in newName && '\u0000' !in newName && newName != "." && newName != "..") {
            "That name is not allowed"
        }
        val target = File(source.parentFile, newName)
        if (target.name == source.name) return source
        if (newName.equals(source.name, ignoreCase = true)) {
            val temp = freeName(source.parentFile!!, "${source.name}.renaming")
            Files.move(source.toPath(), temp.toPath())
            try {
                Files.move(temp.toPath(), target.toPath())
            } catch (e: IOException) {
                Files.move(temp.toPath(), source.toPath())
                throw e
            }
        } else {
            if (exists(target)) throw IOException("A file with this name already exists")
            Files.move(source.toPath(), target.toPath())
        }
        return target
    }

    private fun trashDir(volume: File) = File(volume, TRASH)

    /** Moves files into the trash of their own drive. The original path is saved to disk first. */
    fun trash(
        sources: List<File>,
        cancelled: () -> Boolean = { false },
        progress: (Progress) -> Unit = {},
    ): Report {
        folders.clear()
        val tally = Tally()
        var stopped = false
        var done = 0
        val valid = sources.filter { source ->
            val reason = if (!exists(source)) "File no longer exists" else refusal(source)
            if (reason != null) fail(tally, source, reason)
            reason == null
        }
        for ((volume, files) in valid.groupBy { volumeOf(it)!! }) {
            if (stopped) break
            val dir = trashDir(volume)
            try {
                if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Trash folder cannot be created")
                File(dir, ".nomedia").createNewFile()
                val now = System.currentTimeMillis()
                // The id is used as a file name and an index field, so keep it to safe characters.
                val planned = files.map { file ->
                    val safe = file.name.takeLast(40).map { if (it.isLetterOrDigit() || it in "._- ()") it else '_' }.joinToString("")
                    file to "${UUID.randomUUID()}_$safe"
                }
                // One synced write covers the whole batch, which keeps large deletes fast.
                val index = File(dir, INDEX)
                val torn = index.length() > 0 && java.io.RandomAccessFile(index, "r").use {
                    it.seek(it.length() - 1)
                    it.read() != '\n'.code
                }
                FileOutputStream(index, true).use { out ->
                    if (torn) out.write('\n'.code)
                    val text = planned.joinToString("") { (file, id) -> "$id\t$now\t${escape(file.absolutePath)}\n" }
                    out.write(text.toByteArray())
                    out.fd.sync()
                }
                for ((file, id) in planned) {
                    if (cancelled()) {
                        stopped = true
                        break
                    }
                    progress(Progress(done++, sources.size, file.name))
                    try {
                        Files.move(file.toPath(), File(dir, id).toPath())
                        tally.ok++
                        tally.changed += file.path
                    } catch (e: Exception) {
                        fail(tally, file, e.message ?: "Could not move to Trash")
                    }
                }
            } catch (e: IOException) {
                files.forEach { fail(tally, it, e.message ?: "Could not move to Trash") }
            }
        }
        return tally.report(stopped)
    }

    fun listTrash(): List<TrashEntry> = roots.flatMap { volume ->
        val dir = trashDir(volume)
        val index = File(dir, INDEX)
        val known = HashMap<String, TrashEntry>()
        if (index.isFile) index.forEachLine { line ->
            val parts = line.split('\t')
            if (parts.size == 3) {
                val id = parts[0]
                val file = File(dir, id)
                if ('/' !in id && exists(file)) {
                    known[id] = TrashEntry(id, unescape(parts[2]), parts[1].toLongOrNull() ?: 0, file)
                }
            }
        }
        // A file with no record is still shown, so it can be rescued.
        dir.listFiles()?.filter { it.name != INDEX && it.name != ".nomedia" && it.name !in known }?.forEach { file ->
            val name = file.name.substringAfter('_')
            known[file.name] = TrashEntry(file.name, File(volume, "Download/Recovered/$name").path, file.lastModified(), file)
        }
        known.values.toList()
    }.sortedByDescending { it.time }

    fun restore(entries: List<TrashEntry>, progress: (Progress) -> Unit = {}): Report {
        val tally = Tally()
        entries.forEachIndexed { i, entry ->
            progress(Progress(i, entries.size, File(entry.original).name))
            try {
                val original = File(entry.original)
                val parent = original.parentFile
                if (parent == null || volumeOf(parent) == null) throw IOException("Original location is not available")
                if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Folder cannot be recreated")
                val target = freeName(parent, original.name)
                Files.move(entry.file.toPath(), target.toPath())
                tally.ok++
                tally.changed += target.path
            } catch (e: Exception) {
                fail(tally, entry.file, e.message ?: "Could not restore")
            }
        }
        return tally.report(false)
    }

    /** Permanent deletion. Only items already inside a trash folder can be removed. */
    fun purge(entries: List<TrashEntry>, progress: (Progress) -> Unit = {}): Report {
        val tally = Tally()
        val trashRoots = roots.map { trashDir(it) }
        entries.forEachIndexed { i, entry ->
            progress(Progress(i, entries.size, File(entry.original).name))
            val parent = entry.file.absoluteFile.parentFile
            if (parent !in trashRoots) fail(tally, entry.file, "Not in the Trash")
            else if (deleteTree(entry.file)) tally.ok++ else fail(tally, entry.file, "Could not delete")
        }
        return tally.report(false)
    }

    private fun deleteTree(file: File): Boolean {
        // A link is removed itself; its target is never followed.
        if (file.isDirectory && !Files.isSymbolicLink(file.toPath())) file.listFiles()?.forEach { deleteTree(it) }
        return file.delete()
    }

    private fun escape(s: String) = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")

    private fun unescape(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) {
                out.append(when (s[i + 1]) { 't' -> '\t'; 'n' -> '\n'; else -> s[i + 1] })
                i += 2
            } else out.append(s[i++])
        }
        return out.toString()
    }

    companion object {
        const val TRASH = ".AuroraTrash"
        const val INDEX = ".index"
        const val PART_PREFIX = ".aurora-part-"
    }
}
