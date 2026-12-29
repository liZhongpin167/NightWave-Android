package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** A fling may request the destination immediately, but it may not skip the animation. */
internal fun gatedPull(target: Float, elapsedMs: Long, durationMs: Int): Float {
    val position = target.coerceIn(0f, .995f)
    if (durationMs <= 0) return position
    val time = (elapsedMs.toFloat() / durationMs).coerceIn(0f, 1f)
    return minOf(position, NightMotion.Player.transform(time))
}

/** Invert the monotone easing once on release. Resume precisely its remaining segment,
 * rather than starting a second 450ms tween or speeding up with the last pointer event. */
internal fun remainingPlayerTravel(fraction: Float, durationMs: Int): TweenSpec<Float> {
    val curve = NightMotion.Player
    if (durationMs <= 0 || fraction >= 1f) return tween(0)
    if (fraction <= 0f) return tween(durationMs, easing = curve)
    var low = 0f
    var high = 1f
    repeat(16) {
        val mid = (low + high) / 2f
        if (curve.transform(mid) < fraction) low = mid else high = mid
    }
    val start = (low + high) / 2f
    return tween((durationMs * (1f - start)).roundToInt(), easing = { t ->
        when {
            t <= 0f -> 0f
            t >= 1f -> 1f
            else -> ((curve.transform(start + (1f - start) * t) - fraction) / (1f - fraction)).coerceIn(0f, 1f)
        }
    })
}

internal class PlayerPullGate {
    var excluded: PointerId? = null
    var viewport = IntSize.Zero
}
internal val LocalPlayerPullGate = staticCompositionLocalOf<PlayerPullGate?> { null }

/** Descendants reserve the entire gesture without consuming the slider's own DOWN. */
@Composable internal fun Modifier.playerPullExclusion(): Modifier {
    val gate = LocalPlayerPullGate.current ?: return this
    return pointerInput(gate) {
        awaitEachGesture {
            gate.excluded = awaitFirstDown(false, PointerEventPass.Initial).id
        }
    }
}

/** One direction per gesture. A long press, diagonal or sideways drag keeps the original
 * artwork interaction. Do not change the route or touch playback until a valid UP. */
@Composable
internal fun playerHeaderPull(
    state: SeekableTransitionState<Boolean>, expanded: Boolean, active: Boolean, duration: Int,
    gate: PlayerPullGate, commit: (() -> Unit)?
): Modifier {
    val animate = duration > 0
    val enabled = active && commit != null
    val available by rememberUpdatedState(enabled)
    val current by rememberUpdatedState(expanded)
    val finish by rememberUpdatedState(commit)
    val scope = rememberCoroutineScope()
    if (!enabled) return Modifier
    return Modifier.pointerInput(state, expanded, duration, gate) {
        val threshold = 110.dp.toPx()
        val direction = if (expanded) 1f else -1f
        awaitEachGesture {
            val down = awaitFirstDown(false, PointerEventPass.Initial)
            if (down.isConsumed || state.currentState != expanded || state.targetState != expanded ||
                (!expanded && down.position.y > size.height - 12.dp.toPx())) return@awaitEachGesture
            gate.excluded = null
            // The mini and full artwork aren't both measured on DOWN. On tall phones
            // approximate their centre-to-centre travel once, then freeze it for this pull.
            val viewport = gate.viewport
            val distance = if (viewport.height > viewport.width && viewport.width < 600.dp.toPx())
                (viewport.height * .455f).coerceIn(300.dp.toPx(), 440.dp.toPx()) else 300.dp.toPx()
            awaitPointerEvent(PointerEventPass.Final)
            if (gate.excluded == down.id) return@awaitEachGesture
            var held = false
            var accepted = false
            var release: Float? = null
            var seek: Job? = null
            var requested = 0f
            val slop = viewConfiguration.touchSlop
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.singleOrNull() ?: break
                    if (change.id != down.id || change.isConsumed || !available || current != expanded) break
                    val delta = change.position - down.position
                    val offset = delta.y * direction
                    // On a busy frame UP can be the first sample past touch slop. A real
                    // release may commit a full vertical throw even with no MOVE, but
                    // must not claim a tap, a cancelled pointer or a long press.
                    if (!change.pressed && (event.type != PointerEventType.Release ||
                            (!held && offset < threshold))) break
                    if (!held) {
                        if (change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis) break
                        if (abs(delta.x) <= slop && abs(delta.y) <= slop) continue
                        if (offset <= slop || offset < abs(delta.x) * 1.4f ||
                            state.currentState != expanded || state.targetState != expanded) break
                        held = true
                    }
                    change.consume()
                    if (!change.pressed) {
                        accepted = offset >= threshold
                        release = (offset / distance).coerceIn(0f, .995f)
                        break
                    }
                    if (animate) {
                        requested = (offset / distance).coerceIn(0f, .995f)
                        if (seek?.isActive != true) {
                            val age = change.uptimeMillis - down.uptimeMillis
                            seek = scope.launch {
                                // Keep following a held finger even if no further MOVE arrives.
                                val first = withFrameNanos { it }
                                var elapsed = age
                                while (held && available && current == expanded) {
                                    val fraction = gatedPull(requested, elapsed, duration)
                                    state.seekTo(fraction, !expanded)
                                    if (fraction == requested) break
                                    elapsed = age + withFrameNanos { (it - first) / 1_000_000L }
                                }
                            }
                        }
                    }
                }
            } finally {
                if (held) {
                    held = false
                    seek?.cancel()
                    scope.launch {
                        if (current != expanded) return@launch
                        val end = release
                        // A late UP cannot teleport the playhead to the end of a fling.
                        if (animate && available && end != null && end < state.fraction)
                            state.seekTo(end, !expanded)
                        if (current != expanded) return@launch
                        if (accepted && available) finish?.invoke()
                        else if (animate) state.animateTo(expanded, spring(dampingRatio = .94f, stiffness = 440f))
                    }
                }
            }
        }
    }
}
