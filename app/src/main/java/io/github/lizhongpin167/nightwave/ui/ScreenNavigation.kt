package io.github.lizhongpin167.nightwave.ui

import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.*
import androidx.compose.ui.MotionDurationScale
import kotlin.coroutines.coroutineContext

@Composable
internal fun rememberNavigationPager(
    selection: Int, count: Int, motion: Boolean, onSettled: (Int) -> Unit
): PagerState {
    val timing = LocalNightMotion.current
    val pager = rememberPagerState(initialPage = selection) { count }
    val selected by rememberUpdatedState(selection)
    val settled by rememberUpdatedState(onSettled)
    // A second tap cancels the first animation. Its last idle frame must not
    // commit the intermediate page back into navigation (which also clears routes).
    val request = remember(pager, selection, timing.enabled, timing.light, motion) { Any() }
    val latest by rememberUpdatedState(request)
    var completed by remember(pager) { mutableStateOf<Any?>(null) }
    LaunchedEffect(request) {
        try {
            if (pager.currentPage != selection || pager.currentPageOffsetFraction != 0f ||
                pager.settledPage != selection) {
                if (motion && timing.enabled) pager.animateScrollToPage(selection, animationSpec = timing.travel(NightMotion.PEER))
                else pager.scrollToPage(selection)
            }
        } finally {
            // A real finger drag can also take over the pager. Listen again when it settles.
            if (latest === request) completed = request
        }
    }
    LaunchedEffect(pager) {
        // A cancelled drag can leave settledPage unchanged with two pages still visible.
        // Let the drag-to-fling handoff finish before correcting an idle partial page.
        snapshotFlow {
            if (completed !== latest || pager.isScrollInProgress) null else pager.currentPage to pager.currentPageOffsetFraction
        }.collectLatest { idle ->
            val (page, offset) = idle ?: return@collectLatest
            if (offset != 0f) {
                withFrameNanos { }
                if (completed === latest && !pager.isScrollInProgress && pager.currentPage == page && pager.currentPageOffsetFraction == offset) {
                    pager.requestScrollToPage(page)
                }
            } else if (completed === latest && page != selected) {
                settled(page)
            }
        }
    }
    return pager
}

internal val LocalPredictiveBack = staticCompositionLocalOf { false }

private class BackSequence {
    var gesture = 0L
    var recovery: Job? = null
    var popped = false
}

