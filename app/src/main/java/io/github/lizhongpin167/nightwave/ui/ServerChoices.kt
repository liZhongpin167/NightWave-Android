package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.SourceKind
import io.github.lizhongpin167.nightwave.data.SourceKind.*

internal val SourceKind.icon get() = when (this) {
    FNMUSIC -> R.drawable.nw_fn
    NIGHTWAVE -> R.drawable.wave_launch
    NAVIDROME -> R.drawable.nw_disc
    SUBSONIC -> R.drawable.nw_sonic
    WEBDAV -> R.drawable.nw_dav
    SMB -> R.drawable.nw_smb
    SFTP -> R.drawable.nw_sftp
    FTP -> R.drawable.nw_ftp
    FTPS, FTPS_IMPLICIT -> R.drawable.nw_ftps
    LOCAL -> R.drawable.nw_device
}

@Composable internal fun ServerIcon(kind: SourceKind, size: Dp) {
    val bg = if (kind == NIGHTWAVE) Color(0xff101c46) else Color.Transparent
    Image(painterResource(kind.icon), null, LocalIconFlight.current(kind, Modifier.size(size)).clip(RoundedCornerShape(29)).background(bg))
}

@Composable internal fun ServerChoices(selected: SourceKind?, light: Color, compact: Boolean = false, choose: (SourceKind) -> Unit) {
    val motion = LocalNightMotion.current.enabled && !LocalServerPreview.current
    val touch = LocalTouch.current
    val groups = listOf("音乐服务" to listOf(FNMUSIC, NIGHTWAVE, NAVIDROME, SUBSONIC),
        "文件服务" to listOf(WEBDAV, SMB, SFTP, FTP, FTPS))
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val sideBySide = maxWidth >= 380.dp && !compact
        val small = compact || sideBySide
        val group: @Composable (Int, Modifier) -> Unit = { index, modifier ->
            val (title, kinds) = groups[index]
            Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val enter = remember { Animatable(if (motion) 0f else 1f) }
                LaunchedEffect(motion) {
                    if (motion) enter.animateTo(1f,tween(330,index * 65,LinearOutSlowInEasing)) else enter.snapTo(1f)
                }
                Text(displayLabel(title), color=LocalContentColor.current.copy(alpha=.76f),fontSize=14.sp)
                val shape=RoundedCornerShape(22.dp)
                Column(Modifier.fillMaxWidth().graphicsLayer {
                    alpha=enter.value
                    translationY=(1f-enter.value)*12.dp.toPx()
                }.clip(shape).background(Brush.linearGradient(listOf(light.copy(alpha=.13f),light.copy(alpha=.045f))))
                    .border(1.dp,light.copy(alpha=.27f),shape)) {
                    kinds.forEachIndexed { i, kind ->
                        val active = kind == selected
                        var pressed by remember { mutableStateOf(false) }
                        val pressure by animateFloatAsState(if(pressed) 1f else 0f,tween(if(motion)110 else 0),label="launch")
                        LaunchedEffect(pressed) {
                            if(pressed) {
                                if(motion) kotlinx.coroutines.delay(110)
                                choose(kind)
                                pressed=false
                            }
                        }
                        Row(Modifier.fillMaxWidth().heightIn(min=if (small) 48.dp else 52.dp).drawBehind {
                                if (active || pressed) drawRect(light.copy(alpha=.16f))
                                if (i>0 && !active && kinds[i-1]!=selected) drawLine(light.copy(alpha=.15f),
                                    androidx.compose.ui.geometry.Offset((if (small) 51 else 62).dp.toPx(),0f),
                                    androidx.compose.ui.geometry.Offset(size.width-16.dp.toPx(),0f),1.dp.toPx())
                            }.graphicsLayer { translationY=pressure*1.5.dp.toPx() }
                            .clip(RectangleShape).clickable(role=Role.Button) { if(!pressed){touch.play();pressed=true} }
                            .padding(horizontal=if (small) 10.dp else 14.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                            ServerIcon(kind,if (small) 32.dp else 36.dp)
                            Text(displayLabel(kind.label),Modifier.weight(1f).padding(horizontal=if(small) 9.dp else 12.dp),fontSize=if(small) 15.sp else 16.sp,lineHeight=19.sp,fontWeight=FontWeight.SemiBold)
                            VoyageArrow(Icons.AutoMirrored.Outlined.KeyboardArrowRight,Modifier.size(21.dp).graphicsLayer {translationX=pressure*5.dp.toPx()},light)
                        }
                    }
                }
            }
        }
        if (sideBySide) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                groups.indices.forEach { group(it,Modifier.weight(1f)) }
            }
        } else Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
            groups.indices.forEach { group(it,Modifier.fillMaxWidth()) }
        }
    }
}
