package io.github.lizhongpin167.nightwave.orbit

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Row as Line
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.ui.*

internal enum class Overlay { Account, SignOut, Pins }

@Composable internal fun OnlineSettings(c:OrbitController, greet:Boolean, welcome:(Boolean)->Unit,
    appearance:()->Unit, setup:()->Unit, show:(Overlay)->Unit) {
    val homeSections=onlineFeeds(homeLayout(true))
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=19.dp,vertical=10.dp),
        verticalArrangement=Arrangement.spacedBy(16.dp)) {
        Panel {
            Line(Modifier.fillMaxWidth().waveClick{show(Overlay.Account)}.padding(vertical=15.dp),
                verticalAlignment=Alignment.CenterVertically) {
                val fallback=painterResource(R.drawable.voyage_0)
                AsyncImage(c.profileImage,"账号详情",Modifier.size(48.dp).clip(CircleShape),
                    fallback=fallback,error=fallback,contentScale=ContentScale.Crop)
                Column(Modifier.weight(1f).padding(horizontal=12.dp)) {
                    Text(c.profile.ifBlank{displayLabel("我的账号")},fontSize=17.sp,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Text("Spotify",fontSize=12.sp,color=LocalContentColor.current.copy(alpha=.65f))
                }
                Icon(Icons.Outlined.ChevronRight,null,tint=Accent)
            }
            Rule()
            Entry(Icons.Outlined.Headphones,"音源管理","Spotify",LocalModePicker.current)
            Rule()
            Entry(Icons.Outlined.Tune,"Spotify 设置","已连接",setup)
            Rule()
            Entry(Icons.Outlined.Devices,"播放设备"){ c.showDevices() }
        }
        Text(word(R.string.language_settings),fontSize=13.sp,color=LocalContentColor.current.copy(alpha=.7f))
        Panel {
            CommonPreferences(greet,welcome,appearance)
            Rule()
            HomeEditor(true,pins={show(Overlay.Pins)})
            Rule()
            if (!c.personal) Entry(Icons.Outlined.History,if(c.pending)"取消授权请求" else "授权听歌偏好"){if(!c.busy)c.login()}
            else Entry(Icons.Outlined.History,"更新听歌偏好"){c.loadHome(homeSections,true)}
            if(c.feedError.isNotBlank() && !c.feedError.contains("可重试") && c.feedError!=c.status)
                Text(displayLabel(c.feedError),fontSize=13.sp)
            Rule()
            AboutEntry()
        }
    }
}

@Composable internal fun AccountDialog(c:OrbitController, close:()->Unit, signOut:()->Unit) {
    VoyageDialog(close,title={Text(word(R.string.s_account))},text={
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            var editing by remember { mutableStateOf(false) }
            var draft by remember(c.deviceName) { mutableStateOf(c.deviceName) }
            LaunchedEffect(c.deviceName) { editing=false }
            Text(c.profile,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(displayLabel(c.engine),fontSize=14.sp,color=Accent)
            if(c.mine.isBlank())WaveTextButton(c::reconnect,enabled=!c.accountBusy){Text(word(R.string.s_reconnect))}
            if (editing) {
                OutlinedTextField(draft,{if(it.length<=32)draft=it},enabled=!c.renaming,singleLine=true,
                    label={Text(displayLabel("本机播放器名称"))},shape=RoundedCornerShape(18.dp),
                    supportingText={Text(if(c.renameFailed)displayLabel("未确认改名，请检查连接后重试") else displayLabel("会显示在 Spotify Connect 中"))})
                Line {
                    WaveTextButton({editing=false;draft=c.deviceName},enabled=!c.renaming){Text(word(R.string.cancel))}
                    WaveTextButton({c.renameDevice(draft)},enabled=!c.renaming && !c.playerBusy && c.mine.isNotBlank() &&
                        playerName(draft)?.let{it!=c.deviceName}==true){Text(if(c.renaming)displayLabel("保存中…") else displayLabel("保存"))}
                }
            } else WaveTextButton({editing=true},enabled=c.mine.isNotBlank()){
                Text(displayLabel("本机名称 · ")+c.deviceName)
            }
            WaveTextButton({close();c.showDevices()}){Text(displayLabel("播放设备 · ")+(c.output?.name?:displayLabel("选择设备")))}
            WaveTextButton({c.reload()},enabled=c.loading.isEmpty()){Text(if(c.loading.isEmpty())displayLabel("刷新收藏与歌单") else displayLabel("正在更新…"))}
            if(c.rememberMedia){
                val playing=c.local && c.track?.playing==true
                WaveTextButton(c::forgetMedia,enabled=!playing && !c.accountBusy){
                    Text(if(playing)displayLabel("暂停后可撤销媒体授权") else displayLabel("撤销媒体授权"))
                }
            }
            Rule()
            WaveTextButton(signOut,enabled=!c.accountBusy){Text(word(R.string.s_signout),color=MaterialTheme.colorScheme.error)}
        }
    },confirmButton={WaveTextButton(close){Text(word(R.string.done))}})
}

