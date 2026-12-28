package io.github.lizhongpin167.nightwave.ui

import androidx.core.content.edit
import androidx.compose.animation.*
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.provider.qq.QQ_PREFIX
import io.github.lizhongpin167.nightwave.provider.qq.qqRefs
import androidx.compose.animation.core.*
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import kotlinx.coroutines.flow.first

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import io.github.lizhongpin167.nightwave.data.*
import kotlinx.coroutines.withTimeoutOrNull

internal class PlayerLinks(
    val art: androidx.compose.ui.graphics.painter.Painter, val cover: Modifier, val transport: Modifier,
    private val motion: PlayerLabelMotion?, private val expanded: Boolean,
    private val source: String? = null, val bar: Modifier = Modifier,
    private val busy: Boolean = false, val navigation: Modifier = Modifier,
    val tilt: CoverTilt = CoverTilt()
) {
    @Composable fun Label(value: String, style: androidx.compose.ui.text.TextStyle,
        color: Color = LocalContentColor.current, byline: Boolean = false,
        lines: Int = 1, modifier: Modifier = Modifier) {
        if (motion != null) motion.Label(expanded, byline, value, style, color, lines, modifier)
        else Text(value, modifier, color = color, style = style, maxLines = lines, overflow = TextOverflow.Ellipsis)
    }

    @Composable fun Artwork(modifier:Modifier) {
        TideSleeve(art, source, modifier, busy)
    }
}

/** Keep transport slots stable even when a remote renderer restricts skipping. */
@Composable internal fun PlayerStep(
    state:Playing, model:PlayerPort, motion:Boolean, forward:Boolean,
    foreground:Color=MaterialTheme.colorScheme.onBackground, iconSize:Dp=24.dp
) {
    val previous=state.previousAction
    val restart=!forward && previous==PreviousAction.RESTART
    val enabled=if (forward) state.capabilities.canNext else previous!=PreviousAction.DISABLED
    if (!enabled && state.remoteLabel==null) return
    val label=when { forward -> "下一首"; restart -> "从头播放本曲"; else -> "上一首" }
    PlayerButton(if(forward) WaveIcons.SkipNext else WaveIcons.SkipPrevious, label, motion, {
        when {
            forward -> model.next()
            restart -> model.seek(0L)
            else -> model.previous()
        }
    }, foreground=if(enabled) foreground else foreground.copy(alpha=.38f),
        iconSize=iconSize,enabled=enabled)
}

/** Never expose a play command on a read-only route, including in focus and mini layouts. */
@Composable internal fun PlaybackToggle(
    state: Playing, model: PlayerPort, motion: Boolean, background: Color, foreground: Color,
    size: Dp = 48.dp, iconSize: Dp = 24.dp
) {
    val devices = model.actions.devices
    when {
        state.capabilities.canToggle -> PlayerButton(
            if (state.playRequested) WaveIcons.Pause else WaveIcons.PlayArrow,
            if (state.playRequested) "暂停" else "播放", motion, model::toggle,
            background = background, foreground = foreground, size = size, iconSize = iconSize)
        devices != null -> PlayerButton(Icons.Default.Devices, "选择播放设备", motion, devices,
            background = background, foreground = foreground, size = size, iconSize = iconSize)
        else -> Spacer(Modifier.size(size))
    }
}

