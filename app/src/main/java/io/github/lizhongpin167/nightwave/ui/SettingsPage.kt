@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.R
import android.os.Build
import kotlin.math.roundToInt
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lizhongpin167.nightwave.cloud.cloud
import io.github.lizhongpin167.nightwave.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

@Composable internal fun PreferenceGroup(title:String?,content:@Composable ColumnScope.()->Unit) {
    if (title != null) Text(displayLabel(title),Modifier.padding(start=14.dp,top=20.dp,bottom=8.dp),fontSize=14.sp,color=MaterialTheme.colorScheme.onBackground.copy(alpha=.6f),fontWeight=FontWeight.Medium)
    GlassGroup(22.dp, MaterialTheme.colorScheme.surface, PaddingValues(horizontal=16.dp,vertical=10.dp), content)
}
@Composable internal fun PreferenceSlider(
    value: Float, onValueChange: (Float) -> Unit, onValueChangeFinished: () -> Unit,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f, steps: Int = 0,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val touch = LocalTouch.current
    val source = remember { MutableInteractionSource() }
    val dragging by source.collectIsDraggedAsState()
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (dragging || pressed) 1.12f else 1f,
        LocalNightMotion.current.transition(130), label = "slider lens")
    Slider(value, { next ->
        if (sliderMark(value, valueRange, steps) != sliderMark(next, valueRange, steps)) {
            touch.play(TouchCue.Scrub)
        }
        onValueChange(next)
    }, modifier = modifier, valueRange = valueRange, steps = steps,
        onValueChangeFinished = onValueChangeFinished,
        interactionSource = source,
        thumb = {
            Canvas(Modifier.size(26.dp)) {
                val r = 10.dp.toPx() * scale
                drawCircle(colors.primary.copy(alpha = .22f), r * 1.28f)
                drawCircle(colors.surface.copy(alpha = 1f), r)
                drawCircle(Brush.verticalGradient(listOf(lerp(colors.primary, Color.White, .38f),
                    colors.primary)), r - 1.5.dp.toPx())
                drawCircle(Color.White.copy(alpha = .90f), r * .28f)
            }
        },
        track = {
            Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                val fraction = ((value - valueRange.start) / (valueRange.endInclusive - valueRange.start)).coerceIn(0f, 1f)
                val start = Offset(if (rtl) size.width else 0f, center.y)
                val end = Offset(if (rtl) 0f else size.width, center.y)
                drawLine(colors.onSurface.copy(alpha = .16f), start, end, size.height, StrokeCap.Round)
                if (fraction > 0f && size.width > 0f) {
                    val head = Offset(start.x + (end.x - start.x) * fraction, center.y)
                    val fill = Brush.linearGradient(listOf(colors.primary.copy(alpha = .68f),
                        lerp(colors.primary, Color.White, .22f)), start, head)
                    drawLine(fill, start, head, size.height, StrokeCap.Round)
                }
                if (steps in 1..24) for (i in 1..steps) {
                    val t = i.toFloat() / (steps + 1)
                    drawCircle((if (t <= fraction) colors.onPrimary else colors.onSurface).copy(alpha = .45f),
                        1.dp.toPx(), Offset(start.x + (end.x - start.x) * t, center.y))
                }
            }
        })
}

@Composable internal fun BackgroundSlider(label: String, saved: Float, pixels: Boolean = false, save: (Float) -> Unit) {
    var value by remember(saved) { mutableFloatStateOf(saved) }
    fun mark(v: Float) = if (pixels) v.toInt() else (v * 100).toInt()
    val suffix = if (pixels) " px" else "%"
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(displayLabel(label), Modifier.weight(1f))
        Text("${mark(value)}$suffix", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
    }
    PreferenceSlider(value, { value = it }, { save(value) }, if (pixels) 0f..24f else 0f..1f, if (pixels) 23 else 0)
}

