@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.aurora.gallery.ui

import kotlinx.coroutines.ensureActive
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.Image
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.view.LayoutInflater
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.*
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.aurora.gallery.R
import app.aurora.gallery.core.MediaItem as GalleryItem
import app.aurora.gallery.core.formatDuration
import app.aurora.gallery.data.MediaJobs
import app.aurora.gallery.data.Thumb
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** What to play. [factory] supplies decrypted data for vault videos; [item] is null for those. */
class PlayItem(val id: Long, val title: String, val uri: Uri, val item: GalleryItem?, val factory: DataSource.Factory? = null)

private val SPEEDS = listOf(25, 50, 75, 100, 125, 150, 175, 200, 300, 400)
private val SCALES = listOf("Fit" to AspectRatioFrameLayout.RESIZE_MODE_FIT, "Crop" to AspectRatioFrameLayout.RESIZE_MODE_ZOOM, "Stretch" to AspectRatioFrameLayout.RESIZE_MODE_FILL)

private data class TrackChoice(val label: String, val group: Tracks.Group, val index: Int)

@Composable
fun VideoPlayer(
    actions: Actions,
    video: PlayItem,
    onClose: () -> Unit,
    onPrevious: (() -> Unit)? = null,
    onNext: (() -> Unit)? = null,
    playlist: List<GalleryItem> = emptyList(),
    onSelect: (GalleryItem) -> Unit = {},
) {
    val activity = actions.activity
    val prefs = actions.session.prefs
    val context = activity
    val scope = rememberCoroutineScope()
    val audio = remember { context.getSystemService(AudioManager::class.java) }

    var failure by remember { mutableStateOf<String?>(null) }
    var isPlaying by remember { mutableStateOf(true) }
    var position by remember { mutableLongStateOf(0) }
    var duration by remember { mutableLongStateOf(0) }
    var tracks by remember { mutableStateOf(Tracks.EMPTY) }
    var controls by remember { mutableStateOf(true) }
    var touched by remember { mutableIntStateOf(0) }
    var locked by remember { mutableStateOf(false) }
    var muted by remember { mutableStateOf(false) }
    var scaleMode by remember { mutableIntStateOf(0) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var loopA by remember { mutableStateOf<Long?>(null) }
    var loopB by remember { mutableStateOf<Long?>(null) }
    var sleepAt by remember { mutableStateOf<Long?>(null) }
    var sleepMinutes by remember { mutableIntStateOf(0) }
    var hint by remember { mutableStateOf("") }
    var scrub by remember { mutableStateOf<Float?>(null) }
    var holding by remember { mutableStateOf(false) }
    var mirrored by remember { mutableStateOf(false) }
    var turned by remember { mutableIntStateOf(0) }
    var sphere by remember { mutableStateOf(false) }
    var boost by remember { mutableIntStateOf(0) }
    var enhancer by remember { mutableStateOf<android.media.audiofx.LoudnessEnhancer?>(null) }
    var menu by remember { mutableStateOf(false) }
    var speedMenu by remember { mutableStateOf(false) }
    var choosingTrack by remember { mutableStateOf(false) }
    var jumping by remember { mutableStateOf(false) }
    var listing by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<List<String>?>(null) }
    var videoSize by remember { mutableStateOf(0 to 0) }
    val next by rememberUpdatedState(onNext)

    val player = remember {
        ExoPlayer.Builder(context)
            // Fall back to another decoder if the first one fails.
            .setRenderersFactory(DefaultRenderersFactory(context).setEnableDecoderFallback(true))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    fun load(subtitle: Uri? = null) {
        val builder = MediaItem.Builder().setUri(video.uri)
        if (subtitle != null) {
            val name = subtitle.lastPathSegment.orEmpty().lowercase()
            val type = when {
                name.endsWith(".vtt") -> MimeTypes.TEXT_VTT
                name.endsWith(".ass") || name.endsWith(".ssa") -> MimeTypes.TEXT_SSA
                else -> MimeTypes.APPLICATION_SUBRIP
            }
            builder.setSubtitleConfigurations(
                listOf(MediaItem.SubtitleConfiguration.Builder(subtitle).setMimeType(type).setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build())
            )
        }
        val factory = video.factory
        if (factory != null) player.setMediaSource(ProgressiveMediaSource.Factory(factory).createMediaSource(builder.build()))
        else player.setMediaItem(builder.build())
        player.prepare()
    }

    fun show(text: String) {
        hint = text
    }

    fun seekBy(ms: Long) {
        player.seekTo((player.currentPosition + ms).coerceIn(0, maxOf(player.duration, 0)))
        show(if (ms > 0) "+${ms / 1000}s" else "${ms / 1000}s")
    }

    DisposableEffect(Unit) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onTracksChanged(value: Tracks) {
                tracks = value
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED && prefs.autoNext.value) next?.invoke()
            }

            override fun onVideoSizeChanged(value: VideoSize) {
                videoSize = value.width to value.height
            }

            override fun onPlayerError(error: PlaybackException) {
                failure = "This video can't be played on this phone (${error.errorCodeName}). Try “Open with another app”."
            }
        }
        player.addListener(listener)
        load()
        player.setPlaybackSpeed(prefs.videoSpeed.value / 100f)
        player.repeatMode = if (prefs.videoRepeat.value) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        val saved = prefs.position(video.id)
        if (saved > 0) player.seekTo(saved)
        player.playWhenReady = true
        val orientation = activity.requestedOrientation
        val brightness = activity.window.attributes.screenBrightness
        onDispose {
            if (video.item != null) prefs.savePosition(video.id, if (player.currentPosition > player.duration - 3000) 0 else player.currentPosition)
            activity.setPip(false)
            runCatching { enhancer?.release() }
            activity.requestedOrientation = orientation
            activity.window.attributes = activity.window.attributes.apply { screenBrightness = brightness }
            player.removeListener(listener)
            player.release()
        }
    }

    // Stop sound as soon as the app leaves the screen.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) player.pause() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    // Picture-in-picture would show content outside the lock, so it is off unless chosen.
    LaunchedEffect(isPlaying, prefs.allowPip.value, videoSize) { activity.setPip(prefs.allowPip.value && isPlaying && video.item != null, videoSize.first, videoSize.second) }

    LaunchedEffect(Unit) {
        while (true) {
            position = player.currentPosition
            duration = player.duration.coerceAtLeast(0)
            val a = loopA
            val b = loopB
            if (a != null && b != null && position >= b) player.seekTo(a)
            sleepAt?.let {
                if (System.currentTimeMillis() >= it) {
                    player.pause()
                    sleepAt = null
                    sleepMinutes = 0
                    show("Sleep timer: paused")
                }
            }
            delay(200)
        }
    }
    // Controls stay up while one of their menus is open.
    LaunchedEffect(controls, touched, isPlaying, menu, speedMenu, choosingTrack, sphere) {
        // In the 360° view touches move the picture, so the controls stay on screen.
        if (controls && isPlaying && !menu && !speedMenu && !choosingTrack && !sphere) {
            delay(4000)
            controls = false
        }
    }
    LaunchedEffect(hint) {
        if (hint.isNotEmpty()) {
            delay(900)
            hint = ""
        }
    }
    BackHandler { if (locked) show("Controls are locked") else onClose() }

    Box(Modifier.fillMaxSize().background(Color.Black).testTag("player")) {
        if (sphere) AndroidView(
            factory = { (LayoutInflater.from(it).inflate(R.layout.player360, null) as PlayerView).also { view -> view.player = player } },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize(),
        ) else AndroidView(
            factory = { (LayoutInflater.from(it).inflate(R.layout.player, null) as PlayerView).also { view -> view.player = player } },
            update = { it.resizeMode = SCALES[scaleMode].second },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize().graphicsLayer {
                rotationZ = turned.toFloat()
                val fit = if (turned % 180 != 0) minOf(this.size.width / this.size.height, this.size.height / this.size.width) else 1f
                scaleX = zoom * fit * if (mirrored) -1f else 1f
                scaleY = zoom * fit
            },
        )
        // Gesture layer: tap for controls, double-tap to seek or pause, hold for 2x,
        // swipe sideways to seek, swipe up or down for brightness (left) and volume (right).
        if (!sphere) Box(
            Modifier.fillMaxSize()
                .pointerInput(locked) {
                    detectTapGestures(
                        onTap = { controls = !controls },
                        onDoubleTap = { at ->
                            if (!locked) {
                                val step = prefs.seekSeconds.value * 1000L
                                when {
                                    at.x < size.width * 0.35f -> seekBy(-step)
                                    at.x > size.width * 0.65f -> seekBy(step)
                                    else -> if (player.isPlaying) player.pause() else player.play()
                                }
                            }
                        },
                        onPress = {
                            val faster = scope.launch {
                                delay(500)
                                if (!locked && player.isPlaying) {
                                    player.setPlaybackSpeed(prefs.holdSpeed.value / 100f)
                                    holding = true
                                }
                            }
                            tryAwaitRelease()
                            faster.cancel()
                            holding = false
                            player.setPlaybackSpeed(prefs.videoSpeed.value / 100f)
                        },
                        onLongPress = {},
                    )
                }
                .pointerInput(locked) {
                    if (locked) return@pointerInput
                    var startX = 0f
                    var totalX = 0f
                    var totalY = 0f
                    var axis = 0
                    var base = 0f
                    var from = 0L
                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    detectDragGestures(
                        onDragStart = {
                            startX = it.x
                            totalX = 0f
                            totalY = 0f
                            axis = 0
                            from = player.currentPosition
                        },
                        onDragEnd = {
                            if (axis == 1) player.seekTo((from + (totalX / size.width * 90_000).toLong()).coerceIn(0, maxOf(player.duration, 0)))
                        },
                    ) { change, amount ->
                        change.consume()
                        totalX += amount.x
                        totalY += amount.y
                        if (axis == 0) {
                            axis = if (abs(totalX) > abs(totalY)) 1 else 2
                            base = if (startX < size.width / 2) activity.window.attributes.screenBrightness.takeIf { it >= 0 } ?: 0.5f
                            else audio.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat()
                        }
                        if (axis == 1) {
                            val to = (from + (totalX / size.width * 90_000).toLong()).coerceIn(0, maxOf(player.duration, 0))
                            show("${formatDuration(to)} / ${formatDuration(player.duration)}")
                        } else {
                            val level = (base - totalY / (size.height * 0.7f)).coerceIn(0f, 1f)
                            if (startX < size.width / 2) {
                                activity.window.attributes = activity.window.attributes.apply {
                                    screenBrightness = level.coerceAtLeast(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_OFF + 1.02f)
                                }
                                show("Brightness ${(level * 100).toInt()}%")
                            } else {
                                audio.setStreamVolume(AudioManager.STREAM_MUSIC, (level * max).toInt(), 0)
                                show("Volume ${(level * 100).toInt()}%")
                            }
                        }
                    }
                }
                .pointerInput(locked) {
                    if (!locked) detectTransformGestures { _, _, change, _ -> if (change != 1f) zoom = (zoom * change).coerceIn(1f, 4f) }
                },
        )

        // A small marker at the very top edge, so the picture stays clear while sped up.
        if (holding && !activity.inPip) Text(
            "${prefs.holdSpeed.value / 100f}× ▶▶", color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 6.dp),
        )
        if (hint.isNotEmpty() && !activity.inPip) Text(
            hint, color = Color.White, style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.65f), LocalLook.current.theme.shape).padding(18.dp, 10.dp),
        )
        failure?.let {
            Panel(Modifier.align(Alignment.Center).padding(24.dp)) { Text(it, Modifier.padding(18.dp)) }
        }

        if (activity.inPip) return@Box
        if (controls && locked) FilledTonalIconButton({ locked = false }, Modifier.align(Alignment.CenterStart).padding(20.dp)) {
            Icon(Icons.Rounded.Lock, "Unlock controls")
        }
        if (controls && !locked) {
            fun touch() {
                touched++
            }
            Row(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).statusBarsPadding(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Close player", tint = Color.White) }
                Text(video.title, Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                if (video.item != null && prefs.allowPip.value) IconButton({ activity.enterPip() }) {
                    Icon(Icons.Rounded.PictureInPictureAlt, "Picture in picture", tint = Color.White)
                }
                IconButton({ locked = true }) { Icon(Icons.Rounded.LockOpen, "Lock controls", tint = Color.White) }
                IconButton({
                    muted = !muted
                    player.volume = if (muted) 0f else 1f
                }) { Icon(if (muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp, if (muted) "Unmute" else "Mute", tint = Color.White) }
                IconButton({
                    activity.requestedOrientation = if (activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                }) { Icon(Icons.Rounded.ScreenRotation, "Rotate screen", tint = Color.White) }
                Box {
                    IconButton({ menu = true; touch() }) { Icon(Icons.Rounded.MoreVert, "More video options", tint = Color.White) }
                    DropdownMenu(menu, { menu = false }) {
                        @Composable
                        fun entry(label: String, run: () -> Unit) = DropdownMenuItem({ Text(label) }, { menu = false; touch(); run() })
                        if (playlist.size > 1) entry("Video list") { listing = true }
                        entry("Jump to time") { jumping = true }
                        if (video.item != null && actions.session.primary) entry("Make GIF from here") {
                            player.pause()
                            actions.ask = Ask.Gif(listOf(video.item), player.currentPosition)
                        }
                        entry(if (prefs.autoNext.value) "Play next automatically: on" else "Play next automatically: off") { prefs.autoNext.value = !prefs.autoNext.value }
                        entry("Hold speed: ${prefs.holdSpeed.value / 100f}×") {
                            prefs.holdSpeed.value = listOf(150, 200, 300).let { it[(it.indexOf(prefs.holdSpeed.value) + 1) % it.size] }
                        }
                        entry(if (mirrored) "Mirror: on" else "Mirror: off") { mirrored = !mirrored }
                        entry("Turn picture 90°") { turned = (turned + 90) % 360 }
                        entry("Volume boost: ${listOf("off", "medium", "high")[boost]}") {
                            val to = (boost + 1) % 3
                            runCatching {
                                val effect = enhancer ?: android.media.audiofx.LoudnessEnhancer(player.audioSessionId).also { enhancer = it }
                                effect.setTargetGain(to * 600)
                                effect.setEnabled(to > 0)
                                boost = to
                            }.onFailure { show("Volume boost is not available on this phone") }
                        }
                        entry(if (sphere) "360° view: on" else "360° view: off") {
                            sphere = !sphere
                            controls = true
                        }
                        entry("Reset zoom and picture") { zoom = 1f; mirrored = false; turned = 0; scaleMode = 0 }
                        if (video.item != null) entry("Share") { scope.launch { actions.share(listOf(video.item)) } }
                        entry("Video details") {
                            details = listOfNotNull(
                                video.title,
                                player.videoFormat?.let { "Picture: ${it.width} × ${it.height}, ${it.sampleMimeType?.substringAfter('/')}" },
                                player.videoFormat?.frameRate?.takeIf { it > 0 }?.let { "Frames per second: ${"%.1f".format(it)}" },
                                player.audioFormat?.let { "Sound: ${it.sampleMimeType?.substringAfter('/')}, ${it.channelCount} channels" },
                                "Length: ${formatDuration(player.duration.coerceAtLeast(0))}",
                            )
                        }
                    }
                }
            }

            Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
                if (onPrevious != null) IconButton(onPrevious) { Icon(Icons.Rounded.SkipPrevious, "Previous video", tint = Color.White) }
                IconButton({ seekBy(-prefs.seekSeconds.value * 1000L); touch() }) { Icon(Icons.Rounded.FastRewind, "Back ${prefs.seekSeconds.value} seconds", tint = Color.White) }
                FilledIconButton({
                    if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                    if (player.isPlaying) player.pause() else player.play()
                    touch()
                }, Modifier.size(72.dp)) { Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (isPlaying) "Pause" else "Play", Modifier.size(40.dp)) }
                IconButton({ seekBy(prefs.seekSeconds.value * 1000L); touch() }) { Icon(Icons.Rounded.FastForward, "Forward ${prefs.seekSeconds.value} seconds", tint = Color.White) }
                if (onNext != null) IconButton(onNext) { Icon(Icons.Rounded.SkipNext, "Next video", tint = Color.White) }
            }

            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.6f)).navigationBarsPadding().padding(horizontal = 10.dp)) {
                if (video.item != null && duration > 2000) PreviewStrip(actions, video.item, duration, position) {
                    player.seekTo(it)
                    touch()
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(formatDuration(position), color = Color.White)
                    Slider(
                        value = scrub ?: if (duration > 0) position.toFloat() / duration else 0f,
                        onValueChange = {
                            scrub = it
                            touch()
                        },
                        onValueChangeFinished = {
                            scrub?.let { player.seekTo((it * duration).toLong()) }
                            scrub = null
                        },
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    )
                    Text(formatDuration(duration), color = Color.White)
                }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    Box {
                        TextButton({ speedMenu = true; touch() }) { Text("Speed ${prefs.videoSpeed.value / 100f}×") }
                        DropdownMenu(speedMenu, { speedMenu = false }) {
                            for (speed in SPEEDS) DropdownMenuItem({ Text("${speed / 100f}×") }, {
                                speedMenu = false
                                prefs.videoSpeed.value = speed
                                player.setPlaybackSpeed(speed / 100f)
                            })
                        }
                    }
                    TextButton({ scaleMode = (scaleMode + 1) % SCALES.size; zoom = 1f; touch() }) { Text("Screen: ${SCALES[scaleMode].first}") }
                    TextButton({
                        prefs.videoRepeat.value = !prefs.videoRepeat.value
                        player.repeatMode = if (prefs.videoRepeat.value) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                        touch()
                    }) { Text(if (prefs.videoRepeat.value) "Repeat: on" else "Repeat: off") }
                    TextButton({
                        when {
                            loopA == null -> loopA = player.currentPosition
                            loopB == null && player.currentPosition > loopA!! -> loopB = player.currentPosition
                            else -> {
                                loopA = null
                                loopB = null
                            }
                        }
                        touch()
                    }) { Text(if (loopA == null) "A-B loop" else if (loopB == null) "Set B" else "Clear A-B") }
                    TrackMenu("Audio", tracks, C.TRACK_TYPE_AUDIO, player) { choosingTrack = it; touch() }
                    TrackMenu("Subtitles", tracks, C.TRACK_TYPE_TEXT, player) { choosingTrack = it; touch() }
                    if (video.factory == null && actions.session.primary) TextButton({
                        activity.pickDocument(arrayOf("*/*")) { load(it) }
                    }) { Text("Load subtitle file") }
                    TextButton({ player.pause(); seekBy(-33); show("Frame back") }) { Text("‹ Frame") }
                    TextButton({ player.pause(); seekBy(33); show("Frame forward") }) { Text("Frame ›") }
                    if (video.item != null && actions.session.primary) TextButton({
                        val at = player.currentPosition
                        scope.launch {
                            val saved = withContext(Dispatchers.IO) { runCatching { saveFrame(actions, video.item, at) }.isSuccess }
                            show(if (saved) "Frame saved to Pictures/Aurora Frames" else "Could not save the frame")
                        }
                    }) { Text("Save frame") }
                    TextButton({
                        sleepMinutes = listOf(0, 15, 30, 60).let { it[(it.indexOf(sleepMinutes) + 1) % it.size] }
                        sleepAt = if (sleepMinutes == 0) null else System.currentTimeMillis() + sleepMinutes * 60_000L
                        touch()
                    }) { Text(if (sleepMinutes == 0) "Sleep timer" else "Sleep: $sleepMinutes min") }
                    TextButton({
                        prefs.seekSeconds.value = listOf(5, 10, 30).let { it[(it.indexOf(prefs.seekSeconds.value) + 1) % it.size] }
                        touch()
                    }) { Text("Skip: ${prefs.seekSeconds.value}s") }
                    if (video.item != null && prefs.allowPip.value) TextButton({ activity.enterPip() }) { Text("Pop out") }
                }
            }
        }
    }

    if (listing) VideoList(actions, playlist, video.id, { listing = false; onSelect(it) }) { listing = false }
    if (jumping) TextEntry("Jump to time (minutes:seconds)", formatDuration(position), "Go", { jumping = false }) {
        jumping = false
        val to = parseTime(it)
        if (to == null) actions.activity.toast("Type a time like 1:30") else player.seekTo(to.coerceIn(0, maxOf(player.duration, 0)))
    }
    details?.let { lines ->
        AlertDialog(
            onDismissRequest = { details = null },
            title = { Text("Video details") },
            text = { Column { for (line in lines) Text(line) } },
            confirmButton = { TextButton({ details = null }) { Text("Close") } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VideoList(actions: Actions, videos: List<GalleryItem>, current: Long, select: (GalleryItem) -> Unit, dismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = dismiss) {
        LazyColumn(Modifier.fillMaxWidth()) {
            items(videos.size, key = { videos[it].id }) { i ->
                val video = videos[i]
                ListItem(
                    headlineContent = { Text(video.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) },
                    supportingContent = { Text((if (video.id == current) "Playing · " else "") + formatDuration(video.durationMs)) },
                    leadingContent = {
                        AsyncImage(Thumb(video, 256), null, actions.session.imageLoader, Modifier.size(72.dp, 48.dp), contentScale = ContentScale.Crop)
                    },
                    modifier = Modifier.clickable { select(video) },
                )
            }
        }
    }
}

/** Reads "90", "1:30" or "1:02:03". */
private fun parseTime(text: String): Long? {
    val parts = text.trim().split(':').map { it.toLongOrNull() ?: return null }
    if (parts.isEmpty() || parts.size > 3 || parts.any { it < 0 }) return null
    return parts.fold(0L) { total, part -> total * 60 + part } * 1000
}

@Composable
private fun TrackMenu(title: String, tracks: Tracks, type: Int, player: ExoPlayer, onOpen: (Boolean) -> Unit) {
    val choices = tracks.groups.filter { it.type == type }.flatMapIndexed { g, group ->
        (0 until group.length).filter { group.isTrackSupported(it) }.map { i ->
            val format = group.getTrackFormat(i)
            TrackChoice(format.label ?: format.language ?: "Track ${g + 1}.${i + 1}", group, i)
        }
    }
    if (choices.isEmpty() || (type == C.TRACK_TYPE_AUDIO && choices.size < 2)) return
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(open) { onOpen(open) }
    DisposableEffect(Unit) { onDispose { onOpen(false) } }
    Box {
        TextButton({ open = true }) { Text(title) }
        DropdownMenu(open, { open = false }) {
            if (type == C.TRACK_TYPE_TEXT) DropdownMenuItem({ Text("Off") }, {
                open = false
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(type, true).build()
            })
            for (choice in choices) DropdownMenuItem({ Text(choice.label) }, {
                open = false
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(type, false)
                    .setOverrideForType(TrackSelectionOverride(choice.group.mediaTrackGroup, choice.index))
                    .build()
            })
        }
    }
}

private const val PREVIEWS = 10

/** Small frames spread over the whole video. Tap one to jump there. */
@Composable
private fun PreviewStrip(actions: Actions, item: GalleryItem, duration: Long, position: Long, seek: (Long) -> Unit) {
    val frames by produceState(emptyList<Bitmap>(), item.id) {
        withContext(Dispatchers.IO) {
            runCatching {
                MediaMetadataRetriever().use { retriever ->
                    actions.activity.contentResolver.openFileDescriptor(Uri.parse(item.uri), "r")!!.use { retriever.setDataSource(it.fileDescriptor) }
                    val found = mutableListOf<Bitmap>()
                    for (i in 0 until PREVIEWS) {
                        ensureActive()
                        val at = duration * i / PREVIEWS
                        retriever.getScaledFrameAtTime(at * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160)?.let {
                            found += it
                            value = found.toList()
                        }
                    }
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().height(38.dp).padding(top = 4.dp)) {
        frames.forEachIndexed { i, frame ->
            val at = duration * i / PREVIEWS
            val current = position >= at && position < duration * (i + 1) / PREVIEWS
            Image(
                frame.asImageBitmap(), "Jump to ${formatDuration(at)}",
                Modifier.weight(1f).fillMaxHeight().alpha(if (current) 1f else 0.55f).clickable { seek(at) },
                contentScale = ContentScale.Crop,
            )
        }
    }
}

private fun saveFrame(actions: Actions, item: GalleryItem, positionMs: Long) {
    val activity = actions.activity
    val frame = MediaMetadataRetriever().use { retriever ->
        activity.contentResolver.openFileDescriptor(Uri.parse(item.uri), "r")!!.use { retriever.setDataSource(it.fileDescriptor) }
        retriever.getFrameAtTime(positionMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST)!!
    }
    val name = item.name.substringBeforeLast('.') + "_${positionMs}ms.jpg"
    MediaJobs.insertCopy(activity, name, "image/jpeg", "Pictures/Aurora Frames/", System.currentTimeMillis()) {
        frame.compress(Bitmap.CompressFormat.JPEG, 95, it)
    }
}