// Only a completed gesture mutates navigation. Recovery runs outside the cancelled flow.
@Composable
internal fun NightBackHandler(
    enabled: Boolean, seek: suspend (Float, Float) -> Unit,
    restore: suspend () -> Unit, finish: suspend () -> Unit = {},
    fallback: suspend () -> Unit = {}, onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val motion = LocalNightMotion.current.enabled
    val predictive = LocalPredictiveBack.current
    val sequence = remember(enabled, motion, predictive) { BackSequence() }
    val live by rememberUpdatedState(sequence)
    // A header tap and system back can arrive in one frame, including with
    // predictive back off. Commit once, before the stack is recomposed.
    fun commit() {
        if (!enabled || live !== sequence || sequence.popped) return
        sequence.popped = true
        scope.launch {
            withFrameNanos { }
            sequence.popped = false
        }
        onBack()
    }
    if (!predictive) {
        BackHandler(enabled) { commit() }
        return
    }
    DisposableEffect(sequence) {
        onDispose { sequence.recovery?.cancel() }
    }
    val feedback = LocalTouch.current
    PredictiveBackHandler(enabled) { events ->
        val id = ++sequence.gesture
        fun current() = enabled && live === sequence && sequence.gesture == id && !sequence.popped
        var moved = false
        try {
            // The first seek can wait for the parent to compose. Don't replay a
            // queue of old finger positions when that frame is finally ready.
            events.conflate().collect {
                // Back buttons and a very short edge swipe may only deliver a
                // zero sample. Leave the normal (including cover) route intact.
                if (motion && current() && (moved || it.progress > 0f)) {
                    if (!moved) sequence.recovery?.cancel()
                    moved = true
                    seek(it.progress.coerceIn(0f, 1f), if (it.swipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f)
                }
            }
            if (!current()) return@PredictiveBackHandler
            sequence.recovery?.cancel()
            if (moved) {
                finish()
                if (!current()) return@PredictiveBackHandler
                feedback.play(TouchCue.Tick)
            } else if (motion) {
                // Overlays have no destination state to animate after dismissal.
                // Pages do: they leave this empty and animate the route change.
                fallback()
                if (!current()) return@PredictiveBackHandler
            }
        } catch (cancel: CancellationException) {
            if (moved && current()) sequence.recovery = scope.launch { restore() }
            throw cancel
        }
        commit()
    }
}

// animateTo(origin) would swap current and target during recovery. Instead rewind
// the very same segment, so another back swipe can immediately take over its clock.
private suspend fun <T> SeekableTransitionState<T>.rewind(
    origin: T, parent: T, duration: Int, valid: () -> Boolean
) {
    val start = fraction
    val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
    val nanos = duration * scale * 1_000_000f
    if (start > 0f && nanos > 0f) {
        val first = withFrameNanos { it }
        while (valid()) {
            val elapsed = withFrameNanos { it - first }
            if (!valid() || elapsed >= nanos) break
            seekTo(start * (1f - NightMotion.Standard.transform(elapsed / nanos)), parent)
        }
    }
    if (valid()) snapTo(origin)
}

@Composable
internal fun <T> backTransition(
    value: T, parent: T, active: Boolean, back: () -> Unit,
    travel: FiniteAnimationSpec<Float>? = null,
    state: SeekableTransitionState<T> = remember { SeekableTransitionState(value) },
    remainder: ((Float) -> FiniteAnimationSpec<Float>)? = null,
    retrace: Boolean = false,
    edge: (Float) -> Unit = {}
): Transition<T> {
    val transition = rememberTransition(state, label = "night back")
    val timing = LocalNightMotion.current
    val motion = timing.enabled
    val canPop = active && value != parent
    // A parent can be replaced without changing the visible value. A new token
    // also invalidates the old gesture if the same route is visited again.
    val owner = remember(state, value, parent, canPop, motion, LocalPredictiveBack.current) { Any() }
    val latest by rememberUpdatedState(owner)
    var previewEdge by remember(state) { mutableFloatStateOf(0f) }
    LaunchedEffect(owner) {
        val sought = previewEdge != 0f
        previewEdge = 0f
        val fraction = state.fraction
        when {
            !motion || (sought && state.currentState == value) -> state.snapTo(value)
            // The player shares this state with its vertical pull. Keep its own clock.
            remainder != null && fraction > 0f -> state.animateTo(value, remainder(fraction))
            // If Back lands during entry, keep the old pair and run its clock
            // backwards. Replacing it with a pop swaps artwork and replays the fade.
            retrace && !sought && state.currentState == value && state.targetState != value -> {
                val child = state.targetState
                state.rewind(value, child, timing.retraceDuration(fraction)) {
                    latest === owner && previewEdge == 0f && state.targetState == child
                }
            }
            sought && state.targetState == value -> {
                val ms = timing.retraceDuration(1f - fraction)
                state.animateTo(value, tween(ms, easing = NightMotion.Standard))
            }
            travel != null && fraction == 0f -> state.animateTo(value, travel)
            else -> state.animateTo(value)
        }
    }
    NightBackHandler(canPop, { progress, sign ->
        if (latest === owner && canPop) {
            // A second gesture may interrupt a pop or a rewind. Recreate the
            // AnimatedContent segment only if its cached slide faces the wrong way.
            if (state.currentState != value && state.targetState == value) {
                state.snapTo(value)
                // Remove the interrupted forward segment before asking for its
                // reverse. AnimatedContent otherwise reuses the old cover fade.
                withFrameNanos { }
            } else if (previewEdge != 0f && previewEdge != sign) {
                // Finish the interrupted rewind at the old edge before replacing it.
                // Otherwise Compose retains a partially sought layer as the new origin.
                state.seekTo(0f, parent)
                state.snapTo(value)
                withFrameNanos { }
            }
            if (latest !== owner || state.currentState != value) return@NightBackHandler
            previewEdge = sign
            edge(sign)
            // Compose the new pair at its real origin first. A nonzero first
            // seek can become both the initial layer value and its clock,
            // applying the same progress twice after a cancelled transition.
            if (state.targetState != parent) {
                state.seekTo(0f, parent)
                // An interrupted AnimatedContent needs one layout pass to publish
                // its new duration before evaluating the first nonzero progress.
                withFrameNanos { }
            }
            if (latest === owner && state.currentState == value) state.seekTo(progress, parent)
        }
    }, {
        if (latest === owner && previewEdge != 0f) {
            state.rewind(value, parent, timing.duration(NightMotion.GLASS_OUT)) { latest === owner }
            if (latest === owner) previewEdge = 0f
        }
    }, onBack = { if (latest === owner && canPop) back() })
    return transition
}
