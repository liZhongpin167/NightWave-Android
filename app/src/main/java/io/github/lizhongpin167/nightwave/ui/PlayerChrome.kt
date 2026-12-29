package io.github.lizhongpin167.nightwave.ui

import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.delay

internal const val PLAYER_IDLE_MS = 5000L

internal class PlayerChrome(val surface: Modifier, val header: Modifier, val hidden: Boolean)

// Expanded tablets and landscape phones own this timer. Position ticks, artwork changes and
// automatic track changes must NOT reveal the toolbar. Never hide the navigation bar.
@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun rememberPlayerChrome(active: Boolean): PlayerChrome {
    val config = LocalConfiguration.current
    if (!LocalTablet.current && config.screenWidthDp <= config.screenHeightDp)
        return PlayerChrome(Modifier.safeDrawingPadding(), Modifier, false)
    val activity = LocalActivity.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val window = activity?.window
    val focused = LocalWindowInfo.current.isWindowFocused
    val enabled = active && focused && lifecycle == Lifecycle.State.RESUMED &&
        activity?.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled != true
    val timeout = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
        PLAYER_IDLE_MS, containsIcons = true, containsText = true, containsControls = true
    ) ?: PLAYER_IDLE_MS
    var pressed by remember { mutableStateOf(false) }
    var interaction by remember { mutableIntStateOf(0) }
    var idle by remember { mutableStateOf(false) }
    fun wake() {
        if (idle) idle = false
        interaction++
    }
    LaunchedEffect(enabled, pressed, interaction, timeout) {
        idle = false
        if (enabled && !pressed) {
            delay(timeout)
            idle = true
        }
    }
    val hidden = enabled && idle
    val timing = LocalNightMotion.current
    val opacity = animateFloatAsState(if (hidden) 0f else 1f,
        timing.travel(if (hidden) 360 else 265), label = "player chrome")
    DisposableEffect(window, hidden) {
        if (!hidden || window == null) return@DisposableEffect onDispose {}
        val view = window.decorView
        val bars = WindowInsetsCompat.Type.statusBars()
        val controller = WindowCompat.getInsetsController(window, view)
        val wasVisible = ViewCompat.getRootWindowInsets(view)?.isVisible(bars) != false
        if (wasVisible) controller.hide(bars)
        onDispose { if (wasVisible) controller.show(bars) }
    }
    // Observe before child controls but never consume taps, drags or a long seek.
    val surface = Modifier.pointerInput(enabled) {
        if (!enabled) return@pointerInput
        try {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val down = event.changes.any { it.pressed }
                    if (pressed != down || !down && (event.type == PointerEventType.Scroll ||
                            event.type == PointerEventType.Move || event.type == PointerEventType.Press)) {
                        pressed = down
                        wake()
                    }
                }
            }
        } finally { pressed = false }
    }.windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.statusBarsIgnoringVisibility))
    val header = Modifier.graphicsLayer {
        alpha = opacity.value
        translationY = if (timing.decorative) -size.height * (1f - opacity.value) else 0f
    }
        .then(if (hidden) Modifier.clearAndSetSemantics {} else Modifier)
    return PlayerChrome(surface, header, hidden)
}

// Keep the measured header slot. When invisible the wake-up tap must not hit
// the collapse / lyrics / focus controls behind it.
@Composable internal fun BoxScope.SleepingHeaderShield() {
    Box(Modifier.matchParentSize().pointerInput(Unit) {
        awaitPointerEventScope { while (true) awaitPointerEvent() }
    })
}
