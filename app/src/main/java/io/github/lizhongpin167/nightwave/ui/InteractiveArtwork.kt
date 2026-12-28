package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp

private const val PIN_DELAY_MS = 3_000L

// Owned by PlayerStage, not its temporary expanded branch or the mini player.
@Stable
internal class CoverTilt(initial: Offset? = null) {
    var pinned by mutableStateOf(initial)
}

private val tiltSaver = androidx.compose.runtime.saveable.listSaver<CoverTilt, Float>(
    save = { state -> state.pinned?.let { listOf(it.x, it.y) }.orEmpty() },
    restore = { CoverTilt(if (it.size == 2) Offset(it[0], it[1]) else null) }
)

@Composable
internal fun rememberCoverTilt(motion: Boolean) =
    androidx.compose.runtime.saveable.rememberSaveable(motion, saver = tiltSaver) { CoverTilt() }

/** The hit area stays fixed while the artwork layer follows the active finger. */
@Composable
internal fun InteractiveArtwork(
    motion: Boolean,
    onClick: () -> Unit,
    actionLabel: String,
    modifier: Modifier = Modifier,
    tilt: CoverTilt = rememberCoverTilt(motion),
    content: @Composable BoxScope.() -> Unit
) {
    var touch by remember { mutableStateOf<Offset?>(null) }
    val timing = LocalNightMotion.current
    val enabled = motion && timing.enabled
    val pinned = if (enabled) tilt.pinned else null
    val latestClick by rememberUpdatedState(tapped {
        if (enabled && tilt.pinned != null) tilt.pinned = null else onClick()
    })
    val target = if (enabled) touch ?: pinned ?: Offset.Zero else Offset.Zero
    val spec = if (touch != null || !enabled) snap<Float>() else timing.transition(220)
    val x = animateFloatAsState(target.x, spec, label = "cover horizontal tilt")
    val y = animateFloatAsState(target.y, spec, label = "cover vertical tilt")

    val english = language().current == Language.EN
    val actionText = if (pinned == null) displayLabel(actionLabel)
        else if (english) "Reset tilt" else "回正封面"
    val description = if (english && pinned != null) "Album art, tap to reset tilt"
        else displayLabel("专辑封面，点击$actionText")
    Box(modifier
        .semantics {
            contentDescription = description
            role = Role.Button
            onClick(actionText) { latestClick(); true }
        }
        .onKeyEvent {
            if (it.key == Key.Enter || it.key == Key.Spacebar || it.key == Key.DirectionCenter) {
                if (it.type == KeyEventType.KeyUp) latestClick()
                true
            } else false
        }
        .focusable()
        .pointerInput(enabled, tilt) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val free = enabled && tilt.pinned == null
                val slop = viewConfiguration.touchSlop
                var dragged = false
                var outside = false
                fun normalized(p: Offset) = Offset(
                    (p.x / size.width.coerceAtLeast(1) * 2f - 1f).coerceIn(-1f, 1f),
                    (p.y / size.height.coerceAtLeast(1) * 2f - 1f).coerceIn(-1f, 1f))
                fun inside(p: Offset) = p.x in 0f..size.width.toFloat() && p.y in 0f..size.height.toFloat()
                down.consume()
                if (free) touch = normalized(down.position)
                try {
                    // Freeze the 3s pose, even with no MOVE at the deadline. Commit on
                    // valid UP only, so a parent cancellation never leaves a stuck cover.
                    var frozen: Offset? = null
                    var elapsed = 0L
                    while (true) {
                        val event = if (free && !outside && frozen == null) {
                            withTimeoutOrNull(PIN_DELAY_MS - elapsed) { awaitPointerEvent() }
                        } else awaitPointerEvent()
                        if (event == null) { frozen = touch; continue }
                        val change = event.changes.singleOrNull() ?: break
                        if (change.id != down.id || change.isConsumed) break
                        val p = change.position
                        elapsed = (change.uptimeMillis - down.uptimeMillis).coerceAtLeast(0L)
                        if ((p - down.position).getDistance() > slop) dragged = true
                        if (!inside(p)) outside = true
                        if (free && frozen == null) {
                            if (elapsed >= PIN_DELAY_MS && !outside) frozen = touch
                            else touch = normalized(p)
                        }
                        change.consume()
                        if (!change.pressed) {
                            if (!outside && frozen != null) {
                                // A dead-centre hold still needs a visible locked state.
                                val pose = checkNotNull(frozen)
                                tilt.pinned = if (pose.getDistance() < .06f) Offset(.22f, -.22f) else pose
                            } else if (!outside && !dragged && elapsed < PIN_DELAY_MS) latestClick()
                            break
                        }
                    }
                } finally {
                    touch = null
                }
            }
        }) {
        Box(Modifier.matchParentSize().graphicsLayer {
            rotationX = -y.value * 12f
            rotationY = x.value * 12f
            translationX = x.value * 2.dp.toPx()
            translationY = y.value * 2.dp.toPx()
            cameraDistance = 16f * density
            shape = RoundedCornerShape(26.dp)
            clip = true
        }, content = content)
    }
}
