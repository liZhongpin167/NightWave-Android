package io.github.lizhongpin167.nightwave.ui

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.lizhongpin167.nightwave.data.LyricLine

// Feather the list, not the artwork or the resume button. One isolated layer and
// two narrow strips cover all rows, including translations crossing either edge.
internal fun Modifier.lyricEdgeFade(limit: Dp): Modifier = graphicsLayer {
    compositingStrategy = CompositingStrategy.Offscreen
}.drawWithCache {
    val depth = minOf(limit.toPx(), size.height * .13f).coerceAtLeast(1f)
    val band = Size(size.width, depth)
    val mask = Brush.verticalGradient(
        0f to Color.Black, .25f to Color.Black.copy(alpha = .85f),
        .75f to Color.Black.copy(alpha = .15f), 1f to Color.Transparent, endY = depth
    )
    onDrawWithContent {
        drawContent()
        drawRect(mask, size = band, blendMode = BlendMode.DstOut)
        scale(scaleX = 1f, scaleY = -1f, pivot = center) {
            drawRect(mask, size = band, blendMode = BlendMode.DstOut)
        }
    }
}

// Preserve the player's clock. A pause, repeat or seek must not start a separate animation.
internal fun lyricFill(line: LyricLine, next: Long, at: Long): Float {
    fun part(start: Long, end: Long): Float =
        if (end <= start) 0f else ((at - start).toDouble() / (end - start)).toFloat().coerceIn(0f, 1f)
    val words = line.words
    if (line.text.isEmpty() || words.isEmpty()) return part(line.time, next)
    val i = words.indexOfLast { it.start <= at }
    if (i < 0) return 0f
    val word = words[i]
    val following = words.getOrNull(i + 1)
    val end = minOf(word.end ?: Long.MAX_VALUE, following?.start ?: next.takeIf { it > word.start }
        ?: word.end ?: word.start)
    val edge = if (following != null && at >= end)
        word.until + (following.from - word.until) * part(end, following.start)
    else word.from + (word.until - word.from) * part(word.start, end)
    return (edge / line.text.length).coerceIn(0f, 1f)
}

// Draw the shaped text a second time with a feathered leading edge. The layout and
// accessibility node stay unchanged. Frame ticks invalidate drawing, not the whole list.
@Composable internal fun SungText(
    text: String, style: TextStyle, ink: Color, accent: Color, active: Boolean,
    cue: LyricLine, next: Long, clock: () -> Long, translated: Boolean = false
) {
    var measured by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    val tint = lerp(ink, accent, if (translated) .55f else .82f)
    val paint = if (!active || text.isBlank()) Modifier else Modifier.drawWithCache {
        val radius = 5.dp.toPx()
        val clear = tint.copy(alpha = 0f)
        val forward = listOf(tint, clear)
        val backward = listOf(clear, tint)
        onDrawWithContent {
            drawContent()
            val layout = measured ?: return@onDrawWithContent
            val progress = lyricFill(cue, next, clock())
            if (progress <= 0f) return@onDrawWithContent
            if (progress >= 1f) {
                drawText(layout, color = tint)
                return@onDrawWithContent
            }
            val step = progress * text.length
            val offset = step.toInt().coerceIn(0, text.lastIndex)
            val row = layout.getLineForOffset(offset)
            val y = layout.getLineTop(row)
            val bottom = layout.getLineBottom(row)
            if (row > 0) clipRect(bottom = y) { drawText(layout, color = tint) }
            val glyph = layout.getBoundingBox(offset)
            val rtl = layout.getBidiRunDirection(offset) == ResolvedTextDirection.Rtl
            val fraction = (step - offset).coerceIn(0f, 1f)
            val x = if (rtl) glyph.right - fraction * glyph.width else glyph.left + fraction * glyph.width
            clipRect(top = y, bottom = bottom) {
                drawText(layout, brush = Brush.horizontalGradient(
                    if (rtl) backward else forward, x - radius, x + radius))
            }
        }
    }
    Text(text, paint, color = ink, style = style, onTextLayout = { measured = it })
}
