@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
package io.github.lizhongpin167.nightwave.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.*
import kotlinx.coroutines.delay

internal val LocalOnboarding = staticCompositionLocalOf { false }
private val LocalSourceActive = compositionLocalOf { true }
private val LocalSourceLayer = staticCompositionLocalOf<SourceLayer?> { null }
internal val LocalServerPreview = compositionLocalOf { false }
internal val LocalIconFlight = staticCompositionLocalOf<@Composable (SourceKind,Modifier)->Modifier> { { _,m -> m } }

@Composable internal fun ServerPortal(
    editing: Source?, initial: SourceKind?, replay: Boolean, complete: (SourceKind)->Unit,
    guided:Boolean=true, owner:PlayerModel?=null, activePage:Boolean=true,
    menu: @Composable ((SourceKind)->Unit)->Unit
) {
    var selection by rememberSaveable { mutableStateOf(editing?.let { SourceKind.valueOf(it.kind) } ?: initial) }
    val timing = LocalNightMotion.current
    val motion = timing.enabled
    val interactive = LocalSourceActive.current && activePage
    var edge by remember { mutableFloatStateOf(0f) }
    // Editing has no intermediate picker. It falls through to the source layer.
    val pages = backTransition(selection, null, interactive && editing == null, { selection = null }) { edge = it }
    LaunchedEffect(pages.currentState, pages.targetState) {
        if (pages.currentState == pages.targetState) edge = 0f
    }
    val preview = edge != 0f && pages.currentState != pages.targetState && motion
    val duration = timing.duration(NightMotion.PAGE)
    SharedTransitionLayout(Modifier.fillMaxSize()) {
        pages.AnimatedContent(Modifier.fillMaxSize(), transitionSpec={
            if (edge != 0f && motion && targetState == null) return@AnimatedContent predictivePagePop(edge, duration)
            if (!motion) EnterTransition.None togetherWith ExitTransition.None
            else (fadeIn(tween(520,260)) togetherWith fadeOut(tween(350,110))).using(null)
        }) { current ->
            val page = this
            // Both pages stay composed during the shared-icon flight. Only the destination
            // may handle back, or commit a delayed choice after a fast return.
            val active by rememberUpdatedState(interactive && selection == current)
            val depth = if (preview) {
                val hidden = transition.animateFloat({ tween(duration, easing = LinearEasing) }, label = "server back") {
                    if (it == EnterExitState.Visible) 0f else 1f
                }
                Modifier.predictivePageDepth(current == null, edge) { hidden.value }
            } else Modifier
            CompositionLocalProvider(LocalSourceActive provides active, LocalOnboarding provides guided,
                LocalServerPreview provides (preview || LocalServerPreview.current), LocalIconFlight provides { kind, mod ->
                if (!motion || preview) mod else mod.sharedElement(rememberSharedContentState("service-"+kind.name),page,
                    boundsTransform={_,_->tween(850,110,easing=FastOutSlowInEasing)})
            }) {
                Box(Modifier.fillMaxSize().then(depth).pageInput(active && !preview)) {
                    if (current == null) menu { if (active && selection == null) selection = it }
                    else LoginForm(owner ?: viewModel(), editing, current, replay, {
                        if (active) {
                            if (editing == null) selection = null else complete(current)
                        }
                    }, { if (active) complete(current) })
                }
            }
        }
    }
}

// Keep the server picker alive until its own exit finishes. The inner icon
// flight only animates the picker -> sign-in hop, not the enclosing screen.
@Composable internal fun rememberSourceLayer(open: Boolean): SourceLayer {
    val timing = LocalNightMotion.current
    val state = remember { MutableTransitionState(open) }
    state.targetState = open
    val transition = rememberTransition(state, label = "source form")
    val reveal = transition.animateFloat({ timing.transition(NightMotion.PAGE) }, label = "source travel") {
        if (it) 1f else 0f
    }
    return remember(state, reveal) { SourceLayer(state, reveal) }
}

