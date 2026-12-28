package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import io.github.lizhongpin167.nightwave.R
import kotlin.math.sin

private const val projectUrl="$developerProfile/NightWave-Android"

@Composable private fun LetterLinks(compact:Boolean) {
    val handler=LocalUriHandler.current
    val context=LocalContext.current
    val error=word(R.string.browser_error)
    val shape=RoundedCornerShape(21.dp)
    Row(Modifier.fillMaxWidth().clip(shape).glassPanel(shape,MaterialTheme.colorScheme.surface),
        verticalAlignment=Alignment.CenterVertically) {
        listOf(Triple(word(R.string.github_star),Icons.Outlined.StarBorder,""),
            Triple(word(R.string.contribute),Icons.Outlined.Code,"/pulls"),
            Triple(word(R.string.feedback),Icons.Outlined.ChatBubbleOutline,"/issues/new"))
            .forEachIndexed { index,(label,icon,path) ->
                if(index>0) Spacer(Modifier.width(1.dp).height(38.dp).background(Brush.verticalGradient(
                    listOf(Color.Transparent,Color.White.copy(.35f),Color.Transparent))))
                Column(Modifier.weight(1f).heightIn(min=if(compact)62.dp else 78.dp).waveClick {
                    try { handler.openUri(projectUrl+path) }
                    catch(_:IllegalArgumentException) { android.widget.Toast.makeText(context,error,android.widget.Toast.LENGTH_SHORT).show() }
                }.padding(vertical=7.dp),horizontalAlignment=Alignment.CenterHorizontally,
                    verticalArrangement=Arrangement.spacedBy(5.dp,Alignment.CenterVertically)) {
                    Icon(icon,null,Modifier.size(23.dp),tint=listOf(Color(0xffffdf9b),Color(0xffc8baff),Color(0xff8fe4ff))[index])
                    Text(label,fontSize=if(compact)12.sp else 13.sp,lineHeight=16.sp,textAlign=TextAlign.Center,
                        fontWeight=FontWeight.Medium)
                }
            }
    }
}

@Composable private fun LetterHeading(compact:Boolean) {
    val title=word(R.string.letter_title)
    val english=language().current==Language.EN
    val badge=if(compact)44.dp else 68.dp
    Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(badge).drawWithCache {
            val colors=Brush.horizontalGradient(listOf(Color(0xff95bfff),Color(0xffba9eff),Color(0xff7cf1ff)))
            val haze=Brush.radialGradient(listOf(Color(0x967986ff),Color.Transparent),size.center,size.height*1.55f)
            val curves=List(18) { i ->
                Path().apply {
                    for(j in 0..100) {
                        val v=i/18f
                        val x=j/100f
                        val z=x-.5f
                        val y=.48f+(sin(z*9+.5f*v)*(.19f+.2f*v)+sin(z*14-1.1f*v)*.09f+.13f*v)
                        if(j==0)moveTo(0f,y*size.height) else lineTo(x*size.width,y*size.height)
                    }
                }
            }
            onDrawBehind {
                drawCircle(haze,size.height*1.55f)
                curves.forEachIndexed { i,path -> drawPath(path,colors,alpha=if(i==0).86f else .17f,
                    style=androidx.compose.ui.graphics.drawscope.Stroke((if(i==0)1f else .55f).dp.toPx())) }
            }
        },contentAlignment=Alignment.Center) {
            val shape=RoundedCornerShape(30)
            Box(Modifier.size(badge).clip(shape).border(1.dp,Color.White.copy(.35f),shape)) {
                Image(painterResource(R.drawable.starlight_bg),null,Modifier.matchParentSize())
                Image(painterResource(R.drawable.wave_launch),null,Modifier.matchParentSize().scale(1.18f))
            }
        }
        Text(buildAnnotatedString {
            append(title)
            if(english && title.endsWith("You"))addStyle(SpanStyle(fontStyle=FontStyle.Italic),title.length-3,title.length)
        },Modifier.padding(top=if(compact)6.dp else 13.dp),fontFamily=if(english)FontFamily.Serif else FontFamily.Default,
            fontWeight=if(english)FontWeight.Normal else FontWeight.Bold,fontSize=if(compact)24.sp else if(english)34.sp else 28.sp,
            lineHeight=if(compact)30.sp else 41.sp,textAlign=TextAlign.Center)
    }
}

