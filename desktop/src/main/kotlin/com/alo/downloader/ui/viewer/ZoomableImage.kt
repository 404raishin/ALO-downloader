package com.alo.downloader.ui.viewer

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.toSize
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.maxBitmapSize
import coil3.size.Precision
import kotlin.math.min
import kotlin.math.pow

/** How far a picture is enlarged and moved from its place in the middle of [view]. */
internal class Zoom {
    var view by mutableStateOf(Size.Zero)
    var picture by mutableStateOf(Size.Unspecified)
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set

    fun reset() {
        scale = 1f
        offset = Offset.Zero
    }

    /** What is under [point] stays there. */
    fun by(factor: Float, point: Offset, pan: Offset = Offset.Zero) {
        val next = (scale * factor).coerceIn(1f, MOST)
        val fromMiddle = point - Offset(view.width / 2, view.height / 2)
        val moved = fromMiddle - (fromMiddle - offset) * (next / scale) + pan
        scale = next
        // No further than the picture's edge.
        val fit = if (picture == Size.Unspecified) 1f else min(view.width / picture.width, view.height / picture.height)
        val wide = if (picture == Size.Unspecified) view.width else picture.width * fit
        val high = if (picture == Size.Unspecified) view.height else picture.height * fit
        val x = ((wide * next - view.width) / 2).coerceAtLeast(0f)
        val y = ((high * next - view.height) / 2).coerceAtLeast(0f)
        offset = Offset(moved.x.coerceIn(-x, x), moved.y.coerceIn(-y, y))
    }

    companion object { const val MOST = 12f }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ZoomableImage(uri: String, active: Boolean) {
    val zoom = remember(uri) { Zoom() }
    LaunchedEffect(active) { if (!active) zoom.reset() }
    val context = LocalPlatformContext.current
    // All its pixels, to look at them closely; most graphics cards stop at twice this size.
    val request = remember(uri) {
        ImageRequest.Builder(context).data(uri).size(coil3.size.Size.ORIGINAL).maxBitmapSize(coil3.size.Size(8192, 8192)).precision(Precision.INEXACT).build()
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.Fit,
        filterQuality = FilterQuality.Medium,
        onSuccess = { zoom.picture = Size(it.result.image.width.toFloat(), it.result.image.height.toFloat()) },
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged {
                zoom.view = it.toSize()
                zoom.by(1f, Offset.Zero)
            }
            .onPointerEvent(PointerEventType.Scroll) { event ->
                val change = event.changes.first()
                zoom.by(1.25f.pow(-change.scrollDelta.y), change.position)
                change.consume()
            }
            .pointerInput(zoom) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        // One finger on an unzoomed photo is left to the pager, to swipe to the next one.
                        if (event.changes.any { it.positionChanged() } && (zoom.scale > 1f || event.changes.count { it.pressed } >= 2)) {
                            zoom.by(event.calculateZoom(), event.calculateCentroid(useCurrent = false), event.calculatePan())
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(zoom) {
                detectTapGestures(onDoubleTap = { if (zoom.scale > 1f) zoom.reset() else zoom.by(2.5f, it) })
            }
            .graphicsLayer {
                scaleX = zoom.scale
                scaleY = zoom.scale
                translationX = zoom.offset.x
                translationY = zoom.offset.y
            },
    )
}
