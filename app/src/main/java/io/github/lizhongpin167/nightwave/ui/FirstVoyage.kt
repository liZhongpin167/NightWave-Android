package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.provider.MusicSource

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.res.painterResource
import io.github.lizhongpin167.nightwave.provider.qq.QqLibrary
import io.github.lizhongpin167.nightwave.provider.qq.QqStep
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.core.view.WindowCompat
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.SourceKind
import kotlinx.coroutines.launch
import java.io.IOException


// Keep the guide above the real destination during the handoff. Do not rebuild
// an existing player when a replay ends, or run a launch animation on every resume.
@Composable internal fun VoyageLayer(
    visible: Boolean, original: Appearance, replaySource: MusicSource? = null,
    close: () -> Unit = {}, spotifyStatus: String? = null, finish: ((FirstStop, String) -> Unit)? = null
) {
    val presence = remember { MutableTransitionState(visible) }
    presence.targetState = visible
    if (!presence.currentState && !visible) return
    var animateExit by remember { mutableStateOf(original.motion) }
    // Reuse the edge-to-edge activity. Floating dialogs can start below the cutout,
    // leaving the previous screen visible behind the status bar.
    if (replaySource != null) {
        val window = LocalActivity.current?.window
        DisposableEffect(window) {
            val bars = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
            val status = bars?.isAppearanceLightStatusBars
            val navigation = bars?.isAppearanceLightNavigationBars
            onDispose {
                if (status != null) bars.isAppearanceLightStatusBars = status
                if (navigation != null) bars.isAppearanceLightNavigationBars = navigation
            }
        }
    }
    AnimatedVisibility(
        visibleState = presence, enter = EnterTransition.None,
        exit = if (animateExit) fadeOut(tween(520, 60)) +
            scaleOut(tween(580, easing=FastOutSlowInEasing), targetScale=1.085f)
        else ExitTransition.None
    ) {
        FirstVoyage(original, replaySource, spotifyStatus, close, finish) { animateExit=it }
        if (!visible) {
            BackHandler {}
            Box(Modifier.fillMaxSize().clickable(interactionSource=null, indication=null) {})
        }
    }
}

private enum class Stage(val title: String) {
    Welcome("夜航"), Language("语言"), Letter("来信"), Source("从哪里开始听？"), Access("怎样接入？"), Servers("选择服务器"), Account("连接账号"),
    Style("选一个您喜欢的界面风格"), Feel("试试指尖的节奏"), Profile("怎么称呼您？")
}

internal enum class FirstStop(val source: MusicSource, val title: String, val detail: String, val cover: Int, val server: SourceKind? = null) {
    DEVICE(MusicSource.LOCAL, "本机音乐", "扫描设备中的音乐文件", R.drawable.nw_device),
    SERVER(MusicSource.LOCAL, "连接服务器", "访问您的私人音乐库", R.drawable.nw_server),
    FN(SourceKind.FNMUSIC), NW(SourceKind.NIGHTWAVE),
    NAV(SourceKind.NAVIDROME), SUB(SourceKind.SUBSONIC),
    DAV(SourceKind.WEBDAV), SMB(SourceKind.SMB), SSH(SourceKind.SFTP), FTP(SourceKind.FTP), FTPS(SourceKind.FTPS),
    SPOTIFY(MusicSource.SPOTIFY), QQ(MusicSource.QQ), KUGOU(MusicSource.KUGOU);

    constructor(kind: SourceKind) : this(MusicSource.LOCAL, kind.label, "", kind.icon, kind)
    constructor(source: MusicSource) : this(source, source.title, source.detail, source.cover)
    val mode get() = source.mode

    companion object {
        fun choices(mode: ListeningMode) = entries.filter { it.mode == mode && it.server == null && it.source.selectable }
        fun defaultFor(mode: ListeningMode) = choices(mode).first()
    }
}

