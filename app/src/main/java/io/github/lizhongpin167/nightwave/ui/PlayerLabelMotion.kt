package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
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
        var mini by mutableStateOf(Endpoint())
        var full by mutableStateOf(Endpoint())
        fun travelling(t: Float) = t > 0f && t < 1f && mini.ready && full.ready
    }

    private val title = Pairing()
    private val artist = Pairing()
    private var origin by mutableStateOf(Offset.Zero)

    @Composable
    fun Label(expanded: Boolean, byline: Boolean, value: String, style: TextStyle,
              ink: Color, lines: Int, modifier: Modifier) {
        val pair = if (byline) artist else title
        // A new face (including an asynchronously loaded local font) invalidates both the
        // outgoing animation and the measured endpoint. Keep the shared gesture clock alive.
        key(pair, expanded, LocalDisplayFonts.current, style, lines, LocalDensity.current, LocalLayoutDirection.current) {
            val endpoint = remember { Endpoint() }
            DisposableEffect(endpoint) {
                if (expanded) pair.full = endpoint else pair.mini = endpoint
                onDispose {
                    endpoint.layout = null
                    endpoint.offset = null
                }
            }
            MeasuredLabel(pair, endpoint, byline, value, style, ink, lines, modifier)
        }
    }

    @Composable
    private fun MeasuredLabel(pair: Pairing, endpoint: Endpoint, byline: Boolean, value: String,
                              style: TextStyle, ink: Color, lines: Int, modifier: Modifier) {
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
        // The shared Text applies script spans once. Canvas reuses this exact layout, including
        // the same line breaks, ellipsis and UTF-16 offsets, rather than measuring a plain String.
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

    fun roundsCorner(bottom: Float, right: Float): Boolean {
        val start = title.mini.offset ?: return false
        val end = title.full.offset ?: return false
        return start.y >= bottom && end.x >= right
    }

    // On a wide rail, the title wraps around the moving sleeve. The seek strip
    // and keys must round the same corner, instead of taking a shortcut through it.
    fun bend(cover: PlayerCoverMotion?, t: Float, railOnly: Boolean = false): Offset {
        val start = title.mini.offset ?: return Offset.Zero
        val end = title.full.offset ?: return Offset.Zero
        return cover?.labelOffset(start, end, t, railOnly) ?: Offset.Zero
    }

    @Composable
    fun Overlay(cover: PlayerCoverMotion?) {
        Canvas(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
            val t = progress.value
            if (t <= 0f || t >= 1f) return@Canvas
            val bend = bend(cover, t)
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