internal class SourceLayer(
    private val state: MutableTransitionState<Boolean>, private val reveal: State<Float>
) {
    private val back = Animatable(0f)
    private var edge by mutableFloatStateOf(1f)
    private val preview by derivedStateOf { back.value > 0f }
    val present get() = state.targetState || (back.value < 1f && (state.currentState || !state.isIdle))

    // Management is already mounted. It needs only the parallax and shade,
    // not a second instance of the page or a second back-stack entry.
    fun backdrop(): Modifier = if (!present || !preview) Modifier else Modifier
        .drawWithContent {
            drawContent()
            drawRect(Color.Black, alpha = predictiveParentShade(1f - back.value))
        }.graphicsLayer {
            val hidden = 1f - back.value
            translationX = size.width * (predictiveParentCompensation(edge, hidden) - edge * hidden)
        }

    @Composable fun HandleBack(close: () -> Unit) {
        val timing = LocalNightMotion.current
        val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == LayoutDirection.Rtl
        NightBackHandler(state.targetState, { progress, sign ->
            edge = sign
            back.snapTo(progress)
        }, {
            back.animateTo(0f, timing.transition(NightMotion.GLASS_OUT))
        }, {
            back.animateTo(1f, timing.travel(NightMotion.FAST))
        }, fallback = {
            if (!preview) edge = if (rtl) -1f else 1f
            back.animateTo(1f, timing.travel(NightMotion.PAGE))
        }, onBack = close)
    }

    @Composable fun Display(content: @Composable () -> Unit) {
        LaunchedEffect(state.targetState, LocalPredictiveBack.current, LocalNightMotion.current.enabled) {
            if (state.targetState) back.snapTo(0f)
        }
        if (!present) return
        val direction = if (androidx.compose.ui.platform.LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
        val open = state.targetState
        Box(Modifier.fillMaxSize().pointerInput(Unit) { kotlinx.coroutines.awaitCancellation() }) {
            Box(Modifier.fillMaxSize().graphicsLayer {
                translationX = size.width * (if (preview) edge * back.value else direction * (1f - reveal.value))
            }.pageDepth(false, direction) { if (preview) 0f else 1f - reveal.value }.pageInput(open && !preview)) {
                CompositionLocalProvider(LocalSourceActive provides open, LocalSourceLayer provides this@SourceLayer,
                    LocalServerPreview provides preview) { content() }
            }
            BackHandler(!open) { /* Don't pop management behind the departing sheet. */ }
        }
    }
}

@Composable internal fun SourceForm(model:PlayerModel,editing:Source?,initial:SourceKind?=null,close:()->Unit) {
    // Same edge-to-edge host as FirstVoyage. A floating 720x1600 dialog can
    // receive only 1424 px between the cutout and navigation bar.
    val scheme=MaterialTheme.colorScheme
    val layer = LocalSourceLayer.current
    if (layer != null) layer.HandleBack(close) else BackHandler(onBack = close)
    Box(Modifier.fillMaxSize().background(scheme.background)
        .pointerInput(Unit) { kotlinx.coroutines.awaitCancellation() }) {
        NightSky(Modifier.matchParentSize(),scheme.primary,scheme.background.luminance()>.5f)
        Box(Modifier.safeDrawingPadding()) {
            ServerPortal(editing,initial,false,{close()},guided=false,owner=model) { choose ->
                Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally) {
                    Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),horizontalArrangement=Arrangement.SpaceBetween) {
                        WaveIconButton(close) {
                            VoyageArrow(Icons.AutoMirrored.Outlined.ArrowBack,backwards=true,description=displayLabel("返回"))
                        }
                    }
                    Column(Modifier.widthIn(max=670.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(22.dp),
                        verticalArrangement=Arrangement.spacedBy(16.dp)) {
                        Text(word(R.string.pick_server),fontWeight=FontWeight.Bold,fontSize=26.sp)
                        ServerChoices(null,scheme.primary,choose=choose)
                    }
                }
            }
        }
    }
}

