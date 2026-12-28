package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize

/**
 * PlayerStage owns the clock, including predictive seek / cancel. Never start a
 * second bounds animation: a shared element registered late can jump to its end.
 */
internal class PlayerCoverMotion(private val progress: State<Float>) {
    private var mini by mutableStateOf<Rect?>(null)
    private var full by mutableStateOf<Rect?>(null)
    private var origin by mutableStateOf(Offset.Zero)

    private fun update(expanded: Boolean, rect: Rect?) {
        if (expanded) full = rect else mini = rect
    }

    val host = Modifier.onGloballyPositioned { origin = it.positionInRoot() }

    fun Modifier.anchor(expanded: Boolean): Modifier = composed {
        DisposableEffect(this@PlayerCoverMotion, expanded) {
            onDispose { update(expanded, null) }
        }
        Modifier.onGloballyPositioned {
            update(expanded, Rect(it.positionInRoot(), it.size.toSize()).takeUnless { box -> box.isEmpty })
        }.graphicsLayer {
            alpha = if (mini != null && full != null && progress.value > 0f && progress.value < 1f) 0f else 1f
        }
    }

    /** Offset both text baselines together. Coordinates and artwork are in root pixels. */
    fun labelOffset(start: Offset, end: Offset, t: Float): Offset {
        val a = mini ?: return Offset.Zero
        val b = full ?: return Offset.Zero
        if (start.y >= a.bottom && end.x >= b.right) {
            // Tablet rail: slide along the lower edge, then lift beside the sleeve.
            // Advance relative to the moving corner, not a fixed screen size.
            val remaining = (1f - t / .46f).coerceAtLeast(0f)
            val across = 1f - remaining * remaining
            val rise = ((t - .38f) / .62f).coerceIn(0f, 1f)
            val up = rise * rise * (3f - 2f * rise)
            return Offset((end.x - b.right - (start.x - a.right)) * (across - t),
                (end.y - b.bottom - (start.y - a.bottom)) * (up - t))
        }
        if (start.x >= a.right && end.y >= b.bottom) {
            // Portrait: let the lower edge of the growing cover clear the caption.
            val lift = t * t * (2f - t)
            return Offset(0f, (end.y - start.y) * (lift - t))
        }
        return Offset.Zero
    }

    // The painter is shared with both endpoints. During travel only its transform
    // and corner radius change. The destination does not remeasure on every tick.
    @Composable fun Overlay(art: Painter) {
        Image(art, null, Modifier.sizeIn(maxWidth = 440.dp, maxHeight = 440.dp).aspectRatio(1f).graphicsLayer {
            val from = mini
            val to = full
            val t = progress.value
            if (from == null || to == null || t <= 0f || t >= 1f || size.width <= 0f) {
                alpha = 0f
            } else {
                val frame = lerp(from, to, t)
                val startRadius = minOf(from.width * .30f, 18.dp.toPx())
                transformOrigin = TransformOrigin(0f, 0f)
                translationX = frame.left - origin.x
                translationY = frame.top - origin.y
                scaleX = frame.width / size.width
                scaleY = frame.height / size.height
                shape = RoundedCornerShape((startRadius + (26.dp.toPx() - startRadius) * t) / scaleX)
                clip = true
                alpha = 1f
            }
        }, contentScale = ContentScale.Crop)
    }
}
