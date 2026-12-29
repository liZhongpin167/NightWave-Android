package io.github.lizhongpin167.nightwave.ui

import androidx.core.graphics.createBitmap
import android.view.PixelCopy
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import io.github.lizhongpin167.nightwave.data.Appearance

internal val accents = listOf(0xff669bff,0xff44b5dc,0xffad87ef,0xff50c59c,0xfff0a45d,0xffeb7294).map { Color(it) }

// A group owns one moving surface. Its children retain their original click semantics.
internal val LocalSurfacePress = compositionLocalOf { false }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SurfaceContent(content: @Composable () -> Unit) {
    if (LocalMiuix.current) content()
    else CompositionLocalProvider(LocalSurfacePress provides true, LocalRippleConfiguration provides null, content = content)
}

internal fun Modifier.fluid(raised: Boolean = true): Modifier = composed {
    if (LocalMiuix.current || LocalSurfacePress.current) this else pressure(raised, null)
}

internal fun Modifier.surfacePull(shape: Shape, allowOverflow: Boolean = false): Modifier = composed {
    if (LocalMiuix.current || LocalSurfacePress.current) this
    else pressure(false, shape, allowOverflow)
}

internal fun elasticPull(delta: Offset, limit: Float): Offset =
    delta * (limit / (limit * 5f + delta.getDistance()).coerceAtLeast(1f))

@Composable
private fun Modifier.pressure(raised: Boolean, shape: Shape?, allowOverflow: Boolean = false): Modifier {
    val timing = LocalNightMotion.current
    val motion = timing.decorative
    var pressed by remember { mutableStateOf(false) }
    var point by remember { mutableStateOf(Offset.Zero) }
    var travel by remember { mutableStateOf(Offset.Zero) }
    val observer = pointerInput(timing, shape) {
        awaitEachGesture {
            val down = awaitFirstDown(false, PointerEventPass.Initial)
            point = down.position
            pressed = true
            var tap = true
            val limit = (if (shape != null) 12.dp else 7.dp).toPx()
            try {
                while (true) {
                    val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    val delta = c.position - down.position
                    if (delta.getDistance() > viewConfiguration.touchSlop) tap = false
                    if (!c.pressed) {
                        // A deliberate pull that ends inside the same button is not a click.
                        if (!tap && shape != null) c.consume()
                        break
                    }
                    // Keep moves untouched. Give scroll, page and slider gestures first refusal.
                    awaitPointerEvent(PointerEventPass.Final)
                    if (!tap && c.isConsumed) break
                    if (motion) travel = elasticPull(delta, limit)
                    point = Offset(c.position.x.coerceIn(0f, size.width.toFloat()),
                        c.position.y.coerceIn(0f, size.height.toFloat()))
                }
            } finally {
                pressed = false
                travel = Offset.Zero
            }
        }
    }
    val depth by animateFloatAsState(if (pressed) 1f else 0f, timing.transition(if (pressed) NightMotion.GLASS_IN else NightMotion.GLASS_OUT), label = "glow")
    val shift by animateOffsetAsState(travel, if (pressed || !motion) snap() else spring(NightMotion.DAMPING, NightMotion.STIFFNESS), label = "pull")
    val moving = observer.graphicsLayer {
        translationX = shift.x
        translationY = shift.y
        val lift = if (!timing.enabled) 0f else if (motion) depth else depth * .38f
        scaleX = 1f + lift * (if (raised) .055f else .009f)
        scaleY = scaleX
    }
    return moving.then(if (shape == null || allowOverflow) Modifier else Modifier.clip(shape)).drawWithContent {
        drawContent()
        if (depth > 0f && timing.enabled) {
            val radius = if (shape != null) 104.dp.toPx() else minOf(76.dp.toPx(), size.minDimension * 1.12f)
            val light = Brush.radialGradient(listOf(Color.White.copy(alpha = (if (motion) .19f else .075f) * depth),
                Color.White.copy(alpha = .06f * depth), Color.Transparent), point, radius.coerceAtLeast(1f))
            val rim = if (motion || allowOverflow) shape?.createOutline(size, layoutDirection, this) else null
            if (allowOverflow && rim != null) drawOutline(rim, light)
            else drawRoundRect(light, cornerRadius = CornerRadius(if (raised) size.minDimension / 2 else 0f))
            if (rim != null && motion) {
                // A narrow highlight follows the finger on the rim, not across the text.
                val border = Brush.radialGradient(listOf(Color.White.copy(alpha = .54f * depth.coerceIn(0f, 1f)),
                    Color.Transparent), point, radius * 1.4f)
                drawOutline(rim, border, style = Stroke(3.dp.toPx()))
            }
        }
    }
}

