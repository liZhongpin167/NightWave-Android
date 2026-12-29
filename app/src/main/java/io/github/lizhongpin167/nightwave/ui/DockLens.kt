package io.github.lizhongpin167.nightwave.ui

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.border
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Preview continuously, commit only on UP. The input width includes the dock's inner gutter. */
internal fun dockPosition(x: Float, width: Float, inset: Float, slots: Int, rtl: Boolean): Float {
    if (slots <= 1 || width <= 2f * inset) return 0f
    val fromStart = if (rtl) width - x else x
    return ((fromStart - inset) * slots / (width - 2f * inset) - .5f)
        .coerceIn(0f, slots - 1f)
}

internal fun dockCommit(position: Float?, selected: Int, slots: Int): Int? =
    position?.takeIf { it.isFinite() }?.roundToInt()?.takeIf { it in 0 until slots && it != selected }

// The bar, the sampled page and the mini timeline have different insets. Share a
// physical point, not a tab index. Read the field in draw/layer blocks only.
@Stable
internal class DockPressure {
    var centerInWindow by mutableStateOf(Offset.Zero)
        private set
    private var span by mutableFloatStateOf(0f)
    private var progress by mutableStateOf<State<Float>?>(null)
    private val depth get() = progress?.value?.coerceIn(0f, 1f) ?: 0f
    val strength get() = if (span > 0f) motionBand(depth, 0f, .84f) else 0f
    val radiusPx get() = if (depth > 0f) span * (.34f + .66f * depth) else 0f

    fun follow(animation: State<Float>?) {
        progress = animation
        if (animation == null) {
            span = 0f
            centerInWindow = Offset.Zero
        }
    }

    fun track(origin: Offset, point: Offset, width: Float, height: Float, density: Float) {
        val edge = Offset(point.x.coerceIn(0f, width), point.y.coerceIn(0f, height))
        centerInWindow = origin + edge + elasticPull(point - edge, 12f * density)
        span = (width * .45f).coerceIn(128f * density, 188f * density)
    }
}

internal val NoDockPressure = DockPressure()
internal val LocalDockPressure = staticCompositionLocalOf { NoDockPressure }

@Composable
internal fun Modifier.dockLens(shape: Shape, amount: Float, lift: Float, focusX: Float = .5f): Modifier {
    val colors = MaterialTheme.colorScheme
    val tint = colors.primary
    val strength = amount.coerceIn(0f, 1f)
    if (strength <= 0f || LocalMiuix.current) return clip(shape).background(tint.copy(alpha = .13f))
    val press = lift.coerceIn(0f, 1f)
    val light = colors.surface.luminance() > .55f
    val white = if (light) colors.surfaceBright else Color.White
    val reflection = if (light) colors.onSurface.copy(alpha = .45f) else white
    val base = if (light) .065f + .025f * press else .13f + (.045f - .045f * press) * strength
    return clip(shape).background(tint.copy(alpha = base))
        .drawBehind {
            drawRect(Brush.verticalGradient(
                0f to white.copy(alpha = (.23f + .16f * press) * strength),
                .21f to white.copy(alpha = .085f * strength),
                .55f to Color.Transparent,
                .90f to tint.copy(alpha = (if (light) .006f else .095f) * strength),
                1f to white.copy(alpha = (.09f + .12f * press) * strength)
            ))
            if (press > 0f) drawRect(Brush.radialGradient(
                listOf(white.copy(alpha = .25f * press), Color.Transparent),
                Offset(size.width * focusX.coerceIn(.12f, .88f), size.height * .07f),
                size.maxDimension * .54f))
        }.border((.85f + .25f * press).dp, Brush.linearGradient(
            0f to white.copy(alpha = .73f * strength),
            .34f to reflection.copy(alpha = reflection.alpha * .27f * strength),
            .63f to tint.copy(alpha = (if (light) .10f else .25f) * strength),
            1f to white.copy(alpha = .78f * strength)
        ), shape)
}

// Only the small, already prepared artwork sample moves beneath the glass.
// Tab ink is a separate input: monochrome screens need no artwork to bend the icons.
@Composable
internal fun GlassLens(modifier: Modifier, shape: Shape, amount: Float, lift: Float, focus: Float) {
    val sample = LocalDockSample.current
    val pressure = lift.coerceIn(0f, 1f)
    val optics = LocalNightMotion.current.decorative && amount > 0f && !LocalMiuix.current
    Box(modifier.clip(shape)) {
        if (optics && sample != null && pressure > .01f) {
            var centerPx by remember { mutableStateOf<Offset?>(null) }
            val layer = Modifier.matchParentSize().onGloballyPositioned {
                centerPx = it.localToWindow(Offset(it.size.width * .5f, it.size.height * .5f))
            }
            val warp = if (Build.VERSION.SDK_INT >= 33 && LocalView.current.isHardwareAccelerated)
                layer.refract33(pressure) else layer
            Canvas(warp) {
                val anchor = centerPx ?: return@Canvas
                val art = sample.art
                val area = sample.bounds
                val ratio = maxOf(area.width / art.width, area.height / art.height) * 1.04f
                val zoom = 1f + .085f * pressure
                val origin = center + (area.center - anchor - Offset(art.width.toFloat(), art.height.toFloat()) * (ratio / 2f)) * zoom
                drawImage(art, dstOffset = IntOffset(origin.x.roundToInt(), origin.y.roundToInt()),
                    dstSize = IntSize((art.width * ratio * zoom).roundToInt(), (art.height * ratio * zoom).roundToInt()),
                    alpha = (sample.opacity * 1.45f * pressure * amount).coerceIn(0f, 1f))
            }
        }
        val light = LocalDockLight.current
        if (light != null && amount > 0f) {
            Box(Modifier.matchParentSize().drawBehind {
                val color = light.lead.value
                drawRect(color.copy(alpha = color.alpha * light.amount * amount * (.09f + .08f * pressure)))
            })
        }
        Box(Modifier.matchParentSize().dockLens(shape, amount, pressure, focus))
    }
}

