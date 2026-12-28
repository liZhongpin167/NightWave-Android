package io.github.lizhongpin167.nightwave.ui

import androidx.core.content.edit
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import io.github.lizhongpin167.nightwave.R
import java.util.Locale
import kotlin.math.abs

internal enum class Language(val tag: String) { SYSTEM(""), ZH("zh-CN"), EN("en") }

internal fun preferredLanguage(tags: List<String>): Language =
    tags.firstNotNullOfOrNull {
        when (it.substringBefore('-').lowercase(Locale.ROOT)) {
            "zh" -> Language.ZH
            "en" -> Language.EN
            else -> null
        }
    } ?: Language.EN

internal class UiLanguage(
    val choice: Language, val current: Language, val res: Resources,
    val choose: (Language) -> Unit
)
internal val LocalLanguage = compositionLocalOf<UiLanguage?> { null }
@Composable internal fun language() = LocalLanguage.current ?: rememberLanguage()
@Composable internal fun word(id: Int) = language().res.getString(id)
@Composable internal fun quantityLabel(@androidx.annotation.PluralsRes id: Int, count: Int) =
    language().res.getQuantityString(id, count, count)

// Android 13+ owns the per-app choice. Earlier versions keep only a language tag.
// Do not replace LocalContext: the activity, players and provider clients must survive.
@Composable internal fun rememberLanguage(): UiLanguage {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val settings = remember(context) { context.getSharedPreferences("ui_language", Context.MODE_PRIVATE) }
    val manager = remember(context) {
        if (Build.VERSION.SDK_INT >= 33) context.getSystemService(LocaleManager::class.java) else null
    }
    var tag by remember(context,config) {
        mutableStateOf(if(Build.VERSION.SDK_INT >= 33 && manager!=null) manager.applicationLocales.toLanguageTags()
            else settings.getString("tag","").orEmpty())
    }
    val system = if(Build.VERSION.SDK_INT >= 33 && manager!=null) manager.systemLocales.toLanguageTags()
        else config.locales.toLanguageTags()
    val preferred = if (tag.isEmpty()) Language.SYSTEM else preferredLanguage(tag.split(','))
    val active = if (preferred==Language.SYSTEM) preferredLanguage(system.split(',')) else preferred
    return remember(context, config, preferred, active) {
        val localized = context.createConfigurationContext(Configuration(config).apply {
            setLocale(Locale.forLanguageTag(active.tag))
        }).resources
        UiLanguage(preferred,active,localized) { target ->
            if (Build.VERSION.SDK_INT >= 33 && manager != null) {
                manager.applicationLocales = LocaleList.forLanguageTags(target.tag)
            } else {
                settings.edit { putString("tag", target.tag) }
            }
            // Selecting the current system language explicitly need not dispatch a config change.
            tag=target.tag
        }
    }
}

