package io.github.lizhongpin167.nightwave.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/** Draw in strip coordinates. No independent player, clock or touch target. */
internal class DockSeekLight(private val field: DockPressure, accent: Color) {
    var origin by mutableStateOf<Offset?>(null)
    private val curve = Path()
    private val mist = Brush.radialGradient(
        0f to lerp(accent, Color.White, .16f).copy(alpha = .25f),
        .48f to accent.copy(alpha = .16f),
        .8f to accent.copy(alpha = .042f),
        1f to accent.copy(alpha = 0f), center = Offset.Zero, radius = 1f
    )
    private val glint = Brush.radialGradient(
        listOf(Color.White, Color.White.copy(alpha = 0f)), center = Offset.Zero, radius = 1f
    )

    private fun DrawScope.pool(brush: Brush, x: Float, y: Float, rx: Float, ry: Float, alpha: Float) {
        translate(x, y) {
            scale(rx, ry, Offset.Zero) { drawCircle(brush, 1f, Offset.Zero, alpha) }
        }
    }

    /** The rim sits 6dp below the line. Fade through it and into the gap,
     * not across the as-yet unplayed part of the track. */
    fun spill(scope: DrawScope, head: Float, energy: Float) = with(scope) {
        val light = energy * motionBand(head, 0f, 28.dp.toPx())
        if (light > .001f) {
            pool(mist, head / 2f, center.y + 2.dp.toPx(), head / 2f + 5.dp.toPx(), 16.dp.toPx(), light)
        }
    }

    /** Bend both strokes over the same wave. Only y changes: a press under
     * unplayed audio must not push the white cap forward or advance the buffer. */
    fun refract(scope: DrawScope, head: Float, stroke: Stroke, track: Brush, played: Brush,
                plume: (Float) -> Unit): Boolean = with(scope) {
        val pressure = field.strength
        if (pressure <= .001f || size.width <= 0f) return@with false
        val contact = field.centerInWindow - (origin ?: return@with false)
        val range = field.radiusPx.coerceAtLeast(1f)
        val intensity = pressure * (1f - motionBand(abs(contact.y - center.y), 0f, range))
        if (intensity <= .001f) return@with false
        val lift = 3.6.dp.toPx() * intensity
        val span = range * .62f
        fun y(x: Float) = center.y - lift * (1f - motionBand(abs(x - contact.x), 0f, span))

        val focus = contact.x.coerceIn(0f, size.width)
        val light = intensity * (1f - motionBand(abs(contact.x - focus), 0f, span))
        pool(mist, focus, y(focus), span, 15.dp.toPx(), light)
        val step = 5.dp.toPx()
        fun strip(end: Float, brush: Brush) {
            if (end <= 0f) return
            if (end <= stroke.width) {
                drawCircle(brush, end / 2f, Offset(end / 2f, y(end / 2f)))
                return
            }
            val last = end - stroke.width / 2f
            var x = stroke.width / 2f
            curve.reset()
            curve.moveTo(x, y(x))
            while (x < last) {
                x = minOf(x + step, last)
                curve.lineTo(x, y(x))
            }
            drawPath(curve, brush, style = stroke)
        }
        strip(size.width, track)
        plume(y(head))
        strip(head, played)
        pool(glint, focus, y(focus), span * .45f, stroke.width * .8f, light * .5f)
        true
    }
}