@Composable internal fun PlaylistRail(lists:List<Row>,artist:Boolean,open:(Row)->Unit) {
    LazyRow(horizontalArrangement=Arrangement.spacedBy(14.dp)) {
        items(lists) { list ->
            Column(Modifier.width(116.dp).waveClick{open(list)},
                horizontalAlignment = if (artist) Alignment.CenterHorizontally else Alignment.Start) {
                if (artist) ArtistPortrait(list.image, Modifier.size(116.dp)) else Thumb(list.image,116.dp)
                Text(list.title,Modifier.padding(top=7.dp),fontSize=14.sp,fontWeight=FontWeight.Medium,
                    maxLines=1,overflow=TextOverflow.Ellipsis)
                if(!artist && list.subtitle.isNotBlank()) Text(list.subtitle,maxLines=1,overflow=TextOverflow.Ellipsis,
                    color=LocalContentColor.current.copy(alpha=.68f),fontSize=12.sp)
            }
        }
    }
}

@Composable internal fun PlaylistPicker(c:OrbitController, close:()->Unit) {
    val lists=c.lists?.rows.orEmpty()
    val cap = homeLayout(true).first { it.block==Block.SHORTCUTS }.count
    val visible = (cap - if(c.saved?.rows.isNullOrEmpty()) 0 else 1).coerceAtMost(HOME_LIMIT)
    var draft by remember { mutableStateOf(c.pins) }
    val selected=remember(lists,draft){homeLists(lists,draft).mapNotNull{it.uri}}
    val available=remember(lists){lists.filter{it.uri!=null}.distinctBy{it.uri}}
    VoyageDialog(close,title={Text(displayLabel("首页快捷歌单"))},text={
        Column {
            Text(displayLabel("按点选顺序显示前 $visible 个歌单，其余保留为候选。已选 ${selected.size} / $HOME_LIMIT。"),fontSize=13.sp)
            if(available.isEmpty()) Text(displayLabel("暂无可选歌单"),Modifier.padding(vertical=12.dp))
            LazyColumn(Modifier.weight(1f,fill=false).padding(top=8.dp)) {
                items(available,key={it.uri!!}) { item ->
                    val id=item.uri!!
                    val at=selected.indexOf(id)
                    val enabled=at>=0 || selected.size<HOME_LIMIT
                    Line(Modifier.fillMaxWidth().waveClick {
                        if(enabled)draft=if(at>=0)selected-id else selected+id
                    }.padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
                        Thumb(item.image,36.dp)
                        Text(item.title,Modifier.weight(1f).padding(horizontal=10.dp),fontSize=14.sp,
                            maxLines=2,overflow=TextOverflow.Ellipsis,
                            color=LocalContentColor.current.copy(alpha=if(enabled)1f else .55f))
                        if(at>=0)Box(Modifier.size(24.dp).background(Accent,CircleShape),contentAlignment=Alignment.Center){
                            Text((at+1).toString(),color=MaterialTheme.colorScheme.onPrimary,fontSize=13.sp)
                        }else Icon(Icons.Outlined.AddCircleOutline,displayLabel("添加到首页"),tint=LocalContentColor.current.copy(alpha=if(enabled).8f else .3f))
                    }
                }
            }
            WaveTextButton({draft=null}){Text(word(R.string.default_photo))}
        }
    },confirmButton={WaveTextButton({c.pinPlaylists(if(draft==null)null else selected);close()},enabled=available.isNotEmpty()){Text(word(R.string.save))}},
        dismissButton={WaveTextButton(close){Text(word(R.string.cancel))}})
}
