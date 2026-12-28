package io.github.lizhongpin167.nightwave.ui

import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.*

@Composable
internal fun rememberNavigationPager(
    selection: Int, count: Int, motion: Boolean, onSettled: (Int) -> Unit
): PagerState {
    val timing = LocalNightMotion.current
    val pager = rememberPagerState(initialPage = selection) { count }
    val selected by rememberUpdatedState(selection)
    val settled by rememberUpdatedState(onSettled)
    LaunchedEffect(pager, selection, timing, motion) {
        if (pager.settledPage != selection) {
            if (motion && timing.enabled) pager.animateScrollToPage(selection, animationSpec = timing.travel(NightMotion.PEER))
            else pager.scrollToPage(selection)
        }
    }
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { if (it != selected) settled(it) }
    }
    return pager
}

internal val LocalPredictiveBack = staticCompositionLocalOf { false }

// Only a completed gesture mutates navigation. Recovery runs outside the cancelled flow.
@Composable
internal fun NightBackHandler(
    enabled: Boolean, seek: suspend (Float, Float) -> Unit,
    restore: suspend () -> Unit, finish: suspend () -> Unit = {}, onBack: () -> Unit
) {
    if (!LocalPredictiveBack.current) {
        BackHandler(enabled, onBack)
        return
    }
    val scope = rememberCoroutineScope()
    val commit by rememberUpdatedState(onBack)
    val feedback = LocalTouch.current
    PredictiveBackHandler(enabled) { events ->
        var moved = false
        try {
            events.collect {
                moved = true
                seek(it.progress.coerceIn(0f, 1f), if (it.swipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f)
            }
        } catch (cancel: CancellationException) {
            if (moved) scope.launch { restore() }
            throw cancel
        }
        if (moved) {
            finish()
            feedback.play(TouchCue.Tick)
        }
        commit()
    }
}

@Composable
internal fun <T> backTransition(
    value: T, parent: T, active: Boolean, back: () -> Unit,
    travel: FiniteAnimationSpec<Float>? = null, edge: (Float) -> Unit = {}
): Transition<T> {
    val state = remember { SeekableTransitionState(value) }
    val transition = rememberTransition(state, label = "night back")
    val motion = LocalNightMotion.current.enabled
    LaunchedEffect(value, motion) {
        // Ease a tap only. Preserve a direct, linear relationship with the finger on back.
        if (!motion) state.snapTo(value)
        else if (travel != null && state.fraction == 0f) state.animateTo(value, travel)
        else state.animateTo(value)
    }
    NightBackHandler(active && value != parent, { progress, sign ->
        if (motion && state.currentState == value) {
            edge(sign)
            state.seekTo(progress, parent)
        }
    }, { if (motion) state.animateTo(value, spring(dampingRatio = .9f, stiffness = 480f)) }, onBack = back)
    return transition
}
