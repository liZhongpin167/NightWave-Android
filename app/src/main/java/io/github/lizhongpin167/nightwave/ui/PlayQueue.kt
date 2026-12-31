package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.R

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.compose.ui.layout.onSizeChanged
import io.github.lizhongpin167.nightwave.data.Track
import kotlin.coroutines.EmptyCoroutineContext

internal fun Playing.modeName() = when {
    repeat == Player.REPEAT_MODE_ONE -> "单曲循环"
    shuffle -> "随机播放"
    repeat == Player.REPEAT_MODE_ALL -> "列表循环"
    else -> "顺序播放"
}

internal data class QueueEntry(val id: String, val key: String)

// One immutable list owns the count, occurrence keys and content for a LazyColumn pass.
// The controller can replace its timeline between composition and measurement.
internal fun queueEntries(ids: List<String>): List<QueueEntry> {
    val count = mutableMapOf<String, Int>()
    return ids.map { id ->
        val occurrence = count.getOrDefault(id, 0)
        count[id] = occurrence + 1
        QueueEntry(id, "$occurrence:$id")
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun PlayQueue(model: PlayerModel, state: Playing, close: () -> Unit) {
    val player = model.controller ?: return
    val loaded by model.tracks.collectAsStateWithLifecycle()
    val library = remember(loaded) { loaded.orEmpty().associateBy(Track::id) }
    val recent = remember(library) { library.values.filter { it.recent > 0 }.sortedByDescending { it.recent } }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    fun readIds() = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }
    var timeline by remember(player) { mutableStateOf(readIds()) }
    var playingIndex by remember(player) { mutableIntStateOf(player.currentMediaItemIndex) }
    DisposableEffect(player) {
        fun refresh() {
            timeline = readIds()
            playingIndex = player.currentMediaItemIndex
        }
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if(events.contains(Player.EVENT_TIMELINE_CHANGED)) refresh()
                else playingIndex = player.currentMediaItemIndex
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    val colors = MaterialTheme.colorScheme
    val glass = !LocalMiuix.current
    val ids = timeline
    val index = playingIndex
    val history = showHistory
    val rows = remember(history, ids, recent) {
        queueEntries(if (history) recent.map(Track::id) else ids)
    }
    QueueSheet(close) { dismiss ->
        val gap = 8.dp
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).padding(end = gap)) {
                listOf("当前播放","历史播放").forEachIndexed { i, label ->
                    val selected = history == (i==1)
                    Text(displayLabel(label), Modifier.weight(1f, fill = false).waveClick { showHistory=i==1 }
                        .padding(if (LocalInlineQueue.current) 7.dp else 10.dp),
                        fontWeight=FontWeight.Bold, fontSize=if (LocalInlineQueue.current) 16.sp else 18.sp,
                        color=if(selected) colors.primary else colors.onSurface.copy(alpha=.65f))
                }
            }
            WaveIconButton({dismiss(close)}) {
                Icon(WaveIcons.Down, displayLabel("收起队列"),
                    if (LocalInlineQueue.current) Modifier.rotate(-90f) else Modifier)
            }
        }
        Spacer(Modifier.height(gap))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
            Text(quantityLabel(R.plurals.song_count, if (history) recent.size else ids.size) + "  ·  " + displayLabel(state.modeName()),
                Modifier.weight(1f).padding(start=10.dp), fontSize=13.sp)
            val shuffleLabel=displayLabel("随机播放")
            val repeatLabel=displayLabel("循环模式")
            WaveIconButton(model::shuffle,Modifier.semantics { contentDescription=shuffleLabel }) {
                Icon(WaveIcons.Shuffle,null,tint=if(state.shuffle) colors.primary else colors.onSurface)
            }
            WaveIconButton(model::repeat,Modifier.semantics { contentDescription=repeatLabel }) {
                Icon(if(state.repeat==Player.REPEAT_MODE_ONE) WaveIcons.RepeatOne else WaveIcons.Repeat,null,
                    tint=if(state.repeat!=Player.REPEAT_MODE_OFF) colors.primary else colors.onSurface)
            }
        }
        if(history && recent.isEmpty()) Text(displayLabel("暂无播放记录"),Modifier.padding(16.dp))
        rememberSaveableStateHolder().SaveableStateProvider(history) {
            val scroll = rememberQueueScroll(QueueCursor(ids.size, index), !history, ids.getOrNull(index))
            LazyColumn(state=scroll, contentPadding=PaddingValues(bottom=18.dp)) {
                itemsIndexed(rows, key = { _, item -> item.key }) { i, item ->
                    val id = item.id
                    val song=library[id]
                    val active=if(history) id==state.id else i==index
                    val ink=if(active) colors.primary else colors.onSurface
                    val upcoming = !history && !state.shuffle && index >= 0 && i > index
                    fun valid(at:Int) = at > player.currentMediaItemIndex && at in 0 until player.mediaItemCount &&
                        player.getMediaItemAt(at).mediaId==id
                    val drag = rememberRowDrag(scroll, item.key)
                    Box(Modifier.rowMotion(this, drag)) {
                        QueueSwipe(upcoming,
                            { if(valid(i)) player.removeMediaItem(i) },
                            { if(valid(i)) player.moveMediaItem(i,player.currentMediaItemIndex+1) },
                            reverse = true) {
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                                .background(if(active) colors.primary.copy(alpha=if(glass) .065f else .12f) else Color.Transparent)
                                .waveClick {
                                    val target=if(history) ids.indexOf(id) else i
                                    if(target in 0 until player.mediaItemCount && player.getMediaItemAt(target).mediaId==id) {
                                        player.seekToDefaultPosition(target)
                                        if(player.playbackState==Player.STATE_IDLE) player.prepare()
                                        player.play()
                                    } else if(history && song!=null) model.play(song,recent)
                                }.padding(9.dp),verticalAlignment=Alignment.CenterVertically) {
                                key(id) { Cover(song?.cover.orEmpty(),Modifier.size(44.dp).clip(RoundedCornerShape(10.dp))) }
                                Column(Modifier.weight(1f).padding(horizontal=12.dp)) {
                                    Text(song?.title ?: displayLabel("正在读取"),color=ink,maxLines=1,overflow=TextOverflow.Ellipsis)
                                    Text(song?.artist.orEmpty(),fontSize=12.sp,color=ink.copy(alpha=.68f),
                                        maxLines=1,overflow=TextOverflow.Ellipsis)
                                }
                                if(active) PlayingMark(state.playing,ink)
                                else if(upcoming) DragGrip(song?.title.orEmpty(),drag,i,ids.lastIndex,{from,to->
                                    if(valid(from) && to>player.currentMediaItemIndex && to<player.mediaItemCount)
                                        player.moveMediaItem(from,to)
                                },first=index+1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun rememberQueueScroll(
    cursor: QueueCursor, follow: Boolean = true, playingId: String? = null
): LazyListState {
    val scroll = rememberLazyListState()
    // Restoring the sheet or switching tabs isn't a playback change. Don't overwrite
    // the restored item and pixel offset until the playback cursor actually moves.
    var lastIndex by rememberSaveable { mutableIntStateOf(-1) }
    var lastId by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(cursor, follow, playingId) {
        if (follow && cursor.valid && (lastIndex != cursor.index || lastId != playingId)) {
            scroll.scrollToItem(cursor.firstVisible)
            lastIndex = cursor.index
            lastId = playingId
        }
    }
    return scroll
}

// Modal sheets live in their own window. Blur the underlying content, not the text on top.
internal val LocalSheetFrost = staticCompositionLocalOf { mutableIntStateOf(0) }
internal val LocalSheetBackAmount = staticCompositionLocalOf<MutableFloatState?> { null }

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun QueueSheet(close:()->Unit,frost:Boolean=false,
    content:@Composable ColumnScope.(dismiss:(()->Unit)->Unit)->Unit) {
    if (LocalInlineQueue.current) {
        val colors = MaterialTheme.colorScheme
        val radius = RoundedCornerShape(28.dp)
        val surface = if (LocalFlowGlass.current) Modifier.glassPanel(radius, colors.surface)
            else Modifier.clip(radius).background(colors.surface)
        CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
            Column(Modifier.fillMaxSize().then(surface).padding(horizontal = 10.dp, vertical = 12.dp)) {
                content { done -> done() }
            }
        }
        return
    }
    val state=rememberModalBottomSheetState(skipPartiallyExpanded=true)
    val scope=rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    BaseSheet({if(!closing)close()},queue=true,frost=frost,sheet=state,allowDismiss={ !closing }) {
        content { done ->
            if(!closing){
                closing=true
                scope.launch {
                    try { state.hide() } finally {
                        closing=false
                        if(!state.isVisible)done()
                    }
                }
            }
        }
    }
}

internal fun useQueueRail(tablet: Boolean, width: Float, height: Float) =
    tablet && width > height && width >= 912f && height >= 360f

internal val LocalInlineQueue = staticCompositionLocalOf { false }
internal val LocalQueueAmount=staticCompositionLocalOf<MutableFloatState?> { null }

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun WaveSheet(close: () -> Unit, queue: Boolean = false, frost: Boolean = false, reading: Boolean = false,
                                   allowDismiss: () -> Boolean = { true },
                                   content: @Composable ColumnScope.() -> Unit) {
    val canDismiss by rememberUpdatedState(allowDismiss)
    BaseSheet(close,queue,frost,rememberModalBottomSheetState(skipPartiallyExpanded=true,
        confirmValueChange = { it != SheetValue.Hidden || canDismiss() }),reading,allowDismiss,content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun SettingsSheet(
    close: () -> Unit, reading: Boolean = false,
    content: @Composable ColumnScope.(finish: (() -> Unit) -> Unit) -> Unit
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val motion = LocalNightMotion.current
    var closing by remember { mutableStateOf(false) }
    // Outside taps, drags and back already animate in Material or BaseSheet. Only an
    // in-sheet button needs to drive hide() before removing the dialog or opening another.
    BaseSheet(close = { if (!closing) { closing = true; close() } }, queue = false, frost = true,
        sheet = state, reading = reading, allowDismiss = { !closing }) {
        content { after ->
            if (!closing) {
                closing = true
                val timing = if (motion.light) object : MotionDurationScale {
                    override val scaleFactor = (scope.coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f) * .5f
                } else EmptyCoroutineContext
                scope.launch(timing) {
                    try {
                        if (motion.enabled) state.hide()
                    } finally {
                        if (motion.enabled && state.isVisible) closing = false
                        else if (scope.isActive) {
                            close()
                            after()
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun BaseSheet(close:()->Unit,queue:Boolean,frost:Boolean,sheet:SheetState,reading:Boolean=false,
                                   allowDismiss: () -> Boolean = { true },
                                   content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    val glass = LocalFlowGlass.current
    val depth = LocalSheetFrost.current
    val predictive = LocalPredictiveBack.current
    val back = remember(sheet) { Animatable(0f) }
    var edge by remember(sheet) { mutableFloatStateOf(1f) }
    var dismissed by remember(sheet) { mutableStateOf(false) }
    val canDismiss by rememberUpdatedState(allowDismiss)
    val dismiss: () -> Unit = {
        if (!dismissed && canDismiss()) {
            dismissed = true
            close()
        }
    }
    if (frost && glass) {
        val reveal = LocalSheetBackAmount.current
        DisposableEffect(depth, reveal) {
            depth.intValue++
            onDispose {
                depth.intValue--
                reveal?.floatValue = 0f
            }
        }
        if (predictive && reveal != null) {
            val amount = back.value
            SideEffect { reveal.floatValue = amount }
        }
    }
    val shape = RoundedCornerShape(topStart=28.dp, topEnd=28.dp)
    val state=sheet
    val window=androidx.compose.ui.platform.LocalView.current.rootView
    val windowHeight=window.height
    val progress=LocalQueueAmount.current
    var height by remember { mutableIntStateOf(0) }
    if(progress!=null && height>0) LaunchedEffect(state,height,windowHeight,progress) {
        snapshotFlow {
            val offset = runCatching { state.requireOffset() }.getOrDefault(windowHeight.toFloat())
            ((windowHeight-offset)/height).coerceIn(0f,1f) * (1f - back.value)
        }.collect { progress.floatValue = it }
    }
    ModalBottomSheet(onDismissRequest=if (predictive) dismiss else close, sheetState=state,
        properties=ModalBottomSheetProperties(shouldDismissOnBackPress = !predictive),
        modifier=if (predictive) Modifier.graphicsLayer {
            // A centered tablet sheet must also travel across the side gutter.
            translationX = edge * back.value * (window.width + size.width) / 2f
        } else Modifier,
        scrimColor=Color.Black.copy(alpha=(if(glass) .16f else .32f) * (1f - back.value)),
        containerColor=Color.Transparent, contentColor=colors.onSurface, shape=shape, dragHandle=null) {
        WindowTouch {
            // Register on the sheet's own ComponentDialog, not the underlying Activity.
            // Material still handles vertical dragging, outside taps and IME insets.
            if (predictive) {
                val motion = LocalNightMotion.current
                val allowed = canDismiss() && !dismissed
                LaunchedEffect(allowed) {
                    if (!allowed && !dismissed) back.snapTo(0f)
                }
                NightBackHandler(allowed, { fraction, direction ->
                    if (motion.enabled && canDismiss()) {
                        edge = direction
                        back.snapTo(fraction)
                    }
                }, {
                    back.animateTo(0f, spring(dampingRatio = 1f, stiffness = 480f))
                }, {
                    if (canDismiss()) back.animateTo(1f, motion.travel(NightMotion.FAST))
                }, fallback = {
                    if (canDismiss()) {
                        if (back.value == 0f) edge = 1f
                        back.animateTo(1f, motion.travel(NightMotion.FAST))
                    }
                }, onBack = dismiss) // Already off screen: do not run SheetState.hide() again.
            }
            val panel = if (glass && android.os.Build.VERSION.SDK_INT >= 31)
                (if (reading) Modifier.background(colors.surface.copy(alpha = .94f), shape) else Modifier)
                    .glassPanel(shape, colors.surface)
            else Modifier.background(colors.surface)
            Column(Modifier.fillMaxWidth().touchWater(panel = true).onSizeChanged{height=it.height}
                .then(if (queue) Modifier.fillMaxHeight(.72f) else Modifier)
                .then(panel)
                .padding(horizontal=if (queue) 18.dp else 0.dp)) {
                BottomSheetDefaults.DragHandle(Modifier.align(Alignment.CenterHorizontally))
                content()
            }
        }
    }
}
