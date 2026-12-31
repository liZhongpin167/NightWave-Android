package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.unified.LocalMixedQueue
import io.github.lizhongpin167.nightwave.unified.UnifiedQueueSheet

import androidx.compose.animation.*
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.lyrics.LyricResult
import io.github.lizhongpin167.nightwave.lyrics.lyricContent
import io.github.lizhongpin167.nightwave.lyrics.lyricImportRevision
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
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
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
    val busy: Boolean = false, val navigation: Modifier = Modifier,
    val tilt: CoverTilt = CoverTilt(),
    private val flight: PlayerTransportMotion? = null, val pull: Modifier = Modifier,
    val header: Modifier = Modifier
) {
    @Composable fun button(role: TransportRole, iconRatio: Float, restart: Boolean = false) =
        flight?.endpoint(role, expanded, restart, iconRatio)

    @Composable fun timeline(id: String, rail: Boolean = false) =
        flight?.timeline?.anchor(expanded, id, rail) ?: if (expanded) Modifier else navigation

    @Composable fun landing(side: Float, start: Float = .57f): Modifier =
        flight?.landing(side, start) ?: Modifier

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
    foreground:Color=MaterialTheme.colorScheme.onBackground, iconSize:Dp=24.dp,
    links: PlayerLinks? = null
) {
    val mixed = LocalMixedQueue.current?.takeIf { it.controls(model, state.id) }
    val step = state.playbackStep(forward)
    val restart = mixed == null && step == PlaybackStep.RESTART
    val enabled = mixed != null || step != null
    if (!enabled && state.remoteLabel==null) return
    val label=when { forward -> "下一首"; restart -> "从头播放本曲"; else -> "上一首" }
    PlayerButton(if(forward) WaveIcons.SkipNext else WaveIcons.SkipPrevious, label, motion, {
        if (mixed == null) step?.invoke(model)
        else if (mixed.controls(model, state.id)) {
            if (forward) mixed.next() else mixed.previous()
        }
    }, foreground=if(enabled) foreground else foreground.copy(alpha=.38f),
        iconSize=iconSize,enabled=enabled, transport = if (!enabled) null else
            links?.button(if (forward) TransportRole.NEXT else TransportRole.PREVIOUS, iconSize / 48.dp, restart))
}