@Composable internal fun MiniPlayer(
    track: Track, state: Playing, model: PlayerPort, appearance: Appearance,
    glassProgress: State<Float>, links: PlayerLinks, expand: () -> Unit, rail: Rail = Rail.Bottom
) {
    val scheme = MaterialTheme.colorScheme
    val shape = waveShape(24.dp)
    val duration = state.duration.takeIf { it > 0 } ?: track.duration
    val spacing = if (rail != Rail.Bottom) Modifier.padding(top = 10.dp) else Modifier.padding(horizontal=18.dp,vertical=1.dp)
    val largeArt = rail.largeArt
    val progressColor = LocalSeekAccent.current ?: scheme.primary
    Box(spacing.fillMaxWidth().dockMask(shape).then(links.bar).surfacePull(shape).clip(shape)) {
        if (rail == Rail.Bottom) GlassBarBackground(shape, glassProgress.value)
        else Box(Modifier.matchParentSize().background(scheme.onSurface.copy(alpha=.06f)))
        SurfaceContent {
            val title: @Composable RowScope.() -> Unit = {
                if (!largeArt) links.Artwork(Modifier.size(if (rail != Rail.Bottom) 36.dp else 42.dp).then(links.cover).clip(waveShape(12.dp)))
                Column(Modifier.weight(1f).padding(horizontal = if (rail != Rail.Bottom) 6.dp else 11.dp)) {
                    links.Label(track.title, MaterialTheme.typography.titleSmall)
                    links.Label(state.remoteLabel?.let { (if(state.playing)displayLabel("播放中") else displayLabel("已暂停"))+" · "+it }
                        ?: state.standbyLabel?.let { displayLabel(it)+" · "+track.artist } ?: track.artist,
                        style = MaterialTheme.typography.bodySmall, color = scheme.onSurface.copy(alpha=.68f),
                        byline = true)
                }
            }
            val controls: @Composable () -> Unit = {
                if (rail != Rail.Bottom) PlayerStep(state,model,appearance.motion,false)
                PlaybackToggle(state, model, appearance.motion,
                    scheme.primary.copy(alpha = if (isLightGlass()) .07f else .16f), scheme.primary)
                if (rail == Rail.Bottom && (state.capabilities.canNext || state.remoteLabel != null))
                    Spacer(Modifier.width(8.dp))
                PlayerStep(state,model,appearance.motion,true)
            }
            val open = Modifier.fillMaxWidth().waveClick(onClickLabel="打开播放页",onClick=expand)
            if (rail != Rail.Bottom) Column {
                Column(open.padding(6.dp)) {
                    if (largeArt) links.Artwork(Modifier.fillMaxWidth().aspectRatio(1f).then(links.cover).clip(waveShape(18.dp)))
                    Row(Modifier.fillMaxWidth().padding(top=if(largeArt) 10.dp else 0.dp),
                        verticalAlignment=Alignment.CenterVertically,content=title)
                }
                if (largeArt && duration > 0) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                        PlayerTimeline(track, state, model, progressColor, rail = true)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(bottom=if (!largeArt && duration > 0) 11.dp else 5.dp),horizontalArrangement=Arrangement.SpaceEvenly) { controls() }
            } else Row(open.padding(start=9.dp,end=5.dp,top=5.dp,bottom=if (duration > 0) 11.dp else 6.dp),
                verticalAlignment=Alignment.CenterVertically) { title();controls() }
        }
        if (!largeArt && duration > 0) {
            val position = model.position.collectAsStateWithLifecycle()
            DockGlowProgress(position, duration, state.playing && !state.buffering, progressColor,
                Modifier.align(Alignment.BottomCenter)
                    .padding(horizontal = if (rail == Rail.Bottom) 25.dp else 15.dp)
                    .fillMaxWidth().height(12.dp).graphicsLayer())
        }
    }
}

// Foreground only. The background has its own opacity and blur controls.
internal enum class PlayerFace { Cover, Lyrics, Hidden }

internal fun playerFace(hideArt: Boolean, hasLyrics: Boolean, showLyrics: Boolean) = when {
    hasLyrics && showLyrics -> PlayerFace.Lyrics
    hideArt -> PlayerFace.Hidden
    else -> PlayerFace.Cover
}

