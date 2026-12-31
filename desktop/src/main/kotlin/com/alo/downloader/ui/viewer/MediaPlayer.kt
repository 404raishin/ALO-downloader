package com.alo.downloader.ui.viewer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.compose.AsyncImage
import com.alo.downloader.R
import com.alo.downloader.data.db.DownloadedFileEntity
import com.alo.downloader.host.media.Frame
import com.alo.downloader.host.media.MediaTools
import com.alo.downloader.host.media.PixelSize
import com.alo.downloader.host.media.Playback
import com.alo.downloader.platform.AppWindow
import com.alo.downloader.platform.LocalUiPlatform
import com.alo.downloader.platform.fileAt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorInfo
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import kotlin.math.floor
import kotlin.math.min

private val tools by lazy { MediaTools.find() }

/** What the screen shows of a [Playback], copied from it while it runs. */
private class Shown {
    var picture by mutableStateOf<Image?>(null)
    var position by mutableStateOf(0.0)
    var playing by mutableStateOf(false)
    var soundless by mutableStateOf(false)
    var loaded by mutableStateOf(false)
}

/** Plays a downloaded video or song; one that ALO cannot play is offered to the user's own player. */
@Composable
fun MediaPlayer(file: DownloadedFileEntity, playing: Boolean, modifier: Modifier = Modifier) {
    val stage = LocalViewerStage.current
    var player by remember(file.uri) { mutableStateOf<Playback?>(null) }
    var unplayable by remember(file.uri) { mutableStateOf(false) }
    val shown = remember(file.uri) { Shown() }
    var space by remember { mutableStateOf(IntSize.Zero) }
    // Off once the window was put away while this page was showing: coming back must not start the sound.
    var autoplay by rememberSaveable(file.uri) { mutableStateOf(true) }

    LaunchedEffect(file.uri) {
        val view = snapshotFlow { space }.filter { it.width > 0 && it.height > 0 }.first()
        val source = fileAt(file.uri)
        val facts = withContext(Dispatchers.IO) { source?.let { tools?.probe(it) } }
        if (facts == null) {
            unplayable = true
            return@LaunchedEffect
        }
        val playback = Playback(tools!!, source!!, facts, PixelSize(view.width, view.height))
        try {
            player = playback
            follow(playback, shown)
            unplayable = true
        } finally {
            player = null
            playback.close()
            shown.show(null)
        }
    }

    val current = player
    if (current != null) {
        LaunchedEffect(current) {
            snapshotFlow { space }.collectLatest {
                delay(300)
                current.fit(PixelSize(it.width, it.height))
            }
        }
        LaunchedEffect(current) { snapshotFlow { Loudness.now }.collect { current.volume = it } }
        DisposableEffect(current, playing) {
            if (playing) stage.player = current
            onDispose { if (stage.player === current) stage.player = null }
        }
        LaunchedEffect(current, playing) {
            if (playing && autoplay) current.play() else current.pause()
            // Turning back to this page later plays it again.
            if (!playing) autoplay = true
        }
        WhenPutAway {
            current.pause()
            autoplay = false
        }
    }

    Box(modifier.background(Color.Black).onSizeChanged { space = it }, Alignment.Center) {
        when {
            unplayable -> OtherPlayer(file)
            current == null -> Waiting()
            else -> {
                if (current.facts.size == null) Cover(file, current.facts.hasCover) else Picture(shown)
                if (!shown.loaded) Waiting()
                Box(
                    Modifier.fillMaxSize().pointerInput(current) {
                        detectTapGestures(
                            onDoubleTap = { if (current.facts.size != null) stage.fullScreen = !stage.fullScreen },
                            onTap = { current.toggle() },
                        )
                    },
                )
                AnimatedVisibility(
                    visible = stage.awake || !shown.playing || current.facts.size == null,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) { Controls(current, shown, stage) }
            }
        }
    }
}

/** Runs until the player gives up on the file. */
private suspend fun follow(player: Playback, shown: Shown) {
    while (!player.failed) {
        // Asking for every screen refresh while nothing moves would keep the graphics card busy.
        if (player.playing) withFrameNanos {} else delay(20)
        player.frame()?.let(shown::show)
        shown.playing = player.playing
        shown.soundless = player.soundless
        shown.loaded = player.loaded
        // In tenths, so the controls are not drawn again for every picture.
        shown.position = floor(player.position * 10) / 10
    }
}

private fun Shown.show(frame: Frame?) {
    val before = picture
    picture = frame?.run {
        val info = ImageInfo(ColorInfo(ColorType.BGRA_8888, ColorAlphaType.OPAQUE, null), size.width, size.height)
        Image.makeRaster(info, pixels, size.width * 4).also { recycle() }
    }
    before?.close()
}

