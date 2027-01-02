package app.aurora.gallery.extra

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.LayoutInflater
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import app.aurora.gallery.R
import coil3.ImageLoader
import coil3.gif.AnimatedImageDecoder
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage

/**
 * Shows the one photo or video another app asked to open. It never loads the library, so it cannot
 * be used to browse past the app lock or out of the decoy gallery.
 */
class ViewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        // Only content addresses handed over by other apps; never this app's own private files.
        if (intent?.action != Intent.ACTION_VIEW || uri == null || uri.scheme != "content" ||
            uri.authority.orEmpty().startsWith(packageName)
        ) {
            finish()
            return
        }
        if (getSharedPreferences("primary", 0).getBoolean("blockScreenshots", true)) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        enableEdgeToEdge()
        val type = intent.type ?: runCatching { contentResolver.getType(uri) }.getOrNull().orEmpty()
        val name = runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull().orEmpty()
        setContent {
            MaterialTheme(darkColorScheme()) {
                Viewing(uri, type, name)
            }
        }
    }

    @Composable
    private fun Viewing(uri: Uri, type: String, name: String) {
        var bars by remember { mutableStateOf(true) }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (type.startsWith("video/")) Video(uri)
            else {
                val context = LocalContext.current
                val loader = remember {
                    ImageLoader.Builder(context).diskCache(null).components { add(AnimatedImageDecoder.Factory()) }.build()
                }
                ZoomableAsyncImage(uri, name.ifEmpty { "Photo" }, Modifier.fillMaxSize(), imageLoader = loader, onClick = { bars = !bars })
            }
            if (bars) Row(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.5f)).statusBarsPadding().padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton({ finish() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Color.White) }
                Text(name, Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                IconButton({
                    val send = Intent(Intent.ACTION_SEND).setType(type.ifEmpty { "*/*" }).putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = android.content.ClipData.newRawUri(null, uri)
                    runCatching { startActivity(Intent.createChooser(send, "Share")) }
                }) { Icon(Icons.Rounded.Share, "Share", tint = Color.White) }
            }
        }
    }

    @Composable
    private fun Video(uri: Uri) {
        val player = remember {
            ExoPlayer.Builder(this)
                .setAudioAttributes(androidx.media3.common.AudioAttributes.Builder().setUsage(androidx.media3.common.C.USAGE_MEDIA).build(), true)
                .setHandleAudioBecomingNoisy(true)
                .build().apply {
                setMediaItem(MediaItem.fromUri(uri))
                prepare()
                playWhenReady = true
            }
        }
        DisposableEffect(Unit) { onDispose { player.release() } }
        val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
        DisposableEffect(lifecycle) {
            val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) player.pause()
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
        AndroidView(
            factory = {
                (LayoutInflater.from(it).inflate(R.layout.player, null) as PlayerView).also { view ->
                    view.player = player
                    view.useController = true
                }
            },
            modifier = Modifier.fillMaxSize().systemBarsPadding(),
        )
    }
}
