package io.github.lizhongpin167.nightwave.ui

import kotlinx.coroutines.launch
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.lerp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lizhongpin167.nightwave.data.Appearance

val LocalMiuix = staticCompositionLocalOf {false}

internal val LocalFlowGlass = staticCompositionLocalOf { false }

internal data class DockItem(val title: String, val icon: ImageVector)
internal val waveDestinations = listOf(
    DockItem("首页", WaveIcons.MiHome),
    DockItem("音乐库", WaveIcons.MiLibrary),
    DockItem("管理", WaveIcons.MiGear)
)

@Composable internal fun DockIcon(item: DockItem, modifier: Modifier, tint: Color) {
    Icon(item.icon, null, modifier, tint = tint)
}

// The leading edge stays attached to the finger. Only the trailing edge stretches;
// keep its length in tab units so the same spring works in both layout directions.
internal fun dockTrail(position: Float, follower: Float, rtl: Boolean): Float {
    val lag = if (rtl) follower - position else position - follower
    return (lag * .56f).coerceIn(-.17f, .17f)
}

// A tap and its click must aim at the same slot. Only a real drag follows
// fractional positions; with no finger, preserve the predictive back preview.
internal fun dockTarget(finger: Float?, sliding: Boolean, fallback: Float): Float = when {
    finger == null -> fallback
    sliding -> finger
    else -> finger.roundToInt().toFloat()
}

private const val MIN_TAP_LIFT = .5f

internal fun dockCoverage(distance: Float, pressure: Float): Float {
    val resting = (1f - abs(distance)).coerceIn(0f, 1f)
    // Both icons can be under the enlarged lens halfway between adjacent slots.
    val covered = 1f - motionBand(abs(distance), .36f, .79f)
    return resting + (covered - resting) * pressure.coerceIn(0f, 1f)
}

internal fun NightMotion.dockLensShape(lift: Float, stretch: Float, floating: Float): LensShape {
    val base = lens(lift, stretch, floating)
    if (!decorative) return base
    val p = lift.coerceIn(0f, 1f)
    // Keep the spring's small overshoot for shape, never for alpha or hit testing.
    val rebound = (lift - p).coerceIn(-.15f, .15f)
    return LensShape(
        base.along + .18f * p + .27f * rebound,
        base.across + .03f * p + .20f * rebound,
        base.icon + .08f * p + .14f * rebound
    )
}