@Composable
private fun WhenPutAway(action: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val minimised = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) action() }
        val closedToTray = object : ComponentAdapter() {
            override fun componentHidden(e: ComponentEvent) = action()
        }
        val window = AppWindow.window
        lifecycle.addObserver(minimised)
        window?.addComponentListener(closedToTray)
        onDispose {
            lifecycle.removeObserver(minimised)
            window?.removeComponentListener(closedToTray)
        }
    }
}

@Composable
private fun Picture(shown: Shown) {
    Canvas(Modifier.fillMaxSize()) {
        val image = shown.picture ?: return@Canvas
        val scale = min(size.width / image.width, size.height / image.height)
        val width = image.width * scale
        val height = image.height * scale
        val target = Rect.makeXYWH((size.width - width) / 2, (size.height - height) / 2, width, height)
        drawIntoCanvas {
            it.nativeCanvas.drawImageRect(
                image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()), target,
                FilterMipmap(FilterMode.LINEAR, MipmapMode.NONE), null, true,
            )
        }
    }
}

@Composable
private fun Cover(file: DownloadedFileEntity, hasPicture: Boolean) {
    if (hasPicture) {
        AsyncImage(file.uri, null, Modifier.fillMaxSize().padding(start = 24.dp, top = 24.dp, end = 24.dp, bottom = 88.dp), contentScale = ContentScale.Fit)
    } else {
        Icon(Icons.Outlined.MusicNote, null, Modifier.size(96.dp), tint = Color.White)
    }
}

@Composable
private fun Waiting() {
    var long by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(700)
        long = true
    }
    if (long) CircularProgressIndicator(color = Color.White)
}

@Composable
private fun OtherPlayer(file: DownloadedFileEntity) {
    val platform = LocalUiPlatform.current
    Column(verticalArrangement = Arrangement.spacedBy(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val audio = file.mimeType.startsWith("audio/")
        Icon(if (audio) Icons.Outlined.MusicNote else Icons.Outlined.Movie, null, Modifier.size(96.dp), tint = Color.White)
        Text(stringResource(R.string.player_cannot), color = Color.White)
        Button(onClick = { platform.openFile(file) }) {
            Icon(Icons.Filled.PlayCircle, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.play_in_player))
        }
    }
}

@Composable
private fun Controls(player: Playback, shown: Shown, stage: ViewerStage) {
    val length = player.facts.seconds
    var dragged by remember { mutableStateOf<Float?>(null) }
    Surface(color = Color.Black.copy(alpha = 0.6f), contentColor = Color.White) {
        BoxWithConstraints {
            val wide = maxWidth >= 560.dp
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (shown.playing) ControlButton(Icons.Filled.Pause, R.string.action_pause, player::pause)
                else ControlButton(Icons.Filled.PlayArrow, R.string.player_play, player::play)
                val at = dragged?.toDouble() ?: shown.position
                Text(listOfNotNull(clock(at), length?.let(::clock)).joinToString(" / "), style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = at.toFloat(),
                    onValueChange = { dragged = it },
                    onValueChangeFinished = {
                        dragged?.let { player.seek(it.toDouble()) }
                        dragged = null
                    },
                    enabled = length != null,
                    valueRange = 0f..(length ?: 1.0).toFloat(),
                    colors = sliderColors(),
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                )
                if (shown.soundless && player.facts.hasAudio) {
                    Icon(Icons.AutoMirrored.Filled.VolumeOff, null)
                    Text(stringResource(R.string.player_no_sound_device), style = MaterialTheme.typography.labelMedium)
                } else if (player.facts.hasAudio) {
                    if (Loudness.now == 0f) ControlButton(Icons.AutoMirrored.Filled.VolumeOff, R.string.player_unmute) { if (Loudness.volume == 0f) Loudness.change(1f) else Loudness.muted = false }
                    else ControlButton(Icons.AutoMirrored.Filled.VolumeUp, R.string.player_mute) { Loudness.muted = true }
                    if (wide) Slider(Loudness.now, { Loudness.change(it) }, Modifier.width(96.dp), colors = sliderColors())
                }
                if (player.facts.size != null) {
                    if (stage.fullScreen) ControlButton(Icons.Filled.FullscreenExit, R.string.player_full_screen_off) { stage.fullScreen = false }
                    else ControlButton(Icons.Filled.Fullscreen, R.string.player_full_screen) { stage.fullScreen = true }
                }
            }
        }
    }
}

@Composable
private fun ControlButton(icon: ImageVector, label: Int, onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(icon, stringResource(label)) }
}

@Composable
private fun sliderColors() = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color.White.copy(alpha = 0.3f))

internal fun clock(seconds: Double): String {
    val all = seconds.toLong()
    val text = "%d:%02d".format(all / 60 % 60, all % 60)
    return if (all >= 3600) "%d:%s".format(all / 3600, text.padStart(5, '0')) else text
}
