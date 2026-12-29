package io.github.lizhongpin167.nightwave.orbit

import io.github.lizhongpin167.nightwave.R
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Row as Line
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lizhongpin167.nightwave.ui.*
import io.github.lizhongpin167.nightwave.ui.Text
import kotlin.math.roundToInt

@Composable internal fun ConnectPanel(c:OrbitController) {
    val info=c.connectInfo
    val active=info?.active
    val song=c.connectSong
    val others=c.devices.filterNot { it.id==active?.id }
    val queue = c.queueOnly
    val shown by c.state.collectAsState()
    val renderer = c.mine
    val close = { c.deviceSheet = false }
    // Refresh once if SDK registration finished after opening, or the queue moved.
    LaunchedEffect(renderer, shown.device?.id, shown.id, c.playerBusy) {
        if (info != null && !c.devicesBusy && !c.playerBusy) {
            if (queue && (shown.id != info.current?.row?.uri || shown.device?.id != active?.id) ||
                !queue && renderer.isNotBlank() && c.devices.none { it.id == renderer }) c.refreshConnect()
        }
    }
    QueueSheet(close) { dismiss ->
        val finish = { dismiss(close) }
        Line(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Text(if (queue) displayLabel("播放队列") else "Spotify Connect",Modifier.weight(1f),fontSize=20.sp,fontWeight=FontWeight.Bold)
            WaveTextButton(c::refreshConnect,enabled=!c.devicesBusy){Text(word(R.string.s_refresh))}
            WaveTextButton(finish){Text(word(R.string.done))}
        }
        if(c.devicesBusy)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(c.status.isNotBlank() && (queue || c.status!=c.engine)) Text(displayLabel(c.status),fontSize=13.sp,color=Accent)
        LazyColumn(Modifier.fillMaxWidth(),contentPadding=PaddingValues(bottom=12.dp)) {
            if (!queue && song == null && renderer.isBlank()) item {
                Line(verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(displayLabel("本机 · ")+c.deviceName,fontWeight=FontWeight.Bold)
                        Text(displayLabel(c.engine.ifBlank { "正在连接本机播放器…" }),fontSize=13.sp)
                    }
                    WaveTextButton(c::reconnect, enabled=!c.accountBusy) { Text(word(R.string.s_reconnect)) }
                }
            }
            if (info?.stateError != null) item { Text(displayLabel("无法确认当前播放 · ")+info.stateError) }
            if(active!=null){
                item {
                    if (!queue) DeviceLine(c,active,true,finish)
                    else Text(active.name,fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    info.current?.let { current ->
                        val label=when(info.context?.substringBeforeLast(':')){
                            "spotify:album" -> current.row.album ?: "专辑"
                            "spotify:playlist" -> c.lists?.rows?.find{it.uri==info.context}?.title ?: "歌单"
                            "spotify:artist" -> current.row.subtitle
                            "spotify:collection" -> "我的收藏"
                            else -> null
                        }
                        val same = shown.id == current.row.uri && shown.device?.id == active.id
                        val playing = if (queue && same) shown.playing else current.playing
                        Text(listOfNotNull(if(playing)displayLabel("正在播放") else displayLabel("已暂停"),label).joinToString(" · "),
                            fontSize=13.sp,color=Accent,maxLines=1,overflow=TextOverflow.Ellipsis)
                        ConnectTrack(current.row)
                        if (queue && same && shown.standbyLabel == null) QueueControls(c,shown)
                    }
                    if (song!=null) {
                        Text(displayLabel("加入此设备的 Spotify 队列"),fontSize=14.sp,color=Accent)
                        ConnectTrack(song)
                        NightButton({song.uri?.let{c.submitConnect(info,ConnectWrite.Add(it))}},
                            enabled=!c.devicesBusy && song.uri!=null,modifier=Modifier.fillMaxWidth()){Text(displayLabel("确认加入"))}
                    } else if(!c.queueOnly && info.volume!=null) {
                        if(info.canAdjust) key(info) {
                            var level by remember{mutableIntStateOf(info.volume)}
                            Text(displayLabel("设备音量  $level%"))
                            PreferenceSlider(level.toFloat(), { level=it.roundToInt().coerceIn(0,100) },
                                {}, 0f..100f, steps=99)
                            if(level!=info.volume) WaveTextButton({
                                c.submitConnect(info,ConnectWrite.Volume(level))
                            },enabled=!c.devicesBusy){Text(displayLabel("应用音量至 ")+active.name+" · "+level+"%")}
                        } else Text(displayLabel("设备音量 "+info.volume+"% · 只读"),fontSize=13.sp)
                    }
                }
            } else if(!c.devicesBusy && info!=null && info.stateError==null) item {
                Text(displayLabel(when { queue -> "当前没有可读取的播放队列"; others.isEmpty() -> "暂无可用设备"; else -> "选择设备后，在夜航点歌播放" }))
            }
            if(song==null && !queue && others.isNotEmpty()) {
                item { Text(word(R.string.s_devices),color=Accent,fontSize=14.sp,modifier=Modifier.padding(top=12.dp)) }
                items(others,key={it.id}){DeviceLine(c,it,false,finish)}
            }
            if(queue && active!=null) {
                item {
                    Text(word(R.string.s_next),fontWeight=FontWeight.Bold,fontSize=17.sp)
                    if(info.queueError!=null)Text(displayLabel(info.queueError),fontSize=13.sp)
                    else if(info.upcoming.isEmpty())Text(word(R.string.s_empty_queue),fontSize=13.sp)
                }
                items(info.upcoming){ConnectTrack(it)}
            }
            if (!queue) item { WaveTextButton(c::openSpotify,enabled=!c.devicesBusy){Text(word(R.string.s_launch))} }
        }
    }
}

