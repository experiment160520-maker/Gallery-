package app.aurora.gallery.security

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import app.aurora.gallery.core.*
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Keys that live inside Android Keystore and cannot be read out, even by this app. */
object Keystore {
    private const val PEPPER = "aurora.pin.pepper"
    private const val VAULT = "aurora.vault.wrap"
    private const val BIO = "aurora.vault.bio"

    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun existing(alias: String) = store().getKey(alias, null) as SecretKey?

    @Synchronized
    private fun hmacKey(): SecretKey = existing(PEPPER) ?: KeyGenerator.getInstance("HmacSHA256", "AndroidKeyStore").run {
        init(KeyGenParameterSpec.Builder(PEPPER, KeyProperties.PURPOSE_SIGN).build())
        generateKey()
    }

    private fun aesSpec(alias: String) = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)

    private fun aesKey(alias: String, biometric: Boolean): SecretKey =
        existing(alias) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            val spec = aesSpec(alias)
            if (biometric) spec.setUserAuthenticationRequired(true)
                .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                .setInvalidatedByBiometricEnrollment(true)
            init(spec.build())
            generateKey()
        }

    fun pepper(input: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(hmacKey())
        doFinal(input)
    }

    fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, aesKey(VAULT, false))
        return cipher.iv + cipher.doFinal(plain)
    }

    fun open(sealed: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, aesKey(VAULT, false), GCMParameterSpec(128, sealed, 0, 12))
        return cipher.doFinal(sealed, 12, sealed.size - 12)
    }

    fun biometricEncryptCipher(): Cipher {
        store().deleteEntry(BIO)
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, aesKey(BIO, true)) }
    }

    fun biometricDecryptCipher(iv: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, aesKey(BIO, true), GCMParameterSpec(128, iv)) }
}

/**
 * PIN records, lockout counters, the wrapped vault key and the decoy folder choice.
 * Stored in a small private preferences file that is excluded from backups.
 */
class SecurityStore(private val context: Context, fileName: String = "security") {
    private val prefs = context.getSharedPreferences(fileName, Context.MODE_PRIVATE)
    private val hasher = PinHasher(pepper = Keystore::pepper)
    private val gate = PinGate(hasher)

    sealed interface Attempt {
        data class Success(val profile: Profile) : Attempt
        data class Wrong(val waitMs: Long) : Attempt
        data class Wait(val waitMs: Long) : Attempt
    }

    private fun record(key: String) = prefs.getString(key, null)?.let { PinRecord.decode(it) }
    private fun bytes(key: String) = prefs.getString(key, null)?.let { Base64.decode(it, Base64.NO_WRAP) }
    private fun b64(data: ByteArray) = Base64.encodeToString(data, Base64.NO_WRAP)

    val hasPin get() = prefs.contains(PRIMARY)
    val hasDecoy get() = prefs.contains(DECOY) && decoyFolders.isNotEmpty()
    val decoyFolders: List<Uri> get() = prefs.getString(DECOY_URI, null)?.split('\n')?.filter { it.isNotEmpty() }?.map { Uri.parse(it) }.orEmpty()

    /** Digits in each PIN, or 0 if not known yet. Used to unlock as soon as the last digit is typed. */
    val primaryLength get() = prefs.getInt(PRIMARY_LENGTH, 0)
    val decoyLength get() = prefs.getInt(DECOY_LENGTH, 0)
    val autoSubmitLength get() = maxOf(primaryLength, if (hasDecoy) decoyLength else 0)
    val appLock get() = hasPin && (prefs.getBoolean(APP_LOCK, true) || hasDecoy)
    val biometricUnlock get() = hasPin && prefs.getBoolean(BIOMETRIC, false)
    val vaultBiometric get() = prefs.contains(VAULT_BIO)

    fun setAppLock(enabled: Boolean) = prefs.edit().putBoolean(APP_LOCK, enabled).apply()
    fun setBiometricUnlock(enabled: Boolean) = prefs.edit().putBoolean(BIOMETRIC, enabled).apply()

    private val bootId get() = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

    private fun lockout() = LockoutState(prefs.getInt(FAILS, 0), prefs.getLong(UNTIL, 0), prefs.getInt(BOOT, 0))