@Composable internal fun ExpandedPlayer(
    track: Track, state: Playing, appearance: Appearance, model: PlayerPort, coverAccent: Color?,
    links: PlayerLinks, active: Boolean, onFocus: (() -> Unit)?,
    queue: (@Composable (close: () -> Unit) -> Unit)?, close: () -> Unit
) {
    var queueOpen by rememberSaveable(state.queueOwner, state.device?.id) { mutableStateOf(false) }
    val actions = model.actions
    val qqHub = LocalQqHub.current?.takeIf { it.gateway.owner == track.sourceId }
    val refs = remember(track.metadataKey, track.sourceId) { track.qqRefs() }
    val openArtist = if (qqHub != null && refs.artists.isNotEmpty()) qqHub::artists else actions.artist
    val ownsQueue = state.queueOwner == QueueOwner.NIGHTWAVE && queue != null
    val openQueue: (() -> Unit)? = when {
        ownsQueue -> ({ queueOpen = !queueOpen })
        state.queueOwner == QueueOwner.REMOTE_DEVICE || state.queueOwner == QueueOwner.PROVIDER -> actions.remoteQueue
        else -> null
    }
    val queueLabel = if (ownsQueue) "播放列表" else "设备播放队列"
    val amount = remember { mutableFloatStateOf(0f) }
    var showLyrics by rememberSaveable { mutableStateOf(false) }
    val lyricsTransition = backTransition(showLyrics, false, active && !queueOpen, { showLyrics = false })
    val scheme = MaterialTheme.colorScheme
    val controlShape = waveShape(26.dp)
    val quietFill = scheme.onBackground.copy(alpha = if (isLightGlass()) .035f else .09f)
    val muted = scheme.onBackground.copy(alpha = .74f)
    val timing = LocalNightMotion.current
    val transparent = appearance.uiStyle == "glass" && appearance.theme == "flow"
    val accent = coverAccent?.takeIf { transparent && appearance.accentIndex < 0 } ?: scheme.primary
    val selectedFill = accent.copy(alpha = .18f)
    val tablet = LocalTablet.current
    val artwork: @Composable (Modifier) -> Unit = { modifier ->
        BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
            val artSize = (minOf(maxWidth, maxHeight) - 20.dp).coerceIn(0.dp, if (tablet) 480.dp else 400.dp)
            val artAlignment = if (maxHeight > maxWidth) BiasAlignment(0f, -.16f) else Alignment.Center
            val lyricTravel = with(androidx.compose.ui.platform.LocalDensity.current) { 14.dp.roundToPx() }
            val blend by lyricsTransition.animateFloat({ timing.transition(270) }, label = "cover to words") { if (it) 1f else 0f }
            lyricsTransition.AnimatedContent(modifier = Modifier.fillMaxSize().clipToBounds().graphicsLayer {
                val haze = 4 * blend * (1 - blend)
                renderEffect = lyricBlur(if (timing.decorative) haze * 3.dp.toPx() else 0f)
            },
                transitionSpec = {
                    if (appearance.motion) {
                        val enter = fadeIn(timing.transition(220)) +
                            slideInVertically(timing.transition(220)) {
                                if (targetState) lyricTravel else -lyricTravel / 2
                            }
                        val exit = fadeOut(timing.transition(180)) +
                            slideOutVertically(timing.transition(180)) {
                                if (targetState) -lyricTravel / 2 else lyricTravel
                            }
                        (enter togetherWith exit).using(null)
                    } else EnterTransition.None togetherWith ExitTransition.None
                }) { lyrics ->
                when (playerFace(appearance.hideArt, actions.lyrics, lyrics)) {
                    PlayerFace.Lyrics -> {
                        Box(Modifier.fillMaxSize().waveClick { showLyrics = false }) {
                            key(track.id) { PlayerLyrics(track, appearance, model, coverAccent ?: accent, state.capabilities.canSeek) }
                        }
                    }
                    PlayerFace.Hidden -> Spacer(Modifier.fillMaxSize())
                    PlayerFace.Cover -> Box(Modifier.fillMaxSize(), contentAlignment = artAlignment) {
                        val artShape = RoundedCornerShape(26.dp)
                        val actionLabel = when {
                            actions.lyrics -> "显示歌词"
                            openQueue != null -> "打开$queueLabel"
                            actions.devices != null -> "选择播放设备"
                            else -> "收起播放页"
                        }
                        InteractiveArtwork(appearance.motion, {
                            when {
                                actions.lyrics -> showLyrics = true
                                openQueue != null -> openQueue()
                                actions.devices != null -> actions.devices.invoke()
                                else -> close()
                            }
                        }, actionLabel, Modifier.size(artSize).then(links.cover), links.tilt) {
                            links.Artwork(Modifier.fillMaxSize())
                            if (track.cover.isBlank()) {
                                Icon(Icons.Default.Album, null, Modifier.align(Alignment.Center).size(64.dp),
                                    tint = Color.White.copy(alpha = .38f))
                            }
                            Box(Modifier.matchParentSize().border(1.dp, Color.White.copy(alpha = .19f), artShape))
                        }
                    }
                }
            }
        }
    }
    val controls: @Composable (Modifier) -> Unit = { modifier ->
        val panel = if (transparent || appearance.uiStyle == "miuix") Modifier else Modifier.clip(controlShape)
            .actionGlass(controlShape, enabled = isLightGlass(), intensity = .85f).background(quietFill)
            .border(1.dp, scheme.onBackground.copy(alpha = .12f), controlShape)
        Column(modifier.then(panel).padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    links.Label(track.title, MaterialTheme.typography.titleLarge.copy(
                        fontSize = 23.sp, fontWeight = FontWeight.SemiBold, lineHeight = 29.sp), lines = 2)
                    links.Label(track.artist, MaterialTheme.typography.bodyMedium,
                        color = scheme.onBackground.copy(alpha = .74f), byline = true,
                        modifier = if (openArtist != null && track.artist.isNotBlank())
                            Modifier.waveClick("查看歌手") { openArtist.invoke(track) } else Modifier)
                }
                if (qqHub != null && (track.metadataKey.substringBefore('|').toLongOrNull() ?: 0L) > 0L) {
                    val qqState by qqHub.vm.screen.collectAsStateWithLifecycle()
                    if (qqState.shelf.lists.any { it.dirId == 201 }) {
                        val liked = qqState.likes?.contains(track.remoteId) == true
                        PlayerButton(if (liked) WaveIcons.Favorite else WaveIcons.FavoriteBorder,
                            word(R.string.q4_heart), appearance.motion, { qqHub.prompt = QqPrompt.Like(track) },
                            trackKey = track.id, background = quietFill, foreground = if (liked) accent else muted)
                    }
                } else if(actions.favorite != null && !track.sourceId.startsWith("qqmusic:")) PlayerButton(if (track.favorite) WaveIcons.Favorite else WaveIcons.FavoriteBorder,
                    if (track.favorite) "取消收藏" else "收藏", appearance.motion, { actions.favorite.invoke(track) },
                    trackKey = track.id, cue = if (track.favorite) TouchCue.Tap else TouchCue.Favorite,
                    background = if (track.favorite) selectedFill else quietFill,
                    foreground = if (track.favorite) accent else muted)
            }
            if (state.error.isNotBlank()) Text(displayLabel(state.error), color = scheme.error, fontSize = 12.sp)
            key(track.id, state.device?.id, state.capabilities.canSeek) {
                val progressAccent = LocalSeekAccent.current ?: scheme.primary
                PlayerTimeline(track, state, model, progressAccent)
            }
            Row(Modifier.fillMaxWidth().then(links.transport).padding(top = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                val mode = when {
                    state.repeat == Player.REPEAT_MODE_ONE -> WaveIcons.RepeatOne
                    state.shuffle -> WaveIcons.Shuffle
                    state.repeat == Player.REPEAT_MODE_ALL -> WaveIcons.Repeat
                    else -> WaveIcons.Order
                }
                if(actions.original != null) PlayerButton(Icons.AutoMirrored.Filled.OpenInNew,"在 ${actions.source} 打开",appearance.motion,actions.original,foreground=muted,iconSize=22.dp)
                else if(actions.mode != null && state.capabilities.canChangeMode) PlayerButton(mode, "播放模式", appearance.motion, actions.mode,
                    foreground = if (mode == WaveIcons.Order) muted else accent,
                    background = if (mode == WaveIcons.Order) Color.Transparent else selectedFill,
                    state = state.modeName(), iconSize = 22.dp)
                else Spacer(Modifier.size(48.dp))
                if (state.capabilities.canPrevious || state.remoteLabel!=null)
                    PlayerStep(state,model,appearance.motion,false,iconSize=29.dp)
                else Spacer(Modifier.size(48.dp))
                PlaybackToggle(state, model, appearance.motion,
                    background = if (transparent) selectedFill else scheme.primary,
                    foreground = if (transparent) accent else scheme.onPrimary, size = 60.dp, iconSize = 32.dp)
                if (state.capabilities.canNext || state.remoteLabel!=null)
                    PlayerStep(state,model,appearance.motion,true,iconSize=29.dp)
                else Spacer(Modifier.size(48.dp))
                if (openQueue != null) PlayerButton(WaveIcons.Queue, queueLabel, appearance.motion,
                    openQueue, foreground = muted, iconSize = 23.dp)
                else Spacer(Modifier.size(48.dp))
            }
        }
    }
    // Only soften the player below the separate sheet window, never the queue text.
    val behindQueue = if (LocalMiuix.current || !timing.decorative) Modifier else Modifier.graphicsLayer {
        val progress=if(queueOpen && active && ownsQueue) amount.floatValue else 0f
        if(android.os.Build.VERSION.SDK_INT>=31) {
            val px=15.dp.toPx()*progress
            renderEffect=if(px<.5f)null else androidx.compose.ui.graphics.BlurEffect(px,px,androidx.compose.ui.graphics.TileMode.Clamp)
        } else alpha=1f-.65f*progress
    }
    val chrome = rememberPlayerChrome(active && !(queueOpen && ownsQueue))
    BoxWithConstraints(Modifier.fillMaxSize().then(chrome.surface).padding(horizontal = 16.dp)) {
        val split = useQueueRail(tablet, maxWidth.value, maxHeight.value)
        val panel = (maxWidth * .34f).coerceIn(312.dp, 416.dp)
        val visible = active && queueOpen && ownsQueue
        val reveal by animateFloatAsState(if (visible && split) 1f else 0f,
            timing.travel(NightMotion.PAGE), label = "queue insertion")
        // One progress value drives both edges. Keep the player in the same composition
        // and in its wide layout even when the reduced pane is narrower than its height.
        BoxWithConstraints(Modifier.fillMaxSize()
            .padding(end = if (split) (panel + 18.dp) * reveal else 0.dp)
            .then(if (split) Modifier else behindQueue)) {
            val wide = (split || maxWidth > maxHeight) && maxWidth >= 536.dp
            val roomy = tablet && maxWidth >= 568.dp && maxHeight >= 500.dp
            val bottomPadding = if (!split && maxHeight >= 560.dp && maxHeight > maxWidth) 64.dp else 12.dp
            Column(Modifier.align(Alignment.TopCenter).widthIn(max = when {
                wide && roomy -> 1000.dp
                wide -> 880.dp
                roomy -> 600.dp
                else -> 480.dp
            })
                .fillMaxSize().padding(top = 4.dp, bottom = bottomPadding)) {
                Box(Modifier.fillMaxWidth().then(chrome.header), contentAlignment = Alignment.Center) {
                    // Reserve the same space at both ends, even with two actions on the right.
                    if (actions.devices != null) {
                        val inset = if (onFocus != null) 104.dp else 48.dp
                        val origin = if (state.standbyLabel==null) actions.origin?.invoke(track) else null
                        Column(Modifier.padding(horizontal = inset).fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(origin?.let { displayLabel("来自 ")+it.label+"  ›" } ?: state.standbyLabel?.let { displayLabel(it) } ?: actions.source,
                                (if (origin != null) Modifier.waveClick("查看播放来源", origin.open) else Modifier).padding(vertical=3.dp),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            state.remoteLabel?.let { device ->
                                Text((if (state.playing) displayLabel("播放中") else displayLabel("已暂停")) + " · " + device, Modifier.padding(vertical=3.dp),fontSize=12.sp,
                                    maxLines=1, overflow=TextOverflow.Ellipsis)
                            }
                        }
                    }
                    Box(Modifier.align(Alignment.CenterStart)) {
                        PlayerButton(WaveIcons.Down, "收起播放页", appearance.motion, close, background = quietFill)
                    }
                    Row(Modifier.align(Alignment.CenterEnd), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (actions.devices != null) {
                            PlayerButton(Icons.Default.Devices, "切换播放设备", appearance.motion, actions.devices,
                                background = quietFill, foreground = accent)
                        } else if (actions.lyrics) {
                            PlayerButton(if (showLyrics) WaveIcons.Album else WaveIcons.Lyrics,
                                if (showLyrics) (if(appearance.hideArt) "隐藏歌词" else "显示封面") else "显示歌词",
                                appearance.motion, { showLyrics = !showLyrics },
                                background = if (showLyrics) selectedFill else quietFill,
                                foreground = if (showLyrics) accent else scheme.onBackground)
                        }
                        if (onFocus != null) PlayerButton(WaveIcons.Fullscreen, "进入专注页", appearance.motion, onFocus,
                            background = quietFill)
                    }
                    if (chrome.hidden) SleepingHeaderShield()
                }
                if (wide && playerFace(appearance.hideArt, actions.lyrics, showLyrics) == PlayerFace.Hidden) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        controls(Modifier.widthIn(max = 560.dp).fillMaxWidth())
                    }
                } else if (wide) {
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        artwork(Modifier.weight(1f).fillMaxHeight())
                        controls(Modifier.weight(1f))
                    }
                } else {
                    artwork(Modifier.weight(1f).fillMaxWidth())
                    controls(Modifier.fillMaxWidth())
                }
            }
        }
        if (queue != null && active && ownsQueue) {
            if (split && (visible || reveal > 0f)) {
                androidx.activity.compose.BackHandler(visible) { queueOpen = false }
                Box(Modifier.align(Alignment.CenterEnd).width(panel).fillMaxHeight()
                    .padding(vertical = 12.dp).graphicsLayer {
                        translationX = (size.width + 24.dp.toPx()) * (1f - reveal)
                        alpha = (reveal * 2f).coerceAtMost(1f)
                    }) {
                    CompositionLocalProvider(LocalInlineQueue provides true) {
                        queue { queueOpen = false }
                    }
                }
            } else if (!split && visible) {
                CompositionLocalProvider(LocalQueueAmount provides amount) {
                    queue { queueOpen = false }
                }
            }
        }
    }
}

