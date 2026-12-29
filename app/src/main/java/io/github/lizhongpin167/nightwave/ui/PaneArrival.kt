package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

// One player tree, not an AnimatedContent with two controllers and two sets of
// shared anchors. Only a real layout breakpoint triggers this short entrance.
internal class PaneArrival(private val phase: State<Float>, private val wide: Boolean) {
    private val settled by derivedStateOf { phase.value >= 1f }

    @Composable fun pane(leading: Boolean): Modifier {
        if (settled) return Modifier
        val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else -1f
        return Modifier.graphicsLayer {
            val rest = 1f - phase.value
            val side = if (leading) -1f else 1f
            translationX = if (wide) side * direction * 24.dp.toPx() * rest else 0f
            translationY = if (wide) 0f else side * 18.dp.toPx() * rest
            scaleX = 1f - .045f * rest
            scaleY = scaleX
            alpha = 1f - .45f * rest
        }
    }
}

@Composable
internal fun rememberPaneArrival(mode: Any, wide: Boolean, active: Boolean): PaneArrival {
    val timing = LocalNightMotion.current
    val enabled = timing.decorative && active
    var previous by remember { mutableStateOf(mode) }
    val progress = remember(mode, enabled) { Animatable(if (enabled && previous != mode) 0f else 1f) }
    SideEffect { previous = mode }
    LaunchedEffect(progress) {
        if (progress.value < 1f) progress.animateTo(1f, timing.travel(320))
    }
    return remember(progress, wide) { PaneArrival(progress.asState(), wide) }
}