    fun waitMs(): Long = LockoutPolicy.remaining(lockout(), SystemClock.elapsedRealtime(), bootId)

    /** Runs a check with rate limiting. commit() makes sure a force-stop cannot undo a counted failure. */
    @Synchronized
    private fun <T> limited(clears: (T) -> Boolean = { true }, check: () -> T?): Pair<T?, Long> {
        val now = SystemClock.elapsedRealtime()
        val current = lockout()
        val waiting = LockoutPolicy.remaining(current, now, bootId)
        if (waiting > 0) return null to waiting
        val result = check()
        if (result != null) {
            if (clears(result)) prefs.edit().remove(FAILS).remove(UNTIL).remove(BOOT).commit()
            return result to 0L
        }
        val next = LockoutPolicy.onFailure(current, now, bootId)
        prefs.edit().putInt(FAILS, next.failures).putLong(UNTIL, next.lockedUntilMs).putInt(BOOT, next.bootId).commit()
        return null to -LockoutPolicy.delayForFailures(next.failures)
    }

    private fun <T> outcome(pair: Pair<T?, Long>, success: (T) -> Attempt): Attempt {
        val (value, wait) = pair
        return when {
            value != null -> success(value)
            wait > 0 -> Attempt.Wait(wait)
            else -> Attempt.Wrong(-wait)
        }
    }

    /** The decoy PIN does not reset the counter, or it could be used to keep guessing the main PIN. */
    fun unlock(pin: String): Attempt = outcome(limited<Profile>(clears = { it == Profile.PRIMARY }) {
        gate.match(pin, record(PRIMARY), if (hasDecoy) record(DECOY) else null)
    }) {
        val key = if (it == Profile.PRIMARY) PRIMARY_LENGTH else DECOY_LENGTH
        if (prefs.getInt(key, 0) != pin.length) prefs.edit().putInt(key, pin.length).apply()
        Attempt.Success(it)
    }

    /** Creates the primary PIN and the vault key. Returns the recovery code, shown to the user once. */
    fun createPrimary(pin: String): String {
        require(PinRules.isValid(pin))
        check(!hasPin) { "A PIN already exists" }
        val master = VaultCrypto.randomBytes(32)
        val code = VaultCrypto.newRecoveryCode()
        saveSecrets(pin, code, master)
        master.fill(0)
        return code
    }

    private fun saveSecrets(pin: String, code: String, master: ByteArray) {
        check(
            prefs.edit()
                .putString(PRIMARY, hasher.create(pin).encode())
                .putInt(PRIMARY_LENGTH, pin.length)
                .putString(RECOVERY, hasher.create(code).encode())
                .putString(VAULT_PIN, b64(Keystore.seal(VaultCrypto.wrapWithSecret(pin, master))))
                .putString(VAULT_CODE, b64(Keystore.seal(VaultCrypto.wrapWithSecret(code, master))))
                .commit()
        ) { "Could not save security settings" }
    }

    /** Returns the vault key if [pin] is the primary PIN. */
    fun vaultKey(pin: String): Pair<ByteArray?, Long> = limited {
        val primary = record(PRIMARY) ?: return@limited null
        if (!hasher.verify(pin, primary)) null
        else VaultCrypto.unwrapWithSecret(pin, Keystore.open(bytes(VAULT_PIN)!!))
    }

    /** Replaces the recovery code. Returns null if [pin] is not the main PIN. */
    fun newRecoveryCode(pin: String): Pair<String?, Long> {
        val (master, wait) = vaultKey(pin)
        if (master == null) return null to wait
        val code = VaultCrypto.newRecoveryCode()
        check(
            prefs.edit()
                .putString(RECOVERY, hasher.create(code).encode())
                .putString(VAULT_CODE, b64(Keystore.seal(VaultCrypto.wrapWithSecret(code, master))))
                .commit()
        )
        master.fill(0)
        return code to 0L
    }

