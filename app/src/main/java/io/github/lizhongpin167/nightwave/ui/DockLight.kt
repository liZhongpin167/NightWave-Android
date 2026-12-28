package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import io.github.lizhongpin167.nightwave.data.Appearance
import kotlinx.coroutines.delay
import kotlin.math.abs

// The theme keeps its original accent. Only the glass uses the richer pair.
internal data class CoverTones(val accent: Color, val lead: Color, val echo: Color)

internal fun coverTones(weights: FloatArray, visible: Int): CoverTones? {
    if (visible == 0) return null
    val main = weights.indices.maxBy { weights[it] }
    // A few coloured pixels on a monochrome sleeve shouldn't light up the dock.
    val peak = weights[main]
    val hue = main * 30f + 15f
    val accent = if (peak < 4f) Color(0xffe1e4e8) else Color.hsv(hue, .54f, .98f)
    if (peak < maxOf(4f, visible * .018f)) {
        return CoverTones(accent, Color(0xffc4ceda), Color(0xff8994a6))
    }
    val second = weights.indices.filter {
        val distance = abs(it - main)
        distance in 2..10 && weights[it] >= peak * .18f
    }.maxByOrNull { weights[it] }
    val echo = if (second == null) Color.hsv(hue, .48f, .78f)
        else Color.hsv(second * 30f + 15f, .78f, .94f)
    return CoverTones(accent, Color.hsv(hue, .84f, 1f), echo)
}

internal fun Appearance.dockIntensity(): Float =
    if (flowGlass && liquidNavigation) artOpacity.coerceIn(0f, 1f) *
        (.55f + .45f * brightness.coerceIn(0f, 1f)) else 0f

internal class DockLight(val lead: State<Color>, val echo: State<Color>, val amount: Float)
internal val LocalDockLight = compositionLocalOf<DockLight?> { null }

@Composable
internal fun rememberDockLight(art: String, tones: CoverTones?, amount: Float, motion: NightMotion): DockLight? {
    if (amount <= 0f) return null
    // The master and its palette arrive separately. Briefly keep the last colours,
    // but don't keep a failed request's predecessor indefinitely.
    var held by remember { mutableStateOf<CoverTones?>(null) }
    LaunchedEffect(art, tones) {
        if (art.isNotBlank() && tones == null && held != null) delay(500)
        held = tones
    }
    val current = if (art.isBlank()) null else tones ?: held
    val spec = motion.transition<Color>(NightMotion.COVER)
    val lead = animateColorAsState(current?.lead ?: Color.Transparent, spec, label = "dock lead")
    val echo = animateColorAsState(current?.echo ?: Color.Transparent, spec, label = "dock echo")
    return remember(lead, echo, amount) { DockLight(lead, echo, amount) }
}

// Paint behind the ink, not over it. The rail uses the long axis vertically.
internal fun Modifier.coverWash(light: DockLight?, glass: Float): Modifier {
    if (light == null) return this
    return drawWithCache {
        val a = light.lead.value
        val b = light.echo.value
        val intensity = light.amount * glass.coerceIn(0f, 1f)
        if (a.alpha == 0f || size.minDimension <= 0f) return@drawWithCache onDrawBehind {}
        val vertical = size.height > size.width
        val dark = Color(0xff060b1a).copy(alpha = .46f * a.alpha * intensity)
        val start = if (vertical) Offset(size.width * .15f, size.height * .14f)
            else Offset(size.width * .14f, size.height * 1.05f)
        val end = Offset(size.width - start.x, size.height - start.y)
        fun pool(color: Color, position: Offset, strength: Float) = Brush.radialGradient(
            listOf(color.copy(alpha = color.alpha * intensity * strength), color.copy(alpha = 0f)),
            position, size.maxDimension * .62f
        )
        val left = pool(a, start, .34f)
        val right = pool(b, end, .29f)
        onDrawBehind {
            drawRect(dark)
            drawRect(left)
            drawRect(right)
        }
    }
}
