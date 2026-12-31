package app.aurora.gallery.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import app.aurora.gallery.core.MediaItem
import app.aurora.gallery.core.VaultCrypto
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

data class VaultEntry(
    val id: String,
    val name: String,
    val mime: String,
    val size: Long,
    val dateMs: Long,
    val album: String,
) {
    val isVideo get() = mime.startsWith("video/")
}

/**
 * Encrypted private storage inside the app's own folder. For each item:
 *   <id>.enc  the content      <id>.meta  name, type, album      <id>.thm  preview
 * All three are encrypted. No decrypted copy is ever written to disk, except when the user restores.
 * Uninstalling the app or clearing its data destroys the vault.
 */
class Vault(
    private val context: Context,
    key: ByteArray,
    private val dir: File = File(context.noBackupFilesDir, "vault"),
) {
    private val key = key.copyOf()

    @Volatile
    var closed = false
        private set

    init {
        dir.mkdirs()
        // Leftovers from an interrupted import are removed; finished items are never touched here.
        if (!OpsCenter.running) dir.listFiles()?.filter { it.name.endsWith(".part") }?.forEach { it.delete() }
    }

    fun close() {
        closed = true
        key.fill(0)
    }

    /** A second handle for a background job, so it can finish after the screen closes. */
    fun fork() = Vault(context, key, dir)

    fun protectWithBiometric(cipher: javax.crypto.Cipher, security: app.aurora.gallery.security.SecurityStore) =
        security.saveVaultBiometric(cipher, key)

    private fun content(id: String) = File(dir, "$id.enc")
    private fun meta(id: String) = File(dir, "$id.meta")
    private fun thumb(id: String) = File(dir, "$id.thm")

    private fun writeAtomically(target: File, write: (FileOutputStream) -> Unit) {
        val part = File(dir, target.name + ".part")
        FileOutputStream(part).use {
            write(it)
            it.fd.sync()
        }
        if (!part.renameTo(target)) {
            part.delete()
            throw java.io.IOException("Could not save to the vault")
        }
    }

    private fun writeMeta(entry: VaultEntry) {
        val json = JSONObject()
            .put("name", entry.name).put("mime", entry.mime).put("size", entry.size)
            .put("date", entry.dateMs).put("album", entry.album)
        writeAtomically(meta(entry.id)) {
            it.write(VaultCrypto.seal(key, json.toString().toByteArray(), entry.id.toByteArray()))
        }
    }

    fun list(): List<VaultEntry> = (dir.listFiles() ?: emptyArray())
        .filter { it.name.endsWith(".meta") }
        .mapNotNull { file ->
            val id = file.name.removeSuffix(".meta")
            runCatching {
                check(content(id).isFile)
                val json = JSONObject(String(VaultCrypto.open(key, file.readBytes(), id.toByteArray())))
                VaultEntry(id, json.getString("name"), json.getString("mime"), json.getLong("size"), json.getLong("date"), json.getString("album"))
            }.getOrNull()
        }
        .sortedByDescending { it.dateMs }

    /** Copies an item into the vault and verifies it. The original is not changed. */
    suspend fun import(item: MediaItem, album: String = "") {
        check(!closed) { "Vault is locked" }
        check(context.noBackupFilesDir.usableSpace > item.size + (64L shl 20)) { "Not enough free space" }
        val id = UUID.randomUUID().toString()
        val uri = Uri.parse(item.uri)
        var hash = ByteArray(0)
        var size = 0L
        try {
            writeAtomically(content(id)) { out ->
                context.contentResolver.openInputStream(uri)!!.use { hash = VaultCrypto.encrypt(key, it, out) }
            }
            VaultCrypto.Reader(content(id), key).use {
                size = it.length
                val check = it.copyTo(object : java.io.OutputStream() {
                    override fun write(b: Int) {}
                    override fun write(b: ByteArray, off: Int, len: Int) {}
                })
                check(MessageDigest.isEqual(check, hash)) { "Verification failed" }
            }
            runCatching {
                val bytes = ByteArrayOutputStream()
                loadThumbnail(context.contentResolver, item, 384).compress(Bitmap.CompressFormat.JPEG, 85, bytes)
                writeAtomically(thumb(id)) { it.write(VaultCrypto.seal(key, bytes.toByteArray(), id.toByteArray())) }
            }
            // The meta file is written last: its presence means the import is complete.
            writeMeta(VaultEntry(id, item.name, item.mime, size, item.dateMs, album))
        } catch (e: Throwable) {
            content(id).delete()
            thumb(id).delete()
            meta(id).delete()
            throw e
        }
    }

    fun thumbnail(entry: VaultEntry): ByteArray? = runCatching {
        VaultCrypto.open(key, thumb(entry.id).readBytes(), entry.id.toByteArray())
    }.getOrNull()

    fun reader(entry: VaultEntry) = VaultCrypto.Reader(content(entry.id), key)

    fun bytes(entry: VaultEntry): ByteArray {
        check(entry.size <= 100L shl 20) { "Picture is too large to open here; restore it instead" }
        val out = ByteArrayOutputStream(entry.size.toInt())
        reader(entry).use { it.copyTo(out) }
        return out.toByteArray()
    }

    /** Writes a decrypted copy back to the gallery. The vault copy stays until deleted. */
    fun restore(entry: VaultEntry) {
        val folder = if (entry.isVideo) "Movies/Restored/" else "Pictures/Restored/"
        MediaJobs.insertCopy(context, entry.name, entry.mime, folder, entry.dateMs) { out ->
            reader(entry).use { it.copyTo(out) }
        }
    }

    fun setAlbum(entry: VaultEntry, album: String) = writeMeta(entry.copy(album = album))

    /** Removes the encrypted files. Flash storage cannot promise that old bytes are unrecoverable. */
    fun delete(entry: VaultEntry) {
        meta(entry.id).delete()
        thumb(entry.id).delete()
        content(entry.id).delete()
    }

    fun usedBytes() = dir.listFiles()?.sumOf { it.length() } ?: 0
}