@Composable private fun QueueControls(c:OrbitController, state:Playing) {
    val motion=LocalNightMotion.current.enabled
    val caps=state.capabilities
    Line(Modifier.fillMaxWidth().padding(vertical=8.dp),horizontalArrangement=Arrangement.SpaceEvenly) {
        PlayerStep(state,c,motion,false)
        if (caps.canToggle) PlaybackToggle(state,c,motion,Accent,MaterialTheme.colorScheme.onPrimary)
        PlayerStep(state,c,motion,true)
    }
}

@Composable private fun ConnectTrack(row:Row) {
    Line(Modifier.fillMaxWidth().padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically){
        Thumb(row.image,42.dp)
        Caption(row,Modifier.weight(1f).padding(horizontal=10.dp))
    }
}

@Composable private fun DeviceLine(c:OrbitController,d:Output,active:Boolean,finish:()->Unit) {
    val here=d.id==c.mine
    val kind=when {
        here -> "本机 · 夜航"
        d.kind.equals("computer",true) -> "电脑"
        d.kind.equals("smartphone",true) -> "手机"
        d.kind.equals("speaker",true) -> "音箱"
        else -> "播放设备"
    }
    val shape=RoundedCornerShape(16.dp)
    val style=if(active) Modifier.background(Accent.copy(alpha=.12f),shape) else Modifier
    Line(Modifier.fillMaxWidth().clip(shape).then(style)
        .then(if (!active && c.connectSong==null && !c.devicesBusy && !c.playerBusy &&
            c.connectInfo?.stateError==null) Modifier.waveClick("切换到 "+d.name){c.switch(d,finish)}
            else Modifier).padding(12.dp),
        verticalAlignment=Alignment.CenterVertically){
        Icon(if(here)WaveIcons.Album else Icons.Outlined.Devices,null,tint=Accent)
        Column(Modifier.weight(1f).padding(start=12.dp)){
            Text(d.name,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(displayLabel(if(active)"当前设备 · $kind" else kind),fontSize=12.sp)
        }
        if(active)Icon(Icons.Outlined.Check,displayLabel("当前设备"),tint=Accent)
    }
}