    fun changePrimary(oldPin: String, newPin: String): String? {
        if (!PinRules.isValid(newPin)) return "Use ${PinRules.MIN} to ${PinRules.MAX} digits"
        record(DECOY)?.let { if (hasher.verify(newPin, it)) return "Choose a different PIN" }
        if (hasDecoy && decoyLength > 0 && newPin.length != decoyLength) return "Use $decoyLength digits, the same as your decoy PIN"
        val (master, wait) = vaultKey(oldPin)
        if (master == null) return if (wait > 0) "Too many attempts. Try later." else "Current PIN is wrong"
        check(
            prefs.edit()
                .putString(PRIMARY, hasher.create(newPin).encode())
                .putInt(PRIMARY_LENGTH, newPin.length)
                .putString(VAULT_PIN, b64(Keystore.seal(VaultCrypto.wrapWithSecret(newPin, master))))
                .commit()
        )
        master.fill(0)
        return null
    }

    /** Forgotten PIN: the long recovery code sets a new one. Vault content is kept. */
    fun recover(input: String, newPin: String): Attempt {
        val code = VaultCrypto.normalizeRecoveryCode(input)
        require(PinRules.isValid(newPin))
        return outcome(limited {
            val stored = record(RECOVERY) ?: return@limited null
            if (!hasher.verify(code, stored)) return@limited null
            val master = VaultCrypto.unwrapWithSecret(code, Keystore.open(bytes(VAULT_CODE)!!))
            // The decoy PIN is removed if it matches the new one, so the two never collide.
            if (record(DECOY)?.let { hasher.verify(newPin, it) } == true) disableDecoy()
            saveSecrets(newPin, code, master)
            master.fill(0)
            true
        }) { Attempt.Success(Profile.PRIMARY) }
    }

    fun setDecoy(pin: String, folder: Uri): String? = setDecoy(pin, listOf(folder))

    fun setDecoy(pin: String, folders: List<Uri>): String? {
        if (!hasPin) return "Set the main PIN first"
        if (!PinRules.isValid(pin)) return "Use ${PinRules.MIN} to ${PinRules.MAX} digits"
        if (folders.isEmpty()) return "Choose at least one folder"
        if (hasher.verify(pin, record(PRIMARY)!!)) return "Choose a different PIN"
        if (primaryLength > 0 && pin.length != primaryLength) return "Use $primaryLength digits, the same as your main PIN"
        prefs.edit().putString(DECOY, hasher.create(pin).encode()).putInt(DECOY_LENGTH, pin.length).commit()
        setDecoyFolders(folders)
        // A fingerprint always opens the main gallery, so it is switched off until chosen again.
        setBiometricUnlock(false)
        return null
    }

    /** Replaces the folders the decoy may show and gives up access to the ones removed. */
    fun setDecoyFolders(folders: List<Uri>) {
        require(folders.isNotEmpty())
        release(decoyFolders - folders.toSet())
        prefs.edit().putString(DECOY_URI, folders.distinct().joinToString("\n")).commit()
    }

    fun release(folders: Collection<Uri>) {
        for (folder in folders) runCatching {
            context.contentResolver.releasePersistableUriPermission(folder, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun testDecoy(pin: String): Boolean = record(DECOY)?.let { hasher.verify(pin, it) } ?: false

    fun disableDecoy() {
        release(decoyFolders)
        prefs.edit().remove(DECOY).remove(DECOY_URI).remove(DECOY_LENGTH).commit()
    }

    fun saveVaultBiometric(cipher: Cipher, master: ByteArray) {
        prefs.edit().putString(VAULT_BIO, b64(cipher.iv + cipher.doFinal(master))).commit()
    }

    fun vaultBiometricData(): Pair<ByteArray, ByteArray>? =
        bytes(VAULT_BIO)?.let { it.copyOfRange(0, 12) to it.copyOfRange(12, it.size) }

    fun clearVaultBiometric() = prefs.edit().remove(VAULT_BIO).apply()

    private companion object {
        const val PRIMARY = "pin.primary"
        const val DECOY = "pin.decoy"
        const val RECOVERY = "pin.recovery"
        const val DECOY_URI = "decoy.folder"
        const val APP_LOCK = "lock.app"
        const val BIOMETRIC = "lock.bio"
        const val PRIMARY_LENGTH = "pin.primary.length"
        const val DECOY_LENGTH = "pin.decoy.length"
        const val FAILS = "fail.count"
        const val UNTIL = "fail.until"
        const val BOOT = "fail.boot"
        const val VAULT_PIN = "vault.pin"
        const val VAULT_CODE = "vault.code"
        const val VAULT_BIO = "vault.bio"
    }
}