// Replay persists explicit language and haptic changes. All other edits stay in the draft.
@Composable private fun FirstVoyage(
    original: Appearance, current: MusicSource?, spotifyStatus: String?, close: () -> Unit,
    finish: ((FirstStop, String) -> Unit)?,
    exitMotion: (Boolean) -> Unit
) {
    val preview = current != null
    var step by rememberSaveable { mutableStateOf(Stage.Welcome) }
    var mode by rememberSaveable { mutableStateOf(current?.mode ?: ListeningMode.LOCAL) }
    var selection by rememberSaveable { mutableStateOf(FirstStop.choices(mode).firstOrNull { it.source == current } ?: FirstStop.defaultFor(mode)) }
    val stop = selection.takeIf { it.source.selectable } ?: FirstStop.defaultFor(mode)
    var style by rememberSaveable { mutableStateOf(original.uiStyle) }
    var palette by rememberSaveable { mutableStateOf(original.theme) }
    var accent by rememberSaveable { mutableIntStateOf(original.accentIndex) }
    var motion by rememberSaveable { mutableStateOf(original.motion) }
    var touch by rememberSaveable { mutableStateOf(original.touchFeedback) }
    var predictive by rememberSaveable { mutableStateOf(original.predictiveBack) }
    var nick by rememberSaveable { mutableStateOf("") }
    val draft = original.copy(uiStyle=style,theme=palette,accentIndex=accent,motion=motion,
        touchFeedback=touch,predictiveBack=predictive)
    val app = LocalContext.current.applicationContext as NightWaveApp
    val hapticError = displayLabel("触感设置保存失败")
    val prefs = app.preferences
    val change: (Appearance) -> Unit = {
        if (preview && it.touchFeedback != touch) {
            val enabled = it.touchFeedback
            // Finish even if the guide is immediately dismissed; serialize successive taps on Main.
            app.scope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
                try { prefs.setTouchFeedback(enabled) }
                catch (_: IOException) {
                    touch = !enabled
                    android.widget.Toast.makeText(app,hapticError,android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
        style=it.uiStyle; palette=it.theme; accent=it.accentIndex
        motion=it.motion; touch=it.touchFeedback; predictive=it.predictiveBack
    }
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    fun done() {
        if (saving) return
        focus.clearFocus()
        exitMotion(motion)
        if (preview) { close(); return }
        saving=true
        scope.launch {
            try {
                prefs.saveChanges(original, draft)
                finish?.invoke(stop,nick.trim())
            } catch (_: IOException) {
                failed=true
            } finally { saving=false }
        }
    }

    // The opening sky ends at style selection. Thereafter use exactly the chosen
    // surface (including plain MIUIX black/white), not a tinted sky over every theme.
    val scene = if (step < Stage.Style) draft.copy(theme="flow",uiStyle="glass") else draft
    NightWaveTheme(scene,"") { _,_,_ ->
        val scheme = MaterialTheme.colorScheme
        val glow = if (LocalFlowGlass.current) lerp(scheme.primary,Color(0xff9edfff),.4f) else scheme.primary
        val parent = when {
            step == Stage.Account -> Stage.Access
            step == Stage.Style -> when {
                stop.mode == ListeningMode.ONLINE -> Stage.Account
                stop.server != null -> Stage.Servers
                else -> Stage.Access
            }
            else -> Stage.entries[(step.ordinal-1).coerceAtLeast(0)]
        }
        val back = {
            focus.clearFocus()
            if (step == Stage.Welcome) close() else step=parent
        }
        val welcomeBack = dismissBack(preview && step == Stage.Welcome, close) {
            // The real destination has already been revealed by the edge swipe.
            exitMotion(false)
            close()
        }
        var edge by remember { mutableFloatStateOf(0f) }
        val pages = backTransition(step,parent,!saving,back) { edge = it }
        LaunchedEffect(pages.currentState, pages.targetState) {
            if (pages.currentState == pages.targetState) edge = 0f
        }
        val sliding = edge != 0f && pages.currentState != pages.targetState && motion
        val travelMs = LocalNightMotion.current.duration(NightMotion.PAGE)
        Box(Modifier.fillMaxSize().then(welcomeBack).touchLight(motion,glow)) {
            // Hit-test the whole backdrop, including when motion is disabled.
            val backdrop = Modifier.matchParentSize().pointerInput(Unit) { kotlinx.coroutines.awaitCancellation() }
            if (LocalFlowGlass.current) NightSky(backdrop, scheme.primary)
            else Spacer(backdrop.background(scheme.background))
            pages.AnimatedContent(Modifier.safeDrawingPadding().fillMaxSize(),transitionSpec={
                if (edge != 0f && motion) return@AnimatedContent predictivePagePop(edge, travelMs)
                val sign = if (targetState>initialState) 1 else -1
                if (!motion) return@AnimatedContent EnterTransition.None togetherWith ExitTransition.None
                val enter = fadeIn(tween(260,80)) + slideInHorizontally(tween(380)) { sign*it/9 }
                val exit = fadeOut(tween(145)) + slideOutHorizontally(tween(300)) { -sign*it/10 }
                (enter togetherWith exit).using(null)
            }) { shown ->
                val slide = if (sliding) {
                    val hidden = transition.animateFloat({ tween(travelMs, easing = LinearEasing) }, label = "intro back") {
                        if (it == EnterExitState.Visible) 0f else 1f
                    }
                    Modifier.predictivePageDepth(shown == pages.targetState, edge) { hidden.value }
                } else Modifier
                Box(Modifier.fillMaxSize().then(slide).pageInput(!sliding && step == shown)) {
                if (shown==Stage.Welcome) {
                    WelcomeSky(preview,glow,motion,{ if(step==shown) step=Stage.Language },close)
                } else if (shown==Stage.Language) {
                    ChooseLanguage(motion,glow,back) { if(step==shown) step=Stage.Letter }
                } else if (shown==Stage.Letter) {
                    VoyageLetter(glow,motion,back) { if(step==shown) step=Stage.Source }
                } else if (shown==Stage.Account) {
                    val previous = { if (step == shown) back() }
                    val advance = {
                        if (step == shown) {
                            focus.clearFocus()
                            step = Stage.Style
                        }
                    }
                    if (stop == FirstStop.SPOTIFY) {
                        Column(Modifier.fillMaxSize().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                            VoyageHeader(Stage.Account, true, previous)
                            io.github.lizhongpin167.nightwave.orbit.SpotifyVoyage(preview, advance)
                        }
                    } else if (stop == FirstStop.KUGOU) {
                        Column(Modifier.fillMaxSize()) {
                            VoyageHeader(Stage.Account, true, previous)
                            io.github.lizhongpin167.nightwave.provider.kugou.KugouWelcome(preview, advance)
                        }
                    } else QqVoyage(preview, glow, previous, advance)
                } else if (shown==Stage.Servers) {
                    ServerPortal(null, null, preview, { kind ->
                        if (shown == step) {
                            selection=FirstStop.entries.first { it.server == kind }
                            step=Stage.Style
                        }
                    }, activePage = shown == step && !saving) { choose ->
                        VoyageStep(shown,"",mode,stop,"",glow,back,{}) {
                            ServerChoices(stop.server,glow,choose=choose)
                        }
                    }
                } else {
                    val next = {
                        if (shown==step && !saving) {
                            when (shown) {
                                Stage.Profile -> done()
                                Stage.Access -> step=if (stop.mode == ListeningMode.ONLINE) Stage.Account else Stage.Style
                                else -> step=Stage.entries[shown.ordinal+1]
                            }
                        }
                    }
                    val prompt = when {
                        saving -> "正在保存…"
                        shown!=Stage.Profile -> "继续"
                        preview -> "返回夜航"
                        else -> "完成设置，进入 NightWave"
                    }
                    VoyageStep(shown,prompt,mode,stop,nick.trim(),glow,back,next,
                        styleSample = if (shown == Stage.Style) draft else null) {
                        when (shown) {
                            Stage.Source -> Column(Modifier.selectableGroup(),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                                ListeningChoices(mode,glow,motion,drillDown=true) {
                                    if (shown==step) {
                                        if (it!=mode) selection=FirstStop.defaultFor(it)
                                        mode=it
                                        step=Stage.Access
                                    }
                                }
                            }
                            Stage.Access -> Column(Modifier.selectableGroup(),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                                FirstStop.choices(mode).forEach { item ->
                                    val detail = when (item) {
                                        FirstStop.SPOTIFY -> spotifyStatus ?: item.detail
                                        FirstStop.QQ -> word(R.string.qq_voyage_methods)
                                        FirstStop.KUGOU -> word(R.string.kg_intro)
                                        else -> item.detail
                                    }
                                    val local = mode == ListeningMode.LOCAL
                                    val server = item == FirstStop.SERVER
                                    ListeningCard(item.title, detail, item.cover, stop == item || server && stop.server != null,
                                        glow, motion, drillDown = local, compact = !local) {
                                        if (shown == step) {
                                            if (server) step=Stage.Servers
                                            else {
                                                selection=item
                                                if (local) step=Stage.Style
                                            }
                                        }
                                    }
                                }
                            }
                            Stage.Servers, Stage.Account -> Unit
                            Stage.Style -> Column(Modifier.fillMaxWidth()) {
                                AppearanceChoices(draft, null, change, previews = true)
                            }
                            Stage.Feel -> GlassGroup(26.dp,scheme.surface,PaddingValues(horizontal=20.dp,vertical=10.dp)) {
                                MotionChoices(draft,change)
                                if (preview) Text(word(R.string.preview_hint),
                                    color=scheme.onBackground.copy(alpha=.76f),fontSize=13.sp,
                                    modifier=Modifier.padding(vertical=6.dp))
                            }
                            Stage.Profile -> {
                                OutlinedTextField(nick,{if(it.length<=24) nick=it},Modifier.fillMaxWidth(),
                                    singleLine=true,label={Text(word(R.string.nickname_hint))},shape=RoundedCornerShape(20.dp))
                                if (failed) Text(word(R.string.save_error),color=scheme.error)
                            }
                            Stage.Welcome, Stage.Language, Stage.Letter -> Unit
                        }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun WelcomeSky(preview:Boolean, glow:Color, motion:Boolean, start:()->Unit, closePreview:()->Unit) {
    val rise = remember { Animatable(if (motion) 0f else 1f) }
    val title = remember { Animatable(if (motion) 0f else 1f) }
    val light = remember { Animatable(if (motion) 0f else .72f) }
    LaunchedEffect(motion) {
        if (motion) {
            launch { rise.animateTo(1f,tween(1550,120,easing=FastOutSlowInEasing)) }
            launch { title.animateTo(1f,tween(720,970,easing=LinearOutSlowInEasing)) }
            // Two passes, then rest. Tapping the mark replays the light without resetting the guide.
            light.animateTo(1f,tween(2350,easing=LinearEasing))
            light.animateTo(.27f,tween(3400,easing=FastOutSlowInEasing))
        } else { rise.snapTo(1f); title.snapTo(1f); light.snapTo(.72f) }
    }
    val scope = rememberCoroutineScope()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = maxHeight
        val short = height < 490.dp
        val mark = if (short) 104.dp else (height*.34f).coerceIn(146.dp,260.dp)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min=height)
            .padding(vertical=if(short)0.dp else 12.dp),horizontalAlignment=Alignment.CenterHorizontally) {
            if (preview) WaveIconButton(closePreview, Modifier.align(Alignment.Start).padding(start = 18.dp)) {
                VoyageArrow(Icons.AutoMirrored.Outlined.ArrowBack, backwards=true, description=word(R.string.return_nw), tint=Color(0xffcad9f8))
            }
            Spacer(Modifier.weight(.78f))
            SeaMark(rise.asState(),light.asState(),glow,Modifier.fillMaxWidth().height(mark)
                .then(if (motion) Modifier.waveClick(word(R.string.replay_light)) {
                    scope.launch { light.snapTo(0f); light.animateTo(1f,tween(2100,easing=LinearEasing)) }
                } else Modifier))
            Column(Modifier.graphicsLayer {
                alpha=title.value; translationY=18.dp.toPx()*(1-title.value)
            },horizontalAlignment=Alignment.CenterHorizontally) {
                Text("NightWave",fontSize=if(short) 32.sp else 46.sp,letterSpacing=1.sp,
                    fontWeight=FontWeight.Bold,color=Color.White)
                if(language().current==Language.ZH) Text("夜 航",fontSize=if(short)18.sp else 21.sp,lineHeight=28.sp,fontWeight=FontWeight.SemiBold,letterSpacing=4.sp,color=glow,
                    modifier=Modifier.padding(top=4.dp))
                Text(word(R.string.welcome_line),fontSize=if (short) 14.sp else 17.sp,
                    lineHeight=25.sp,color=Color(0xffd0daf1),textAlign=TextAlign.Center,
                    modifier=Modifier.padding(top=if(short)8.dp else 22.dp))
            }
            Spacer(Modifier.weight(1.12f))
            Box(Modifier.padding(horizontal=30.dp,vertical=16.dp)
                .widthIn(max=328.dp).fillMaxWidth().graphicsLayer {
                    alpha=.4f+.6f*title.value
                    translationY=(1-title.value)*10.dp.toPx()
                }) {
                SailButton(word(R.string.welcome_start),light.asState(),glow,start)
            }
        }
    }
}

@Composable private fun SailButton(text:String, light:State<Float>, glow:Color, action:()->Unit) {
    NightButton(action, Modifier.fillMaxWidth().heightIn(min=56.dp), light=light, accent=glow) {
        Text(text,fontSize=17.sp,fontWeight=FontWeight.Bold,textAlign=TextAlign.Center)
        VoyageArrow(Icons.AutoMirrored.Outlined.ArrowForward, Modifier.padding(start=12.dp).size(20.dp))
    }
}

@Composable private fun VoyageHeader(step: Stage, online: Boolean, back: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth().padding(horizontal=14.dp).heightIn(min=56.dp),contentAlignment=Alignment.Center) {
        WaveIconButton(back,Modifier.align(Alignment.CenterStart)) {
            VoyageArrow(Icons.AutoMirrored.Outlined.ArrowBack, backwards=true, description=word(R.string.previous))
        }
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            val progress = step.ordinal - 1 - (if (step >= Stage.Servers) 1 else 0) -
                (if (step > Stage.Account && !online) 1 else 0)
            repeat(Stage.entries.lastIndex - if (online) 2 else 3) { i ->
                Spacer(Modifier.size(20.dp,4.dp).background(
                    if (i<progress) scheme.primary else scheme.onBackground.copy(alpha=.22f),CircleShape))
            }
        }
    }
}

// Share the activity-scoped account with the destination. A replay is read-only:
// never open, reset or cancel the real login session underneath the guide.
@Composable private fun QqVoyage(preview: Boolean, glow: Color, back: () -> Unit, next: () -> Unit) {
    val vm = if (preview) null else androidx.lifecycle.viewmodel.compose.viewModel<QqLibrary>()
    val activity = LocalActivity.current
    if (vm != null) DisposableEffect(vm) {
        vm.enter()
        onDispose { if (activity?.isChangingConfigurations != true) vm.cancelCode() }
    }
    val state = vm?.screen?.collectAsStateWithLifecycle()?.value
    val connected = state?.step == QqStep.LIBRARY
    val active = when (state?.step) {
        QqStep.PHONE, QqStep.REQUESTING, QqStep.WAITING, QqStep.SCANNED -> true
        else -> false
    }
    Column(Modifier.fillMaxSize().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        VoyageHeader(Stage.Account, true) { if (active) vm?.cancelCode() else back() }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            if (vm != null && state != null && !connected) {
                CompositionLocalProvider(LocalPageWidth provides maxWidth.value.toInt()) {
                    QqWelcome(state, vm, PaddingValues(0.dp), null)
                }
            } else {
                Column(Modifier.widthIn(max = 430.dp).verticalScroll(rememberScrollState()).padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Image(painterResource(R.drawable.qq_wave), null, Modifier.size(88.dp))
                    Text(word(if (preview) R.string.qq_connect else R.string.qq_connected),
                        fontSize = 25.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Text(word(R.string.qq_intro_long), textAlign = TextAlign.Center)
                    if (preview) Text(word(R.string.qq_voyage_preview), textAlign = TextAlign.Center,
                        color = LocalContentColor.current.copy(alpha = .76f))
                }
            }
        }
        if (preview || connected) {
            Box(Modifier.widthIn(max = 460.dp).padding(18.dp)) {
                SailButton(word(R.string.action_continue), remember { mutableFloatStateOf(.7f) }, glow, next)
            }
        } else if (!active) {
            WaveTextButton(next, Modifier.padding(vertical = 8.dp)) { Text(word(R.string.qq_voyage_later)) }
        }
    }
}

/** The very same controls as the app dock. Changing its tab only affects this preview. */
@Composable private fun GuideDock(appearance: Appearance) {
    var selected by rememberSaveable { mutableIntStateOf(1) }
    val timing = LocalNightMotion.current
    val floating = animateFloatAsState(if (appearance.floatingNavigation) 1f else 0f,
        timing.transition(260), label = "sample floating")
    val glass = animateFloatAsState(if (!LocalMiuix.current && appearance.liquidNavigation) 1f else 0f,
        timing.transition(260), label = "sample glass")
    Box(Modifier.widthIn(max = 440.dp).fillMaxWidth().consumeWindowInsets(WindowInsets.navigationBars)) {
        NightNavigation(selected, selected.toFloat(), { selected = it }, appearance, floating, glass)
    }
}

@Composable private fun VoyageStep(step:Stage, prompt:String, mode:ListeningMode, stop:FirstStop,
    nickname:String, glow:Color, back:()->Unit, next:()->Unit,
    styleSample: Appearance? = null,
    controls:@Composable ColumnScope.()->Unit) {
    val scheme=MaterialTheme.colorScheme
    val motion=LocalNightMotion.current.enabled
    val passage=remember { Animatable(if (motion) .04f else .7f) }
    // One local simulated timeline, never the player or its playback clock.
    val duration = 180_000L
    var pos by rememberSaveable { mutableLongStateOf(duration * 39 / 100) }
    val scrub=remember { mutableStateOf<Long?>(null) }
    val light=remember(step) { derivedStateOf { if(step==Stage.Feel) progressFraction(scrub.value ?: pos, duration) else passage.value } }
    LaunchedEffect(step, motion, mode, stop) {
        val horizon = when(step) {
            Stage.Source -> if (mode==ListeningMode.ONLINE) .76f else .24f
            Stage.Access -> if(stop==FirstStop.DEVICE) .29f else .67f
            Stage.Style -> .68f
            Stage.Feel -> .41f
            else -> .74f
        }
        if (motion) passage.animateTo(horizon,tween(1450,easing=LinearOutSlowInEasing))
        else passage.snapTo(horizon)
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        VoyageHeader(step, stop.mode == ListeningMode.ONLINE, back)
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f),contentAlignment=Alignment.Center) {
            val wide = maxWidth >= 744.dp && maxHeight >= 258.dp
            val height = maxHeight
            val hero: @Composable () -> Unit = {
                val greeting = if(step==Stage.Profile) welcomeTitle(nickname) else "NightWave"
                val legend = when(step) {
                    Stage.Source -> "音乐可以来自不同的地方"
                    Stage.Servers -> "连接您的私人音乐库"
                    Stage.Access -> stop.title
                    Stage.Feel -> "拖动进度条，看光点跟着指尖走"
                    else -> "首页问候预览"
                }
                Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally) {
                    val bandHeight = if(wide) (height*.4f).coerceIn(88.dp,215.dp) else (height*.21f).coerceIn(70.dp,144.dp)
                    if (styleSample == null || (wide && height >= 420.dp) || (!wide && height >= 720.dp)) {
                        SeaMark(remember { mutableFloatStateOf(1f) },light,glow,
                            Modifier.fillMaxWidth().height(if (styleSample != null && !wide) 82.dp else bandHeight),
                            trackLight=step==Stage.Feel)
                    }
                    if (styleSample != null) GuideDock(styleSample)
                    else if(wide || step==Stage.Profile) Text(greeting,Modifier.padding(horizontal=18.dp),
                        fontWeight=FontWeight.Bold,fontSize=if(wide) 32.sp else 24.sp,
                        lineHeight=if(wide) 40.sp else 32.sp, textAlign=TextAlign.Center,
                        maxLines=2,overflow=TextOverflow.Ellipsis)
                    if(styleSample == null && (wide || step==Stage.Feel || step==Stage.Profile)) Text(displayLabel(legend),Modifier.padding(top=8.dp),
                        fontSize=14.sp,color=scheme.onBackground.copy(alpha=.78f))
                    if (step==Stage.Feel) {
                        GlowSeekBar(pos,duration,false,{ pos=it },LocalSeekAccent.current ?: glow,
                            Modifier.widthIn(max=340.dp).padding(horizontal=26.dp),
                            onPreview={scrub.value=it})
                    }
                }
            }
            val compact = step==Stage.Servers || wide && height < 440.dp
            val form: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier.widthIn(max=476.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(vertical=if(compact) 4.dp else 14.dp),horizontalAlignment=if(wide)Alignment.Start else Alignment.CenterHorizontally) {
                    if(!wide && step!=Stage.Servers) hero()
                    Column(Modifier.padding(horizontal=22.dp,vertical=if(compact) 6.dp else 16.dp),
                        verticalArrangement=Arrangement.spacedBy(if(compact) 12.dp else 18.dp)) {
                        val heading = when {
                            step!=Stage.Access -> step.title
                            mode==ListeningMode.ONLINE -> "用哪个平台听歌？"
                            else -> "音乐存在哪里？"
                        }
                        Text(displayLabel(heading),fontSize=26.sp,lineHeight=34.sp,fontWeight=FontWeight.Bold)
                        controls()
                        if(step!=Stage.Source && step!=Stage.Servers && !(step==Stage.Access && mode==ListeningMode.LOCAL)) SailButton(displayLabel(prompt),light,glow,next)
                    }
                }
            }
            if (wide) {
                Row(Modifier.widthIn(max=1090.dp).fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(28.dp)) {
                    Box(Modifier.weight(if(step==Stage.Servers) .69f else if(compact) .94f else 1.16f),contentAlignment=Alignment.Center) { hero() }
                    form(Modifier.weight(1f))
                }
            } else form(Modifier)
        }
    }
}


@Composable internal fun VoyageArrow(
    icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current, backwards: Boolean = false, description: String? = null
) {
    // Only guide the next step. Back, statistics and navigation arrows stay still.
    val nudge = if (!backwards && LocalNightMotion.current.decorative) {
        rememberInfiniteTransition(label = "sail").animateFloat(0f, 1f,
            infiniteRepeatable(keyframes {
                durationMillis = 2050
                0f at 0 using FastOutSlowInEasing
                1f at 410 using FastOutSlowInEasing
                0f at 900
                0f at 2050
            }), label = "next")
    } else null
    val direction = if (androidx.compose.ui.platform.LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    Icon(icon, description, modifier.graphicsLayer {
        translationX = (nudge?.value ?: 0f) * 4.dp.toPx() * direction
    }, tint = tint)
}