@Composable private fun Paper(compact:Boolean,wide:Boolean) {
    val ui=language()
    val lines=remember(ui.current) {
        ui.res.openRawResource(R.raw.voyage_letter).bufferedReader().useLines { rows -> rows.filter(String::isNotBlank).toList() }
    }
    val gap=if(compact)7.dp else 13.dp
    val size=if(wide && !compact)18 else if(compact)15 else 16
    GlassGroup(25.dp,MaterialTheme.colorScheme.surface,PaddingValues(
        horizontal=if(compact)16.dp else if(wide)30.dp else 20.dp,vertical=if(compact)14.dp else 22.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Spacer(Modifier.weight(1f).height(1.dp).background(Brush.horizontalGradient(listOf(Color.Transparent,Color.White.copy(.55f)))))
            Text(word(R.string.letter_from),fontSize=10.sp,lineHeight=14.sp,letterSpacing=1.4.sp,
                color=Color(0xffc6ddff),fontWeight=FontWeight.SemiBold)
            Spacer(Modifier.weight(1f).height(1.dp).background(Brush.horizontalGradient(listOf(Color.White.copy(.55f),Color.Transparent))))
        }
        lines.forEachIndexed { i,line ->
            Text(line,Modifier.padding(top=gap),fontSize=size.sp,lineHeight=(size+if(compact)6 else 9).sp,
                fontWeight=if(i==2)FontWeight.Bold else FontWeight.Normal,color=if(i==2)Color(0xffd8e5ff) else Color(0xfff1f5ff))
        }
        Text(word(R.string.letter_signature),Modifier.fillMaxWidth().padding(top=gap),textAlign=TextAlign.End,
            color=Color(0xffc7d7fb),fontSize=14.sp,lineHeight=20.sp,
            fontFamily=if(ui.current==Language.EN)FontFamily.Serif else FontFamily.Default,
            fontStyle=if(ui.current==Language.EN)FontStyle.Italic else FontStyle.Normal)
    }
}

@Composable internal fun VoyageLetter(glow:Color,motion:Boolean,back:()->Unit,next:()->Unit) {
    val light=remember { Animatable(if(motion)0f else .68f) }
    LaunchedEffect(motion) {
        if(motion) light.animateTo(.9f,tween(1300,easing=LinearOutSlowInEasing)) else light.snapTo(.68f)
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide=maxWidth>=660.dp && maxWidth>maxHeight
        val compact=maxHeight<(if(wide)465.dp else 700.dp) || (!wide && LocalDensity.current.fontScale>1.09f)
        val gap=if(compact)10.dp else 18.dp
        val availableHeight=maxHeight
        val cta:@Composable ()->Unit={
            NightButton(next,Modifier.widthIn(max=380.dp).fillMaxWidth().heightIn(min=if(compact)48.dp else 55.dp),
                light=light.asState(),accent=glow) {
                Text(word(R.string.letter_continue),fontSize=17.sp,fontWeight=FontWeight.Bold)
                VoyageArrow(Icons.AutoMirrored.Outlined.ArrowForward, Modifier.padding(start=12.dp).size(20.dp))
            }
        }
        Column(Modifier.fillMaxSize().padding(horizontal=if(compact)14.dp else 18.dp),horizontalAlignment=Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth()) {
                WaveIconButton(back) { Icon(Icons.AutoMirrored.Outlined.ArrowBack,word(R.string.previous)) }
            }
            Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),contentAlignment=Alignment.Center) {
                if(wide) Row(Modifier.widthIn(max=1050.dp).fillMaxWidth().padding(bottom=if(compact)6.dp else 32.dp),
                    horizontalArrangement=Arrangement.spacedBy(if(compact)20.dp else 52.dp),verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(.4f),horizontalAlignment=Alignment.CenterHorizontally,
                        verticalArrangement=Arrangement.spacedBy(gap)) {
                        LetterHeading(compact)
                        LetterLinks(compact)
                        cta()
                    }
                    Box(Modifier.weight(.6f)){ Paper(compact,true) }
                } else Column(Modifier.widthIn(max=510.dp).fillMaxWidth().padding(vertical=6.dp),
                    verticalArrangement=Arrangement.spacedBy(gap)) {
                    LetterHeading(compact)
                    Paper(compact,false)
                    LetterLinks(compact)
                }
            }
            if(!wide) {
                val space = ((availableHeight - 600.dp) * .18f).coerceIn(0.dp, 32.dp)
                Column(Modifier.padding(top=8.dp, bottom=16.dp + space)){ cta() }
            }
        }
    }
}
