package app.aurora.gallery

import android.Manifest
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import app.aurora.gallery.data.OpsCenter
import app.aurora.gallery.ui.Root
import javax.crypto.Cipher

class MainActivity : FragmentActivity() {
    val state get() = (application as GalleryApp).state

    /** Changes when permissions may have changed, so screens can re-check. */
    var permissionTick by mutableStateOf(0)
        private set
    var inPip by mutableStateOf(false)
        private set

    /** Set by the video player while it can continue in a small window. */
    var pipAllowed = false
        private set
    private var pipShape = android.util.Rational(16, 9)

    private fun pipParams(): PictureInPictureParams {
        val params = PictureInPictureParams.Builder().setAspectRatio(pipShape)
        if (Build.VERSION.SDK_INT >= 31) params.setAutoEnterEnabled(pipAllowed)
        return params.build()
    }

    fun setPip(allowed: Boolean, width: Int = 0, height: Int = 0) {
        pipAllowed = allowed
        // Android refuses windows flatter or taller than about 2.39 to 1.
        if (width > 0 && height > 0) {
            val ratio = (width.toFloat() / height).coerceIn(0.43f, 2.38f)
            pipShape = android.util.Rational((ratio * 1000).toInt(), 1000)
        }
        runCatching { setPictureInPictureParams(pipParams()) }
    }

    fun enterPip() {
        if (runCatching { enterPictureInPictureMode(pipParams()) }.getOrDefault(false) != true) {
            toast("Picture in picture is off for this app in Android's settings")
        }
    }

    private var onPicked: ((Uri) -> Unit)? = null
    private var onApproved: (() -> Unit)? = null

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionTick++
        state.session?.reload()
    }
    private val tree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            // Read access only: the decoy gallery can never change or delete these files.
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            onPicked?.invoke(uri)
        }
        onPicked = null
    }
    private val document = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onPicked?.invoke(uri)
        onPicked = null
    }
    private val consent = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result: ActivityResult ->
        if (result.resultCode == RESULT_OK) onApproved?.invoke()
        onApproved = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Secure by default until a profile says otherwise.
        setSecure(true)
        setContent { Root(this) }
    }

    fun setSecure(secure: Boolean) {
        if (secure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!secure)
    }

    override fun onStart() {
        super.onStart()
        state.onForeground()
        state.openIfUnlocked()
        permissionTick++
    }

    override fun onResume() {
        super.onResume()
        state.onResumed()
        permissionTick++
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            state.onBackground()
            state.relockAlbums()
        }
    }

    val hasMediaAccess: Boolean
        get() {
            val names = if (Build.VERSION.SDK_INT >= 33)
                listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, "android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
            else listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            return names.any { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        }

    fun requestMediaAccess() {
        state.expectExternal()
        val names = when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            )
            Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        // Needed to keep location data intact when copying or encrypting.
        permissions.launch(names + Manifest.permission.ACCESS_MEDIA_LOCATION)
    }

    fun requestPermission(name: String) {
        state.expectExternal()
        permissions.launch(arrayOf(name))
    }

    fun openAllFilesSettings() {
        state.expectExternal()
        startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
    }

    fun openAppSettings() {
        state.expectExternal()
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    fun pickFolder(result: (Uri) -> Unit) {
        state.expectExternal()
        onPicked = result
        tree.launch(null)
    }

    fun pickDocument(types: Array<String>, result: (Uri) -> Unit) {
        state.expectExternal()
        onPicked = result
        document.launch(types)
    }

    /** Shows a system confirmation such as "move to trash" and runs [then] if approved. */
    fun askSystem(sender: IntentSender, then: () -> Unit) {
        state.expectExternal()
        onApproved = then
        consent.launch(IntentSenderRequest.Builder(sender).build())
    }

    fun open(intent: Intent) {
        state.expectExternal()
        try {
            startActivity(intent)
        } catch (e: Exception) {
            toast("No app can do that")
        }
    }

    fun toast(text: String) = android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT).show()

    val canUseBiometric: Boolean
        get() = BiometricManager.from(this).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS

    fun biometric(title: String, cipher: Cipher? = null, success: (Cipher?) -> Unit) {
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) =
                success(result.cryptoObject?.cipher)
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setNegativeButtonText("Use PIN")
            .setConfirmationRequired(false)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()
        if (cipher != null) prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher)) else prompt.authenticate(info)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (pipAllowed && Build.VERSION.SDK_INT < 31) runCatching { enterPictureInPictureMode(pipParams()) }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
    }

    override fun onDestroy() {
        if (isFinishing) {
            state.lock()
            OpsCenter.dismiss()
        }
        super.onDestroy()
    }
}
