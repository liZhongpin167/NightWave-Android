package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import io.github.lizhongpin167.nightwave.R

internal val LocalSearchHostActive = compositionLocalOf { true }

/** WaveFieldAction is a 48dp target plus 8dp/6dp insets. A stable slot keeps
 * the text viewport and cursor in place on the first and last keystroke. */
@Composable internal fun NightSearchClear(visible: Boolean, enabled: Boolean = true, clear: () -> Unit) {
    val motion = LocalNightMotion.current
    Box(Modifier.size(64.dp, 60.dp), contentAlignment = Alignment.Center) {
        AnimatedVisibility(visible,
            enter = fadeIn(motion.transition(145)), exit = fadeOut(motion.transition(100))) {
            WaveFieldAction(clear, enabled = visible && enabled) {
                Icon(Icons.Outlined.Close, word(R.string.qq_search_clear))
            }
        }
    }
}

/** A back preview and an outgoing page remain drawn but must not own the IME. */
@Composable
internal fun Modifier.nightSearchField(ready: Boolean = true, requestOnOpen: Boolean = false): Modifier {
    val requester = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    val window = LocalWindowInfo.current
    val active = ready && LocalSearchHostActive.current
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(active) {
        if (!active && focused) manager.clearFocus(force = true)
    }
    // Keep the keyboard out of the frame in which the field gains its final bounds.
    // A close or another page cancels this one-shot request, not just its animation.
    if (requestOnOpen && active) LaunchedEffect(Unit) {
        if (window.isWindowFocused && !focused) {
            withFrameNanos { }
            if (window.isWindowFocused && !focused) requester.requestFocus()
        }
    }
    return pageInput(active).focusProperties { canFocus = active }
        .focusRequester(requester).onFocusChanged { focused = it.hasFocus }
}

/** Inline search pushes the list down from the same top edge it returns to. */
@Composable
internal fun NightSearchReveal(
    visible: Boolean, focusOnOpen: Boolean = false, content: @Composable (Modifier) -> Unit
) {
    val motion = LocalNightMotion.current
    val state = remember { MutableTransitionState(visible) }
    // A visible filter restored from an album isn't an open action. Cancel even a
    // short interruption during entry, before the first settled frame.
    val host = LocalSearchHostActive.current
    var opening by remember(visible) { mutableStateOf(visible && !state.targetState && host) }
    if (!host && opening) SideEffect { opening = false }
    state.targetState = visible
    val ready = visible && state.currentState && state.isIdle
    // Make room before showing the text and fade the text before folding the
    // slot away. The list itself is never independently offset or animated.
    val delay = if (motion.decorative) 46 else 0
    val enter = if (!motion.enabled) EnterTransition.None else
        expandVertically(motion.transition(240), expandFrom = Alignment.Top) +
            fadeIn(tween(motion.duration(180), delay, easing = NightMotion.Standard)) +
            if (motion.decorative) slideInVertically(motion.transition(240)) { -it / 8 }
            else EnterTransition.None
    val exit = if (!motion.enabled) ExitTransition.None else
        shrinkVertically(tween(motion.duration(175), delay / 2, easing = NightMotion.Standard),
            shrinkTowards = Alignment.Top) +
            fadeOut(motion.transition(135)) +
            if (motion.decorative) slideOutVertically(motion.transition(175)) { -it / 8 }
            else ExitTransition.None
    AnimatedVisibility(
        visibleState = state,
        enter = enter,
        exit = exit
    ) {
        content(Modifier.nightSearchField(ready, requestOnOpen = opening && focusOnOpen))
    }
}
