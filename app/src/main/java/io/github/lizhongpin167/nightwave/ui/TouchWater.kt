package io.github.lizhongpin167.nightwave.ui

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// Dialogs have their own Android window. Blur the page below, never the dialog's text.
// A reference count also handles a model chooser above the translation editor.
internal val LocalDialogFrost = staticCompositionLocalOf<MutableIntState?> { null }

@Composable
internal fun LiquidWindow(
    modifier: Modifier,
    propagateMinConstraints: Boolean = false,
    observeWater: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    val dialogs = remember { mutableIntStateOf(0) }
    val canBlur = Build.VERSION.SDK_INT >= 31 && LocalView.current.isHardwareAccelerated
    CompositionLocalProvider(LocalDialogFrost provides dialogs) {
        Box(modifier.graphicsLayer {
            renderEffect = if (canBlur && dialogs.intValue > 0)
                BlurEffect(16.dp.toPx(), 16.dp.toPx(), TileMode.Clamp) else null
        }.then(if (observeWater) Modifier.touchWater() else Modifier),
            propagateMinConstraints = propagateMinConstraints, content = content)
    }
}

internal data class WaterFrame(val strength: Float, val front: Float) {
    fun release(progress: Float): WaterFrame {
        val t = progress.coerceIn(0f, 1f)
        return WaterFrame(strength * (1f - t), front + (1f - front) * t)
    }
}

internal fun pressFrame(progress: Float): WaterFrame {
    val t = progress.coerceIn(0f, 1f)
    return WaterFrame(.52f + .48f * t, .16f + .39f * t)
}

internal fun waterRadiusDp(panel: Boolean, full: Boolean) = when {
    panel -> 26
    full -> 42
    else -> 32
}
internal fun cancelWater(distance: Float, slop: Float, consumedMove: Boolean) =
    consumedMove || distance > slop * .65f

internal fun waterLensAvailable(sdk: Int, accelerated: Boolean, motion: NightMotion) =
    sdk >= 33 && accelerated && motion.decorative

private class TouchPulse {
    var center by mutableStateOf(Offset.Zero)
    var frame by mutableStateOf(WaterFrame(0f, 1f))
    private var animation: Job? = null

    fun press(scope: CoroutineScope, at: Offset) {
        animation?.cancel()
        center = at
        frame = WaterFrame(0f, 0f)
        animation = scope.launch {
            // Let a scroll or a slider claim the gesture before showing the lens.
            kotlinx.coroutines.delay(55)
            animate(0f, 1f, animationSpec = tween(220)) { value, _ -> frame = pressFrame(value) }
        }
    }

    fun end(scope: CoroutineScope, cancelled: Boolean) {
        animation?.cancel()
        if (cancelled && frame.strength == 0f) return
        // A deliberate short tap still gets feedback at release.
        val start = if (frame.strength == 0f) pressFrame(0f) else frame
        animation = scope.launch {
            animate(0f, 1f, animationSpec = tween(if (cancelled) 65 else 360)) { value, _ ->
                frame = if (cancelled) start.copy(strength = start.strength * (1f - value)) else start.release(value)
            }
            frame = WaterFrame(0f, 1f)
        }
    }
}

@Composable
internal fun Modifier.touchWater(panel: Boolean = false): Modifier {
    val motion = LocalNightMotion.current
    if (!motion.enabled) return this
    val full = waterLensAvailable(Build.VERSION.SDK_INT, LocalView.current.isHardwareAccelerated, motion)
    val radius = waterRadiusDp(panel, full).dp
    val lens = remember(full) {
        if (full && Build.VERSION.SDK_INT >= 33) runCatching { WaterLens() }.getOrNull() else null
    }
    val pulse = remember(full) { TouchPulse() }
    val scope = rememberCoroutineScope()
    val observe = pointerInput(pulse) {
        // Observe the initial pass without consuming. Seek, scrolling, back and long-press
        // gestures still belong exclusively to their original controls.
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            pulse.press(scope, down.position)
            var cancelled = true
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val hit = event.changes.singleOrNull() ?: break
                    if (hit.id != down.id || event.type == PointerEventType.Scroll) break
                    val distance = (hit.position - down.position).getDistance()
                    if (cancelWater(distance, viewConfiguration.touchSlop, false)) break
                    if (!hit.pressed) {
                        cancelled = event.type != PointerEventType.Release
                        break
                    }
                    // Sliders and nested lists may claim a move before platform slop.
                    awaitPointerEvent(PointerEventPass.Final)
                    if (cancelWater(distance, viewConfiguration.touchSlop, hit.isConsumed && hit.position != hit.previousPosition)) break
                }
            } finally {
                pulse.end(scope, cancelled)
            }
        }
    }
    val warped = if (lens != null && Build.VERSION.SDK_INT >= 33) observe.graphicsLayer {
        val f = pulse.frame
        renderEffect = if (f.strength > 0f && size.width > 1f && size.height > 1f)
            lens.effect(pulse.center, size.width, size.height, radius.toPx(), f) else null
    } else observe
    return warped.drawWithContent {
        drawContent()
        val f = pulse.frame
        if (f.strength > 0f) {
            val r = radius.toPx() * f.front
            drawCircle(Color.White, r, pulse.center, .06f * f.strength)
            drawCircle(Color.White, r, pulse.center, .23f * f.strength, Stroke(1.dp.toPx()))
        }
    }
}

@RequiresApi(33)
private class WaterLens {
    // Sample the composed page directly. Offsets taper to zero before the edge of
    // the wave. One shader per window; no captures or bitmaps on the UI thread.
    private val shader = android.graphics.RuntimeShader("""
        uniform shader page;
        uniform float2 center;
        uniform float2 bounds;
        uniform float radius;
        uniform float front;
        uniform float strength;
        half4 main(float2 p) {
            float2 d = p - center;
            float r = length(d) / radius;
            if (r >= 1.22) return page.eval(p);
            float band = (r - front) * 6.0;
            float crest = max(0.0, 1.0 - band * band);
            float dent = max(0.0, 1.0 - r / 0.82);
            // Taper the displacement at window edges instead of stretching border pixels.
            float2 edge = min(p, bounds - p);
            float fade = smoothstep(0.0, radius * 0.32, min(edge.x, edge.y));
            float delta = fade * strength * (0.23 * band * crest - 0.42 * dent * dent);
            float2 q = clamp(p + d * delta, float2(0.5), bounds - float2(0.5));
            return page.eval(q);
        }
    """.trimIndent())

    fun effect(at: Offset, width: Float, height: Float, radius: Float, frame: WaterFrame): androidx.compose.ui.graphics.RenderEffect? {
        if (failed) return null
        return runCatching {
            shader.setFloatUniform("center", at.x, at.y)
            shader.setFloatUniform("bounds", width, height)
            shader.setFloatUniform("radius", radius)
            shader.setFloatUniform("front", frame.front)
            shader.setFloatUniform("strength", frame.strength)
            android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "page").asComposeRenderEffect()
        }.getOrElse { failed = true; null }
    }

    private var failed = false
}