// Intentional reference identity: a second seek to the same millisecond is a new request.
internal class PendingScrub(val target: Long) {
    fun acknowledged(position: Long, elapsed: Long, playing: Boolean): Boolean {
        val delta = position - target
        return delta in -150L..(350L + if (playing) elapsed.coerceIn(0L, 3000L) else 0L)
    }
}

@Composable private fun PlayerTimeline(track: Track, state: Playing, model: PlayerPort, accent: Color, rail: Boolean = false) = key(track.id, state.device?.id, state.capabilities.canSeek) {
    val position by model.position.collectAsStateWithLifecycle()
    val duration = state.duration.takeIf { it > 0 } ?: track.duration.coerceAtLeast(1)
    var preview by remember { mutableStateOf<Long?>(null) }
    var pendingSeek by remember { mutableStateOf<PendingScrub?>(null) }
    val isPlaying by rememberUpdatedState(state.playing)
    LaunchedEffect(pendingSeek) {
        val request = pendingSeek ?: return@LaunchedEffect
        // Wait on the displayed clock, not a faster independent flow collector.
        // A network renderer may report an old position for more than one poll.
        val started = android.os.SystemClock.elapsedRealtime()
        withTimeoutOrNull(3000L) {
            snapshotFlow { position }.first {
                request.acknowledged(it, android.os.SystemClock.elapsedRealtime() - started, isPlaying)
            }
        }
        if (pendingSeek === request) pendingSeek = null
    }
    val displayedPosition = preview ?: pendingSeek?.target ?: position
    GlowSeekBar(displayedPosition, duration, state.playing && pendingSeek == null,
        seek = { pendingSeek = PendingScrub(it); model.seek(it) },
        accent = accent, onPreview = { preview = it }, buffering = state.buffering && pendingSeek == null, canSeek = state.capabilities.canSeek,
        modifier = Modifier.graphicsLayer(), compact = rail)
    if (!rail) TimelineLabels(track, displayedPosition / 1000L, duration, model.actions.album)
}

