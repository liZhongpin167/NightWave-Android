package io.github.lizhongpin167.nightwave.ui

import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private class PendingPulse(var job: Job? = null)

// Match discrete stops, percentages and whole dp. Only user callbacks call this;
// a restored preference or remote volume update must not generate feedback.
internal fun sliderMark(value: Float, range: ClosedFloatingPointRange<Float>, steps: Int): Int {
    val v = value.coerceIn(range)
    val span = range.endInclusive - range.start
    return when {
        span <= 0f -> 0
        steps > 0 -> Math.round((v - range.start) / span * (steps + 1))
        span <= 1f -> ((v - range.start) / span * 100).toInt()
        else -> (v - range.start).toInt()
    }
}

internal enum class TouchCue { Tap, Tick, Scrub, Favorite }

internal class TouchFeedback(
    private val enabled: () -> Boolean,
    private val now: () -> Long,
    private val emit: (TouchCue) -> Unit
) {
    private var last: Long? = null

    fun play(cue: TouchCue = TouchCue.Tap) {
        if (!enabled()) return
        val time = now()
        val gap = when(cue) { TouchCue.Scrub -> 38L; TouchCue.Tick -> 90L; else -> 45L }
        if (last?.let { time - it < gap } == true) return
        last = time
        emit(cue)
    }
}

internal val LocalTouchEnabled = staticCompositionLocalOf { false }
internal val LocalTouch = staticCompositionLocalOf {
    TouchFeedback({ false }, { 0L }, {})
}

// View feedback respects system settings. No vibrator permission or audio listener.
@Composable
internal fun rememberTouchFeedback(enabled: Boolean): TouchFeedback {
    val view = LocalView.current
    val active = rememberUpdatedState(enabled)
    val scope = rememberCoroutineScope()
    val tail = remember(view) { PendingPulse() }
    DisposableEffect(view, enabled) {
        onDispose { tail.job?.cancel() }
    }
    return remember(view) {
        TouchFeedback({ active.value && view.isAttachedToWindow && view.hasWindowFocus() },
            { SystemClock.uptimeMillis() }) { cue ->
            tail.job?.cancel()
            val kind = when (cue) {
                TouchCue.Scrub -> if(android.os.Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK
                TouchCue.Tick -> HapticFeedbackConstants.CLOCK_TICK
                TouchCue.Tap -> HapticFeedbackConstants.VIRTUAL_KEY
                TouchCue.Favorite -> HapticFeedbackConstants.CONTEXT_CLICK
            }
            val handled = view.performHapticFeedback(kind)
            // Some devices have no frequent segment primitive. Keep the same system
            // settings gate and time limit, never bypass it with a raw vibration.
            if (!handled && cue == TouchCue.Scrub && android.os.Build.VERSION.SDK_INT >= 34) {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            if (handled && cue == TouchCue.Favorite) {
                tail.job = scope.launch {
                    delay(105)
                    if (active.value && view.isAttachedToWindow && view.hasWindowFocus()) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                }
            }
        }
    }
}