/** Never expose a play command on a read-only route, including in focus and mini layouts. */
@Composable internal fun PlaybackToggle(
    state: Playing, model: PlayerPort, motion: Boolean, background: Color, foreground: Color,
    size: Dp = 48.dp, iconSize: Dp = 24.dp, links: PlayerLinks? = null,
    glassInk: Color = MaterialTheme.colorScheme.onBackground
) {
    val devices = model.actions.devices
    // Both endpoints of the transition must match the adjacent skip controls.
    val glass = !LocalMiuix.current
    val face = if (glass) Color.Transparent else background
    val ink = if (glass) glassInk else foreground
    when {
        state.capabilities.canToggle -> PlayerButton(
            if (state.playRequested) WaveIcons.Pause else WaveIcons.PlayArrow,
            if (state.playRequested) "暂停" else "播放", motion, model::toggle,
            background = face, foreground = ink, size = size, iconSize = iconSize,
            transport = links?.button(TransportRole.PLAY, iconSize / size))
        devices != null -> PlayerButton(Icons.Default.Devices, "选择播放设备", motion, devices,
            background = face, foreground = ink, size = size, iconSize = iconSize)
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
    // Let only the timeline paint through the lower rim. Its 12dp anchor, the
    // glass mask and the transport's hit area still move together on a pull.
    val spill = rail == Rail.Bottom && duration > 0 && appearance.liquidNavigation &&
        !LocalMiuix.current && LocalNightMotion.current.decorative
    val pane = if (spill) Modifier.clip(shape) else Modifier
    // Observe UP before the glass press handler cancels dragged taps. On a very
    // fast swipe there may be no intermediate MOVE to claim this gesture.
    Box(spacing.fillMaxWidth().dockMask(shape).then(links.bar).then(links.pull)
        .surfacePull(shape, allowOverflow = spill)
        .then(if (spill) Modifier else Modifier.clip(shape))) {
        // Fade just the empty shell with the navigation, never the moving anchors.
        Box(Modifier.matchParentSize().then(pane).then(links.navigation)) {
            if (rail == Rail.Bottom) GlassBarBackground(shape, glassProgress.value)
            else Box(Modifier.matchParentSize().background(scheme.onSurface.copy(alpha=.06f)))
        }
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
                if (rail != Rail.Bottom) PlayerStep(state,model,appearance.motion,false,links=links)
                PlaybackToggle(state, model, appearance.motion,
                    scheme.primary.copy(alpha = .16f), scheme.primary, links = links)
                if (rail == Rail.Bottom && (state.capabilities.canNext || state.remoteLabel != null))
                    Spacer(Modifier.width(8.dp))
                PlayerStep(state,model,appearance.motion,true,links=links)
            }
            val open = Modifier.fillMaxWidth().then(pane).then(links.transport).waveClick(onClickLabel="打开播放页",onClick=expand)
            if (rail != Rail.Bottom) Column {
                Column(open.padding(6.dp)) {
                    if (largeArt) links.Artwork(Modifier.fillMaxWidth().aspectRatio(1f).then(links.cover).clip(waveShape(18.dp)))
                    Row(Modifier.fillMaxWidth().padding(top=if(largeArt) 10.dp else 0.dp),
                        verticalAlignment=Alignment.CenterVertically,content=title)
                }
                if (largeArt && duration > 0) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                        PlayerTimeline(track, state, model, progressColor, links, rail = true)
                    }
                }
                Row(Modifier.fillMaxWidth().playerPullExclusion().then(links.transport)
                    .padding(bottom=if (!largeArt && duration > 0) 11.dp else 5.dp),
                    horizontalArrangement=Arrangement.SpaceEvenly) { controls() }
            } else Row(open.padding(start=9.dp,end=5.dp,top=5.dp,bottom=if (duration > 0) 11.dp else 6.dp),
                verticalAlignment=Alignment.CenterVertically) { title();controls() }
        }
        if (!largeArt && duration > 0) {
            val position = model.position.collectAsStateWithLifecycle()
            DockGlowProgress(position, duration, state.playing && !state.buffering, progressColor,
                Modifier.align(Alignment.BottomCenter)
                    .padding(horizontal = if (rail == Rail.Bottom) 25.dp else 15.dp)
                    .fillMaxWidth().height(12.dp).then(links.timeline(track.id)).graphicsLayer(),
                buffered = bufferedUntil(model, track.id), spill = spill)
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

// Dimensions here are the pane's actual dp after insets, header and any inline queue.
internal data class PlayerControlFit(val width: Float, val height: Float, val phoneWide: Boolean = false) {
    val short = height < 270f
    val playSize = if (height < 212f || width < 254f) 48f else 60f
    // Four 48dp actions plus play. Leave a little room for per-child pixel rounding.
    val inset = ((width - playSize - 194f) / 2f).coerceIn(0f, 14f)
    val separateActions = width < 242f
}

internal fun playerControlFit(width: Float, height: Float, wide: Boolean, hidden: Boolean): PlayerControlFit {
    val panelWidth = when {
        !wide -> width
        hidden -> minOf(560f, width)
        else -> maxOf(264f, (width - 12f) / 2f).coerceAtMost(width)
    }
    // A weighted artwork slot otherwise receives zero height in short split-screen windows.
    val reserve = if (wide || hidden) 0f else minOf(136f, height * .34f)
    return PlayerControlFit(panelWidth, height - reserve)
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
    val kgMore = io.github.lizhongpin167.nightwave.provider.kugou.LocalKgExplorer.current
    val kgSong = if (track.sourceId.startsWith("kugou:")) (model as? PlayerModel)?.app?.kugou?.details(track.id) else null
    if (active && com.musicone.source.kugou.Kg19Directory.diagnostics && model is PlayerModel) {
        LaunchedEffect(track.id, qqHub, kgSong != null) {
            val kind = when {
                track.providerManaged -> "qq"
                kgSong != null -> "kg"
                else -> "other"
            }
            com.musicone.source.kugou.Kg19Directory.note("directory player=$kind qqHost=" + (qqHub != null) +
                " kgHost=" + (kgMore != null))
        }
    }
    val openArtist: ((Track) -> Unit)? = when {
        kgSong != null && kgMore != null -> { _ -> kgMore.artist(kgSong) }
        qqHub != null && refs.artists.isNotEmpty() -> qqHub::artists
        track.providerManaged -> null
        else -> actions.artist
    }
    val mixed = LocalMixedQueue.current?.takeIf { it.controls(model, state.id) }
    val ownsQueue = mixed != null || (state.queueOwner == QueueOwner.NIGHTWAVE && queue != null)
    val openQueue: (() -> Unit)? = when {
        ownsQueue -> ({ queueOpen = !queueOpen })
        state.queueOwner == QueueOwner.REMOTE_DEVICE || state.queueOwner == QueueOwner.PROVIDER -> actions.remoteQueue
        else -> null
    }
    val queueLabel = if (ownsQueue) "播放列表" else "设备播放队列"
    var showLyrics by rememberSaveable(actions.lyrics) { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val controlShape = waveShape(26.dp)
    val quietFill = scheme.onBackground.copy(alpha = if (isLightGlass()) .035f else .09f)
    val muted = scheme.onBackground.copy(alpha = .74f)
    val timing = LocalNightMotion.current
    val focusMotion = timing.decorative && appearance.motion && !appearance.lightMotion
    val lyricTime = timing.duration(if (appearance.motion) 360 else 0)
    val lyricsTransition = backTransition(showLyrics, false, active && !queueOpen, { showLyrics = false },
        tween(lyricTime, easing = NightMotion.Player))
    // The cover, words and individual lines share one reversible clock, even on a cancelled swipe.
    val blend = lyricsTransition.animateFloat({ tween(lyricTime, easing = LinearEasing) },
        label = "cover to words") { if (it) 1f else 0f }
    val retainWords by remember(blend) { derivedStateOf { blend.value > 0f } }
    val retainCover by remember(blend) { derivedStateOf { blend.value < 1f } }
    val transparent = appearance.flowGlass
    val monoGlass = appearance.uiStyle == "glass" && !transparent
    val accent = coverAccent?.takeIf { transparent && appearance.accentIndex < 0 } ?: scheme.primary
    val selectedFill = accent.copy(alpha = .18f)
    val tablet = LocalTablet.current
    val artwork: @Composable (Modifier) -> Unit = { modifier ->
        BoxWithConstraints(modifier.clipToBounds(), contentAlignment = Alignment.Center) {
            val artSize = (minOf(maxWidth, maxHeight) - 20.dp).coerceIn(0.dp, if (tablet) 480.dp else 400.dp)
            val artAlignment = if (maxHeight > maxWidth && (tablet || androidx.compose.ui.platform.LocalConfiguration.current.orientation != android.content.res.Configuration.ORIENTATION_LANDSCAPE))
                BiasAlignment(0f, -.16f) else Alignment.Center
            // Keep both faces only for the crossing. Never let the outgoing face accept a seek.
            if (!appearance.hideArt && (!showLyrics || retainCover)) {
                Box(Modifier.fillMaxSize().pageInput(!showLyrics).graphicsLayer {
                    val value = blend.value.coerceIn(0f, 1f)
                    val leaving = if (focusMotion) motionBand(value, .04f, .78f) else value
                    alpha = 1f - leaving
                    if (focusMotion) {
                        scaleX = 1f - .13f * leaving
                        scaleY = scaleX
                        translationY = -12.dp.toPx() * leaving
                        renderEffect = transparentEdgeBlur(4.dp.toPx() * leaving)
                    }
                }, contentAlignment = artAlignment) {
                    val artShape = RoundedCornerShape(26.dp)
                    val tap = actions.coverTap(openQueue != null)
                    val actionLabel = when (tap) {
                        CoverTap.LYRICS -> "显示歌词"
                        CoverTap.QUEUE -> "打开$queueLabel"
                        CoverTap.DEVICES -> "选择播放设备"
                        CoverTap.CLOSE -> "收起播放页"
                    }
                    InteractiveArtwork(appearance.motion, {
                        when (tap) {
                            CoverTap.LYRICS -> showLyrics = true
                            CoverTap.QUEUE -> openQueue?.invoke()
                            CoverTap.DEVICES -> actions.devices?.invoke()
                            CoverTap.CLOSE -> close()
                        }
                    }, actionLabel, Modifier.size(artSize).then(links.cover), links.tilt,
                        player = model.takeIf {
                            active && !links.busy && !queueOpen && !showLyrics && !retainWords && state.id == track.id
                        }, trackId = track.id) {
                        links.Artwork(Modifier.fillMaxSize())
                        if (track.cover.isBlank()) {
                            Icon(Icons.Default.Album, null, Modifier.align(Alignment.Center).size(64.dp),
                                tint = Color.White.copy(alpha = .38f))
                        }
                        Box(Modifier.matchParentSize().border(1.dp, Color.White.copy(alpha = .19f), artShape))
                    }
                }
            }
            if (actions.lyrics && (showLyrics || retainWords)) {
                Box(Modifier.fillMaxSize().playerPullExclusion().pageInput(showLyrics).graphicsLayer {
                    val value = blend.value.coerceIn(0f, 1f)
                    val arriving = if (focusMotion) motionBand(value, .14f, .72f) else value
                    alpha = arriving
                    if (focusMotion) {
                        scaleX = .965f + .035f * arriving
                        scaleY = scaleX
                        translationY = 12.dp.toPx() * (1f - arriving)
                    }
                }.waveClick { showLyrics = false }) {
                    key(track.id) {
                        PlayerLyrics(track, appearance, model, coverAccent ?: accent, state.capabilities.canSeek, blend,
                            active && showLyrics && !queueOpen && state.id == track.id)
                    }
                }
            }
        }
    }
    val controls: @Composable (Modifier, PlayerControlFit) -> Unit = { modifier, fit ->
        val light = isLightGlass()
        // A plain backdrop has no artwork to refract. Give the glass a bright
        // shoulder and a shaded lower edge, then draw the shared glints on top.
        val panel = if (!monoGlass) Modifier else Modifier.clip(controlShape)
            .background(Brush.verticalGradient(
                0f to Color.White.copy(alpha = if (light) .76f else .06f),
                .42f to scheme.surface.copy(alpha = .52f),
                .88f to scheme.primary.copy(alpha = if (light) .075f else .045f),
                1f to Color.White.copy(alpha = if (light) .30f else .08f)
            ))
            .actionGlass(controlShape)
            .border(1.dp, Brush.linearGradient(
                0f to Color.White.copy(alpha = if (light) .96f else .45f),
                .45f to scheme.onSurface.copy(alpha = .13f),
                .78f to scheme.onSurface.copy(alpha = .22f),
                1f to Color.White.copy(alpha = .62f)
            ), controlShape)
        val compact = fit.short
        val spacious = fit.phoneWide && fit.height >= 224f
        val artistStyle = MaterialTheme.typography.bodyMedium
        val scrollDetails = compact || state.error.isNotBlank() ||
            androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.1f
        Column(modifier.width(fit.width.dp).heightIn(max = fit.height.dp).then(panel)
            .padding(horizontal = fit.inset.dp, vertical = if (compact) 0.dp else 10.dp)) {
            // Keep the transport visible even with a long error, large fonts or a tiny window.
            Column(Modifier.weight(1f, fill = false)
                .then(if (scrollDetails) Modifier.playerPullExclusion().verticalScroll(rememberScrollState()) else Modifier)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        links.Label(track.title, MaterialTheme.typography.titleLarge.copy(
                            fontSize = if (spacious) 25.sp else if (compact) 18.sp else 23.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = if (spacious) 31.sp else if (compact) 23.sp else 29.sp),
                            lines = if (compact || fit.phoneWide) 1 else 2)
                        links.Label(track.artist, if (spacious) artistStyle.copy(fontSize = 16.sp, lineHeight = 23.sp) else artistStyle,
                            color = scheme.onBackground.copy(alpha = .74f), byline = true,
                            modifier = if (openArtist != null && track.artist.isNotBlank())
                                Modifier.waveClick("查看歌手") { openArtist.invoke(track) } else Modifier)
                    }
                    if (track.providerManaged && model is PlayerModel) {
                        QqPlayerHeart(track, model, qqHub, appearance.motion, quietFill, accent, muted,
                            links.transport.then(links.landing(1f, .46f)))
                    } else if (kgSong != null && model is PlayerModel) {
                        Box(links.transport.then(links.landing(1f, .46f))) {
                            io.github.lizhongpin167.nightwave.provider.kugou.KgHeart(kgSong, model.app.likeSync)
                        }
                    } else if(actions.favorite != null && !track.providerManaged) PlayerButton(if (track.favorite) WaveIcons.Favorite else WaveIcons.FavoriteBorder,
                        if (track.favorite) "取消收藏" else "收藏", appearance.motion, { actions.favorite.invoke(track) },
                        trackKey = track.id, cue = if (track.favorite) TouchCue.Tap else TouchCue.Favorite,
                        background = if (track.favorite) selectedFill else quietFill,
                        foreground = if (track.favorite) accent else muted,
                        modifier = links.transport.then(links.landing(1f, .46f)))
                }
                if (state.error.isNotBlank()) Text(displayLabel(state.error), color = scheme.error, fontSize = 12.sp,
                    maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
                key(track.id, state.device?.id, state.capabilities.canSeek) {
                    val progressAccent = LocalSeekAccent.current ?: scheme.primary
                    Column(Modifier.fillMaxWidth()) {
                        if (spacious) Spacer(Modifier.height(6.dp))
                        PlayerTimeline(track, state, model, progressAccent, links, phoneWide = fit.phoneWide)
                    }
                }
            }
            val modeAction: @Composable () -> Unit = {
                val mode = when {
                    state.repeat == Player.REPEAT_MODE_ONE -> WaveIcons.RepeatOne
                    state.shuffle -> WaveIcons.Shuffle
                    state.repeat == Player.REPEAT_MODE_ALL -> WaveIcons.Repeat
                    else -> WaveIcons.Order
                }
                if(actions.original != null) PlayerButton(Icons.AutoMirrored.Filled.OpenInNew,"在 ${actions.source} 打开",appearance.motion,actions.original,foreground=muted,iconSize=22.dp,modifier=links.landing(-1f))
                else if(actions.mode != null && state.capabilities.canChangeMode) PlayerButton(mode, "播放模式", appearance.motion, actions.mode,
                    foreground = if (mode == WaveIcons.Order) muted else accent,
                    background = if (mode == WaveIcons.Order) Color.Transparent else selectedFill,
                    state = state.modeName(), iconSize = 22.dp, modifier = links.landing(-1f))
                else Spacer(Modifier.size(48.dp))
            }
            val queueAction: @Composable () -> Unit = {
                if (openQueue != null) PlayerButton(WaveIcons.Queue, queueLabel, appearance.motion,
                    openQueue, foreground = muted, iconSize = 23.dp, modifier = links.landing(1f))
                else Spacer(Modifier.size(48.dp))
            }
            if (fit.separateActions && (actions.original != null || actions.mode != null || openQueue != null)) {
                Row(Modifier.fillMaxWidth().then(links.transport), horizontalArrangement = Arrangement.SpaceEvenly) {
                    modeAction()
                    queueAction()
                }
            }
            Row(Modifier.fillMaxWidth().then(links.transport)
                .padding(top = if (spacious) 16.dp else if (compact) 0.dp else 5.dp),
                horizontalArrangement = if (fit.separateActions) Arrangement.SpaceEvenly else Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                if (!fit.separateActions) modeAction()
                if (mixed != null || state.capabilities.canPrevious || state.remoteLabel!=null)
                    PlayerStep(state,model,appearance.motion,false,iconSize=29.dp,links=links)
                else Spacer(Modifier.size(48.dp))
                PlaybackToggle(state, model, appearance.motion,
                    background = if (transparent) selectedFill else scheme.primary,
                    foreground = if (transparent) accent else scheme.onPrimary,
                    size = if (LocalMiuix.current) fit.playSize.dp else 48.dp,
                    iconSize = if (!LocalMiuix.current) 29.dp else if (fit.playSize < 60f) 27.dp else 32.dp, links = links)
                if (mixed != null || state.capabilities.canNext || state.remoteLabel!=null)
                    PlayerStep(state,model,appearance.motion,true,iconSize=29.dp,links=links)
                else Spacer(Modifier.size(48.dp))
                if (!fit.separateActions) queueAction()
            }
        }
    }
    // A queue is a child of this player, not a new route. A cancelled back swipe must
    // put the same queue back, without also leaving the lyrics or closing the player.
    val visible = active && queueOpen && ownsQueue
    val curtain = backTransition(visible, false, active && ownsQueue, { queueOpen = false },
        timing.travel(NightMotion.PAGE))
    val slide = curtain.animateFloat({ tween(timing.duration(NightMotion.PAGE), easing = LinearEasing) },
        label = "queue insertion") { if (it) 1f else 0f }
    val visits = key(state.queueOwner, state.device?.id) { rememberSaveableStateHolder() }
    val frostPlayer = !LocalMiuix.current && timing.decorative
    val behindQueue = if (!frostPlayer) Modifier else Modifier.graphicsLayer {
        val progress = slide.value
        if(android.os.Build.VERSION.SDK_INT>=31) {
            val px=15.dp.toPx()*progress
            // The outer buttons touch the content bounds. Never extend their bright
            // rims into horizontal streaks while the queue comes and goes.
            renderEffect = transparentEdgeBlur(px)
        } else alpha=1f-.65f*progress
    }
    val chrome = rememberPlayerChrome(active && !(queueOpen && ownsQueue))
    val present = visible || slide.value > 0f
    // Keep the first down even if the header has faded. The actual lyric list
    // owns scrolling; the header and the outer margins can still dismiss it.
    val pull = if (active && !present) links.pull else Modifier
    BoxWithConstraints(Modifier.fillMaxSize().then(pull).then(chrome.surface).padding(horizontal = 16.dp)) {
        val split = useQueueRail(tablet, maxWidth.value, maxHeight.value)
        val panel = if (split) (maxWidth * .34f).coerceIn(312.dp, 416.dp)
            else minOf((maxWidth - 8.dp).coerceAtLeast(0.dp), 416.dp)
        // One progress value drives both edges. Keep the player in the same composition
        // and in its wide layout even when the reduced pane is narrower than its height.
        BoxWithConstraints(Modifier.fillMaxSize()
            .padding(end = if (split) (panel + 18.dp) * slide.value else 0.dp)
            .then(if (!split && present) Modifier.clearAndSetSemantics {} else Modifier)
            .then(if (split) Modifier else behindQueue)) {
            val wide = split || (maxWidth > maxHeight && maxWidth >= 428.dp)
            val roomy = tablet && maxWidth >= 568.dp && maxHeight >= 500.dp
            val hidden = playerFace(appearance.hideArt, actions.lyrics, showLyrics) == PlayerFace.Hidden
            val handset = !tablet && wide && maxWidth >= 560.dp && maxHeight >= 244.dp
            // Only corner buttons can float beside the artwork. Device/origin labels still
            // own a real row. Neither the sleeping toolbar nor a wake tap reflows the panes.
            val floating = handset && !hidden && actions.devices == null
            val arrival = rememberPaneArrival(Triple(wide, roomy, handset), wide, active && !links.busy && !present)
            val sleevePane = arrival.pane(leading = true)
            val buttonPane = arrival.pane(leading = false)
            val shortWide = wide && !roomy && maxHeight < 400.dp
            val bottomPadding = when {
                !split && maxHeight >= 560.dp && maxHeight > maxWidth -> 64.dp
                maxHeight < 300.dp || shortWide -> 4.dp
                else -> 12.dp
            }
            val topPadding = if (maxHeight < 300.dp || shortWide) 0.dp else 4.dp
            val headerHeight = 48.dp
            Column(Modifier.align(Alignment.TopCenter).widthIn(max = when {
                wide && roomy -> 1000.dp
                wide -> 880.dp
                roomy -> 600.dp
                else -> 480.dp
            })
                .fillMaxSize().padding(top = if (floating) 0.dp else topPadding,
                    bottom = if (floating) 0.dp else bottomPadding),
                verticalArrangement = Arrangement.spacedBy(if (floating) -headerHeight else 0.dp)) {
                Box(Modifier.fillMaxWidth().then(links.header)) {
                    Box(Modifier.fillMaxWidth().then(chrome.header), contentAlignment = Alignment.Center) {
                        // Spotify keeps the device control alongside the lyrics toggle.
                        if (actions.devices != null) {
                            val inset = 48.dp + (if (onFocus != null) 56.dp else 0.dp) + (if (actions.lyrics) 56.dp else 0.dp)
                            val origin = if (state.standbyLabel==null) actions.origin?.invoke(track) else null
                            Column(Modifier.padding(start = if (actions.lyrics) 56.dp else inset, end = inset).fillMaxWidth(),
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
                            PlayerButton(WaveIcons.Down, "收起播放页", appearance.motion,
                                { if (present) queueOpen = false else close() }, background = quietFill)
                        }
                        Row(Modifier.align(Alignment.CenterEnd).then(links.transport).then(links.landing(1f, .40f)),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (actions.devices != null) {
                                PlayerButton(Icons.Default.Devices, "切换播放设备", appearance.motion, actions.devices,
                                    background = quietFill, foreground = accent)
                            }
                            if (actions.lyrics) {
                                PlayerButton(if (showLyrics) WaveIcons.Album else WaveIcons.Lyrics,
                                    if (showLyrics) (if(appearance.hideArt) "隐藏歌词" else "显示封面") else "显示歌词",
                                    appearance.motion, { showLyrics = !showLyrics },
                                    background = if (showLyrics) selectedFill else quietFill,
                                    foreground = if (showLyrics) accent else scheme.onBackground)
                            }
                            if (onFocus != null) PlayerButton(WaveIcons.Fullscreen, "进入专注页", appearance.motion, onFocus,
                                background = quietFill)
                        }
                    }
                    // The first tap wakes the row at its resting position, not offscreen.
                    if (chrome.hidden) SleepingHeaderShield()
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val fit = playerControlFit(maxWidth.value, maxHeight.value, wide, hidden)
                    if (wide && hidden) {
                        controls(Modifier.align(Alignment.Center).then(buttonPane), fit)
                    } else if (handset) {
                        // Centre the pair in the safe window, not in the space below the
                        // toolbar. Keep the first 48dp clear on the leading side, and
                        // keep the title/heart below the two trailing buttons.
                        val edge = 56.dp
                        val room = maxWidth - edge * 2 - 16.dp
                        val clearance = if (floating) headerHeight + 8.dp else 0.dp
                        val right = PlayerControlFit((room.value * .535f).coerceIn(266f, 376f),
                            (maxHeight - clearance).value, phoneWide = true)
                        val top = with(androidx.compose.ui.platform.LocalDensity.current) { clearance.roundToPx() }
                        val center = Alignment.Vertical { child, total -> maxOf(top, (total - child) / 2) }
                        Row(Modifier.fillMaxSize().padding(horizontal = edge),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            artwork(Modifier.weight(1f).fillMaxHeight().then(sleevePane))
                            controls(Modifier.align(center).then(buttonPane), right)
                        }
                    } else if (wide) {
                        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            artwork(Modifier.weight(1f).fillMaxHeight().then(sleevePane))
                            controls(buttonPane, fit)
                        }
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            artwork(Modifier.weight(1f).fillMaxWidth().then(sleevePane))
                            controls(buttonPane, fit)
                        }
                    }
                }
            }
        }
        if ((mixed != null || queue != null) && active && ownsQueue && present) {
            // The wide rail makes room for itself. On a small screen the same glass
            // panel floats above the player, without resizing the cover or transport.
            if (!split) Box(Modifier.matchParentSize().graphicsLayer { alpha = slide.value }
                // The blurred player already supplies the backdrop. Keep only one
                // rounded outline (the queue), without a second dark inset behind it.
                .then(if (frostPlayer) Modifier else Modifier.background(Color.Black.copy(alpha = .12f), waveShape(28.dp)))
                .clickable(interactionSource = null, indication = null) { queueOpen = false }
                .clearAndSetSemantics {})
            Box(Modifier.align(Alignment.CenterEnd).width(panel).fillMaxHeight()
                .padding(vertical = 12.dp).graphicsLayer {
                    translationX = (size.width + 24.dp.toPx()) * (1f - slide.value)
                    alpha = (slide.value * 2f).coerceIn(0f, 1f)
                }.testTag("queue-panel").pageInput(visible)
                // Blank space within the surface must not hit the dismiss scrim behind it.
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }) {
                CompositionLocalProvider(LocalInlineQueue provides true) {
                    visits.SaveableStateProvider("queue") {
                        if (mixed != null) UnifiedQueueSheet(mixed) { queueOpen = false }
                        else queue?.invoke { queueOpen = false }
                    }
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

@Composable private fun bufferedUntil(model: PlayerPort, id: String): Long =
    (model as? PlayerModel)?.playbackBuffer?.collectAsStateWithLifecycle()?.value
        ?.takeIf { it.track == id }?.untilMs ?: 0L

@Composable private fun PlayerTimeline(track: Track, state: Playing, model: PlayerPort, accent: Color,
                                     links: PlayerLinks, rail: Boolean = false, phoneWide: Boolean = false) = key(track.id, state.device?.id, state.capabilities.canSeek) {
    val position by model.position.collectAsStateWithLifecycle()
    val duration = state.duration.takeIf { it > 0 } ?: track.duration.coerceAtLeast(0)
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
    val startOfDrag = remember(preview != null) { pendingSeek?.target ?: position }
    // The old buffer end says nothing about availability at a just-requested seek target.
    val buffered = if (pendingSeek == null && preview == null) bufferedUntil(model, track.id) else 0L
    GlowSeekBar(displayedPosition, duration, state.playing && pendingSeek == null,
        seek = { pendingSeek = PendingScrub(it); model.seek(it) },
        accent = accent, onPreview = { preview = it }, buffering = state.buffering && pendingSeek == null, canSeek = state.capabilities.canSeek,
        modifier = links.timeline(track.id, rail).graphicsLayer().playerPullExclusion(), compact = rail, buffered = buffered)
    if (!rail) {
        val cache = trackCacheLabel(model, track)
        Box(Modifier.fillMaxWidth().then(links.landing(0f, .74f))) {
            TimelineLabels(track, displayedPosition / 1000L, duration, model.actions.album,
                cache, preview?.let { it - startOfDrag }, accent, phoneWide)
        }
    }
}

@Composable internal fun TimelineLabels(track: Track, second: Long, duration: Long, album:((Track)->Unit)?) {
    TimelineLabels(track, second, duration, album, null, null, MaterialTheme.colorScheme.primary)
}

@Composable private fun TimelineLabels(track: Track, second: Long, duration: Long, album: ((Track) -> Unit)?,
                                       cache: String?, delta: Long?, accent: Color, phoneWide: Boolean = false) {
    val timeColor = MaterialTheme.colorScheme.onBackground.copy(alpha = .74f)
    val clockSize = if (phoneWide) 12.sp else 11.sp
    val lift = animateFloatAsState(if (delta == null) 0f else 1f,
        LocalNightMotion.current.transition(150), label = "seek readout")
    // Measure the clocks first. The middle can use all remaining space for cache/album
    // without covering a long elapsed time when font scaling is enabled.
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(remember(second) { clock(second * 1000L) },
            fontSize = clockSize, color = if (delta == null) timeColor else accent, maxLines = 1,
            modifier = Modifier.graphicsLayer {
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, .5f)
                scaleX = 1f + .18f * lift.value
                scaleY = scaleX
                translationY = -2.dp.toPx() * lift.value
            })
        Box(Modifier.weight(1f).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
            // Keep the original centre measured (the QQ chip has a 48dp touch target).
            // Replacing it with a single time label would move the track under a held finger.
            Box(Modifier.fillMaxWidth().pageInput(delta == null)
                .graphicsLayer { alpha = 1f - lift.value }, contentAlignment = Alignment.Center) {
                if (track.sourceId.startsWith(QQ_PREFIX)) {
                    QqQualityChip(track)
                } else if (track.sourceId.startsWith("kugou:")) {
                    KgQualityChip(track)
                } else {
                    val label = listOfNotNull(cache, track.format.ifBlank { track.album }.takeIf { it.isNotBlank() })
                        .joinToString(" · ")
                    val link = album != null && track.format.isBlank() && track.album.isNotBlank()
                    if (label.isNotBlank()) Text(if (link) "$label  ›" else label,
                        fontSize = clockSize, color = timeColor, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = if (link) Modifier.waveClick("查看专辑") { album?.invoke(track) }
                            .padding(vertical = 5.dp) else Modifier)
                }
            }
            if (delta != null) {
                val seconds = delta / 1000L
                Text(remember(seconds) { (if (seconds < 0) "−" else "+") + clock(kotlin.math.abs(seconds) * 1000) },
                    color = accent, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, maxLines = 1,
                    modifier = Modifier.graphicsLayer { alpha = lift.value })
            }
        }
        Text(remember(duration / 1000) { clock(duration) }, fontSize = clockSize, color = timeColor, maxLines = 1)
    }
}
@Composable private fun PlayerLyrics(track: Track, appearance: Appearance, model: PlayerPort, accent: Color,
                                    canSeek: Boolean, reveal: androidx.compose.runtime.State<Float>?, active: Boolean) {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as? NightWaveApp
    val options = rememberLyricDisplay()
    val allowPrivate = options.includePrivate
    val crossPlatform = options.crossPlatform
    val preferTranslation = options.translation && crossPlatform
    var attempt by remember(track.id) { mutableIntStateOf(0) }
    val importRevision by lyricImportRevision.collectAsStateWithLifecycle()
    // Never present a stale lyric/translation while the new recording is resolving.
    val result by key(track.id, track.sourceId, track.remoteId, track.title, track.artist, track.album,
        track.duration, track.lyrics, track.path, track.size, track.modified, track.scan.takeIf { track.modified == 0L },
        importRevision, attempt, allowPrivate, crossPlatform, preferTranslation) {
        produceState<LyricResult?>(null) {
            value = try {
                if (app != null) app.lyricResolver.lookup(track, allowPrivate, crossPlatform,
                    preferTranslated = preferTranslation, localImport = app.savedLocalLyrics(track))
                else lyricContent(track.lyrics)
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (_: Exception) { LyricResult.Unavailable }
        }
    }
    ImportedLyrics22(track, result) { selected, importer ->
        ResolvedPlayerLyrics(track, selected, options, model, appearance, accent, canSeek, reveal, active, importer) { attempt++ }
    }
}

@Composable private fun ResolvedPlayerLyrics(
    track: Track, result: LyricResult?, options: LyricDisplay, model: PlayerPort, appearance: Appearance,
    accent: Color, canSeek: Boolean, reveal: State<Float>?, active: Boolean, importer: (@Composable () -> Unit)?, retry: () -> Unit
) {
    AiLyricLayer(track, result, options, active) { current ->
        val lines = (current as? LyricResult.Found)?.lines.orEmpty()
        if (lines.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                when (current) {
                    null -> Text(word(R.string.qq_lrc_load), fontSize = 17.sp)
                    LyricResult.None -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(word(R.string.lyric_none), fontSize = 17.sp, modifier = Modifier.testTag("lyrics-empty"))
                        importer?.invoke()
                    }
                    LyricResult.Unavailable -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(word(R.string.lyric_unavailable), fontSize = 16.sp)
                        WaveTextButton(retry) { Text(word(R.string.qq_retry)) }
                        importer?.invoke()
                    }
                    is LyricResult.Found -> StillLyricText(androidx.compose.ui.text.AnnotatedString(current.plain),
                        if (options.dense) options.denseSize else null)
                }
            }
            return@AiLyricLayer
        }

        val coarse by model.position.collectAsStateWithLifecycle()
        val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
        val local = model as? PlayerModel
        val fine = produceState<Long?>(null, owner, model, result, track.id) {
            if (local != null && hasLyricTimeline(lines)) {
                owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                    try {
                        while (true) {
                            val player = local.controller
                            value = if (player?.isPlaying == true && player.currentMediaItem?.mediaId == track.id)
                                player.currentPosition.coerceAtLeast(0L) else null
                            if (value == null) kotlinx.coroutines.delay(120L) else withFrameNanos { }
                        }
                    } finally { value = null }
                }
            }
        }
        key(track.id, result) {
            TideLyrics(lines, coarse, track.duration, appearance, accent, canSeek, reveal, fine) { model.seek(it) }
        }
    }
}

