package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlin.math.abs

@Composable internal fun QueueSwipe(enabled: Boolean, remove: (()->Unit)?, next: ()->Unit,
                                    leftNextId: String? = null, reverse: Boolean = true,
                                    content: @Composable ()->Unit) {
    if(!enabled) { content(); return }
    val touch=LocalTouch.current
    var offset by remember(leftNextId) { mutableFloatStateOf(0f) }
    var direction by remember(leftNextId) { mutableIntStateOf(0) }
    val removeAction by rememberUpdatedState(remove)
    val nextAction by rememberUpdatedState(next)
    val shift by animateFloatAsState(if (leftNextId == null && !reverse) offset else -offset, label="queue-swipe")
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).semantics {
        customActions=listOfNotNull(if(removeAction!=null) CustomAccessibilityAction("从队列移除"){removeAction?.invoke();true} else null,
            CustomAccessibilityAction("下一首播放"){nextAction();true})
    }.pointerInput(remove!=null, leftNextId, reverse) {
        val limit=76.dp.toPx()
        if (leftNextId != null) {
            // Provider rows only own a deliberate left drag. Do not claim a pager swipe
            // to the right, a vertical scroll, a tap or a gesture already taken elsewhere.
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val slop = viewConfiguration.touchSlop
                var claimed = false
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.singleOrNull() ?: break
                        if (change.id != down.id || change.isConsumed) break
                        val delta = down.position - change.position
                        if (!claimed) {
                            if (!change.pressed) break
                            if (abs(delta.x) <= slop && abs(delta.y) <= slop) continue
                            if (delta.x <= slop || delta.x < abs(delta.y) * 1.4f) break
                            claimed = true
                        }
                        change.consume()
                        offset = (delta.x - slop).coerceIn(0f, limit * 1.55f)
                        val target = if (offset >= limit) 1 else 0
                        if (direction != target && target == 1) touch.play(TouchCue.Tick)
                        direction = target
                        if (!change.pressed) {
                            if (event.type == PointerEventType.Release && direction == 1) nextAction()
                            break
                        }
                    }
                } finally {
                    offset = 0f
                    direction = 0
                }
            }
            return@pointerInput
        }
        detectHorizontalDragGestures(
            onDragCancel={offset=0f;direction=0},
            onDragEnd={
                val action=direction
                offset=0f;direction=0
                if(action<0)removeAction?.invoke() else if(action>0)nextAction()
            }
        ) { change, amount ->
            change.consume()
            offset=(offset + (if (reverse) -amount else amount)).coerceIn(if(removeAction==null) 0f else -limit*1.55f,limit*1.55f)
            val target=when {offset<=-limit -> -1; offset>=limit -> 1; else -> 0}
            if(direction!=target && target!=0) touch.play(TouchCue.Tick)
            direction=target
        }
    }) {
        if(abs(shift)>1f) {
            val positive=shift>0
            val playNext = (positive != reverse) || leftNextId != null
            val color=if(playNext) Accent else MaterialTheme.colorScheme.error
            val width=with(androidx.compose.ui.platform.LocalDensity.current){abs(shift).toDp()}
            Box(Modifier.matchParentSize(),contentAlignment=if(positive) Alignment.CenterStart else Alignment.CenterEnd) {
                Box(Modifier.width(width).fillMaxHeight().background(color.copy(alpha=if(direction==0).1f else .24f)),
                    contentAlignment=Alignment.Center) {
                    if(width>=54.dp) Text(if(playNext)displayLabel("下一首") else displayLabel("移除"),color=color,fontSize=13.sp)
                }
            }
        }
        Box(Modifier.graphicsLayer { translationX=shift }) { content() }
    }
}
