package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.abs

private const val PIN_DELAY_MS = 3_000L
private class PendingTurn(val id: String, val forward: Boolean)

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

internal fun artworkHint(action: String) =
    "Album cover. Tap to " + action.replaceFirstChar { it.lowercaseChar() } + "."

/** The hit area stays fixed while the artwork layer follows the active finger. */
@Composable
internal fun InteractiveArtwork(
    motion: Boolean,
    onClick: () -> Unit,
    actionLabel: String,
    modifier: Modifier = Modifier,
    tilt: CoverTilt = rememberCoverTilt(motion),
    player: PlayerPort? = null,
    trackId: String? = null,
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

    // Keep the shared element's outer bounds stationary. TideSleeve owns the decoded
    // image crossfade; a failed skip (or a restart) only returns the current sleeve.
    val animateTurn = player != null && motion && timing.decorative
    var drag by remember(player) { mutableStateOf<Float?>(null) }
    var pending by remember(player, animateTurn) { mutableStateOf<PendingTurn?>(null) }
    val arriving = pending?.takeIf { it.id != trackId }
    LaunchedEffect(pending, arriving) {
        if (pending != null) {
            delay(if (arriving == null) 1_500L else 145L)
            pending = null
        }
    }
    val move = animateFloatAsState(
        targetValue = drag ?: when (arriving?.forward) { true -> .055f; false -> -.055f; null -> 0f },
        animationSpec = when {
            !animateTurn || drag != null -> snap()
            arriving != null -> timing.transition(145)
            else -> timing.travel(290)
        }, label = "sleeve step"
    )
    val inset = WindowInsets.systemGestures
    val direction = LocalLayoutDirection.current
    val view = LocalView.current
    val feedback by rememberUpdatedState(LocalTouch.current)
    var left by remember { mutableFloatStateOf(0f) }
    val english = language().current == Language.EN
    val actionText = if (pinned == null) displayLabel(actionLabel)
        else if (english) "Reset tilt" else "回正封面"
    val description = if (english) artworkHint(actionText) else "专辑封面，点击$actionText"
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
        .onGloballyPositioned { left = it.positionInWindow().x }
        .pointerInput(enabled, tilt, player, trackId, animateTurn, direction) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val free = enabled && tilt.pinned == null
                val slop = viewConfiguration.touchSlop
                val screenX = left + down.position.x
                val nearEdge = screenX <= maxOf(inset.getLeft(this, direction).toFloat(), 24.dp.toPx()) ||
                    view.rootView.width - screenX <= maxOf(inset.getRight(this, direction).toFloat(), 24.dp.toPx())
                val start = player?.state?.value?.takeIf { !nearEdge && (!enabled || free) && it.id == trackId }
                val threshold = (size.width * .19f).coerceIn(36.dp.toPx(), 72.dp.toPx())
                var step: ArtworkStep? = null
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
                        val event = if (free && !outside && frozen == null && step == null) {
                            withTimeoutOrNull(PIN_DELAY_MS - elapsed) { awaitPointerEvent() }
                        } else awaitPointerEvent()
                        if (event == null) { frozen = touch; continue }
                        val change = event.changes.singleOrNull() ?: break
                        if (change.id != down.id || change.isConsumed) break
                        val p = change.position
                        elapsed = (change.uptimeMillis - down.uptimeMillis).coerceAtLeast(0L)
                        val delta = p - down.position
                        if (!dragged && delta.getDistance() > slop) {
                            dragged = true
                            if (start != null && frozen == null && elapsed < viewConfiguration.longPressTimeoutMillis) {
                                step = ArtworkStep.begin(start, delta.x, delta.y)
                            }
                        }
                        if (!inside(p)) outside = true
                        if (step != null) {
                            if (animateTurn) drag = (delta.x / size.width.coerceAtLeast(1) * .38f).coerceIn(-.14f, .14f)
                            touch = if (animateTurn) normalized(p) * .35f else null
                        } else if (free && frozen == null) {
                            if (elapsed >= PIN_DELAY_MS && !outside) frozen = touch
                            else touch = normalized(p)
                        }
                        change.consume()
                        if (!change.pressed) {
                            if (!outside && frozen != null) {
                                // A dead-centre hold still needs a visible locked state.
                                val pose = checkNotNull(frozen)
                                tilt.pinned = if (pose.getDistance() < .06f) Offset(.22f, -.22f) else pose
                            } else if (step != null && player != null && trackId != null && elapsed < PIN_DELAY_MS &&
                                step.canCommit(player.state.value, delta.x, delta.y, threshold)) {
                                if (animateTurn && step.command != PlaybackStep.RESTART)
                                    pending = PendingTurn(trackId, step.command == PlaybackStep.NEXT)
                                feedback.play()
                                step.command(player)
                            } else if (!outside && !dragged && elapsed < PIN_DELAY_MS) latestClick()
                            break
                        }
                    }
                } finally {
                    drag = null
                    touch = null
                }
            }
        }) {
        Box(Modifier.matchParentSize().graphicsLayer {
            rotationX = -y.value * 12f
            rotationY = x.value * 12f
            val shift = if (animateTurn) move.value else 0f
            translationX = x.value * 2.dp.toPx() + size.width * shift
            scaleX = 1f - abs(shift) * .35f
            scaleY = scaleX
            translationY = y.value * 2.dp.toPx()
            cameraDistance = 16f * density
            shape = RoundedCornerShape(26.dp)
            clip = true
        }, content = content)
    }
}
