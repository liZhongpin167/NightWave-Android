package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize

internal val LocalPlayerAlbumExit = compositionLocalOf { false }

// Portrait cover, byline and timeline share the same vertical curve. A separate
// ease-out on the strip cuts through the artist in the middle of the flight.
internal fun portraitPlayerLift(t: Float): Float = t * t * (2f - t)

// Hold the lower edge while the controls are still beneath the artwork. Otherwise
// the growing tablet sleeve pushes the whole group into the system gesture inset.
internal fun railEdgeCorrection(from: Rect, to: Rect, t: Float): Float =
    (to.bottom - from.bottom).coerceAtLeast(0f) * (motionBand(t, .38f, 1f) - t)

/**
 * PlayerStage owns the clock, including predictive seek / cancel. Never start a
 * second bounds animation: a shared element registered late can jump to its end.
 */
internal class PlayerCoverMotion(private val progress: State<Float>) {
    private var mini by mutableStateOf<Rect?>(null)
    private var full by mutableStateOf<Rect?>(null)
    private var origin by mutableStateOf(Offset.Zero)
    private var center by mutableStateOf(Offset.Zero)

    private fun update(expanded: Boolean, rect: Rect?) {
        if (expanded) full = rect else mini = rect
    }

    val host = Modifier.onGloballyPositioned {
        origin = it.positionInRoot()
        center = origin + Offset(it.size.width / 2f, it.size.height / 2f)
    }

    // Album navigation uses the same clock but never flies down to the mini bar.
    private fun destination(albumExit: Boolean): Rect? {
        if (!albumExit) return mini
        val art = full ?: return null
        val radius = art.minDimension * .26f
        return Rect(center.x - radius, center.y - radius, center.x + radius, center.y + radius)
    }

    fun Modifier.anchor(expanded: Boolean): Modifier = composed {
        val albumExit = LocalPlayerAlbumExit.current
        DisposableEffect(this@PlayerCoverMotion, expanded) {
            onDispose { update(expanded, null) }
        }
        Modifier.onGloballyPositioned {
            update(expanded, Rect(it.positionInRoot(), it.size.toSize()).takeUnless { box -> box.isEmpty })
        }.graphicsLayer {
            val t = progress.value
            alpha = when {
                albumExit && !expanded -> 1f - motionBand(t, 0f, .34f)
                full != null && (albumExit || mini != null) && t > 0f && t < 1f -> 0f
                else -> 1f
            }
        }
    }

    /** Offset both text baselines together. Coordinates and artwork are in root pixels. */
    fun labelOffset(start: Offset, end: Offset, t: Float, railOnly: Boolean = false): Offset {
        val a = mini ?: return Offset.Zero
        val b = full ?: return Offset.Zero
        if (start.y >= a.bottom && end.x >= b.right) {
            // Tablet rail: slide along the lower edge, then lift beside the sleeve.
            // Advance relative to the moving corner, not a fixed screen size.
            val remaining = (1f - t / .46f).coerceAtLeast(0f)
            val across = 1f - remaining * remaining
            val up = motionBand(t, .38f, 1f)
            return Offset((end.x - b.right - (start.x - a.right)) * (across - t),
                (end.y - b.bottom - (start.y - a.bottom)) * (up - t) + railEdgeCorrection(a, b, t))
        }
        if (!railOnly && start.x >= a.right && end.y >= b.bottom) {
            // Portrait: let the lower edge of the growing cover clear the caption.
            val lift = portraitPlayerLift(t)
            return Offset(0f, (end.y - start.y) * (lift - t))
        }
        return Offset.Zero
    }

    // The painter is shared with both endpoints. During travel only its transform
    // and corner radius change. The destination does not remeasure on every tick.
    @Composable fun Overlay(art: Painter, labels: PlayerLabelMotion? = null) {
        val albumExit = LocalPlayerAlbumExit.current
        Image(art, null, Modifier.sizeIn(maxWidth = 440.dp, maxHeight = 440.dp).aspectRatio(1f).graphicsLayer {
            val from = destination(albumExit)
            val to = full
            val t = progress.value
            if (from == null || to == null || t <= 0f || t >= 1f || size.width <= 0f) {
                alpha = 0f
            } else {
                val frame = lerp(from, to, if (albumExit) motionBand(t, .06f, 1f) else t)
                val startRadius = minOf(from.width * .30f, 18.dp.toPx())
                transformOrigin = TransformOrigin(0f, 0f)
                translationX = frame.left - origin.x
                translationY = frame.top - origin.y + if (!albumExit && labels?.roundsCorner(from.bottom, to.right) == true)
                    railEdgeCorrection(from, to, t) else 0f
                scaleX = frame.width / size.width
                scaleY = frame.height / size.height
                shape = RoundedCornerShape((startRadius + (26.dp.toPx() - startRadius) * t) / scaleX)
                clip = true
                alpha = if (albumExit) motionBand(t, .04f, .50f) else 1f
            }
        }.drawWithContent {
            drawContent()
            val start = destination(albumExit) ?: return@drawWithContent
            val end = full ?: return@drawWithContent
            val t = progress.value
            val rim = motionBand(t, .4f, .95f)
            if (rim == 0f || size.width <= 0f) return@drawWithContent
            // Match the stationary artwork's one-dp inset border at the landing frame.
            val fraction = if (albumExit) motionBand(t, .06f, 1f) else t
            val inverseScale = size.width / lerp(start, end, fraction).width.coerceAtLeast(1f)
            val radius = minOf(start.width * .30f, 18.dp.toPx())
            drawRoundRect(Color.White.copy(alpha = .19f * rim),
                cornerRadius = CornerRadius((radius + (26.dp.toPx() - radius) * t) * inverseScale),
                style = Stroke(2.dp.toPx() * inverseScale))
        }, contentScale = ContentScale.Crop)
    }
}