// A notice is not a one-row scrolling timeline. Keep long, untimed text readable
// without installing a browse gesture or a seek action on a short message.
@Composable private fun StillLyricText(text: androidx.compose.ui.text.AnnotatedString, denseSize: Int?) {
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
        var overflow by remember(text.text, denseSize, maxWidth, maxHeight, androidx.compose.ui.platform.LocalDensity.current) {
            mutableStateOf(false)
        }
        val scroll = if (overflow) Modifier.verticalScroll(rememberScrollState()) else Modifier
        Text(text, scroll, fontSize = (denseSize ?: 18).sp, lineHeight = if (denseSize == null) 30.sp else (denseSize * 1.35f).sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            onTextLayout = { if (it.didOverflowHeight) overflow = true })
    }
}

private fun transparentEdgeBlur(radius: Float): androidx.compose.ui.graphics.RenderEffect? =
    if (android.os.Build.VERSION.SDK_INT >= 31 && radius > .25f)
        androidx.compose.ui.graphics.BlurEffect(radius, radius, androidx.compose.ui.graphics.TileMode.Decal)
    else null

@Composable internal fun TideLyrics(lines: List<LyricLine>, position: Long, duration: Long,
    appearance: Appearance, accent: Color, canSeek: Boolean, seek: (Long) -> Unit) {
    TideLyrics(lines, position, duration, appearance, accent, canSeek, reveal = null, seek = seek)
}

