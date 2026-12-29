package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.provider.MusicSource
import io.github.lizhongpin167.nightwave.provider.pickerIcon

internal enum class ListeningMode(val label:String) {
    LOCAL("我的音乐"), ONLINE("在线听歌");
    companion object {
        fun stored(key:String?)=entries.find { it.name==key }
    }
}

internal val LocalModePicker=staticCompositionLocalOf<()->Unit> { {} }

@Composable internal fun ListeningChoices(choice: ListeningMode, light: Color, motion: Boolean, drillDown: Boolean = false, select: (ListeningMode) -> Unit) {
    ListeningMode.entries.forEach { mode->
        val local=mode==ListeningMode.LOCAL
        ListeningCard(mode.label,if(local)"听本地音乐，或连接您的服务器" else "发现好歌，重温您的收藏",
            if(local) MusicSource.LOCAL.pickerIcon else R.drawable.voyage_cloud,
            choice==mode,light,motion,drillDown){select(mode)}
    }
}

@Composable internal fun ListeningCard(title:String,info:String,image:Int,selected:Boolean,
                                     light:Color,motion:Boolean,drillDown:Boolean=false,compact:Boolean=false,choose:()->Unit){
    val shape=RoundedCornerShape(24.dp)
    val ink=LocalContentColor.current
    val touch=LocalTouch.current
    val level by animateFloatAsState(if(selected)1f else 0f,tween(if(motion)220 else 0),label="choice")
    val iconSize = if (compact) 44.dp else 56.dp
    Row(Modifier.fillMaxWidth().heightIn(min=if (compact) 86.dp else 108.dp).surfacePull(shape).clip(shape)
        .background(Brush.linearGradient(listOf(light.copy(alpha=.10f+.16f*level),Color.White.copy(alpha=.04f+.055f*level))))
        .border(if(selected)1.5.dp else 1.dp,light.copy(alpha=.23f+.73f*level),shape)
        .selectable(selected=selected,interactionSource=null,indication=null,role=if(drillDown) Role.Button else Role.RadioButton){
            if(drillDown || !selected){touch.play();choose()}
        }.padding(horizontal=if (compact) 12.dp else 16.dp, vertical=if (compact) 11.dp else 18.dp),verticalAlignment=Alignment.CenterVertically){
        Box(Modifier.size(iconSize), contentAlignment=Alignment.Center) {
            if (image == R.drawable.spotify_icon) {
                // The supplied mark includes transparent padding and its own corner mask.
                Image(painterResource(image),null,Modifier.requiredSize(iconSize * (68f/56f)),contentScale=ContentScale.Fit)
            } else if (image == R.drawable.local_music_mark) {
                Image(painterResource(image), null, Modifier.fillMaxSize())
            } else {
                Image(painterResource(image),null,Modifier.fillMaxSize().clip(RoundedCornerShape(17.dp)),
                    contentScale=ContentScale.Crop)
            }
        }
        Column(Modifier.weight(1f).padding(horizontal=if (compact) 10.dp else 13.dp)){
            Text(displayLabel(title),fontSize=if(compact) 16.sp else 18.sp, lineHeight=if(compact) 21.sp else 24.sp, fontWeight=FontWeight.Bold)
            Text(displayLabel(info), Modifier.padding(top=5.dp), color=ink.copy(alpha=.78f), fontSize=13.sp, lineHeight=20.sp,
                style=LocalTextStyle.current.copy(lineBreak=androidx.compose.ui.text.style.LineBreak.Heading))
        }
        if (drillDown) VoyageArrow(Icons.AutoMirrored.Outlined.KeyboardArrowRight,tint=light)
        else Box(Modifier.size(22.dp).background(light.copy(alpha=level),CircleShape)
            .border(1.dp,ink.copy(alpha=.55f*(1-level)),CircleShape),contentAlignment=Alignment.Center){
            Icon(Icons.Outlined.Check,null,tint=(if(light.luminance()>.42f)Color(0xff102345) else Color.White).copy(alpha=level),modifier=Modifier.size(16.dp))
        }
    }
}
