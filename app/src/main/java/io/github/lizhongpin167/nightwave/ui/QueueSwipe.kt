package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlin.math.abs

@Composable internal fun QueueSwipe(enabled: Boolean, remove: (()->Unit)?, next: ()->Unit,
                                    content: @Composable ()->Unit) {
    if(!enabled) { content(); return }
    val touch=LocalTouch.current
    var offset by remember { mutableFloatStateOf(0f) }
    var direction by remember { mutableIntStateOf(0) }
    val left by rememberUpdatedState(remove)
    val right by rememberUpdatedState(next)
    val shift by animateFloatAsState(offset,label="queue-swipe")
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).semantics {
        customActions=listOfNotNull(if(left!=null) CustomAccessibilityAction("从队列移除"){left?.invoke();true} else null,
            CustomAccessibilityAction("下一首播放"){right();true})
    }.pointerInput(remove!=null) {
        val limit=76.dp.toPx()
        detectHorizontalDragGestures(
            onDragCancel={offset=0f;direction=0},
            onDragEnd={
                val action=direction
                offset=0f;direction=0
                if(action<0)left?.invoke() else if(action>0)right()
            }
        ) { change, amount ->
            change.consume()
            offset=(offset+amount).coerceIn(if(left==null) 0f else -limit*1.55f,limit*1.55f)
            val target=when {offset<=-limit -> -1; offset>=limit -> 1; else -> 0}
            if(direction!=target && target!=0) touch.play(TouchCue.Tick)
            direction=target
        }
    }) {
        if(abs(shift)>1f) {
            val positive=shift>0
            val color=if(positive) Accent else MaterialTheme.colorScheme.error
            val width=with(androidx.compose.ui.platform.LocalDensity.current){abs(shift).toDp()}
            Box(Modifier.matchParentSize(),contentAlignment=if(positive) Alignment.CenterStart else Alignment.CenterEnd) {
                Box(Modifier.width(width).fillMaxHeight().background(color.copy(alpha=if(direction==0).1f else .24f)),
                    contentAlignment=Alignment.Center) {
                    if(width>=54.dp) Text(if(positive)displayLabel("下一首") else displayLabel("移除"),color=color,fontSize=13.sp)
                }
            }
        }
        Box(Modifier.graphicsLayer { translationX=shift }) { content() }
    }
}
