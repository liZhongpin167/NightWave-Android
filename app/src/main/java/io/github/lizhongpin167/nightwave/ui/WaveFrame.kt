package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import kotlin.math.abs
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.Track

internal val LocalRowPlayback = compositionLocalOf { Playing() }
internal val LocalActiveRail = compositionLocalOf { Rail.Bottom }
internal val LocalPageWidth = compositionLocalOf { 390 }
internal val LocalShortWindow = compositionLocalOf { false }

@Composable internal fun WaveFrame(
    current: Track?, playing: Playing, model: PlayerPort, appearance: Appearance, links: PlayerLinks,
    selectedTab: Int, preview: Float, select: (Int) -> Unit,
    expand: () -> Unit, enabled: Boolean = true,
    content: @Composable (bottom: @Composable () -> Unit) -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(
        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
        val width = maxWidth.value.toInt()
        val height = maxHeight.value.toInt()
        val rail = if (enabled) railFor(LocalTablet.current, width, height) else Rail.Bottom
        val side = rail.width
        val arrival = rememberPaneArrival(rail, side > 0, enabled && !links.busy)
        val navArrival = arrival.pane(leading = side > 0)
        val contentArrival = arrival.pane(leading = side == 0)
        val pressure = if (enabled && side == 0 && !LocalMiuix.current &&
            appearance.liquidNavigation && LocalNightMotion.current.decorative) remember { DockPressure() } else NoDockPressure
        CompositionLocalProvider(LocalActiveRail provides rail, LocalRowPlayback provides playing,
            LocalPageWidth provides (width - side), LocalShortWindow provides (height < 500),
            LocalDockPressure provides pressure) {
            Row(Modifier.fillMaxSize()) {
                if (side > 0) {
                    val liquid = !LocalMiuix.current && appearance.liquidNavigation
                    val timing = LocalNightMotion.current
                    val float by animateFloatAsState(if (appearance.floatingNavigation) 1f else 0f,
                        timing.transition(260), label = "rail inset")
                    val shape = waveShape(26.dp * float)
                    val glass = animateFloatAsState(if (liquid) 1f else 0f,
                        timing.transition(260), label = "rail material")
                    val contact = remember { mutableStateOf<Float?>(null) }
                    val held by remember { derivedStateOf { contact.value != null } }
                    val lift = navigationLift(liquid && held, timing)
                    val safeTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                    val safeBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    Box(Modifier.width(side.dp).fillMaxHeight().then(navArrival)
                        .padding(start = 10.dp * float, top = (safeTop + 8.dp) * float, bottom = (safeBottom + 8.dp) * float)
                        .navigationSurface(liquid && appearance.floatingNavigation, timing, lift).clip(shape)) {
                        GlassBarBackground(shape, glass.value, float)
                        Column(Modifier.fillMaxSize().padding(top = safeTop * (1f - float), bottom = safeBottom * (1f - float))
                            .padding(horizontal = 12.dp - 5.dp * float, vertical = 8.dp)) {
                            val scroll = rememberScrollState()
                            Column(Modifier.weight(1f).verticalScroll(scroll)) {
                                if (height >= 500) Text("NightWave", Modifier.padding(start = 12.dp, top = 16.dp, bottom = 18.dp),
                                    fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                RailTabs(selectedTab, preview, select, height >= 500, liquid, glass.value, scroll.maxValue > 0, contact, lift)
                            }
                            if (current != null) MiniPlayer(current, playing, model, appearance, glass, links, expand, rail = rail)
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight().then(contentArrival)) {
                    content {
                        if (enabled && side == 0) Box(Modifier.fillMaxWidth().dockPool(pressure, .62f)) {
                            NightWaveDock(current, playing, model, appearance, links,
                                selectedTab, preview, select, expand)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RailTabs(
    selectedTab: Int, preview: Float, select: (Int) -> Unit, roomy: Boolean,
    liquid: Boolean, amount: Float, scrollable: Boolean, contact: MutableState<Float?>, pressure: State<Float>
) {
    val timing = LocalNightMotion.current
    val scheme = MaterialTheme.colorScheme
    val touch = LocalTouch.current
    val latestSelect by rememberUpdatedState(select)
    val items = waveDestinations
    // Centre a shared icon + label column, keeping the hit area the full row.
    val language = language()
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current.copy(fontSize = 15.sp)
    val labels = remember(language) { items.map { language.label(it.title) } }
    val density = LocalDensity.current
    val fonts = LocalDisplayFonts.current
    val labelWidth = remember(labels, measurer, style, density, fonts) {
        val widest = labels.maxOf { label ->
            listOf(FontWeight.Medium, FontWeight.Bold).maxOf { weight ->
                measurer.measure(fonts.annotate(label), style.copy(fontWeight = weight), maxLines = 1).size.width
            }
        }
        with(density) { widest.toDp() }
    }
    val capsule = waveShape(17.dp)
    val latestActive by rememberUpdatedState(selectedTab)
    val lift by pressure
    val inkTap = rememberWaterTap()
    val scope = rememberCoroutineScope()
    var finger by contact
    var focus by remember { mutableFloatStateOf(.5f) }
    var dragging by remember { mutableStateOf(false) }

    // Leave short windows and oversized fonts scrollable. A tap belongs to the row;
    // after vertical slop we consume the gesture before its child can also click.
    val pull = if (!liquid) Modifier else Modifier.pointerInput(scrollable, touch) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val cell = size.height.coerceAtLeast(1).toFloat() / items.size
            val width = size.width.coerceAtLeast(1).toFloat()
            val start = (down.position.y / cell).toInt().coerceIn(items.indices)
            val slop = viewConfiguration.touchSlop
            finger = start.toFloat()
            focus = (down.position.x / width).coerceIn(0f, 1f)
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.size != 1) {
                        event.changes.forEach { it.consume() }
                        break
                    }
                    val change = event.changes.first()
                    if (change.id != down.id || change.isConsumed) break
                    val delta = change.position - down.position
                    if (scrollable) {
                        // Never claim the parent scroll gesture in a short window.
                        if (!change.pressed) break
                        continue
                    }
                    val inside = change.position.x in -slop..(width + slop) &&
                        change.position.y in -slop..(size.height + slop)
                    if (!inside || (abs(delta.y) > slop && abs(delta.y) > abs(delta.x))) dragging = true
                    if (dragging) {
                        change.consume()
                        val next = (change.position.y / cell - .5f).coerceIn(0f, items.lastIndex.toFloat())
                        if (finger?.roundToInt() != next.roundToInt()) touch.play(TouchCue.Tick)
                        finger = next
                        focus = (change.position.x / width).coerceIn(0f, 1f)
                        if (!change.pressed && inside) dockCommit(next, latestActive, items.size)?.let(latestSelect)
                    }
                    if (!change.pressed) break
                }
            } finally {
                dragging = false
                finger = null
                focus = .5f
            }
        }
    }
    val resting by animateFloatAsState(finger ?: preview,
        timing.travel(if (dragging || preview != selectedTab.toFloat()) 0 else 235),
        label = "rail position")
    val position = if (dragging) finger ?: resting else resting
    val stretch = rememberStretch(finger, timing)
    val lens = timing.lens(lift, stretch, 0f)
    Box(Modifier.fillMaxWidth().then(pull)) {
        // Size the lens from the measured, single-line rows, not a hardcoded font height.
        if (liquid) BoxWithConstraints(Modifier.matchParentSize()) {
            val cell = maxHeight / items.size
            GlassLens(Modifier.offset { IntOffset(0, (cell.toPx() * position).roundToInt()) }
                .fillMaxWidth().height(cell)
                .graphicsLayer { scaleX = 1f + (lens.across - 1f) * .4f; scaleY = lens.along },
                capsule, amount, lift, focus)
        }
        val warp = if (liquid && timing.decorative) inkPressure(lift, inkTap.value) else 0f
        Column(Modifier.fillMaxWidth().warpTabs(position, items.size, warp,
            rtl = false, vertical = true, focus = focus)) {
            items.forEachIndexed { index, item ->
                val active = selectedTab == index
                val proximity = if (liquid) (1f - abs(index - position)).coerceIn(0f, 1f)
                    else if (active) 1f else 0f
                val color = lerp(scheme.onSurface.copy(alpha = .76f), scheme.primary, proximity)
                val fill by animateColorAsState(if (!liquid && active) scheme.primary.copy(alpha = .18f) else Color.Transparent,
                    timing.transition(210), label = "rail selection")
                val action = if (liquid) Modifier.clip(capsule).clickable(
                    interactionSource = null, indication = null, role = androidx.compose.ui.semantics.Role.Tab
                ) {
                    if (timing.decorative) scope.launch { inkTap.pulse() }
                    touch.play()
                    select(index)
                }
                else Modifier.surfacePull(capsule).clip(capsule).background(fill).waveClick { select(index) }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .semantics { selected = active }.then(action)
                    .padding(horizontal = 12.dp, vertical = if (roomy) 13.dp else 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically) {
                    DockIcon(item, Modifier.size(24.dp).graphicsLayer {
                        scaleX = 1f + (lens.icon - 1f) * proximity
                        scaleY = scaleX
                    }, tint = color)
                    Spacer(Modifier.width(10.dp))
                    Text(labels[index], Modifier.width(labelWidth), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = color, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
    }
}

/** Same items, same actions, different arrangement once two useful columns fit. */
@Composable internal fun ShelfPair(first:@Composable ()->Unit, second:@Composable ()->Unit) {
    if (LocalPageWidth.current < 620) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) { first();second() }
    } else Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(16.dp)) {
        Box(Modifier.weight(1f)) { first() }
        Box(Modifier.weight(1f)) { second() }
    }
}

/**
 * Keep only visited root tabs while the root is on screen. Inactive tabs are offscreen:
 * no draw, pointer input or accessibility targets. Details still use SaveableStateProvider.
 * The animation only updates layer properties, not LazyColumn measurement or item content.
 */
@Composable internal fun NightTabs(
    selected: Int, active: Boolean, back: () -> Unit, page: @Composable (Int) -> Unit
) {
    var edge by remember { mutableFloatStateOf(0f) }
    val pages = backTransition(selected, 0, active && selected != 0, back) { edge = it }
    LaunchedEffect(pages.currentState, pages.targetState) {
        if (pages.currentState == pages.targetState) edge = 0f
    }
    val sliding = edge != 0f && pages.targetState == 0 && pages.currentState != 0
    val motion = LocalNightMotion.current
    val visited = remember { mutableStateListOf(selected) }
    val target = pages.targetState
    LaunchedEffect(target) { if (target !in visited) visited.add(target) }
    Box(Modifier.fillMaxSize().clipToBounds()) {
        for (tab in waveDestinations.indices) key(tab) {
            if (tab in visited || tab == target) {
                val progress = pages.animateFloat({
                    if (sliding) androidx.compose.animation.core.tween(motion.duration(NightMotion.PEER),
                        easing = androidx.compose.animation.core.LinearEasing)
                    else motion.transition(NightMotion.PEER)
                }, label = "tab $tab") {
                    if (it == tab) 1f else 0f
                }
                val other = if (tab == target) pages.currentState else target
                val direction = if (tab < other) -1f else 1f
                val semantics = if (selected == tab) Modifier else Modifier.clearAndSetSemantics {}
                // Always place in both lookahead and normal layout passes. Move inactive
                // pages outside the clipped viewport so they neither draw nor receive taps.
                val moving = sliding && (tab == target || tab == pages.currentState)
                val parent = tab == target
                val layer = if (moving) Modifier.zIndex(if (parent) 1f else 2f).graphicsLayer {
                    val hidden = (1f - progress.value).coerceIn(0f, 1f)
                    translationX = size.width * edge * (if (parent) -hidden else hidden)
                }.predictivePageDepth(parent, edge) { 1f - progress.value }
                else Modifier.zIndex(if (selected == tab) 1f else 0f).graphicsLayer {
                    val offset = (1f - progress.value).coerceIn(0f, 1f)
                    translationX = if (offset == 1f) size.width * direction else size.width * .095f * offset * direction
                    alpha = (1f - offset * 1.23f).coerceIn(0f, 1f)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                Box(Modifier.fillMaxSize().then(semantics).then(layer).pageInput(!sliding && tab == selected)) { page(tab) }
            }
        }
    }
}