private val SourceKind.halo get()=when(this) {
    SourceKind.FNMUSIC -> Color(0xffff5278)
    SourceKind.SUBSONIC,SourceKind.SFTP -> Color(0xff42dfd6)
    SourceKind.FTP -> Color(0xffffae70)
    SourceKind.WEBDAV -> Color(0xff55cafa)
    else -> Color(0xff9295ff)
}

@Composable private fun FlightBadge(kind:SourceKind, size:Dp, busy:Boolean, done:Boolean, clearance:Dp) {
    val motion=LocalNightMotion.current.enabled
    val cue=remember { Animatable(if(motion)0f else 1f) }
    val pulse=remember { Animatable(0f) }
    val spin=remember { Animatable(0f) }
    LaunchedEffect(motion) { if(motion) cue.animateTo(1f,tween(1520,easing=LinearEasing)) else cue.snapTo(1f) }
    LaunchedEffect(motion,busy) {
        if(!motion) return@LaunchedEffect
        while(true) {
            val start=spin.value % 360f
            spin.snapTo(start)
            spin.animateTo(start+360f,tween(if(busy) 2600 else 16500,easing=LinearEasing))
        }
    }
    LaunchedEffect(done,motion) { if(done && motion) pulse.animateTo(1f,tween(650)) else pulse.snapTo(if(done)1f else 0f) }
    val halo=kind.halo
    Box(Modifier.size(size).drawBehind {
        val p=cue.value
        val r=this.size.width
        // Keep the transparent rim inside the scroll viewport, including with the IME open.
        val radius=minOf(r*1.05f, r*.5f+clearance.toPx())
        drawCircle(Brush.radialGradient(listOf(halo.copy(alpha=.46f*p),halo.copy(alpha=.24f*p),halo.copy(alpha=0f)),
            center,radius),radius)
        if(done) drawCircle(halo.copy(alpha=1-pulse.value),r*.48f+(radius-r*.48f)*pulse.value,style=androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
    },contentAlignment=Alignment.Center) {
        Box(LocalIconFlight.current(kind,Modifier.fillMaxSize()).clip(RoundedCornerShape(29))
            .background(Color(0xff101c46)).drawWithContent {
                drawContent()
                val width=this.size.width
                val x=width*((cue.value-.3f)*3.6f-.7f)
                if(motion && x<width*1.55f) drawRect(Brush.linearGradient(listOf(Color.Transparent,halo.copy(alpha=.34f),
                    Color.White.copy(alpha=.54f),Color.Transparent),Offset(x-width*.36f,0f),Offset(x+width*.23f,width*.26f)))
            }) {
            if(kind==SourceKind.NAVIDROME) Image(painterResource(R.drawable.nw_disc_base),null,Modifier.matchParentSize())
            Image(painterResource(if(kind==SourceKind.NAVIDROME) R.drawable.nw_platter else kind.icon),null,Modifier.matchParentSize().graphicsLayer {
                if(kind==SourceKind.NAVIDROME) {
                    rotationZ=if(motion) spin.value+cue.value*135f else 0f
                    // The 108x108 platter is centred at (54,54); the shadow stays on the base.
                    transformOrigin=TransformOrigin.Center
                } else if(motion) {
                    val wave=kotlin.math.sin(spin.value*Math.PI/90).toFloat()
                    val zoom=1.025f+wave*.022f
                    scaleX=zoom;scaleY=zoom
                    translationY=wave*1.3.dp.toPx()
                }
            })
        }
        if(done) Canvas(Modifier.align(Alignment.BottomEnd).size(size*.35f).background(Color(0xff75eacb), CircleShape)) {
            val p=pulse.value
            val a=Offset(this.size.width*.22f,this.size.height*.52f)
            val b=Offset(this.size.width*.44f,this.size.height*.72f)
            val c=Offset(this.size.width*.79f,this.size.height*.31f)
            fun line(x:Offset,y:Offset,t:Float)=drawLine(Color(0xff102548),x,x+(y-x)*t.coerceIn(0f,1f),this.size.width*.09f,StrokeCap.Round)
            line(a,b,p*2.5f);if(p>.4f) line(b,c,(p-.4f)/.6f)
        }
    }
}

@Composable internal fun LoginSurface(kind:SourceKind, busy:Boolean,done:Boolean, error:String,
    back:()->Unit, later:(()->Unit)?, action:String, enabled:Boolean, submit:()->Unit,
    form:@Composable ColumnScope.()->Unit) {
    val motion=LocalNightMotion.current.enabled
    val focus=LocalFocusManager.current
    val keyboard=WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current)>0
    val slide=remember{ Animatable(if(motion)0f else 1f) }
    val shake=remember{ Animatable(0f) }
    val touch=LocalTouch.current
    LaunchedEffect(motion) { if(motion) slide.animateTo(1f,tween(480,440,LinearOutSlowInEasing)) else slide.snapTo(1f) }
    LaunchedEffect(error,motion) {
        shake.snapTo(0f)
        if(error.isNotEmpty() && motion) shake.animateTo(0f,keyframes{durationMillis=260; -6f at 55; 5f at 115; -3f at 175; 2f at 220})
    }
    LaunchedEffect(done) {
        if(done) { focus.clearFocus();touch.play();delay(if(motion) 1100 else 650);submit() }
    }
    // Only block a live submission. The portal owns the login -> picker
    // transition; the outer layer owns edit -> management.
    BackHandler(LocalSourceActive.current && (busy || done)) {}
    val scroll=rememberScrollState()
    LaunchedEffect(error) { if(error.isNotEmpty()) {focus.clearFocus();delay(180);scroll.animateScrollTo(scroll.maxValue)} }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal=12.dp).heightIn(min=52.dp),verticalAlignment=Alignment.CenterVertically) {
            WaveIconButton({if(!busy && !done) back()}) {
                VoyageArrow(Icons.AutoMirrored.Outlined.ArrowBack,backwards=true,description=displayLabel("上一步"))
            }
            Spacer(Modifier.weight(1f))
            if(later!=null && !busy && !done) WaveTextButton(later){Text(word(R.string.setup_later))}
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f),contentAlignment=Alignment.Center) {
            val wide=maxWidth>=740.dp && maxHeight>=220.dp
            val fnPhone=kind==SourceKind.FNMUSIC && !wide
            val compact=keyboard || maxHeight<460.dp || fnPhone && maxHeight<750.dp
            val pinAction=fnPhone && !done && maxHeight>=300.dp
            val badge by animateDpAsState(if(compact) 62.dp else if(wide) 116.dp else 94.dp,tween(if(motion)300 else 0),label="badge")
            val header:@Composable ()->Unit={
                Column(Modifier.fillMaxWidth().padding(vertical=if(compact) 6.dp else 22.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                    FlightBadge(kind,badge,busy,done,when {
                        compact -> 12.dp
                        wide -> 64.dp
                        else -> 28.dp
                    })
                    Text(displayLabel(kind.label),fontSize=if(compact)20.sp else 27.sp,fontWeight=FontWeight.Bold,
                        modifier=Modifier.padding(top=if(compact)10.dp else 20.dp))
                    if(!compact && !done) Text(displayLabel(if(kind.sonic || kind==SourceKind.FNMUSIC || kind==SourceKind.NIGHTWAVE)
                        "连接您的私人音乐库" else "连接您的文件服务器"),fontSize=14.sp,
                        color=LocalContentColor.current.copy(alpha=.78f),modifier=Modifier.padding(top=6.dp))
                }
            }
            val connectButton:@Composable ()->Unit={
                val gleam=if(busy && motion) rememberInfiniteTransition(label="connect").animateFloat(0f,1f,
                    infiniteRepeatable(tween(1200,easing=LinearEasing)),label="light") else null
                NightButton({focus.clearFocus();submit()},Modifier.fillMaxWidth().heightIn(min=56.dp),
                    enabled=enabled && !busy,light=gleam) {
                    RollingLabel(displayLabel(if(busy)"正在连接并验证…" else action), true, 16.sp, FontWeight.Bold)
                    if(busy && motion) CircularProgressIndicator(Modifier.padding(start=12.dp).size(18.dp),strokeWidth=2.dp)
                    else if(!busy) VoyageArrow(Icons.AutoMirrored.Outlined.ArrowForward,Modifier.padding(start=10.dp).size(20.dp))
                }
            }
            val fields:@Composable (Modifier)->Unit={ mod ->
                Column(mod.widthIn(max=494.dp).fillMaxWidth().verticalScroll(scroll).padding(horizontal=22.dp,vertical=8.dp),
                    verticalArrangement=Arrangement.spacedBy(14.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                    if(!wide) header()
                    if(done) Text(word(R.string.organizing),modifier=Modifier.fillMaxWidth().padding(20.dp),textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                    else Column(Modifier.fillMaxWidth().graphicsLayer {
                        alpha=slide.value;translationY=36.dp.toPx()*(1f-slide.value);translationX=shake.value.dp.toPx()
                    },verticalArrangement=Arrangement.spacedBy(14.dp)) {
                        form()
                        if(error.isNotBlank()) Text(displayLabel(error),color=MaterialTheme.colorScheme.error,fontSize=14.sp)
                        if(!pinAction) connectButton()
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
            if(wide) Row(Modifier.widthIn(max=1060.dp).fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.weight(.9f)){header()}
                fields(Modifier.weight(1.1f))
            } else if(pinAction) {
                val bodyLimit=maxHeight-72.dp
                Column(Modifier.widthIn(max=494.dp).fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally) {
                    // Bound the actual scroll viewport even during shared-element lookahead.
                    fields(Modifier.heightIn(max=bodyLimit))
                    Box(Modifier.fillMaxWidth().padding(start=22.dp,end=22.dp,bottom=12.dp).graphicsLayer {
                        alpha=slide.value
                        translationY=16.dp.toPx()*(1f-slide.value)
                    }) { connectButton() }
                }
            } else fields(Modifier)
        }
    }
}

@Composable internal fun LinkField(value:String, change:(String)->Unit,label:String,icon:ImageVector,
    secret:Boolean=false,enabled:Boolean=true,invalid:Boolean=false,
    protocol:String?=null, toggle:(()->Unit)?=null, done:(()->Unit)?=null) {
    var reveal by remember { mutableStateOf(false) }
    val focus=LocalFocusManager.current
    TextField(value,change,Modifier.fillMaxWidth(),enabled=enabled,label={Text(displayLabel(label),maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)},
        leadingIcon={Icon(icon,null,Modifier.size(21.dp))},isError=invalid,singleLine=true,
        trailingIcon=if(secret) {{ WaveFieldAction({reveal=!reveal}, enabled=enabled, quiet=true) {
            Icon(if(reveal)Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,if(reveal)displayLabel("隐藏密码") else displayLabel("显示密码"))
        } }} else if(protocol!=null && toggle!=null) {{
            val secure=protocol=="HTTPS"
            val motion=LocalNightMotion.current
            val angle=animateFloatAsState(if(secure)0f else 180f,motion.transition(320),label="scheme arrows")
            WaveTextButton(toggle,enabled=enabled,modifier=Modifier.padding(end=6.dp)) {
                // Reserve the longer label so the address never moves sideways.
                Box(contentAlignment=Alignment.Center) {
                    Text("HTTPS",Modifier.clearAndSetSemantics {}.alpha(0f),fontWeight=FontWeight.SemiBold)
                    RollingLabel(protocol,secure,LocalTextStyle.current.fontSize,FontWeight.SemiBold)
                }
                Icon(Icons.Outlined.SwapHoriz,displayLabel("切换协议"),Modifier.padding(start=4.dp).size(17.dp)
                    .graphicsLayer { rotationZ=angle.value })
            }
        }} else null,
        keyboardOptions=KeyboardOptions(keyboardType=if(secret)KeyboardType.Password else if(protocol!=null) KeyboardType.Uri else KeyboardType.Text,
            imeAction=if(done==null)ImeAction.Next else ImeAction.Done),
        keyboardActions=KeyboardActions(onNext={focus.moveFocus(androidx.compose.ui.focus.FocusDirection.Down)},onDone={focus.clearFocus();done?.invoke()}),
        visualTransformation=if(secret && !reveal)PasswordVisualTransformation() else VisualTransformation.None,
        colors=TextFieldDefaults.colors(focusedContainerColor=Color.Transparent,disabledContainerColor=Color.Transparent,
            focusedLeadingIconColor=MaterialTheme.colorScheme.primary,
            unfocusedContainerColor=Color.Transparent,unfocusedIndicatorColor=Color.Transparent,focusedIndicatorColor=Color.Transparent,
            errorIndicatorColor=Color.Transparent,disabledIndicatorColor=Color.Transparent,
            errorContainerColor=Color.Transparent))
}

@Composable private fun RollingLabel(value:String, forward:Boolean, size:TextUnit, weight:FontWeight) {
    if(!LocalNightMotion.current.enabled) {
        Text(value,fontWeight=weight,fontSize=size)
        return
    }
    AnimatedContent(value,transitionSpec={
        val direction=if(forward)1 else -1
        ((slideInVertically(tween(270)){direction*it}+fadeIn(tween(190))) togetherWith
            (slideOutVertically(tween(230)){-direction*it}+fadeOut(tween(150))))
            .using(SizeTransform { _,_->tween(270) })
    },contentAlignment=Alignment.Center,label="login label") {
        Text(it,fontWeight=weight,fontSize=size)
    }
}

// Animate both the contents and their spacing; an empty slot must not leave a gap.
@Composable internal fun PortalReveal(visible:Boolean,content:@Composable ColumnScope.()->Unit) {
    if(!LocalNightMotion.current.enabled) {
        if(visible) Column(Modifier.fillMaxWidth(),content=content)
        return
    }
    AnimatedVisibility(visible,enter=expandVertically(tween(360),expandFrom=Alignment.Top)+fadeIn(tween(230,65)),
        exit=shrinkVertically(tween(360),shrinkTowards=Alignment.Top)+fadeOut(tween(180))) {
        Column(Modifier.fillMaxWidth(),content=content)
    }
}

@Composable internal fun LoginModes(labels:List<String>, second:Boolean, enabled:Boolean, choose:(Boolean)->Unit) {
    val motion=LocalNightMotion.current
    val layoutDirection=androidx.compose.ui.platform.LocalLayoutDirection.current
    val progress=animateFloatAsState(if(second)1f else 0f,motion.transition(340),label="login mode")
    val accent=MaterialTheme.colorScheme.primary
    val shape=RoundedCornerShape(50)
    Box(Modifier.fillMaxWidth().clip(shape)
        .background(MaterialTheme.colorScheme.surface.copy(alpha=.48f)).border(1.dp,accent.copy(alpha=.22f),shape)
        .padding(3.dp)) {
        Box(Modifier.matchParentSize()) {
            Box(Modifier.fillMaxWidth(.5f).fillMaxHeight().graphicsLayer {
                translationX=size.width*progress.value*(if(layoutDirection==LayoutDirection.Rtl)-1 else 1)
            }.background(Brush.linearGradient(listOf(accent.copy(alpha=.34f),accent.copy(alpha=.15f))),shape)
                .border(1.dp,accent.copy(alpha=.5f),shape))
        }
        val touch=LocalTouch.current
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            labels.forEachIndexed { i,label ->
                val active=second==(i==1)
                Box(Modifier.weight(1f).heightIn(min=46.dp).clip(shape)
                    .selectable(active,enabled,Role.Tab) {
                        if(!active) { touch.play(TouchCue.Tick);choose(i==1) }
                    },contentAlignment=Alignment.Center) {
                    Text(displayLabel(label),fontWeight=FontWeight.SemiBold,fontSize=14.sp,
                        color=LocalContentColor.current.copy(alpha=if(active)1f else .75f))
                }
            }
        }
    }
}