@Composable internal fun Option(name:String,checked:Boolean,feedbackSwitch:Boolean=false,change:(Boolean)->Unit) {
    // Re-enabling feedback should tick even though LocalTouch still holds the old state.
    val touch = if (feedbackSwitch && !checked) rememberTouchFeedback(true) else LocalTouch.current
    val miuix = LocalMiuix.current
    val source = if (miuix) remember { MutableInteractionSource() } else null
    // Match waveClick: dim on press without tinting the entire row on pointer hover.
    val feedback = if (source != null) {
        val pressed by source.collectIsPressedAsState()
        val focused by source.collectIsFocusedAsState()
        Modifier.graphicsLayer { alpha = if (pressed) .72f else 1f }
            .then(if (focused) Modifier.border(1.dp, MaterialTheme.colorScheme.primary, waveShape(12.dp)) else Modifier)
    } else Modifier
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).then(feedback)
        .toggleable(checked, interactionSource = source, indication = if (miuix) null else LocalIndication.current,
            role = Role.Switch, onValueChange = {
                if (!feedbackSwitch || it) touch.play(if (feedbackSwitch) TouchCue.Tap else TouchCue.Tick)
                change(it)
            }), verticalAlignment = Alignment.CenterVertically) {
        Text(displayLabel(name), Modifier.weight(1f))
        Switch(checked, onCheckedChange = null, colors = waveSwitchColors())
    }
}

@Composable private fun Band(name:String,n:Int,range:IntRange = -9..9,unit:String="dB",save:(Int)->Unit){
    var value by remember(n){mutableFloatStateOf(n.toFloat())}
    Text("${displayLabel(name)}  ${Math.round(value)} ${displayLabel(unit)}")
    PreferenceSlider(value,{value=it},{save(Math.round(value))},range.first.toFloat()..range.last.toFloat(),range.last-range.first-1)
}