internal fun Modifier.waveClick(onClickLabel: String? = null, onClick: () -> Unit): Modifier = composed {
    val spoken=onClickLabel?.let { displayLabel(it) }
    val touch = LocalTouch.current
    if (LocalMiuix.current) {
        val source = remember { MutableInteractionSource() }
        val pressed by source.collectIsPressedAsState()
        graphicsLayer { alpha = if (pressed) .72f else 1f }
            .clickable(source, indication = null, onClickLabel = spoken) { touch.play(); onClick() }
    } else fluid(false).clickable(interactionSource = null, indication = null, onClickLabel = spoken) {
        touch.play()
        onClick()
    }
}

@Composable
internal fun GlassGroup(radius: androidx.compose.ui.unit.Dp, color: Color, padding: PaddingValues,
    content: @Composable ColumnScope.() -> Unit) {
    val shape = waveShape(radius)
    Column(Modifier.fillMaxWidth().surfacePull(shape).glassPanel(shape, color).padding(padding)) {
        SurfaceContent { content() }
    }
}

// The native thumb already has depth and a touch target larger than the track.
@Composable internal fun WaveSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val touch = LocalTouch.current
    androidx.compose.material3.Switch(checked, { value ->
        if (value != checked) touch.play(TouchCue.Tick)
        onCheckedChange(value)
    }, modifier, colors = waveSwitchColors())
}

internal class Reveal {
    var old by mutableStateOf<ImageBitmap?>(null)
    var point = Offset.Zero
    var pending = false
}
internal val LocalReveal=staticCompositionLocalOf { Reveal() }

@Composable internal fun themeAction(a:Appearance, change:()->Unit):Pair<Modifier,()->Unit> {
    val view=LocalView.current
    val window=(view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window ?: LocalActivity.current?.window
    val reveal=LocalReveal.current
    val location=remember { mutableStateOf(Offset.Zero) }
    return Modifier.onGloballyPositioned { location.value=it.boundsInWindow().center } to {
        if(window==null || !a.motion || view.width<=0 || view.height<=0) change()
        else if(reveal.old!=null) change()
        else if(!reveal.pending) {
            reveal.pending=true
            val bitmap=createBitmap(view.width,view.height)
            try {
                PixelCopy.request(window,bitmap,{ result ->
                    reveal.pending=false
                    if(view.isAttachedToWindow) {
                        if(result==PixelCopy.SUCCESS) {
                            reveal.point=location.value
                            reveal.old=bitmap.asImageBitmap()
                        }
                        change()
                    }
                },view.handler)
            } catch(_:IllegalArgumentException) { reveal.pending=false; change() }
        }
    }
}

@Composable internal fun RevealOverlay() {
    val reveal=LocalReveal.current
    val old=reveal.old ?: return
    val progress=remember(old){Animatable(0f)}
    LaunchedEffect(old) {
        kotlinx.coroutines.delay(110)
        progress.animateTo(1f,tween(470,easing=LinearOutSlowInEasing))
        reveal.old=null
    }
    Canvas(Modifier.fillMaxSize()){
        val radius=Offset(maxOf(reveal.point.x,size.width-reveal.point.x),
            maxOf(reveal.point.y,size.height-reveal.point.y)).getDistance()*progress.value
        clipPath(Path().apply{addOval(Rect(reveal.point,radius))},ClipOp.Difference){drawImage(old)}
    }
}
