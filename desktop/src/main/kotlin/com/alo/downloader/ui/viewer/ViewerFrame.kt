package com.alo.downloader.ui.viewer

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import com.alo.downloader.R
import com.alo.downloader.host.media.Playback
import com.alo.downloader.platform.AppWindow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.Cursor
import java.awt.Point
import java.awt.Toolkit
import java.awt.image.BufferedImage

/** What the page in front and the keys and buttons around it tell each other. */
class ViewerStage {
    var fullScreen by mutableStateOf(false)

    /** The video or song in front. */
    var player by mutableStateOf<Playback?>(null)

    /** The mouse moved a moment ago, so buttons are shown. */
    var awake by mutableStateOf(true)
        private set
    internal var moves by mutableIntStateOf(0)
        private set

    fun wake() {
        awake = true
        moves++
    }

    internal suspend fun sleep() {
        delay(3000)
        awake = false
    }
}

/** The loudness stays when the next video opens. */
object Loudness {
    var volume by mutableFloatStateOf(1f)
    var muted by mutableStateOf(false)

    val now: Float get() = if (muted) 0f else volume

    fun change(to: Float) {
        volume = to.coerceIn(0f, 1f)
        muted = false
    }
}

val LocalViewerStage = staticCompositionLocalOf { ViewerStage() }

/** Mouse and keyboard for the viewer; [content] is told whether to show its top bar. */
@Composable
fun ViewerFrame(pager: PagerState, onBack: () -> Unit, content: @Composable (topBar: Boolean) -> Unit) {
    val stage = remember { ViewerStage() }
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    fun turn(by: Int) {
        val page = pager.targetPage + by
        if (page in 0 until pager.pageCount) scope.launch { pager.animateScrollToPage(page) }
    }

    WholeScreen(stage.fullScreen)
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(stage.moves) { stage.sleep() }

    val hidden = stage.fullScreen && !stage.awake && stage.player?.playing == true
    Box(
        Modifier
            .fillMaxSize()
            .pointerHoverIcon(if (hidden) NO_POINTER else PointerIcon.Default, overrideDescendants = hidden)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial)
                        stage.wake()
                    }
                }
            }
            .onPreviewKeyEvent { event ->
                val known = action(event.key, stage, ::turn, onBack) ?: return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown) known()
                true
            }
            .focusRequester(focus)
            .focusable(),
    ) {
        CompositionLocalProvider(LocalViewerStage provides stage) { content(!stage.fullScreen) }
        if (pager.pageCount > 1 && stage.awake) {
            TurnButton(Icons.AutoMirrored.Filled.NavigateBefore, R.string.viewer_previous, Alignment.CenterStart, pager.currentPage > 0) { turn(-1) }
            TurnButton(Icons.AutoMirrored.Filled.NavigateNext, R.string.viewer_next, Alignment.CenterEnd, pager.currentPage < pager.pageCount - 1) { turn(1) }
        }
    }
}

private fun action(key: Key, stage: ViewerStage, turn: (Int) -> Unit, onBack: () -> Unit): (() -> Unit)? {
    val player = stage.player
    return when (key) {
        Key.Escape -> { { if (stage.fullScreen) stage.fullScreen = false else onBack() } }
        Key.F, Key.F11 -> { { stage.fullScreen = !stage.fullScreen } }
        Key.PageUp -> { { turn(-1) } }
        Key.PageDown -> { { turn(1) } }
        Key.DirectionLeft -> { { player?.run { seek(position - 5) } ?: turn(-1) } }
        Key.DirectionRight -> { { player?.run { seek(position + 5) } ?: turn(1) } }
        else -> when {
            player == null -> null
            key == Key.Spacebar -> { { player.toggle(); stage.wake() } }
            key == Key.DirectionUp -> { { Loudness.change(Loudness.volume + 0.1f); stage.wake() } }
            key == Key.DirectionDown -> { { Loudness.change(Loudness.volume - 0.1f); stage.wake() } }
            key == Key.M -> { { Loudness.muted = !Loudness.muted; stage.wake() } }
            else -> null
        }
    }
}

internal fun Playback.toggle() = if (playing) pause() else play()

@Composable
private fun BoxScope.TurnButton(icon: ImageVector, label: Int, side: Alignment, enabled: Boolean, onClick: () -> Unit) {
    if (!enabled) return
    FilledIconButton(
        onClick = onClick,
        modifier = Modifier.align(side).padding(12.dp),
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.Black.copy(alpha = 0.5f), contentColor = Color.White),
    ) { Icon(icon, stringResource(label)) }
}

@Composable
private fun WholeScreen(on: Boolean) {
    DisposableEffect(on) {
        val window = AppWindow.window as? ComposeWindow
        val before = window?.placement
        if (on) window?.placement = WindowPlacement.Fullscreen
        onDispose { if (on && before != null) window.placement = before }
    }
}

private val NO_POINTER = PointerIcon(
    runCatching {
        Toolkit.getDefaultToolkit().createCustomCursor(BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), Point(0, 0), "none")
    }.getOrDefault(Cursor.getDefaultCursor()),
)
