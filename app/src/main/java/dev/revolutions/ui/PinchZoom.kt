package dev.revolutions.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

private const val MAX_ZOOM = 5f

/** Let go below this and the video goes back to its normal size, so "zoomed out" is exact. */
private const val SNAP_ZOOM = 1.05f

/**
 * How far the video is zoomed in, and where: a scale about its centre and an offset, kept so the
 * video always covers the space it had (it can't be panned to show black at an edge).
 */
@Stable
class VideoZoom {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    val zoomed: Boolean get() = scale > 1f

    fun reset() {
        scale = 1f
        offset = Offset.Zero
    }

    /**
     * One step of a pinch: [zoom] times bigger about [centroid] (relative to the video's centre,
     * in pixels), moved by [pan], for a video [size] pixels big at scale 1.
     */
    fun transform(centroid: Offset, pan: Offset, zoom: Float, size: Size) {
        val s = (scale * zoom).coerceIn(1f, MAX_ZOOM)
        // The point under the fingers stays under them: it was at (centroid - offset) / scale.
        val t = centroid - (centroid - offset) * (s / scale) + pan
        val maxX = size.width * (s - 1f) / 2f
        val maxY = size.height * (s - 1f) / 2f
        scale = s
        offset = Offset(t.x.coerceIn(-maxX, maxX), t.y.coerceIn(-maxY, maxY))
    }

    fun settle() {
        if (scale < SNAP_ZOOM) reset()
    }
}

/** Draws this (the video) zoomed as [zoom] says. Layout and the space it takes are unchanged. */
fun Modifier.zoomedBy(zoom: VideoZoom): Modifier = graphicsLayer {
    scaleX = zoom.scale
    scaleY = zoom.scale
    translationX = zoom.offset.x
    translationY = zoom.offset.y
}

/**
 * Two fingers anywhere on this element pinch and pan [zoom]. A single finger is left alone, so
 * taps, double-tap skips and YouTube's own controls work as before. Once a second finger lands,
 * the whole gesture is the pinch's: it's taken before the children see it (the Initial pass),
 * which cancels a tap or a touch the video had started.
 * [videoBounds] is the video's unzoomed place within this element.
 */
fun Modifier.pinchToZoom(zoom: VideoZoom, videoBounds: () -> Rect): Modifier = pointerInput(zoom) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var pinching = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.none { it.pressed }) break
            if (event.changes.count { it.pressed } >= 2) {
                pinching = true
                val b = videoBounds()
                if (!b.isEmpty) {
                    zoom.transform(event.calculateCentroid(useCurrent = true) - b.center, event.calculatePan(), event.calculateZoom(), b.size)
                }
                event.changes.forEach { it.consume() }
            } else if (pinching) {
                // The finger left over from a pinch doesn't become a tap.
                event.changes.forEach { it.consume() }
            }
        }
        if (pinching) zoom.settle()
    }
}