@Composable internal fun TideLyrics(lines: List<LyricLine>, position: Long, duration: Long,
    appearance: Appearance, accent: Color, canSeek: Boolean, reveal: androidx.compose.runtime.State<Float>? = null,
    fine: State<Long?>? = null, seek: (Long) -> Unit) {
    val coarse = rememberUpdatedState(position)
    val lyricClock = remember(fine, appearance.lyricOffset) {
        { (fine?.value ?: coarse.value) + appearance.lyricOffset }
    }
    val timeline = remember(lines) { hasLyricTimeline(lines) }
    val active by remember(lines, lyricClock) { derivedStateOf { Lyrics.active(lines, lyricClock()) } }
    val timing = LocalNightMotion.current
    val textColor = MaterialTheme.colorScheme.onBackground
    val density = androidx.compose.ui.platform.LocalDensity.current
    val glowRadius = with(density) { 3.dp.toPx() }
    val tablet = LocalTablet.current
    val scroll = rememberLazyListState(initialFirstVisibleItemIndex = (active - if (tablet) 2 else 0).coerceAtLeast(0))
    val window = androidx.compose.ui.platform.LocalConfiguration.current
    val shortLandscape = !tablet && window.screenWidthDp > window.screenHeightDp
    // Read only from graphics layers. The list measures a wrapped row once, not on each focus frame.
    val cursor = remember(scroll) {
        derivedStateOf {
            val first = scroll.firstVisibleItemIndex
            val info = scroll.layoutInfo
            val height = info.visibleItemsInfo.firstOrNull { it.index == first }?.size ?: 0
            val inset = lyricCenterInset(height, info.viewportSize.height, info.beforeContentPadding)
            lyricScrollCursor(first, scroll.firstVisibleItemScrollOffset - inset, height - inset)
        }
    }
    val hasTranslation = remember(lines) { lines.any { it.translation.isNotBlank() } }
    val hasRomanization = remember(lines) { lines.any { it.romanization.isNotBlank() } }
    val options = rememberLyricDisplay()
    val translation = hasTranslation && options.translation
    val dense = options.dense
    val romanization = hasRomanization && (options.romanization ?: false)
    val dragging by scroll.interactionSource.collectIsDraggedAsState()
    var browsing by remember(timeline) { mutableStateOf(false) }
    LaunchedEffect(dragging, browsing, timeline) {
        if (!timeline) return@LaunchedEffect
        if (dragging) browsing = true
        else if (browsing) {
            // A fling can start after the drag has ended. Count idle time only while at rest.
            val moving = snapshotFlow { scroll.isScrollInProgress }
            do {
                moving.first { !it }
            } while (withTimeoutOrNull(3500L) { moving.first { it } } == true)
            browsing = false
        }
    }
    val motion = appearance.motion && timing.enabled
    val decorative = motion && timing.decorative && !appearance.lightMotion
    val manual = browsing || dragging
    // The first and last tablet rows can stay still while the singer moves to
    // the next line. Focus follows time, not the first visible list index.
    val tabletCursor = if (tablet && decorative) animateFloatAsState(active.coerceAtLeast(0).toFloat(),
        timing.transition(NightMotion.FAST), label = "tablet lyric focus") else null
    val showResume = timeline && browsing && !dragging
    // Share one small, static GPU effect across visible rows. Light/low-RAM devices
    // and pre-Android 12 keep the existing alpha treatment without software blur.
    val soften = timeline && appearance.lyricNeighborBlur && !timing.light && !appearance.lightMotion
    val neighborBlur = remember(soften, density) {
        if (soften) transparentEdgeBlur(with(density) { .38.dp.toPx().coerceAtMost(1.25f) }) else null
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(vertical = 8.dp)) {
            if (!timeline) {
                val rows = remember(lines) { lines.filter { it.text.isNotBlank() } }
                val fallback = if (rows.isEmpty()) word(R.string.lyric_none) else ""
                val text = remember(rows, translation, romanization, fallback) {
                    androidx.compose.ui.text.buildAnnotatedString {
                        append(fallback)
                        rows.forEachIndexed { i, row ->
                            if (i > 0) append('\n')
                            append(row.text)
                            if (romanization && row.romanization.isNotBlank()) append("\n" + row.romanization)
                            if (translation && row.translation.isNotBlank()) append("\n" + row.translation)
                        }
                    }
                }
                StillLyricText(text, if (dense) options.denseSize else null)
                return@BoxWithConstraints
            }
            val compact = shortLandscape || maxHeight < 245.dp || maxWidth < 300.dp
            val spacious = tablet && maxWidth >= 420.dp && maxHeight >= 360.dp
            val metrics = if (dense) remember(compact, spacious, options.denseSize) {
                DenseMetrics(compact, spacious, options.denseSize)
            } else null
            val alignment = if (tablet) androidx.compose.ui.text.style.TextAlign.Center else LocalTextStyle.current.textAlign
            // Stable metrics across the focus transition: only the existing layer scales.
            val lyricStyle = LocalTextStyle.current.copy(
                fontSize = metrics?.size?.sp ?: when { compact -> 18.sp; spacious -> 24.sp; else -> 22.sp },
                lineHeight = metrics?.line?.sp ?: when { compact -> 24.sp; spacious -> 33.sp; else -> 30.sp },
                fontWeight = FontWeight.SemiBold, textAlign = alignment)
            val translationStyle = LocalTextStyle.current.copy(
                fontSize = metrics?.translation?.sp ?: if (compact) 14.sp else 16.sp,
                lineHeight = metrics?.translatedLine?.sp ?: if (compact) 20.sp else 22.sp,
                fontWeight = FontWeight.Normal, textAlign = alignment)
            val layerGap = if (dense) 1.dp else if (compact) 2.dp else 3.dp
            val side = lyricSideRows(maxHeight.value)
            // A landscape phone has room for more than three short cues. Keep the
            // complete pane scrollable and let translations/wrapping grow each row.
            val slot = if (metrics != null) minOf(maxHeight, metrics.scaled(densePitch(compact, translation, romanization)).dp)
                else if (shortLandscape) minOf(48.dp, maxHeight)
                else if (side == 0) maxHeight
                else if (tablet) minOf((maxHeight - 40.dp) / (side * 2 + 1), 124.dp)
                else minOf(maxHeight / (side * 2 + 1), 104.dp)
            val fadeLimit = if (side == 0) 8.dp else minOf(slot / 2, 44.dp)
            // Spend spare space on the fades before touching the neighbouring text.
            // Keep the row pitch and the singing position unchanged on both form factors.
            val viewport = if (shortLandscape || dense) maxHeight
                else minOf(maxHeight, slot * (side * 2 + 1) + fadeLimit * 2)
            val tabletGroup = tablet && side > 0 && !dense
            val top = if (tabletGroup) minOf(20.dp, slot * .23f) else (viewport - slot) / 2
            val bottom = if (tabletGroup || dense) top else if (side == 0 && !shortLandscape) 0.dp else top + slot
            LaunchedEffect(lines, active, translation, romanization, manual, motion, decorative,
                shortLandscape, tabletGroup, metrics?.size, slot, viewport, maxWidth, density, appearance.lyricProgress) {
                if (manual) return@LaunchedEffect
                val target = active.coerceAtLeast(0)
                fun deltaToCue(): Int? {
                    val info = scroll.layoutInfo
                    val cue = info.visibleItemsInfo.firstOrNull { it.index == target } ?: return null
                    // A wrapped verse or a translation can exceed one slot in portrait too.
                    if (tabletGroup) return tabletCueShift22(cue.offset, cue.size,
                        info.viewportSize.height, info.beforeContentPadding, scroll.canScrollBackward, scroll.canScrollForward)
                    return cue.offset + lyricCenterInset(cue.size, info.viewportSize.height, info.beforeContentPadding)
                }
                // A distant seek must first bring the row into measurement.
                val delta = deltaToCue() ?: run {
                    if (decorative) scroll.animateScrollToItem(target) else scroll.scrollToItem(target)
                    deltaToCue() ?: return@LaunchedEffect
                }
                if (delta != 0) {
                    if (motion) scroll.animateScrollBy(delta.toFloat(),
                        if (decorative) spring(dampingRatio = .93f, stiffness = 156f) else timing.transition(NightMotion.FAST))
                    else scroll.scroll { scrollBy(delta.toFloat()) }
                }
            }
            val footer = if (showResume) minOf(48.dp, maxHeight) else 0.dp
            val trim = (footer - (maxHeight - viewport) / 2).coerceAtLeast(0.dp)
            LazyColumn(state = scroll, modifier = Modifier.fillMaxWidth().height(viewport).align(Alignment.Center)
                .padding(bottom = trim).lyricEdgeFade(fadeLimit),
                verticalArrangement = if (tabletGroup) Arrangement.Center else Arrangement.Top,
                contentPadding = PaddingValues(top = top, bottom = bottom)) {
                items(lines.size, key = { it }) { index ->
                    val line = lines[index]
                    val current = index == active
                    val at = lyricCuePosition(line.time, appearance.lyricOffset, duration)
                    val tap = if (canSeek) Modifier.waveClick {
                        browsing = false
                        seek(at)
                    } else Modifier
                    Column(Modifier.fillMaxWidth().heightIn(min = slot).then(tap)
                        .padding(vertical = if (dense) 3.dp else if (shortLandscape) 4.dp else 8.dp, horizontal = if (shortLandscape) 12.dp else 6.dp)
                        .graphicsLayer {
                            val normal = lyricFocusFrame(index, active,
                                if (decorative && !manual) tabletCursor?.value ?: cursor.value else active.toFloat(),
                                if (decorative) reveal?.value ?: 1f else 1f, decorative, manual)
                            val frame = if (dense) normal.denseFocus(index, active, manual) else normal
                            compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                            renderEffect = if (shouldBlurLyric(index, active, manual, neighborBlur != null))
                                neighborBlur else null
                            transformOrigin = if (tablet) androidx.compose.ui.graphics.TransformOrigin.Center
                                else androidx.compose.ui.graphics.TransformOrigin(0f, .5f)
                            scaleX = frame.scale
                            scaleY = frame.scale
                            translationX = if (tablet) 0f else frame.xDp.dp.toPx()
                            translationY = frame.yDp.dp.toPx()
                            alpha = frame.alpha
                        },
                        horizontalAlignment = if (tablet) Alignment.CenterHorizontally else Alignment.Start,
                        verticalArrangement = Arrangement.Center) {
                        val end = lines.getOrNull(index + 1)?.time ?: duration
                        val sweep = current && !manual
                        SungText(line.text.ifBlank { "♪" },
                            lyricStyle.copy(fontWeight = if (dense && !current) FontWeight.Normal else FontWeight.SemiBold,
                                shadow = if (appearance.lyricGlow && sweep)
                                androidx.compose.ui.graphics.Shadow(accent.copy(alpha = .26f), blurRadius = glowRadius)
                                else null),
                            textColor, accent, sweep, line, end, lyricClock)
                        if (romanization && line.romanization.isNotBlank()) {
                            Spacer(Modifier.height(layerGap))
                            Text(line.romanization, fontSize = metrics?.romanization?.sp ?: if (compact) 12.sp else 13.sp,
                                lineHeight = metrics?.romanizedLine?.sp ?: 18.sp, textAlign = alignment,
                                color = textColor.copy(alpha = .74f))
                        }
                        if (translation && line.translation.isNotBlank()) {
                            // A translation is a separate sentence, not a word-for-word alignment.
                            Spacer(Modifier.height(layerGap))
                            SungText(line.translation, translationStyle,
                                textColor.copy(alpha = .86f), accent, sweep, line, end, lyricClock, translated = true)
                        }
                        if (appearance.lyricProgress) {
                            Spacer(Modifier.height(5.dp))
                            Canvas(Modifier.width(72.dp).height(2.dp)) {
                                if (current) {
                                    val fraction = lyricFill(line, end, lyricClock())
                                    val start = Offset(0f, center.y)
                                    drawLine(textColor.copy(alpha = .15f), start,
                                        Offset(size.width, center.y), size.height, StrokeCap.Round)
                                    if (fraction > 0f) drawLine(accent, start,
                                        Offset(size.width * fraction, center.y), size.height, StrokeCap.Round)
                                }
                            }
                        }
                    }
                }
            }
            if (showResume) ResumeLyrics(Modifier.align(Alignment.BottomCenter).height(footer)) { browsing = false }
        }
    }
}

// LazyColumn reports offsets relative to its leading padding. Preserve that
// padding at the bounds; a short group is centered by Arrangement.Center.
internal fun tabletCueShift22(offset: Int, height: Int, viewport: Int, padding: Int,
                              canGoBack: Boolean, canGoForward: Boolean): Int {
    val shift = offset + padding - ((viewport - height) / 2).coerceAtLeast(padding)
    return if ((shift < 0 && !canGoBack) || (shift > 0 && !canGoForward)) 0 else shift
}

@Composable private fun ResumeLyrics(modifier: Modifier, onClick: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onBackground.copy(alpha = .9f)
    Row(modifier.heightIn(min = 48.dp).waveClick(onClick = onClick).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Icon(WaveIcons.Lyrics, contentDescription = null, modifier = Modifier.size(16.dp), tint = ink)
        Text(if (language().current == Language.ZH) "回到当前歌词" else "Now singing",
            color = ink, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
