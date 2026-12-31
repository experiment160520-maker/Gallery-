package app.aurora.gallery.core

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** A stored secret check. It never contains the PIN itself. */
data class PinRecord(val salt: ByteArray, val hash: ByteArray, val iterations: Int) {
    fun encode(): String = "$iterations:${salt.toHex()}:${hash.toHex()}"

    companion object {
        fun decode(text: String): PinRecord {
            val parts = text.split(':')
            require(parts.size == 3) { "Bad PIN record" }
            return PinRecord(parts[1].hexToBytes(), parts[2].hexToBytes(), parts[0].toInt())
        }
    }
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

fun String.hexToBytes(): ByteArray {
    require(length % 2 == 0)
    return ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

object Kdf {
    fun derive(secret: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(secret, salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}

/**
 * PBKDF2 followed by an optional device-bound "pepper". On a phone the pepper is an HMAC with an
 * Android Keystore key, so a copy of the stored record cannot be brute-forced on another machine.
 */
class PinHasher(
    private val iterations: Int = DEFAULT_ITERATIONS,
    private val pepper: (ByteArray) -> ByteArray = { it },
) {
    fun create(pin: String): PinRecord {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return PinRecord(salt, pepper(Kdf.derive(pin.toCharArray(), salt, iterations)), iterations)
    }

    fun verify(pin: String, record: PinRecord): Boolean =
        MessageDigest.isEqual(pepper(Kdf.derive(pin.toCharArray(), record.salt, record.iterations)), record.hash)

    companion object {
        /**
         * Protection against offline guessing comes mainly from the Keystore pepper, so this is set
         * to keep unlocking quick on modest phones.
         */
        const val DEFAULT_ITERATIONS = 120_000
    }
}

enum class Profile { PRIMARY, DECOY }

object PinRules {
    const val MIN = 4
    const val MAX = 12
    fun isValid(pin: String) = pin.length in MIN..MAX && pin.all { it in '0'..'9' }
}

/** Decides which profile a PIN opens. Both records are always checked to keep timing even. */
class PinGate(private val hasher: PinHasher) {
    // Used when there is no decoy, so that the time taken does not reveal whether one exists.
    private val dummy = PinRecord(ByteArray(16), ByteArray(32), PinHasher.DEFAULT_ITERATIONS)

    fun match(pin: String, primary: PinRecord?, decoy: PinRecord?): Profile? {
        // Both checks run at the same time, so unlocking takes as long as one check.
        val second = java.util.concurrent.FutureTask { hasher.verify(pin, decoy ?: dummy) }
        Thread(second).start()
        val p = primary != null && hasher.verify(pin, primary)
        val d = second.get() && decoy != null
        return when {
            p -> Profile.PRIMARY
            d -> Profile.DECOY
            else -> null
        }
    }
}

/** Failed-attempt delays. It only ever delays; it never wipes or permanently locks anything. */
data class LockoutState(val failures: Int = 0, val lockedUntilMs: Long = 0, val bootId: Int = 0)

object LockoutPolicy {
    const val FREE_ATTEMPTS = 4

    fun delayForFailures(failures: Int): Long = when {
        failures <= FREE_ATTEMPTS -> 0L
        failures == 5 -> 30_000L
        failures == 6 -> 60_000L
        failures == 7 -> 5 * 60_000L
        failures == 8 -> 15 * 60_000L
        else -> 60 * 60_000L
    }

    /** [nowMs] is time since boot, so changing the phone clock does not skip a delay. */
    fun remaining(state: LockoutState, nowMs: Long, bootId: Int): Long {
        val delay = delayForFailures(state.failures)
        if (delay == 0L) return 0
        // After a reboot the stored deadline is meaningless, so the whole delay starts again.
        if (state.bootId != bootId) return (delay - nowMs).coerceAtLeast(0)
        return (state.lockedUntilMs - nowMs).coerceIn(0, delay)
    }

    fun onFailure(state: LockoutState, nowMs: Long, bootId: Int): LockoutState {
        val failures = state.failures + 1
        return LockoutState(failures, nowMs + delayForFailures(failures), bootId)
    }
}

/** When should the app lock again after leaving the screen? */
object LockPolicy {
    /** Time allowed in a system dialog or picker that the app itself opened. */
    const val EXTERNAL_GRACE_MS = 2 * 60_000L

    fun shouldLock(backgroundedForMs: Long, timeoutMs: Long, launchedExternalScreen: Boolean): Boolean =
        backgroundedForMs >= if (launchedExternalScreen) maxOf(timeoutMs, EXTERNAL_GRACE_MS) else timeoutMs
}
