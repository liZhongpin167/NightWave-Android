package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

// The dragged centre lives in list coordinates, independent of the item's current slot.
internal class RowDrag(val list: LazyListState, val key: Any) {
    var center by mutableStateOf<Float?>(null)
    var awaiting: Int? = null
    var drop by mutableFloatStateOf(0f)
    fun item() = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
    fun distance(): Float {
        val y = center ?: return 0f
        val row = item() ?: return 0f
        return y - row.offset - row.size * .5f
    }
    fun finish() {
        if (center != null) drop = distance()
        center = null
        awaiting = null
    }
}

@Composable
internal fun rememberRowDrag(list: LazyListState, key: Any) = remember(list, key) { RowDrag(list, key) }

@Composable
internal fun Modifier.rowMotion(scope: LazyItemScope, drag: RowDrag): Modifier {
    val motion = LocalNightMotion.current
    val held = drag.center != null
    val lift by animateFloatAsState(if (held) 1f else 0f, motion.transition(150), label = "row lift")
    val placed = if (held || !motion.enabled) this else with(scope) {
        this@rowMotion.animateItem(
            fadeInSpec = null, placementSpec = tween(if (motion.light) 110 else 185), fadeOutSpec = null)
    }
    val shape = RoundedCornerShape(16.dp)
    val surface = MaterialTheme.colorScheme.surface
    return placed.zIndex(if (held) 2f else if (lift > 0f) 1f else 0f)
        .graphicsLayer {
            translationY = if (held) drag.distance() else drag.drop * lift
            scaleX = 1f - (if (motion.decorative) .018f else 0f) * lift
            scaleY = scaleX
            this.shape = shape
            shadowElevation = if (motion.decorative) 6.dp.toPx() * lift else 0f
        }.then(if (held || lift > 0f) Modifier.background(surface.copy(alpha = if (held) .96f else .96f * lift), shape)
            else Modifier)
}

internal fun dragTarget(index: Int, distance: Float, size: Int, first: Int, last: Int): Int {
    if (index !in first..last || size <= 0 || !distance.isFinite()) return index
    // One neighbour at a time: never move the dragged row out of composition.
    return when {
        distance > size * .58f && index < last -> index + 1
        distance < -size * .58f && index > first -> index - 1
        else -> index
    }
}

@Composable internal fun DragGrip(label: String, drag: RowDrag, index: Int, last: Int,
                                 move: (Int, Int) -> Unit, first: Int = 0) {
    val touch = LocalTouch.current
    val current by rememberUpdatedState(index)
    val swap by rememberUpdatedState(move)
    val held = drag.center != null
    DisposableEffect(drag) { onDispose { drag.finish() } }
    fun step(direction: Int): Boolean {
        val target = current + direction
        if (current !in first..last || target !in first..last) return false
        swap(current, target)
        touch.play(TouchCue.Tick)
        return true
    }
    LaunchedEffect(held, drag, first, last) {
        if (!held) return@LaunchedEffect
        var time = withFrameNanos { it }
        while (drag.center != null) {
            val now = withFrameNanos { it }
            val dt = ((now - time) / 1e9f).coerceIn(0f, .04f)
            time = now
            val y = drag.center ?: break
            val row = drag.item() ?: continue
            // Media3 may acknowledge a move several frames later. Never resubmit it.
            if (row.index != current || drag.awaiting?.let { it != current } == true) continue
            drag.awaiting = null
            val info = drag.list.layoutInfo
            val target = dragTarget(current, drag.distance(), row.size, first, last)
            if (target != current && info.visibleItemsInfo.any { it.index == target }) {
                drag.awaiting = target
                step(target - current)
                continue
            }
            val edge = row.size * .65f
            val push = when {
                current > first && y < info.viewportStartOffset + edge -> y - info.viewportStartOffset - edge
                current < last && y > info.viewportEndOffset - edge -> y - info.viewportEndOffset + edge
                else -> 0f
            }
            if (push != 0f) drag.list.scrollBy(push.coerceIn(-edge, edge) * dt * 10f)
        }
    }
    Box(Modifier.size(42.dp, 52.dp).semantics {
        customActions = listOf(-1, 1).map { dir ->
            CustomAccessibilityAction(if (dir == -1) "上移" else "下移") { step(dir) }
        }
    }.pointerInput(drag, first, last) {
        try {
            detectDragGesturesAfterLongPress(
                onDragStart = {
                    drag.item()?.let { row ->
                        drag.center = row.offset + row.size * .5f
                        touch.play()
                    }
                },
                onDragCancel = { drag.finish() },
                onDragEnd = { drag.finish(); touch.play() }
            ) { change, delta ->
                change.consume()
                val info = drag.list.layoutInfo
                val low = info.visibleItemsInfo.find { it.index == first }?.let { it.offset + it.size * .5f }
                    ?: info.viewportStartOffset.toFloat()
                val high = info.visibleItemsInfo.find { it.index == last }?.let { it.offset + it.size * .5f }
                    ?: info.viewportEndOffset.toFloat()
                drag.center = drag.center?.let { (it + delta.y).coerceIn(low, maxOf(low, high)) }
            }
        } finally { drag.finish() }
    }, contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.DragHandle, displayLabel("长按调整$label"),
            tint = if (held) Accent else LocalContentColor.current.copy(alpha = .65f))
    }
}