@Composable
internal fun NightNavigation(
    selected: Int, preview: Float,
    select: (Int) -> Unit,
    appearance: Appearance,
    floatingProgress: State<Float>,
    glassProgress: State<Float>, modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val timing = LocalNightMotion.current
    val destinations = waveDestinations
    val miuix = LocalMiuix.current
    val glass = !miuix && appearance.liquidNavigation
    val floatingAmount = floatingProgress.value
    val glassAmount = glassProgress.value
    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    val barHeight = maxOf(58.dp + (if (miuix) 4.dp else 0.dp) * floatingAmount, (39f + 16f * fontScale).dp)
    val corner = barHeight / 2 * floatingAmount
    val inset = 18.dp * floatingAmount
    val gap = (if (miuix) 8.dp else 5.dp) * floatingAmount
    val shape = RoundedCornerShape(corner)
    val placement = Modifier.padding(horizontal = inset).padding(top = gap, bottom = gap)
    val touch = LocalTouch.current
    val latestSelect by rememberUpdatedState(select)
    var drag by remember { mutableStateOf<Float?>(null) }
    var sliding by remember { mutableStateOf(false) }
    var focus by remember { mutableFloatStateOf(.5f) }
    var pull by remember { mutableStateOf(Offset.Zero) }
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val interactions = remember { List(destinations.size) { MutableInteractionSource() } }
    val held = interactions.map { it.collectIsPressedAsState().value }.indexOfFirst { it }
    val fluid = glass && timing.decorative
    // A sub-frame click finishes the same press, never a second lift on UP.
    var finishLift by remember(fluid) { mutableStateOf(false) }
    val pressing = glass && (drag != null || held >= 0 || finishLift)
    val lift = if (fluid) {
        val contact = animateFloatAsState(if (pressing) 1f else 0f,
            if (pressing) spring(.57f, 960f) else spring(.55f, 515f), label = "dock contact")
        if (finishLift && contact.value >= MIN_TAP_LIFT) SideEffect { finishLift = false }
        contact
    } else navigationLift(pressing, timing)
    // The wider pool follows the same contact, but spreads more gradually.
    val field = if (fluid) {
        val shared = LocalDockPressure.current
        val pool = if (shared === NoDockPressure) remember { DockPressure() } else shared
        val spread = animateFloatAsState(if (pressing) 1f else 0f,
            if (pressing) tween(360, easing = LinearOutSlowInEasing) else spring(.88f, 235f),
            label = "dock spread")
        DisposableEffect(pool, spread) {
            pool.follow(spread)
            onDispose { pool.follow(null) }
        }
        pool
    } else NoDockPressure
    var origin by remember { mutableStateOf(Offset.Zero) }
    val anchor = if (field === NoDockPressure) Modifier else Modifier.onGloballyPositioned {
        origin = it.positionInWindow()
    }
    // DOWN on a different tab starts a flight, not a teleport. Only a real
    // drag or predictive back owns the exact position, without a spring delay.
    val targetPosition = dockTarget(drag, sliding, if (glass && held >= 0) held.toFloat() else preview)
    val direct = sliding || !timing.enabled || preview != selected.toFloat() || (!fluid && drag != null)
    val ink by animateFloatAsState(targetPosition,
        when {
            direct -> snap()
            fluid -> spring(.68f, 595f, visibilityThreshold = .001f)
            else -> timing.transition(180)
        }, label = "lens position")
    val position = (if (direct) targetPosition else ink).coerceIn(0f, destinations.lastIndex.toFloat())
    // Read only in the graphics layer: no extra tab layout while the tail catches up.
    val follower = if (fluid && preview == selected.toFloat()) animateFloatAsState(position,
        spring(.61f, 825f, visibilityThreshold = .001f), label = "lens tail") else null
    val shift by animateOffsetAsState(pull, if (drag != null || !timing.decorative) snap()
        else spring(.56f, NightMotion.STIFFNESS), label = "lens edge pull")
    val stretch = rememberStretch(if (sliding) drag else null, timing)
    val latestActive by rememberUpdatedState(selected)
    // Read drag positions outside the animated layer. Leaving its edge is not an UP.
    val gesture = if (!glass) Modifier else Modifier.pointerInput(rtl, timing.decorative, touch, field) {
        awaitEachGesture {
            val down = awaitFirstDown(false, PointerEventPass.Initial)
            val margin = 5.dp.toPx()
            val width = size.width.toFloat()
            val slots = destinations.size
            val step = ((width - margin * 2) / slots).coerceAtLeast(1f)
            val slop = viewConfiguration.touchSlop
            val initial = dockPosition(down.position.x, width, margin, slots, rtl)
            val start = initial.roundToInt()
            val physicalSlot = if (rtl) slots - 1 - start else start
            if (field !== NoDockPressure) field.track(origin, down.position, width, size.height.toFloat(), density)
            drag = initial
            focus = ((down.position.x - margin) / step - physicalSlot).coerceIn(0f, 1f)
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.size != 1) {
                        event.changes.forEach { it.consume() }
                        break
                    }
                    val c = event.changes.first()
                    if (c.id != down.id || c.isConsumed) break
                    if (c.pressed && field !== NoDockPressure) {
                        field.track(origin, c.position, width, size.height.toFloat(), density)
                    }
                    val delta = c.position - down.position
                    val insideY = c.position.y in -slop..(size.height + slop)
                    if (!insideY && !sliding && abs(delta.y) > abs(delta.x)) {
                        c.consume()
                        break
                    }
                    val inside = insideY && c.position.x in -slop..(width + slop)
                    if (!inside || abs(delta.x) > slop) sliding = true
                    if (sliding) {
                        c.consume()
                        val next = dockPosition(c.position.x, width, margin, slots, rtl)
                        if (drag?.roundToInt() != next.roundToInt()) touch.play(TouchCue.Tick)
                        drag = next
                        val centerX = ((if (rtl) slots - 1f - next else next) + .5f) * step + margin
                        focus = (.5f + (c.position.x - centerX) / step).coerceIn(0f, 1f)
                        if (timing.decorative) pull = elasticPull(Offset(c.position.x - centerX, delta.y), 11.dp.toPx())
                        if (!c.pressed && inside) dockCommit(next, latestActive, slots)?.let(latestSelect)
                    } else if (timing.decorative) {
                        // Small movements stay tactile but do not cancel the child click.
                        pull = elasticPull(delta, 11.dp.toPx())
                    }
                    if (!c.pressed) break
                }
            } finally {
                sliding = false
                drag = null
                pull = Offset.Zero
            }
        }
    }
    Box(modifier.navigationBarsPadding().then(placement).fillMaxWidth().height(barHeight).dockMask(shape).then(anchor).then(gesture)
        .navigationSurface(glass && appearance.floatingNavigation, timing, lift)) {
        Box(Modifier.matchParentSize().clip(shape)) {
            GlassBarBackground(shape, glassAmount, floatingAmount, field)
        }
        // A fixed dock has square outer edges, never a square selection.
        val capsuleShape = RoundedCornerShape(barHeight / 2 - 5.dp)
        BoxWithConstraints(Modifier.fillMaxSize().padding(5.dp)) {
            val cell = maxWidth / destinations.size
            val liftAmount = if (glass && timing.enabled) lift.value else 0f
            val pressure = liftAmount.coerceIn(0f, 1f)
            val lens = timing.dockLensShape(liftAmount, stretch, floatingAmount)
            // Keep full touch slots; a large accessibility font can use the original two-line layout.
            val inlineName = !miuix && cell.value / fontScale >= 83f
            if (!miuix) GlassLens(Modifier.offset { androidx.compose.ui.unit.IntOffset((cell.toPx() * position).roundToInt(), 0) }
                .width(cell).fillMaxHeight()
                .graphicsLayer {
                    // The floating bar has 18dp side insets and a 5dp vertical gap.
                    // Borrow only that space on press, leaving room for the bar zoom.
                    val room = glassAmount * floatingAmount
                    val swell = if (fluid) pressure else 0f
                    val limit = (3.5f + (1f + 3.5f * room) * swell).dp.toPx()
                    val side = (3.5f + 15f * room * swell).dp.toPx()
                    val trail = dockTrail(position, follower?.value ?: position, rtl)
                    val pullLimit = 3.5.dp.toPx()
                    val y = (shift.y - 1.dp.toPx() * pressure).coerceIn(-pullLimit, pullLimit)
                    val extraY = (limit - abs(y)) * 2f / size.height.coerceAtLeast(1f)
                    scaleY = minOf(lens.across + room * .05f - abs(trail) * .52f, 1f + extraY)
                    translationY = y
                    val x = if (rtl) destinations.lastIndex - position else position
                    val left = x * size.width + side
                    val right = (destinations.lastIndex - x) * size.width + side
                    val extra = (lens.along - 1f + room * .04f) * size.width / 2f
                    val pullX = shift.x
                    val start = minOf(left, extra - pullX + trail.coerceAtLeast(0f) * size.width)
                    val end = minOf(right, extra + pullX - trail.coerceAtMost(0f) * size.width)
                    scaleX = 1f + (start + end) / size.width.coerceAtLeast(1f)
                    translationX = (end - start) * .5f
                }, capsuleShape, glassAmount, pressure, focus)
            val warp = if (fluid) pressure else 0f
            Row(Modifier.fillMaxSize().warpTabs(position, destinations.size, warp, rtl, focus = focus, field = field)) {
                destinations.forEachIndexed { index, item ->
                    val active = index == if (glass) position.roundToInt() else selected
                    val proximity = if (glass) dockCoverage(index - position, if (fluid) pressure else 0f)
                        else if (active) 1f else 0f
                    val color = if (miuix) lerp(scheme.onSurface, scheme.primary,
                        (1f - kotlin.math.abs(index - position)).coerceIn(0f, 1f))
                    else lerp(scheme.onSurface.copy(alpha = .74f), scheme.primary, proximity)
                    val pulse = rememberWaterTap()
                    val scope = rememberCoroutineScope()
                    val label = displayLabel(item.title)
                    val target = Modifier.weight(1f).fillMaxHeight()
                        .clip(capsuleShape).waterRing(pulse, scheme.primary)
                        .semantics {
                            this.selected = index == selected
                            // The click target keeps the same name throughout the reveal, including collapsed tabs.
                            text = androidx.compose.ui.text.AnnotatedString(label)
                        }
                        .clickable(interactionSource = interactions[index],
                            indication = if (miuix || glass) null else LocalIndication.current, role = Role.Tab) {
                            if (fluid) {
                                finishLift = lift.value < MIN_TAP_LIFT
                                scope.launch { pulse.pulse() }
                            }
                            touch.play()
                            select(index)
                        }
                    val magnification = lens.icon - 1f
                    val factor = if (miuix && held == index && timing.enabled) .92f else 1f + magnification * proximity
                    val icon = Modifier.size(24.dp).graphicsLayer {
                        scaleX = factor
                        scaleY = factor
                        if (fluid) translationY = -2.dp.toPx() * lift.value * proximity
                    }
                    if (inlineName) {
                        Row(target, horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                            DockIcon(item, icon, tint = color)
                            androidx.compose.animation.AnimatedVisibility(
                                visible = index == selected,
                                enter = androidx.compose.animation.expandHorizontally(
                                    expandFrom = Alignment.Start, animationSpec = timing.travel(NightMotion.PEER)
                                ) + androidx.compose.animation.fadeIn(timing.transition(195)),
                                exit = androidx.compose.animation.shrinkHorizontally(
                                    shrinkTowards = Alignment.Start, animationSpec = timing.travel(205)
                                ) + androidx.compose.animation.fadeOut(timing.transition(130))
                            ) {
                                Text(label, Modifier.clearAndSetSemantics {}.padding(start = 6.dp),
                                    color = color, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    fontWeight = FontWeight.SemiBold)
                            }
                        }
                    } else {
                        Column(target, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            DockIcon(item, icon, tint = color)
                            androidx.compose.animation.AnimatedVisibility(
                                visible = index == selected,
                                enter = androidx.compose.animation.expandVertically(animationSpec = timing.travel(245)) +
                                    androidx.compose.animation.fadeIn(timing.transition(175)),
                                exit = androidx.compose.animation.shrinkVertically(animationSpec = timing.travel(175)) +
                                    androidx.compose.animation.fadeOut(timing.transition(115))
                            ) {
                                Text(label, Modifier.clearAndSetSemantics {}.padding(top = 2.dp),
                                    color = color, fontSize = 11.sp, lineHeight = 15.sp, maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}


@Composable
internal fun BoxScope.GlassBarBackground(
    shape: Shape, glassAmount: Float, rim: Float = 0f, field: DockPressure = LocalDockPressure.current
) {
    val scheme = MaterialTheme.colorScheme
    if (glassAmount > 0f) {
        val sample = LocalDockSample.current
        if (sample != null) {
            var panel by remember { mutableStateOf(Offset.Zero) }
            Canvas(Modifier.matchParentSize().onGloballyPositioned { panel = it.positionInWindow() }) {
                val art = sample.art
                val area = sample.bounds
                val ratio = maxOf(area.width / art.width, area.height / art.height) * 1.04f
                val origin = area.center - panel - Offset(art.width * ratio, art.height * ratio) * .5f
                val zoom = 1f + .065f * glassAmount
                scale(zoom, zoom, center) {
                    drawImage(art, dstOffset = androidx.compose.ui.unit.IntOffset(origin.x.roundToInt(), origin.y.roundToInt()),
                        dstSize = androidx.compose.ui.unit.IntSize((art.width * ratio).roundToInt(), (art.height * ratio).roundToInt()),
                        alpha = sample.opacity * glassAmount)
                }
            }
        }
        val clarity = LocalDockClarity.current
        val normalAlpha = when {
            isLightGlass() && LocalDockMasks.current != null -> .69f
            LocalFlowGlass.current && sample != null -> .71f
            else -> .83f
        }
        val surfaceAlpha = clarity.surfaceAlpha(normalAlpha)
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(listOf(
                    scheme.surface.copy(alpha = 1f - (1f - surfaceAlpha) * glassAmount),
                    scheme.surface.copy(alpha = 1f - (.85f - surfaceAlpha) * glassAmount)
                ))
            ).coverWash(LocalDockLight.current, glassAmount * clarity.washScale)
                .dockPool(field, glassAmount)
                .liquidRim(shape, glassAmount.coerceIn(0f, 1f) * (.82f + .18f * rim.coerceIn(0f, 1f)))
        )
    } else {
        Box(Modifier.matchParentSize().background(scheme.surface))
    }
}

@Composable
internal fun Modifier.glassPanel(shape: Shape, fallback: Color): Modifier {
    val clipped = clip(shape)
    if (LocalMiuix.current) return clipped.background(fallback)
    val surface = MaterialTheme.colorScheme.surface
    val flow = LocalFlowGlass.current
    return clipped.background(Brush.verticalGradient(listOf(
        surface.copy(alpha = if (flow) .51f else .81f),
        surface.copy(alpha = if (flow) .69f else .93f)
    ))).liquidRim(shape, if (flow) .73f else .52f)
}

@Composable
private fun Modifier.liquidRim(shape: Shape, amount: Float): Modifier {
    if (amount <= 0f) return this
    val colors = MaterialTheme.colorScheme
    val light = isLightGlass()
    val shine = if (light) colors.surfaceBright else Color.White
    val edge = colors.onSurface
    val highlight = if (light) .22f else .095f
    val base = if (light) .032f else .055f
    return background(Brush.verticalGradient(
        0f to shine.copy(alpha = highlight * amount),
        .38f to shine.copy(alpha = .012f * amount),
        .7f to Color.Transparent,
        1f to colors.primary.copy(alpha = base * amount)
    )).border(1.dp, Brush.linearGradient(
        0f to shine.copy(alpha = .42f * amount),
        .32f to edge.copy(alpha = .12f * amount),
        .65f to edge.copy(alpha = .055f * amount),
        1f to shine.copy(alpha = .25f * amount)
    ), shape)
}
