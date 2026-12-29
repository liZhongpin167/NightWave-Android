package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*

@Composable
internal fun MenuArrow(open: Boolean) {
    val turn by animateFloatAsState(if (open) 180f else 0f, LocalNightMotion.current.transition(200), label="arrow")
    Spacer(Modifier.width(6.dp))
    val ink = LocalContentColor.current
    Canvas(Modifier.size(16.dp).graphicsLayer { rotationZ = turn }) {
        val mid = center.copy(y = size.height * .63f)
        drawLine(ink, Offset(size.width * .22f, size.height * .37f), mid, 1.8.dp.toPx(), StrokeCap.Round)
        drawLine(ink, mid, Offset(size.width * .78f, size.height * .37f), 1.8.dp.toPx(), StrokeCap.Round)
    }
}

internal class WaveMenuAnchor(
    private val inset: Int,
    private val alignment: Alignment.Horizontal = Alignment.End
) : PopupPositionProvider {
    var pivot by mutableStateOf(TransformOrigin(1f, 0f))
        private set
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
        popupContentSize: IntSize): IntOffset {
        val a = anchorBounds
        val w = popupContentSize.width
        val h = popupContentSize.height
        val x = (a.left + alignment.align(w, a.width, layoutDirection))
            .coerceIn(inset, maxOf(inset, windowSize.width - inset - w))
        val above = a.bottom + h + inset > windowSize.height && a.top > windowSize.height - a.bottom
        val y = (if (above) a.top - h else a.bottom).coerceIn(inset, maxOf(inset, windowSize.height - inset - h))
        pivot = TransformOrigin(((a.center.x - x) / w.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f), if (above) 1f else 0f)
        return IntOffset(x, y)
    }
}

@Composable
internal fun WaveMenu(
    expanded: Boolean, onDismissRequest: () -> Unit,
    alignment: Alignment.Horizontal = Alignment.End,
    songActions: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val visible = remember { MutableTransitionState(false) }
    visible.targetState = expanded
    if (!expanded && visible.isIdle) return
    val timing = LocalNightMotion.current
    val inset = with(LocalDensity.current) { 10.dp.roundToPx() }
    val anchor = remember(inset, alignment) { WaveMenuAnchor(inset, alignment) }
    val transition = rememberTransition(visible, label="menu")
    val zoom by transition.animateFloat({
        if (!timing.enabled) snap() else if (targetState) timing.travel(NightMotion.MENU)
        else tween(145, easing=FastOutLinearInEasing)
    }, label="unfold") { if (it) 1f else if (songActions && !timing.light) .58f else .89f }
    val opacity by transition.animateFloat({ timing.transition(if (targetState && songActions) 180 else if (targetState) 110 else 145) }, label="opacity") {
        if (it) 1f else 0f
    }
    val scheme = MaterialTheme.colorScheme
    val glass = !LocalMiuix.current
    val outline = RoundedCornerShape(24.dp)
    // The popup overlaps other text. Tint an opaque substrate, not the labels beneath it.
    val panel = lerp(scheme.surface.copy(alpha = 1f), scheme.primary.copy(alpha = 1f), if (glass) .09f else 0f)
    Popup(anchor, onDismissRequest, PopupProperties(focusable=true)) {
        CompositionLocalProvider(LocalTouch provides rememberTouchFeedback(LocalTouchEnabled.current), LocalSurfacePress provides false, LocalContentColor provides scheme.onSurface) {
            Column(Modifier.widthIn(min=174.dp, max=290.dp).width(IntrinsicSize.Max)
                .heightIn(max=420.dp).graphicsLayer {
                    transformOrigin = anchor.pivot
                    alpha = opacity
                    scaleX = zoom
                    scaleY = if (songActions && !timing.light) (zoom * zoom) else zoom
                    this.shape = outline
                    clip = true
                    shadowElevation = if (glass) 0f else 8.dp.toPx()
                }.background(panel)
                .background(Brush.verticalGradient(listOf(scheme.primary.copy(alpha=if(glass) .09f else .035f), Color.Transparent)))
                .border(1.dp, scheme.onSurface.copy(alpha=if(glass) .17f else .07f), outline)
                .verticalScroll(rememberScrollState()).padding(6.dp), content=content)
        }
    }
}

@Composable
internal fun MenuChoice(text: @Composable () -> Unit, onClick: () -> Unit, checked: Boolean = false,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null) {
    val colors = MaterialTheme.colorScheme
    val tint = if (checked) colors.primary else colors.onSurface
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clip(RoundedCornerShape(17.dp))
        .semantics { if (checked) selected = true }
        .waveClick(onClick=onClick).padding(horizontal=14.dp, vertical=6.dp),
        verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        if (icon != null) Icon(icon, null, Modifier.size(19.dp), tint=colors.primary)
        Box(Modifier.weight(1f)) {
            CompositionLocalProvider(LocalContentColor provides tint) {
                ProvideTextStyle(MaterialTheme.typography.bodyMedium, text)
            }
        }
        if (checked) Icon(Icons.Default.Check, null, Modifier.size(18.dp), tint=tint)
    }
}
