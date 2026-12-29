package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection

// At each straight edge the first two control points stay on its tangent.
// Two mirrored arcs meet on the diagonal. Fit the entire shoulder in narrow rows.
@Immutable
internal data class WaveContour(val radius: Dp, val top: Boolean = true, val bottom: Boolean = true) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val w = size.width
        val h = size.height
        val r = minOf(with(density) { radius.toPx() } * 1.28f, w / 2f, h / 2f)
        if (r <= 0f) return Outline.Rectangle(androidx.compose.ui.geometry.Rect(0f, 0f, w, h))
        val d = r * .211f
        val a = r * .565f
        val b = r * .422f
        val path = Path().apply {
            if (top) {
                moveTo(r, 0f)
                lineTo(w-r, 0f)
                cubicTo(w-a, 0f, w-b, 0f, w-d, d)
                cubicTo(w, b, w, a, w, r)
            } else {
                moveTo(0f, 0f)
                lineTo(w, 0f)
            }
            if (bottom) {
                lineTo(w, h-r)
                cubicTo(w, h-a, w, h-b, w-d, h-d)
                cubicTo(w-b, h, w-a, h, w-r, h)
                lineTo(r, h)
                cubicTo(a, h, b, h, d, h-d)
                cubicTo(0f, h-b, 0f, h-a, 0f, h-r)
            } else {
                lineTo(w, h)
                lineTo(0f, h)
            }
            if (top) {
                lineTo(0f, r)
                cubicTo(0f, a, 0f, b, d, d)
                cubicTo(b, 0f, a, 0f, r, 0f)
            }
            close()
        }
        return Outline.Generic(path)
    }
}

@Composable internal fun waveShape(radius: Dp): Shape =
    if (LocalMiuix.current) RoundedCornerShape(radius) else WaveContour(radius)

// Keep Material's drag, keyboard and TalkBack behavior.
@Composable internal fun waveSwitchColors(): SwitchColors {
    if (LocalMiuix.current) return SwitchDefaults.colors()
    val scheme = MaterialTheme.colorScheme
    return SwitchDefaults.colors(
        checkedTrackColor = scheme.primary,
        checkedThumbColor = scheme.onPrimary,
        uncheckedTrackColor = lerp(scheme.surface, scheme.onSurface, .2f),
        uncheckedThumbColor = Color.White,
        uncheckedBorderColor = Color.Transparent
    )
}

/** A single grouped surface without nesting a second list or changing lazy indices. */
@Composable internal fun SongCell(index: Int, count: Int, modifier: Modifier = Modifier,
    groupMiuix: Boolean = false, row: @Composable () -> Unit) {
    val miuix = LocalMiuix.current
    // Only join contiguous rows. Spaced lists keep their individual Miuix cards.
    if (miuix && !groupMiuix) {
        Box(modifier) { row() }
        return
    }
    val first = index == 0
    val last = index == count - 1
    val outline = remember(first, last, miuix) {
        when {
            !first && !last -> RectangleShape
            !miuix -> WaveContour(21.dp, first, last)
            else -> {
                val top = if (first) 18.dp else 0.dp
                val bottom = if (last) 18.dp else 0.dp
                RoundedCornerShape(top, top, bottom, bottom)
            }
        }
    }
    val scheme = MaterialTheme.colorScheme
    val fill = if (!miuix && LocalFlowGlass.current) scheme.surface.copy(alpha = .64f) else scheme.surface
    val edge = if (first || last) Modifier.clip(outline) else Modifier
    Box(modifier.fillMaxWidth().then(edge).background(fill)) {
        Box(Modifier.padding(start = 9.dp, end = 5.dp, top = if (first) 6.dp else 3.dp,
            bottom = if (last) 6.dp else 3.dp)) { row() }
        if (!last) HorizontalDivider(Modifier.align(Alignment.BottomStart).padding(start = 71.dp),
            thickness = .5.dp, color = scheme.onSurface.copy(alpha = .12f))
    }
}
