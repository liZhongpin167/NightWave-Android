package io.github.lizhongpin167.nightwave.ui

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.toSize

/** The hit areas are 12 and 44dp high, but the visible strips are only 3 and 4dp.
 * Interpolate the centre line, not the touch rectangles. The rail already has a 4dp core. */
internal fun seekStripFrame(from: Rect, to: Rect, fraction: Float, rail: Boolean): Rect {
    val f = fraction.coerceIn(0f, 1f)
    val t = if (rail) f else portraitPlayerLift(f)
    val x = from.left + (to.left - from.left) * t
    val y = from.center.y + (to.center.y - from.center.y) * t
    val width = from.width + (to.width - from.width) * t
    val half = to.height * .5f * if (rail) 1f else .75f + .25f * t
    return Rect(x, y - half, x + width, y + half)
}

/** Repaint the actual full player's seek strip once, behind the travelling buttons.
 * No duplicate player clock, gesture target or new progress animation during a back swipe. */
internal class PlayerTimelineMotion(private val progress: State<Float>) {
    private class End(val track: String, val rail: Boolean, val layer: GraphicsLayer?) {
        var bounds by mutableStateOf<Rect?>(null)
        var ready by mutableStateOf(false)
    }

    private var dock by mutableStateOf<End?>(null)
    private var page by mutableStateOf<End?>(null)
    private val travelling by derivedStateOf { progress.value > 0f && progress.value < 1f }
    private fun paired(): Boolean {
        val a = dock ?: return false
        val b = page ?: return false
        return a.track == b.track && a.bounds != null && b.bounds != null
    }

    @Composable fun anchor(full: Boolean, id: String, rail: Boolean): Modifier {
        val layer = if (full) rememberGraphicsLayer() else null
        val end = remember(this, full, id, rail, layer) { End(id, rail, layer) }
        DisposableEffect(this, end) {
            if (full) page = end else dock = end
            onDispose {
                if (page === end) page = null
                if (dock === end) dock = null
            }
        }
        return Modifier.onGloballyPositioned {
            end.bounds = Rect(it.positionInRoot(), it.size.toSize()).takeUnless { box -> box.isEmpty }
        }.drawWithContent {
            if (!travelling || !paired() || size.isEmpty()) {
                drawContent()
            } else if (layer != null) {
                layer.record { this@drawWithContent.drawContent() }
                end.ready = true
            }
        }
    }

    fun paint(scope: DrawScope, origin: Offset) {
        if (!travelling || !paired()) return
        val a = dock ?: return
        val b = page ?: return
        val layer = b.layer ?: return
        if (!b.ready || layer.size.width <= 0 || layer.size.height <= 0) return
        val rect = seekStripFrame(a.bounds ?: return, b.bounds ?: return,
            progress.value, a.rail).translate(-origin)
        scope.withTransform({
            translate(rect.left, rect.top)
            scale(rect.width / layer.size.width, rect.height / layer.size.height, Offset.Zero)
        }) { drawLayer(layer) }
    }
}