@Composable private fun ChoiceRail(
    selected: Int, labels: List<String>, appearance: Appearance, change: (Int) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val shape = CircleShape
    val glass = !LocalMiuix.current && appearance.liquidNavigation
    val pos = animateFloatAsState(selected.coerceIn(labels.indices).toFloat(),
        LocalNightMotion.current.transition(310), label="rail")
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical=6.dp)
        .then(if(glass) Modifier.glassPanel(shape,scheme.surface)
            else Modifier.background(scheme.onSurface.copy(alpha=.075f),shape)).padding(3.dp)) {
        val cell = maxWidth / labels.size
        val density=androidx.compose.ui.platform.LocalDensity.current
        val short = cell.value / density.fontScale < 106
        Box(Modifier.matchParentSize()) {
            Box(Modifier.offset { androidx.compose.ui.unit.IntOffset((cell.toPx()*pos.value).roundToInt(),0) }
                .width(cell).fillMaxHeight()
                .then(if (glass) Modifier.dockLens(shape, 1f, 0f)
                    else Modifier.clip(shape).background(scheme.primary)))
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup()) {
            labels.forEachIndexed { i,raw ->
                val active=i==selected
                val (anchor,apply)=themeAction(appearance){ change(i) }
                val label=if(short && raw=="流彩玻璃" && language().current==Language.EN) "Prism" else displayLabel(raw)
                Box(anchor.weight(1f).fillMaxHeight().heightIn(min=46.dp).clip(shape)
                    .selectable(active,role=Role.Tab){ if(!active) apply() }
                    .padding(horizontal=5.dp,vertical=8.dp),contentAlignment=Alignment.Center) {
                    Text(displayLabel(label),color=if(active && !glass) scheme.onPrimary else scheme.onSurface,
                        textAlign=androidx.compose.ui.text.style.TextAlign.Center,
                        fontSize=if(short)13.sp else 14.sp,lineHeight=17.sp,
                        fontWeight=if(active) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
    }
}

/** First launch and Settings preview the same palettes, with the same accent as the app. */
@Composable private fun ThemePreviews(
    appearance: Appearance, cover: Color?, choices: List<Pair<String, String>>, save: (Appearance) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        choices.forEach { (id, name) ->
            val selected = appearance.theme == id
            val sample = appearance.copy(theme = id)
            val colors = remember(sample, cover) { previewColors(sample, cover) }
            val (anchor, apply) = themeAction(appearance) { save(sample) }
            val ring = if (selected) scheme.primary else scheme.onSurface.copy(alpha = .10f)
            val shortName = if (id == "flow" && language().current == Language.EN) "Prism" else displayLabel(name)
            Column(anchor.weight(1f).clip(waveShape(16.dp))
                .selectable(selected, role = Role.RadioButton) { if (!selected) apply() },
                horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.widthIn(max = 84.dp).fillMaxWidth().height(68.dp)
                    .border(if (selected) 2.dp else 1.dp, ring, waveShape(15.dp)).padding(4.dp)
                    .clip(waveShape(11.dp)).background(colors.background)) {
                    if (sample.flowGlass) Box(Modifier.matchParentSize().background(Brush.linearGradient(
                        listOf(colors.primary.copy(alpha = .55f), colors.surface, Color(0xff155a66)))))
                    Column(Modifier.align(Alignment.Center).fillMaxWidth().padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        repeat(2) { index ->
                            Row(Modifier.fillMaxWidth().background(colors.surface.copy(alpha = .88f), waveShape(4.dp))
                                .padding(horizontal = 5.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(6.dp).background(colors.primary, CircleShape))
                                Box(Modifier.padding(start = 5.dp).fillMaxWidth(if (index == 1) .55f else .80f)
                                    .height(2.dp).background(colors.onSurface.copy(alpha = .32f), CircleShape))
                            }
                        }
                        Row(Modifier.fillMaxWidth().background(colors.surface, CircleShape).padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly) {
                            waveDestinations.forEachIndexed { tab, item ->
                                DockIcon(item, Modifier.size(9.dp),
                                    if (tab == 1) colors.primary else colors.onSurface.copy(alpha = .8f))
                            }
                        }
                    }
                }
                Text(shortName, Modifier.padding(top = 5.dp), fontSize = 13.sp, lineHeight = 17.sp,
                    maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    color = if (selected) scheme.primary else scheme.onSurface,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

@Composable internal fun AppearanceChoices(appearance: Appearance, cover: Color?, save: (Appearance) -> Unit, previews: Boolean = false) {
    val automatic = remember(appearance, cover) { previewColors(appearance.copy(accentIndex = -1), cover).primary }
    Text(word(R.string.style),fontWeight=FontWeight.Medium)
    ChoiceRail(if(appearance.uiStyle=="miuix")1 else 0,listOf("液态玻璃","Miuix"),appearance) {
        save(appearance.withStyle(if(it==1)"miuix" else "glass"))
    }
    Text(word(R.string.theme),Modifier.padding(top=8.dp),fontWeight=FontWeight.Medium)
    val themes = if (appearance.uiStyle == "miuix")
        listOf("mono_dark" to "纯黑", "mono_light" to "柔白")
    else listOf("flow" to "流彩玻璃", "mono_dark" to "纯黑", "mono_light" to "柔白")
    if (previews) ThemePreviews(appearance, cover, themes, save)
    else ChoiceRail(themes.indexOfFirst { it.first==appearance.theme },themes.map { it.second },appearance) {
        save(appearance.copy(theme=themes[it].first))
    }
    Text(word(R.string.accent),Modifier.padding(top=8.dp))
    Row(Modifier.fillMaxWidth().padding(vertical=6.dp),horizontalArrangement=Arrangement.SpaceBetween) {
        for(i in 0..accents.size) {
            val (anchor,applyColor)=themeAction(appearance){save(appearance.copy(accentIndex=i-1))}
            Box(anchor.weight(1f).height(48.dp).semantics { selected = i - 1 == appearance.accentIndex }.waveClick { applyColor() },contentAlignment=Alignment.Center) {
                Box(Modifier.size(36.dp)
                .then(if(i-1==appearance.accentIndex) Modifier.border(2.dp,MaterialTheme.colorScheme.primary,CircleShape) else Modifier)
                .padding(4.dp).clip(CircleShape).background(accents.getOrNull(i-1) ?: automatic),
                contentAlignment=Alignment.Center) {
                if(i==0) {
                    val onAuto = if(automatic.luminance()>.18f) Color.Black else Color.White
                    Icon(Icons.Default.AutoAwesome, word(R.string.auto), Modifier.size(18.dp), tint=onAuto)
                }
                else { val tone=displayLabel(listOf("蓝","青","紫","绿","橙","粉")[i-1]); Box(Modifier.fillMaxSize().semantics{contentDescription=tone}) }
                }
            }
        }
    }
}

@Composable internal fun MotionChoices(appearance: Appearance, save: (Appearance) -> Unit) {
    Option("界面与背景动效", appearance.motion) { save(appearance.copy(motion = it)) }
    if (appearance.motion) Option(word(R.string.tide_light), appearance.lightMotion) {
        save(appearance.copy(lightMotion = it))
    }
    Option("触感反馈", appearance.touchFeedback, feedbackSwitch=true) { save(appearance.copy(touchFeedback = it)) }
    if (Build.VERSION.SDK_INT >= 34) {
        var confirm by remember { mutableStateOf(false) }
        if(confirm) VoyageDialog({ confirm=false },
            title={Text(word(R.string.predict_ask))},
            text={Text(word(R.string.predict_tip))},
            confirmButton={ WaveTextButton({ confirm=false; save(appearance.copy(predictiveBack=true)) }){Text(word(R.string.enable))} },
            dismissButton={ WaveTextButton({ confirm=false }){Text(word(R.string.cancel))} })
        Option("预测性返回", appearance.predictiveBack) { if(it) confirm=true else save(appearance.copy(predictiveBack=false)) }
    }
}

@Composable internal fun AppearancePanel(appearance: Appearance, cover: Color?, save: (Appearance) -> Unit) {
    val timing = LocalNightMotion.current
    var navigationBlur by remember(appearance.navigationBlur) { mutableFloatStateOf(appearance.navigationBlur) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=12.dp)) {
        PreferenceGroup("外观") {
            AppearanceChoices(appearance, cover, save, previews = true)
            MotionChoices(appearance, save)
            val rail = LocalActiveRail.current != Rail.Bottom
            Option(word(if (rail) R.string.float_rail else R.string.float_nav), appearance.floatingNavigation) { save(appearance.copy(floatingNavigation = it)) }
            if (appearance.uiStyle == "glass") {
                Option(word(if (rail) R.string.glass_rail else R.string.glass_nav), appearance.liquidNavigation) { save(appearance.copy(liquidNavigation = it)) }
            }
            AnimatedVisibility(
                visible = appearance.uiStyle == "glass" && appearance.liquidNavigation && Build.VERSION.SDK_INT >= 31,
                enter = expandVertically(timing.transition(260)) + fadeIn(timing.transition(260)),
                exit = shrinkVertically(timing.transition(260)) + fadeOut(timing.transition(260))
            ) {
                Column {
                    Text(word(if (rail) R.string.rail_blur else R.string.dock_blur) + "  ${navigationBlur.roundToInt()} dp")
                    val masks = LocalDockMasks.current
                    DisposableEffect(masks, appearance.navigationBlur) {
                        onDispose { masks?.previewDp = null }
                    }
                    PreferenceSlider(value = navigationBlur, onValueChange = {
                        navigationBlur = it.roundToInt().toFloat()
                        masks?.previewDp = navigationBlur
                    },
                        onValueChangeFinished = { save(appearance.copy(navigationBlur = navigationBlur)) },
                        valueRange = 0f..32f)
                }
            }
        }
        DisplayFontPanel(appearance.fonts)
        PreferenceGroup("播放进度条") {
            Option("跟随封面颜色", appearance.coverSeekColor) { save(appearance.copy(coverSeekColor = it)) }
        }
        if (appearance.uiStyle == "glass" && appearance.theme == "flow") {
            PreferenceGroup("主界面背景") {
                BackgroundSlider("封面背景模糊", appearance.homeBlur, pixels=true) { save(appearance.copy(homeBlur=it)) }
                Text(word(R.string.background_shared), fontSize=12.sp,
                    color=MaterialTheme.colorScheme.onBackground.copy(alpha=.55f))
            }
        }
        PreferenceGroup("播放背景") {
            Option("隐藏专辑封面",appearance.hideArt){save(appearance.copy(hideArt=it))}
            BackgroundSlider("背景不透明度", appearance.artOpacity) { save(appearance.copy(artOpacity=it)) }
            BackgroundSlider("背景模糊", appearance.blur, pixels=true) { save(appearance.copy(blur=it)) }
            Spacer(Modifier.height(12.dp))
            BackgroundSlider("背景亮度", appearance.brightness) { save(appearance.copy(brightness=it)) }
        }
        Spacer(Modifier.height(LocalLibraryBottomPadding.current))
    }
}

@Composable internal fun PlaybackEffects(appearance: Appearance, showTitle: Boolean = true, save: (Appearance) -> Unit) {
    PreferenceGroup(if (showTitle) "播放衔接与音效" else null) {
        Option("预加载下一首", appearance.preload) { save(appearance.copy(preload = it)) }
        Option("交叉淡化", appearance.fadeSeconds > 0) { save(appearance.enableFade(it)) }
        if (appearance.fadeSeconds > 0) {
            Band("淡化时长", appearance.fadeSeconds, 1..8, "秒") { save(appearance.copy(fadeSeconds = it)) }
        }
        Option("音量均衡", appearance.level) { save(appearance.copy(level = it)) }
        TenBandEqualizer(appearance, save)
    }
}

@Composable internal fun ObservePlaybackCache(model: PlayerModel, suspended: Boolean = false,
                                             onResult: (Long) -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val emit by rememberUpdatedState(onResult)
    LaunchedEffect(model, lifecycle, suspended) {
        if (suspended) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val used = withContext(Dispatchers.IO) {
                    runCatching { model.app.playbackCacheBytes() }.getOrDefault(-1L)
                }
                emit(used)
                kotlinx.coroutines.delay(2000)
            }
        }
    }
}

@Composable internal fun playbackCacheText(used: Long?) = when {
    used == null -> word(R.string.cache_reading)
    used < 0L -> word(R.string.cache_unavailable)
    used in 1L..52428L -> word(R.string.cache_small)
    else -> language().res.getString(R.string.cache_usage, used / 1048576.0)
}

@Composable private fun PlaybackCacheUsage(model: PlayerModel) {
    val scope = rememberCoroutineScope()
    var bytes by remember(model) { mutableStateOf<Long?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var status by remember { mutableIntStateOf(0) }
    // Suspend the poll during a clear so an old read cannot replace the result.
    ObservePlaybackCache(model, clearing) {
        bytes = it
        if (it != 0L && status == R.string.cache_cleared) status = 0
        if (it == 0L && status == R.string.cache_remaining) status = R.string.cache_cleared
    }
    val used = bytes
    Text(playbackCacheText(used), fontSize = 12.sp)
    Text(word(R.string.cache_tip), fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onBackground.copy(alpha = .65f))
    WaveTextButton(enabled = !clearing && used != null && used > 0L, onClick = {
        if (clearing) return@WaveTextButton
        clearing = true
        status = 0
        scope.launch {
            try {
                val remaining = withContext(Dispatchers.IO) { model.app.clearPlaybackCache() }
                bytes = remaining
                status = if (remaining == 0L) R.string.cache_cleared else R.string.cache_remaining
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                status = R.string.cache_failed
            } finally {
                clearing = false
            }
        }
    }) { Text(word(if (clearing) R.string.cache_clearing else R.string.cache_clear_now)) }
    if (status != 0) Text(word(status), fontSize = 12.sp)
}

@Composable internal fun SettingsPage(appearance: Appearance, model: PlayerModel, section: String, cover: Color?) {
    if (section == "外观与动效") {
        AppearancePanel(appearance, cover) { model.saveAppearance(appearance, it) }
        return
    }
    if (section == "歌词显示") {
        LyricSettingsPage(appearance, model) { model.saveAppearance(appearance, it) }
        return
    }
    val downloads = section == CACHE_DOWNLOAD_ROUTE || section == "播放与下载"
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=12.dp)) {
        if(section=="音质" || section=="音乐插件") CloudSettings(model.app.cloud)
        if(downloads || section=="播放缓存") {
            PreferenceGroup("播放缓存") {
                var cacheMenu by remember { mutableStateOf(false) }
                val cacheOff = word(R.string.cache_off)
                fun cacheSizeLabel(size: Int) = when {
                    size == 0 -> cacheOff
                    size >= 1024 -> "${size / 1024} GB"
                    else -> "$size MB"
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(word(R.string.cache_size), Modifier.weight(1f))
                    Box {
                        WaveTextButton(onClick = { cacheMenu = true }) { Text(cacheSizeLabel(appearance.audioCacheMb)); MenuArrow(cacheMenu) }
                        WaveMenu(expanded = cacheMenu, onDismissRequest = { cacheMenu = false }) {
                            playbackCacheSizes.forEach { size ->
                                MenuChoice(text = { Text(cacheSizeLabel(size)) }, onClick = {
                                    model.saveAppearance(appearance, appearance.copy(audioCacheMb = size))
                                    cacheMenu = false
                                }, checked = size == appearance.audioCacheMb)
                            }
                        }
                    }
                }
                if (appearance.audioCacheMb > 0) PlaybackCacheUsage(model)
            }
            if (downloads) PreferenceGroup(word(R.string.download_preferences)) {
                SidecarSwitch()
                Option("仅 Wi-Fi 下载", appearance.wifiOnly) { model.saveAppearance(appearance, appearance.copy(wifiOnly = it)) }
            }
        }
        Spacer(Modifier.height(24.dp + LocalLibraryBottomPadding.current))
    }
}

@Composable internal fun LyricSettingsPage(appearance: Appearance, model: PlayerModel? = null, save: (Appearance) -> Unit) {
    var offset by remember(appearance.lyricOffset) { mutableFloatStateOf(appearance.lyricOffset.toFloat()) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=12.dp)) {
        PreferenceGroup("歌词") {
            val layers = rememberLyricDisplay()
            Option(word(R.string.lyric_show_translation), layers.translation, change = layers::showTranslation)
            Option(word(R.string.lyric_dense), layers.dense, change = layers::denseLyrics)
            if (layers.dense) {
                val window = androidx.compose.ui.platform.LocalConfiguration.current
                val compact = !LocalTablet.current && window.screenWidthDp > window.screenHeightDp
                val initial = DenseMetrics(compact, LocalTablet.current, layers.denseSize).size
                var size by remember(initial) { mutableIntStateOf(initial) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(word(R.string.lyric_dense_size), Modifier.weight(1f))
                    Text("$size sp")
                }
                PreferenceSlider(size.toFloat(), { size = it.roundToInt() }, { layers.setDenseFont(size) },
                    valueRange = denseSizeRange.first.toFloat()..denseSizeRange.last.toFloat(),
                    steps = denseSizeRange.last - denseSizeRange.first - 1)
            }
            Option(word(R.string.lyric_romanization), layers.romanization ?: false, change = layers::showRomanization)
            Option("歌词发光", appearance.lyricGlow) { save(appearance.copy(lyricGlow = it)) }
            Option(word(R.string.lyric_neighbor_blur), appearance.lyricNeighborBlur) {
                save(appearance.copy(lyricNeighborBlur = it))
            }
            Option("歌词进度条", appearance.lyricProgress) { save(appearance.copy(lyricProgress = it)) }
            Text(displayLabel("歌词偏移  ${offset.toInt()/1000f} 秒"))
            PreferenceSlider(value=offset,onValueChange={offset=(it/100).toInt()*100f},onValueChangeFinished={save(appearance.copy(lyricOffset=offset.toInt()))},valueRange=-5000f..5000f,steps=99)
            Rule()
            Option(word(R.string.lyric_fallback), layers.crossPlatform, change = layers::searchPlatforms)
            Text(word(R.string.lyric_fallback_hint), fontSize = 13.sp, lineHeight = 19.sp)
            if (layers.crossPlatform) {
                Option(word(R.string.lyric_private), layers.includePrivate, change = layers::searchPrivate)
                Text(word(R.string.lyric_private_hint), fontSize = 13.sp, lineHeight = 19.sp)
            }
        }
        if (model != null) ImportedLyricSettings(model)
        AiLyricsPreferences()
        Spacer(Modifier.height(24.dp + LocalLibraryBottomPadding.current))
    }
}
