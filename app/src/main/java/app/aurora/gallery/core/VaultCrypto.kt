package app.aurora.gallery.core

import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM primitives for the private vault. Only standard JCA algorithms are used.
 *
 * Large files are stored in chunks so a video can be decrypted from any position without ever
 * writing a decrypted copy to disk. Each file has its own random key, wrapped by the vault key.
 * A chunk's number and "is last" flag are authenticated, so reordering or truncation is detected.
 */
object VaultCrypto {
    private val MAGIC = byteArrayOf('A'.code.toByte(), 'G'.code.toByte(), 'V'.code.toByte(), '1'.code.toByte())
    private const val IV = 12
    private const val TAG = 16
    private const val WRAPPED_KEY = IV + 32 + TAG
    const val HEADER = 4 + 4 + WRAPPED_KEY
    const val DEFAULT_CHUNK = 1 shl 20

    fun randomBytes(n: Int) = ByteArray(n).also { SecureRandom().nextBytes(it) }

    private fun cipher(mode: Int, key: ByteArray, iv: ByteArray, aad: ByteArray? = null) =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, iv))
            if (aad != null) updateAAD(aad)
        }

    /** Small blobs: random 12-byte IV followed by ciphertext and tag. */
    fun seal(key: ByteArray, plain: ByteArray, aad: ByteArray? = null): ByteArray {
        val iv = randomBytes(IV)
        return iv + cipher(Cipher.ENCRYPT_MODE, key, iv, aad).doFinal(plain)
    }

    fun open(key: ByteArray, sealed: ByteArray, aad: ByteArray? = null): ByteArray {
        require(sealed.size >= IV + TAG) { "Data too short" }
        return cipher(Cipher.DECRYPT_MODE, key, sealed.copyOf(IV), aad).doFinal(sealed, IV, sealed.size - IV)
    }

    /** Wraps the vault key with a PIN or recovery code. */
    fun wrapWithSecret(secret: String, key: ByteArray, iterations: Int = PinHasher.DEFAULT_ITERATIONS): ByteArray {
        val salt = randomBytes(16)
        val kek = Kdf.derive(secret.toCharArray(), salt, iterations)
        return ByteBuffer.allocate(4).putInt(iterations).array() + salt + seal(kek, key)
    }

    fun unwrapWithSecret(secret: String, blob: ByteArray): ByteArray {
        val iterations = ByteBuffer.wrap(blob, 0, 4).int
        val kek = Kdf.derive(secret.toCharArray(), blob.copyOfRange(4, 20), iterations)
        return open(kek, blob.copyOfRange(20, blob.size))
    }

    /** 128 random bits shown once, in groups that are easy to write down. */
    fun newRecoveryCode(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val random = SecureRandom()
        return (1..26).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
    }

    fun normalizeRecoveryCode(input: String) = input.uppercase().filter { it.isLetterOrDigit() }

    private fun chunkIv(index: Long) = ByteBuffer.allocate(IV).putInt(0).putLong(index).array()
    private fun chunkAad(index: Long, last: Boolean) =
        ByteBuffer.allocate(9).putLong(index).put(if (last) 1 else 0).array()

    private fun readChunk(input: InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val n = input.read(buffer, total, buffer.size - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    /** Encrypts [input] to [output] and returns the SHA-256 of the plain data. */
    fun encrypt(master: ByteArray, input: InputStream, output: OutputStream, chunkSize: Int = DEFAULT_CHUNK): ByteArray {
        val fileKey = randomBytes(32)
        val header = ByteBuffer.allocate(HEADER).put(MAGIC).putInt(chunkSize)
        header.put(seal(master, fileKey, MAGIC))
        output.write(header.array())
        val digest = MessageDigest.getInstance("SHA-256")
        var current = ByteArray(chunkSize)
        var next = ByteArray(chunkSize)
        var length = readChunk(input, current)
        var index = 0L
        while (true) {
            val nextLength = if (length == chunkSize) readChunk(input, next) else 0
            val last = nextLength == 0
            digest.update(current, 0, length)
            output.write(cipher(Cipher.ENCRYPT_MODE, fileKey, chunkIv(index), chunkAad(index, last)).doFinal(current, 0, length))
            if (last) break
            val swap = current
            current = next
            next = swap
            length = nextLength
            index++
        }
        output.flush()
        return digest.digest()
    }

    /** Random-access decryption of a vault file. */
    class Reader(private val file: File, master: ByteArray) : AutoCloseable {
        private val raf = RandomAccessFile(file, "r")
        private val chunkSize: Int
        private val fileKey: ByteArray
        private val chunks: Long
        val length: Long
        private var cachedIndex = -1L
        private var cached = ByteArray(0)

        init {
            try {
                val header = ByteArray(HEADER)
                DataInputStream(java.io.FileInputStream(file)).use { it.readFully(header) }
                if (!header.copyOf(4).contentEquals(MAGIC)) throw IOException("Not a vault file")
                chunkSize = ByteBuffer.wrap(header, 4, 4).int
                if (chunkSize !in 1..(16 shl 20)) throw IOException("Damaged vault file")
                fileKey = open(master, header.copyOfRange(8, HEADER), MAGIC)
                val body = file.length() - HEADER
                val stored = chunkSize.toLong() + TAG
                chunks = (body + stored - 1) / stored
                if (chunks < 1 || body - (chunks - 1) * stored < TAG) throw IOException("Damaged vault file")
                length = body - chunks * TAG
            } catch (e: Exception) {
                raf.close()
                throw e
            }
        }

        private fun chunk(index: Long): ByteArray {
            if (index == cachedIndex) return cached
            val stored = chunkSize + TAG
            val offset = HEADER + index * stored
            val size = minOf(stored.toLong(), file.length() - offset).toInt()
            val data = ByteArray(size)
            raf.seek(offset)
            raf.readFully(data)
            cached = cipher(Cipher.DECRYPT_MODE, fileKey, chunkIv(index), chunkAad(index, index == chunks - 1)).doFinal(data)
            cachedIndex = index
            return cached
        }

        /** Returns the number of bytes read, or -1 at the end. */
        fun read(position: Long, target: ByteArray, offset: Int, count: Int): Int {
            if (position >= length) return -1
            val data = chunk(position / chunkSize)
            val start = (position % chunkSize).toInt()
            val n = minOf(count, data.size - start)
            System.arraycopy(data, start, target, offset, n)
            return n
        }

        /** Decrypts everything; fails if any part was changed. */
        fun copyTo(output: OutputStream): ByteArray {
            val digest = MessageDigest.getInstance("SHA-256")
            for (i in 0 until chunks) {
                val data = chunk(i)
                digest.update(data)
                output.write(data)
            }
            output.flush()
            return digest.digest()
        }

        override fun close() {
            fileKey.fill(0)
            cached.fill(0)
            raf.close()
        }
    }
}
