package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextOverflow

/** The same seekable fraction drives artwork, title and byline, even when back is cancelled. */
internal class PlayerLabelMotion(private val progress: State<Float>) {
    private class Endpoint {
        var offset by mutableStateOf<Offset?>(null)
        var layout by mutableStateOf<TextLayoutResult?>(null)
        var ink by mutableStateOf(Color.Unspecified)
        val ready get() = offset != null && layout != null && ink != Color.Unspecified
    }

    private class Pairing {
        val mini = Endpoint()
        val full = Endpoint()
        fun travelling(t: Float) = t > 0f && t < 1f && mini.ready && full.ready
    }

    private val title = Pairing()
    private val artist = Pairing()
    private var origin by mutableStateOf(Offset.Zero)

    @Composable
    fun Label(expanded: Boolean, byline: Boolean, value: String, style: TextStyle,
              ink: Color, lines: Int, modifier: Modifier) {
        val pair = if (byline) artist else title
        val endpoint = if (expanded) pair.full else pair.mini
        DisposableEffect(endpoint) {
            onDispose {
                endpoint.layout = null
                endpoint.offset = null
            }
        }
        val timing = LocalNightMotion.current
        val phase = remember { Animatable(1f) }
        var prior by remember { mutableStateOf<TextLayoutResult?>(null) }
        // Capture the previous measured glyphs before onTextLayout replaces them.
        val outgoing = remember(value) { endpoint.layout }
        LaunchedEffect(value) {
            prior = null
            if (outgoing != null && !pair.travelling(progress.value) && timing.decorative) {
                phase.snapTo(0f)
                prior = outgoing
                phase.animateTo(1f, tween(if (byline) NightMotion.BYLINE else NightMotion.TITLE,
                    delayMillis = if (byline) 45 else 0, easing = NightMotion.Smooth))
                prior = null
            } else phase.snapTo(1f)
        }
        SideEffect { endpoint.ink = ink }
        // Leave the real Text in place for measurement, semantics and artist clicks.
        Text(value, modifier.onGloballyPositioned { endpoint.offset = it.positionInRoot() }
            .drawWithContent {
                if (pair.travelling(progress.value)) return@drawWithContent
                val old = prior
                val f = phase.value
                if (old == null || f >= 1f) drawContent()
                else {
                    val distance = 9.dp.toPx()
                    drawText(old, ink.copy(alpha = ink.alpha * (1f - f)), topLeft = Offset(0f, -distance * f))
                    val next = endpoint.layout
                    if (next != null) drawText(next, ink.copy(alpha = ink.alpha * f),
                        topLeft = Offset(0f, distance * (1f - f)))
                }
            },
            color = ink, style = style, maxLines = lines, overflow = TextOverflow.Ellipsis,
            onTextLayout = { endpoint.layout = it })
    }

    @Composable
    fun Overlay(cover: PlayerCoverMotion?) {
        Canvas(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
            val t = progress.value
            if (t <= 0f || t >= 1f) return@Canvas
            val start = title.mini.offset
            val end = title.full.offset
            val bend = if (cover != null && start != null && end != null)
                cover.labelOffset(start, end, t) else Offset.Zero
            drawPair(title, t, bend)
            drawPair(artist, t, bend)
        }
    }

    private fun DrawScope.drawPair(pair: Pairing, t: Float, bend: Offset) {
        if (!pair.travelling(t)) return
        val a = pair.mini.layout ?: return
        val b = pair.full.layout ?: return
        // Anchor the last baseline: a wrapping title grows upward, never into the byline.
        val start = (pair.mini.offset ?: return) + Offset(0f, a.lastBaseline)
        val end = (pair.full.offset ?: return) + Offset(0f, b.lastBaseline)
        val baseline = lerp(start, end, t) - origin + bend
        val from = a.layoutInput.style.fontSize.value
        val to = b.layoutInput.style.fontSize.value
        val font = from + (to - from) * t
        // Keep endpoint shaping, glyphs and ellipses. A remote device caption changes
        // into the artist here rather than jumping between two stationary labels.
        val mix = motionBand(t, .58f, .93f)
        fun draw(layout: TextLayoutResult, color: Color, original: Float, opacity: Float) {
            if (opacity <= 0f) return
            val scale = if (original > 0f && font.isFinite()) font / original else 1f
            withTransform({
                translate(baseline.x, baseline.y - layout.lastBaseline * scale)
                scale(scale, scale, Offset.Zero)
            }) {
                drawText(layout, color.copy(alpha = color.alpha * opacity), topLeft = Offset.Zero)
            }
        }
        draw(a, pair.mini.ink, from, 1f - mix)
        draw(b, pair.full.ink, to, mix)
    }
}