@Composable private fun LanguageRows(selected: Language, includeSystem: Boolean, motion: Boolean, select: (Language)->Unit) {
    val rows=if(includeSystem) Language.entries.toList() else listOf(Language.ZH,Language.EN)
    val touch=LocalTouch.current
    val pos=rows.indexOf(selected).coerceAtLeast(0).toFloat()
    val slide=animateFloatAsState(pos,if(motion) spring(.79f,420f) else snap(),label="language selection")
    val height=with(LocalDensity.current){ 28.sp.toDp().plus(26.dp).coerceAtLeast(60.dp) }
    val shape=RoundedCornerShape(25.dp)
    val accent=MaterialTheme.colorScheme.primary
    Column(Modifier.fillMaxWidth().clip(shape).glassPanel(shape,MaterialTheme.colorScheme.surface)
        .padding(5.dp).selectableGroup().drawWithCache {
            val row=height.toPx()
            val radius=CornerRadius(20.dp.toPx())
            val paint=Brush.horizontalGradient(listOf(accent.copy(.32f),Color(0xff9799ff).copy(.22f),accent.copy(.17f)))
            onDrawBehind {
                val y=slide.value*row
                val stretch=abs(slide.value-pos).coerceAtMost(1f)*row*.05f
                drawRoundRect(paint,Offset(0f,y-stretch),Size(size.width,row+stretch*2),radius)
                drawRoundRect(accent.copy(.6f),Offset(0f,y-stretch),Size(size.width,row+stretch*2),radius,style=Stroke(1.dp.toPx()))
            }
        }) {
        rows.forEach { item ->
            val active=item==selected
            val press=remember { MutableInteractionSource() }
            val down by press.collectIsPressedAsState()
            val depth=animateFloatAsState(if(down).975f else 1f,tween(if(motion)110 else 0),label="press")
            val check=animateFloatAsState(if(active)1f else 0f,tween(if(motion)235 else 0),label="check")
            val name=when(item){
                Language.ZH -> "简体中文"
                Language.EN -> "English"
                Language.SYSTEM -> word(R.string.follow_system)
            }
            Row(Modifier.fillMaxWidth().height(height).graphicsLayer { scaleX=depth.value;scaleY=depth.value }
                .clip(RoundedCornerShape(20.dp)).selectable(active,press,LocalIndication.current,role=Role.RadioButton) {
                    if (!active) { touch.play(TouchCue.Tick); select(item) }
                }.padding(horizontal=18.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(name,Modifier.weight(1f),fontWeight=if(active)FontWeight.Bold else FontWeight.Normal,fontSize=17.sp)
                Canvas(Modifier.size(23.dp)) {
                    val t=check.value
                    drawCircle(accent.copy(.55f),size.width*.37f,style=Stroke(1.4.dp.toPx()),alpha=1-t)
                    drawCircle(accent,size.width*.48f*t,alpha=t)
                    val a=Offset(size.width*.26f,size.height*.51f)
                    val b=Offset(size.width*.43f,size.height*.68f)
                    val c=Offset(size.width*.76f,size.height*.33f)
                    val ink=Color(0xff142449)
                    drawLine(ink,a,a+(b-a)*(t*3).coerceAtMost(1f),2.dp.toPx(),StrokeCap.Round,alpha=t)
                    if(t>1f/3)drawLine(ink,b,b+(c-b)*((t*3-1)/2),2.dp.toPx(),StrokeCap.Round,alpha=t)
                }
            }
        }
    }
}

@Composable private fun ChangingText(value:String,motion:Boolean,body:@Composable (String)->Unit) {
    if(!motion) { body(value); return }
    AnimatedContent(value,contentAlignment=Alignment.Center,transitionSpec={
        (fadeIn(tween(260,115))+slideInVertically(tween(290,95)){it/4} togetherWith
            fadeOut(tween(140))+slideOutVertically(tween(170)){-it/4}).using(null)
    },label="language text",content={body(it)})
}

@Composable internal fun ChooseLanguage(motion:Boolean,glow:Color,back:()->Unit,next:()->Unit) {
    val ui=language()
    // Preview locally while tapping. Commit once, so rapid taps do not queue system changes.
    var pending by rememberSaveable { mutableStateOf<Language?>(null) }
    val selected=pending ?: ui.current
    val context=LocalContext.current
    val config=LocalConfiguration.current
    val res=remember(selected,config) { context.createConfigurationContext(Configuration(config).apply {
        setLocale(Locale.forLanguageTag(selected.tag))
    }).resources }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact=maxHeight<535.dp
        val pageHeight=maxHeight
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min=pageHeight).padding(horizontal=18.dp),
            horizontalAlignment=Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().height(50.dp),contentAlignment=Alignment.Center) {
                WaveIconButton(back,Modifier.align(Alignment.CenterStart)) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack,res.getString(R.string.previous))
                }
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    repeat(6) { Spacer(Modifier.size(19.dp,4.dp).background(if(it==0)glow else Color.White.copy(.22f),CircleShape)) }
                }
            }
            Spacer(Modifier.weight(1f))
            if(!compact)Image(painterResource(R.drawable.wave_launch),null,Modifier.size(116.dp))
            Box(Modifier.fillMaxWidth().heightIn(min=78.dp),contentAlignment=Alignment.Center) {
                ChangingText(res.getString(R.string.language_title),motion){
                    Text(it,fontSize=24.sp,lineHeight=31.sp,fontWeight=FontWeight.Bold,textAlign=TextAlign.Center)
                }
            }
            Spacer(Modifier.height(if(compact)6.dp else 20.dp))
            Box(Modifier.widthIn(max=442.dp)) { LanguageRows(selected,false,motion){pending=it} }
            Box(Modifier.widthIn(max=380.dp).fillMaxWidth().heightIn(min=80.dp),contentAlignment=Alignment.Center) {
                ChangingText(res.getString(R.string.language_hint),motion) {
                    Text(it,color=Color(0xffc8d9f7),fontSize=14.sp,lineHeight=21.sp,textAlign=TextAlign.Center)
                }
            }
            Spacer(Modifier.weight(1.45f))
            NightButton({pending?.let(ui.choose);next()},Modifier.padding(vertical=12.dp).widthIn(max=358.dp).fillMaxWidth().heightIn(min=54.dp),accent=glow) {
                ChangingText(res.getString(R.string.action_continue),motion){ Text(it,fontWeight=FontWeight.Bold,fontSize=17.sp) }
                VoyageArrow(Icons.AutoMirrored.Outlined.ArrowForward, Modifier.padding(start=12.dp).size(20.dp))
            }
        }
    }
}

@Composable internal fun LanguagePreference() {
    val ui=language()
    var opened by rememberSaveable { mutableStateOf(false) }
    val subtitle=when(ui.choice) {
        Language.SYSTEM -> word(R.string.follow_system)
        Language.ZH -> "简体中文"
        Language.EN -> "English"
    }
    Entry(Icons.Outlined.Language,word(R.string.language),subtitle){opened=true}
    if(opened) VoyageDialog({opened=false},title={Text(word(R.string.language))},text={
        LanguageRows(ui.choice,true,LocalNightMotion.current.enabled,ui.choose)
    },confirmButton={WaveTextButton({opened=false}){Text(word(R.string.done))}})
}
