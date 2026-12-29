package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.dp

@Composable internal fun isLightGlass() =
    !LocalMiuix.current && MaterialTheme.colorScheme.surface.luminance() > .55f

/**
 * One thin optical skin, not an additional clickable surface. Draw inside the actual
 * contour without changing layout, clipping the touch target, or blurring the glyph.
 */
@Composable
internal fun Modifier.actionGlass(
    shape: Shape = CircleShape, enabled: Boolean = true, intensity: Float = 1f
): Modifier {
    if (!enabled || LocalMiuix.current) return this
    val colors = MaterialTheme.colorScheme
    val light = colors.surface.luminance() > .55f
    val alpha = intensity.coerceIn(0f, 1f)
    val accent = colors.primary
    return drawWithCache {
        val contour = shape.createOutline(size, layoutDirection, this)
        val white = if (light) colors.surfaceBright else Color.White
        val dark = if (light) Color(0xff213c65) else Color(0xff060d23)
        val body = Brush.verticalGradient(
            0f to white.copy(alpha = if (light) .24f else .15f),
            .36f to white.copy(alpha = .034f),
            .72f to accent.copy(alpha = if (light) .006f else .063f),
            1f to if (light) white.copy(alpha = .18f) else dark.copy(alpha = .125f)
        )
        val rim = Brush.linearGradient(
            0f to white.copy(alpha = .76f),
            .24f to white.copy(alpha = .33f),
            .47f to dark.copy(alpha = if (light) .095f else .46f),
            .75f to accent.copy(alpha = if (light) .075f else .28f),
            1f to white.copy(alpha = .72f),
            start = Offset(size.width * .18f, 0f),
            end = Offset(size.width * .83f, size.height.coerceAtLeast(1f))
        )
        val bottom = Brush.verticalGradient(
            0f to dark.copy(alpha = if (light) .014f else .095f),
            .46f to Color.Transparent,
            1f to white.copy(alpha = if (light) .49f else .16f)
        )
        val line = Stroke((if (light) 1.1.dp else 1.65.dp).toPx())
        val glint = Stroke(4.dp.toPx())
        val path = Path().apply {
            when (contour) {
                is Outline.Rounded -> addRoundRect(contour.roundRect)
                is Outline.Rectangle -> addRect(contour.rect)
                is Outline.Generic -> addPath(contour.path)
            }
        }
        onDrawWithContent {
            if (size.minDimension > 0f) {
                drawOutline(contour, body, alpha = alpha)
                // Inset the rim: the weather-style highlights don't paint over adjacent buttons.
                clipPath(path) {
                    drawOutline(contour, bottom, alpha = .64f * alpha, style = glint)
                    drawOutline(contour, rim, alpha = alpha, style = line)
                }
            }
            drawContent()
        }
    }
}