@Composable internal fun TimelineLabels(track: Track, second: Long, duration: Long, album:((Track)->Unit)?) {
    val timeColor = MaterialTheme.colorScheme.onBackground.copy(alpha = .74f)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(remember(second) { clock(second * 1000L) },
                fontSize = 11.sp, color = timeColor, maxLines = 1)
            Text(remember(duration / 1000) { clock(duration) }, fontSize = 11.sp, color = timeColor, maxLines = 1)
        }
        if (track.sourceId.startsWith(QQ_PREFIX)) {
            QqQualityChip(track)
            return@Box
        }
        val label=track.format.ifBlank { track.album }
        if (label.isNotBlank()) {
            val link=album!=null && track.format.isBlank()
            Text(if(link) "$label  ›" else label, fontSize = 11.sp, color = timeColor, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth(.55f)
                    .then(if(link) Modifier.waveClick("查看专辑"){album?.invoke(track)}.padding(vertical=5.dp) else Modifier),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}
@Composable private fun PlayerLyrics(track: Track, appearance: Appearance, model: PlayerPort, accent: Color, canSeek: Boolean) {
    val account = (model as? PlayerModel)?.app?.qqMusic
    val online = account != null && track.sourceId.startsWith(QQ_PREFIX) && track.lyrics.isBlank()
    var attempt by remember(track.id) { mutableIntStateOf(0) }
    var lyricText by remember(track.id, track.lyrics) { mutableStateOf(track.lyrics) }
    var loading by remember(track.id, online) { mutableStateOf(online) }
    var failed by remember(track.id, online) { mutableStateOf(false) }
    LaunchedEffect(track.id, online, attempt) {
        lyricText = track.lyrics
        if (online) {
            failed = false
            loading = true
            try {
                lyricText = requireNotNull(account).lyrics(track)
            }
            catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (_: Exception) { failed = true }
            finally { loading = false }
        }
    }
    val input = lyricText
    // Discard the previous parse immediately, before the new track or layer data is displayed.
    val parsed by key(input) {
        produceState<List<LyricLine>?>(null) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { Lyrics.parse(input) }
        }
    }
    val lines = parsed.orEmpty()
    if (lines.isEmpty()) {
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
            when {
                loading || parsed == null -> Text(word(R.string.qq_lrc_load), fontSize = 17.sp)
                failed -> WaveTextButton({ attempt++ }) { Text(word(R.string.qq_lrc_retry)) }
                else -> Text(Lyrics.original(input).ifBlank { displayLabel("暂未读取到歌词") },
                    fontSize = 18.sp, lineHeight = 30.sp)
            }
        }
        return
    }

    val coarse by model.position.collectAsStateWithLifecycle()
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val local = model as? PlayerModel
    val fine by produceState<Long?>(null, owner, model, lines) {
        if (local != null && lines.any { it.words.isNotEmpty() }) {
            owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                try {
                    while (true) {
                        val player = local.controller
                        value = if (player?.isPlaying == true && player.currentMediaItem?.mediaId == track.id)
                            player.currentPosition.coerceAtLeast(0L) else null
                        kotlinx.coroutines.delay(if (value == null) 160L else 35L)
                    }
                } finally { value = null }
            }
        }
    }
    key(track.id, input) {
        TideLyrics(lines, fine ?: coarse, track.duration, appearance, accent, canSeek) { model.seek(it) }
    }
}