@androidx.annotation.RequiresApi(33)
@Composable private fun Modifier.refract33(pressure: Float): Modifier {
    val lens = remember { runCatching { android.graphics.RuntimeShader(DOCK_SHADER) }.getOrNull() }
        ?: return this
    return graphicsLayer {
        renderEffect = if (size.minDimension < 1f) null else {
            lens.setFloatUniform("halfSize", size.width * .5f, size.height * .5f)
            lens.setFloatUniform("pressure", pressure)
            android.graphics.RenderEffect.createRuntimeShaderEffect(lens, "art").asComposeRenderEffect()
        }
    }
}

// A quick tap may land between two display frames. Let the ink catch up as
// the selected label opens, without holding the hit target or shifting layout.
internal fun inkPressure(held: Float, phase: Float): Float {
    val t = phase.coerceIn(0f, 1f)
    return maxOf(held, 3.6f * t * (1f - t) * (1f - t)).coerceIn(0f, 1f)
}

// Apply to the single tab strip, not to the screen or the gesture layer.
@Composable internal fun Modifier.warpTabs(
    position: Float, slots: Int, pressure: Float, rtl: Boolean, vertical: Boolean = false, focus: Float = .5f,
    field: DockPressure = NoDockPressure
): Modifier {
    if (slots <= 0 || !LocalNightMotion.current.decorative ||
        LocalMiuix.current || Build.VERSION.SDK_INT < 33 || !LocalView.current.isHardwareAccelerated) return this
    return warpInk33(position, slots, pressure.coerceAtMost(1f), rtl, vertical, focus.coerceIn(.1f, .9f), field)
}

internal fun tabCenter(position: Float, slots: Int, rtl: Boolean): Float {
    val fraction = (position.coerceIn(0f, slots - 1f) + .5f) / slots
    return if (rtl) 1f - fraction else fraction
}

@androidx.annotation.RequiresApi(33)
@Composable private fun Modifier.warpInk33(
    position: Float, slots: Int, pressure: Float, rtl: Boolean, vertical: Boolean, focus: Float, field: DockPressure
): Modifier {
    // Compile once on first contact; never keep a render layer on idle frames.
    val shader = remember { lazy { runCatching { android.graphics.RuntimeShader(INK_SHADER) }.getOrNull() } }
    if (pressure <= .01f) return this
    val lens = shader.value ?: return this
    val axis = tabCenter(position, slots, rtl && !vertical)
    return graphicsLayer {
        renderEffect = if (size.minDimension < 1f) null else {
            lens.setFloatUniform("focus", focus - .5f)
            lens.setFloatUniform("centerPx", size.width * (if (vertical) .5f else axis),
                size.height * (if (vertical) axis else .5f))
            // Keep the ink beneath the expanding bottom lens, without widening the rail.
            val halfSpan = .595f + .07f * pressure
            lens.setFloatUniform("radiusPx", size.width * (if (vertical) .51f else halfSpan / slots),
                size.height * (if (vertical) .595f / slots else .60f))
            lens.setFloatUniform("pressure", pressure)
            lens.setFloatUniform("spread", field.radiusPx)
            android.graphics.RenderEffect.createRuntimeShaderEffect(lens, "ink").asComposeRenderEffect()
        }
    }
}

private const val INK_SHADER = """
uniform shader ink;
uniform float focus;
uniform float2 centerPx;
uniform float2 radiusPx;
uniform float pressure;
uniform float spread;
half4 main(float2 p) {
    float2 v = p - centerPx;
    float r = min(radiusPx.x, radiusPx.y);
    float2 q = max(abs(v) - (radiusPx - r), float2(0.0));
    float d = length(q) / r;
    float mask = 1.0 - smoothstep(0.46, 1.0, d);
    // A second, smaller lens at the finger bends strokes locally even within
    // the straight part of the capsule. Fade both displacements before its rim.
    float2 local = v - float2(focus * radiusPx.x * 1.6, 0.0);
    float bend = 1.0 - smoothstep(0.0, 1.35, length(local) / r);
    float2 delta = v * float2(0.070, 0.09) + local * (0.24 * bend);
    float swell = 1.0 - smoothstep(0.0, max(1.0, spread), length(local));
    return ink.eval(p - pressure * (delta * mask + local * (0.06 * swell)));
}
"""

private const val DOCK_SHADER = """
uniform shader art;
uniform float2 halfSize;
uniform float pressure;
half4 main(float2 p) {
    float2 v = p - halfSize;
    float r = min(halfSize.x, halfSize.y);
    float2 edge = v - clamp(v, -halfSize + r, halfSize - r);
    float d = clamp(length(edge) / r, 0.0, 1.0);
    float rim = smoothstep(0.55, 0.95, d);
    float2 uv = p - pressure * (v * 0.055 * (1.0 - rim) + edge * 0.15 * rim);
    return art.eval(uv);
}
"""
