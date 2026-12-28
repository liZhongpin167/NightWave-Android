package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs

// Pressure is held for the contact lifetime, not derived from swipe velocity.
@Composable internal fun navigationLift(pressed: Boolean, timing: NightMotion): State<Float> =
    animateFloatAsState(
        if (pressed && timing.enabled) 1f else 0f,
        if (!pressed && timing.decorative) spring(NightMotion.DAMPING, NightMotion.STIFFNESS)
        else timing.transition(if (pressed) NightMotion.GLASS_IN else NightMotion.GLASS_OUT),
        label = "navigation lift"
    )

internal fun NightMotion.barScale(pressure: Float, span: Float, maxGrowth: Float): Float {
    if (!enabled || span <= 0f) return 1f
    val growth = minOf(.022f, maxGrowth / span) * (if (light) .45f else 1f)
    return 1f + pressure.coerceIn(0f, 1f) * growth
}

// One uniform scale, capped at 4dp per edge even on an ultrawide tablet.
internal fun Modifier.navigationSurface(liquid: Boolean, timing: NightMotion, lift: State<Float>): Modifier =
    if (!liquid || !timing.enabled) this else graphicsLayer {
        val zoom = timing.barScale(lift.value, maxOf(size.width, size.height), 8.dp.toPx())
        scaleX = zoom
        scaleY = zoom
    }

// One unit is a measured tab, not a device pixel. Vertical rails swap the same two axes.
internal data class LensShape(val along: Float, val across: Float, val icon: Float)

internal fun NightMotion.lens(pressure: Float, speed: Float, floating: Float): LensShape {
    val p = if (enabled) pressure.coerceIn(0f, 1f) else 0f
    if (!decorative) return LensShape(1f + .035f*p, 1f + .05f*p, 1f + .035f*p)
    val v = speed.coerceIn(0f, 1f)
    return LensShape(
        1f + p * (.065f + .045f * floating.coerceIn(0f, 1f) + .075f * v),
        1f + p * (.155f - .045f * v),
        1f + .08f * p
    )
}

internal fun swipeEnergy(distanceInCells: Float, elapsedMs: Long): Float {
    if (elapsedMs !in 1L..100L) return 0f
    return ((abs(distanceInCells) * 1000f / elapsedMs - .65f) / 8f).coerceIn(0f, 1f)
}

// A held finger settles without an infinite frame loop. No work when the gesture ends.
@Composable internal fun rememberStretch(position: Float?, timing: NightMotion): Float {
    var speed by remember { mutableFloatStateOf(0f) }
    val active = timing.decorative && position != null
    val current by rememberUpdatedState(position)
    LaunchedEffect(active, timing) {
        speed = 0f
        if (!active) return@LaunchedEffect
        var before = current ?: return@LaunchedEffect
        var then = android.os.SystemClock.uptimeMillis()
        snapshotFlow { current }.collectLatest { next ->
            if (next == null) return@collectLatest
            val now = android.os.SystemClock.uptimeMillis()
            speed = swipeEnergy(next - before, now - then)
            before = next
            then = now
            delay(65)
            speed = 0f
        }
    }
    val value by animateFloatAsState(if (active) speed else 0f,
        if (timing.decorative) timing.transition(95) else snap(), label = "glass stretch")
    return value
}

// All stages read the same seekable fraction, including reverse and predictive cancellation.
internal fun motionBand(value: Float, start: Float, end: Float): Float {
    val f = ((value - start) / (end - start)).coerceIn(0f, 1f)
    return f * f * (3f - 2f * f)
}