private fun lyricBlur(radius: Float): androidx.compose.ui.graphics.RenderEffect? =
    if (android.os.Build.VERSION.SDK_INT >= 31 && radius > .25f)
        androidx.compose.ui.graphics.BlurEffect(radius, radius, androidx.compose.ui.graphics.TileMode.Decal)
    else null

@Composable internal fun TideLyrics(lines: List<LyricLine>, position: Long, duration: Long,
    appearance: Appearance, accent: Color, canSeek: Boolean, seek: (Long) -> Unit) {
    val lyricPosition = position + appearance.lyricOffset
    val active = Lyrics.active(lines, lyricPosition)
    val timing = LocalNightMotion.current
    val textColor = MaterialTheme.colorScheme.onBackground
    val glowRadius = with(androidx.compose.ui.platform.LocalDensity.current) { 5.dp.toPx() }
    val scroll = rememberLazyListState(initialFirstVisibleItemIndex = active.coerceAtLeast(0))
    val hasTranslation = remember(lines) { lines.any { it.translation.isNotBlank() } }
    val hasRomanization = remember(lines) { lines.any { it.romanization.isNotBlank() } }
    val context = androidx.compose.ui.platform.LocalContext.current
    val settings = remember(context) { context.getSharedPreferences("lyric_layers", 0) }
    var translation by remember { mutableStateOf(settings.getBoolean("translation", true)) }
    var romanization by remember { mutableStateOf(settings.getBoolean("romanization", !hasTranslation)) }
    val dragging by scroll.interactionSource.collectIsDraggedAsState()
    var browsing by remember { mutableStateOf(false) }
    LaunchedEffect(dragging, browsing) {
        if (dragging) browsing = true
        else if (browsing) {
            snapshotFlow { scroll.isScrollInProgress }.first { !it }
            kotlinx.coroutines.delay(3500)
            browsing = false
        }
    }
    val motion = appearance.motion && timing.enabled
    LaunchedEffect(active, translation, romanization, browsing, dragging, motion) {
        if (browsing || dragging) return@LaunchedEffect
        val target = active.coerceAtLeast(0)
        val delta = scroll.layoutInfo.visibleItemsInfo.firstOrNull { it.index == target }?.offset
        if (!motion) scroll.scrollToItem(target)
        else if (delta == null) scroll.animateScrollToItem(target)
        else scroll.animateScrollBy(delta.toFloat(), spring(dampingRatio = .93f, stiffness = 156f))
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(vertical = 8.dp)) {
            val compact = maxHeight < 245.dp || maxWidth < 300.dp
            val lyricStyle = LocalTextStyle.current.copy(fontSize = if (compact) 18.sp else 22.sp,
                lineHeight = if (compact) 24.sp else 30.sp, fontWeight = FontWeight.Medium)
            val side = if (maxHeight >= 430.dp) 2 else 1
            val slot = minOf(maxHeight / (side * 2 + 1), if (LocalTablet.current) 124.dp else 104.dp)
            // A minimum, not a fixed row height: long originals and companion lines can wrap.
            LazyColumn(state = scroll, modifier = Modifier.fillMaxWidth().height(slot * (side * 2 + 1)).align(Alignment.Center),
                contentPadding = PaddingValues(top = slot * side, bottom = slot * (side + 1))) {
                items(lines.size, key = { it }) { index ->
                    val line = lines[index]
                    val current = index == active
                    val emphasis by animateFloatAsState(if (current) 1f else 0f,
                        timing.transition(260), label = "lyric emphasis")
                    val tap = if (canSeek) Modifier.waveClick {
                        browsing = false
                        seek((line.time - appearance.lyricOffset).coerceAtLeast(0))
                    } else Modifier
                    val distance = if (browsing || dragging || active < 0) 0 else kotlin.math.abs(index - active)
                    val soften by animateFloatAsState(if (timing.decorative) (distance - 1).coerceIn(0, 3).toFloat() else 0f,
                        timing.transition(300), label = "lyric focus")
                    Column(Modifier.fillMaxWidth().heightIn(min = slot).then(tap).padding(vertical = 8.dp, horizontal = 6.dp)
                        .graphicsLayer {
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, .5f)
                            scaleX = .955f + .045f * emphasis
                            scaleY = scaleX
                            alpha = 1f - .12f * soften
                            renderEffect = lyricBlur(.65.dp.toPx() * soften)
                        },
                        verticalArrangement = Arrangement.Center) {
                        val marked = if (current) line.highlightedWord(lyricPosition) else null
                        val display = remember(line, marked, textColor, accent) {
                            androidx.compose.ui.text.buildAnnotatedString {
                                append(line.text.ifBlank { "♪" })
                                if (marked != null) {
                                    addStyle(androidx.compose.ui.text.SpanStyle(
                                        color = androidx.compose.ui.graphics.lerp(textColor, accent, .78f)
                                    ), marked.from, marked.until)
                                    if (marked.until < line.text.length) addStyle(
                                        androidx.compose.ui.text.SpanStyle(color = textColor.copy(alpha = .56f)),
                                        marked.until, line.text.length)
                                }
                            }
                        }
                        Text(display, color = textColor.copy(alpha = if (browsing) .88f else .65f + .35f * emphasis),
                            style = lyricStyle.copy(shadow = if (appearance.lyricGlow && emphasis > 0f)
                                androidx.compose.ui.graphics.Shadow(accent.copy(alpha = .42f * emphasis), blurRadius = glowRadius)
                                else null))
                        if (romanization && line.romanization.isNotBlank()) {
                            Text(line.romanization, fontSize = 13.sp, lineHeight = 18.sp,
                                color = textColor.copy(alpha = .36f + .38f * emphasis))
                        }
                        if (translation && line.translation.isNotBlank()) {
                            val companion by animateFloatAsState(if (current) 1f else 0f,
                                if (motion) tween(260, if (current) 95 else 0) else snap(), label = "translation")
                            Text(line.translation, fontSize = if (compact) 14.sp else 16.sp, lineHeight = 21.sp,
                                color = textColor.copy(alpha = if (browsing) .76f else .38f + .5f * companion))
                        }
                        if (appearance.lyricProgress) {
                            val end = lines.getOrNull(index + 1)?.time ?: duration
                            val progress = if (current || emphasis > 0f) Lyrics.progress(line, end, lyricPosition) else 0f
                            val fill by animateFloatAsState(progress,
                                if (motion && line.words.isEmpty()) tween(230, easing = LinearEasing) else snap(),
                                label = "lyric progress")
                            Spacer(Modifier.height(5.dp))
                            Canvas(Modifier.width(72.dp).height(2.dp)) {
                                if (emphasis > 0f) {
                                    val start = Offset(0f, center.y)
                                    drawLine(textColor.copy(alpha = .15f * emphasis), start,
                                        Offset(size.width, center.y), size.height, StrokeCap.Round)
                                    if (fill > 0f) drawLine(accent.copy(alpha = emphasis), start,
                                        Offset(size.width * fill, center.y), size.height, StrokeCap.Round)
                                }
                            }
                        }
                    }
                }
            }
            if (browsing && !dragging) {
                Surface(modifier = Modifier.align(Alignment.BottomEnd), shape = androidx.compose.foundation.shape.CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = .94f)) {
                    WaveTextButton({ browsing = false }) {
                        Text(if (language().current == Language.ZH) "回到当前歌词" else "Now singing")
                    }
                }
            }
        }
        if (hasTranslation || hasRomanization) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hasTranslation) WaveFilterChip(translation, {
                    translation = !translation
                    settings.edit { putBoolean("translation", translation) }
                }, { Text(word(R.string.lyric_translation)) })
                if (hasRomanization) WaveFilterChip(romanization, {
                    romanization = !romanization
                    settings.edit { putBoolean("romanization", romanization) }
                }, { Text(word(R.string.lyric_romanization)) })
            }
        }
    }
}
