package io.github.lizhongpin167.nightwave.orbit

import io.github.lizhongpin167.nightwave.R
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Row as Line
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import io.github.lizhongpin167.nightwave.ui.*
import io.github.lizhongpin167.nightwave.ui.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable internal fun PlaylistTools(c:OrbitController, playlist:Row?=null, song:Row?=null) {
    var showing by remember(playlist?.uri,song?.uri) { mutableStateOf(false) }
    val label=when {
        song!=null -> "添加到歌单"
        playlist!=null -> "管理歌单"
        else -> "新建歌单"
    }
    WaveTextButton({showing=true}) { Text(displayLabel(label)) }
    if (!showing) return
    if (!c.canEditLists) {
        VoyageDialog({showing=false}, {Text(displayLabel(label))}, {
            Text(displayLabel("需授权管理 Spotify 公开与私人歌单。授权不会改动歌单，回来后请再次选择操作。"))
        }, {WaveTextButton({showing=false;c.moreSong=null;c.requestEditing()},enabled=!c.pending && !c.busy){Text(displayLabel("去授权"))}},
            {WaveTextButton({showing=false}){Text(word(R.string.cancel))}})
        return
    }
    PlaylistEditor(c,label,playlist,song){ showing=false }
}

@Composable private fun PlaylistEditor(c:OrbitController,label:String,list:Row?,song:Row?,close:()->Unit) {
    val scope=rememberCoroutineScope()
    var info by remember { mutableStateOf<PlaylistInfo?>(null) }
    var name by remember { mutableStateOf(list?.title.orEmpty()) }
    var description by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf(list!=null) }
    var error by remember { mutableStateOf("") }
    var selection by remember { mutableStateOf<Row?>(null) }
    var editSongs by remember { mutableStateOf(false) }
    var selectedIndex by remember { mutableIntStateOf(-1) }
    var destination by remember { mutableStateOf("") }
    var image by remember { mutableStateOf<Uri?>(null) }
    val picker=rememberLauncherForActivityResult(PickVisualMedia()){image=it}
    val songs=c.detail?.rows.orEmpty()
    val selected=songs.getOrNull(selectedIndex)
    val editable= !pending && c.loading.isEmpty() && !c.busy
    LaunchedEffect(list) {
        if (list!=null) try {
            val data=c.playlistTask{it.playlistInfo(list)}
            info=data;name=data.name;description=data.description
        } catch(e:Exception) {
            if(e is CancellationException)throw e
            error=reason(e)
        } finally { pending=false }
    }
    fun submit(target:Row?, success:String, reloadTracks:Boolean=false, action:suspend ()->Unit) {
        if(!editable || pending) return
        pending=true;error=""
        scope.launch {
            try {
                action()
                if(target!=null)c.invalidatePlaylist(target)
                c.status=success
                if(reloadTracks && target!=null && c.detailSource?.uri==target.uri) {
                    try {
                        c.detail=c.playlistContents(target).shelf
                    } catch(e:Exception) {
                        if(e is CancellationException)throw e
                        c.detail=null
                        c.status="已提交，曲目未刷新，请重新打开歌单"
                    }
                }
                c.refreshLists()
                c.moreSong=null
                close()
            } catch(e:Exception) {
                if(e is CancellationException)throw e
                error=when {
                    e is PlaylistProblem -> e.message.orEmpty()
                    e is HttpError && e.status==403 -> "此账号没有该歌单的编辑权限"
                    e is HttpError && e.status==429 -> reason(e)
                    else -> "未确认结果，请先刷新核对 · "+reason(e)
                }
            } finally { pending=false }
        }
    }
    WaveSheet({if(!pending)close()},queue=true,frost=true) {
        Line(verticalAlignment=Alignment.CenterVertically) {
            Text(displayLabel(if(editSongs)"调整歌曲" else label),Modifier.weight(1f),fontSize=20.sp,fontWeight=FontWeight.Bold)
            WaveTextButton({close()},enabled=!pending){Text(word(R.string.close_action))}
        }
        if(pending) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if(error.isNotEmpty()) Text(displayLabel(error),color=MaterialTheme.colorScheme.error,fontSize=14.sp)
        else if(!editable) Text(word(R.string.s_update))
        when {
            song!=null -> {
                Text(song.title,fontWeight=FontWeight.Medium,maxLines=1,overflow=TextOverflow.Ellipsis)
                val target=selection
                if(target!=null) NightButton({
                    submit(target,"已添加到「"+target.title+"」",true) {
                        c.playlistTask { it.writePlaylistItem(target,song) }
                    }
                },enabled=editable) {Text(displayLabel("添加到「")+target.title+if(language().current==Language.EN)"”" else "」",maxLines=1,overflow=TextOverflow.Ellipsis)}
                val choices=c.lists?.rows.orEmpty().filter { it.uri!=null }
                if(choices.isEmpty())Text(displayLabel("请先在音乐库创建歌单"))
                LazyColumn {
                    items(choices) { item ->
                        Line(Modifier.fillMaxWidth().waveClick{if(!pending)selection=item}.padding(vertical=7.dp),
                            verticalAlignment=Alignment.CenterVertically) {
                            Thumb(item.image,40.dp)
                            Text(item.title,Modifier.weight(1f).padding(start=12.dp),maxLines=1,overflow=TextOverflow.Ellipsis)
                            RadioButton(target==item,null)
                        }
                    }
                }
            }
            list!=null && editSongs -> {
                if(selected!=null) {
                    Text(displayLabel("第 ${selectedIndex+1} 首 · ${selected.title}"),maxLines=1,overflow=TextOverflow.Ellipsis)
                    Line(verticalAlignment=Alignment.CenterVertically) {
                        OutlinedTextField(destination,{destination=it.filter(Char::isDigit).take(6)},Modifier.weight(1f),
                            enabled=!pending,singleLine=true,label={Text(displayLabel("目标序号"))},
                            keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
                        val to=(destination.toIntOrNull() ?: 0)-1
                        WaveTextButton({
                            submit(list,"已调整顺序",true){
                                c.playlistTask { it.writePlaylistItem(list,selected,selectedIndex,to,info) }
                            }
                        }, enabled=editable && to in songs.indices && to!=selectedIndex){Text(displayLabel("移动"))}
                        WaveTextButton({
                            submit(list,"已从歌单移除",true){
                                c.playlistTask { it.writePlaylistItem(list,selected,selectedIndex,null,info) }
                            }
                        }, enabled=editable){Text(word(R.string.s_remove),color=MaterialTheme.colorScheme.error)}
                    }
                } else Text(displayLabel("先选一首歌，再输入目标序号或确认移除。"))
                LazyColumn(Modifier.weight(1f)) {
                    itemsIndexed(songs){index,item->
                        Line(Modifier.fillMaxWidth().waveClick {
                            if(!pending && item.uri!=null){selectedIndex=index;destination=(index+1).toString()}
                        }.padding(vertical=12.dp)) {
                            Text((index+1).toString(),Modifier.widthIn(min=36.dp),color=Accent)
                            Text(item.title+" · "+item.subtitle,maxLines=1,overflow=TextOverflow.Ellipsis,
                                color=if(index==selectedIndex) Accent else LocalContentColor.current.copy(alpha=if(item.uri==null).5f else 1f))
                        }
                    }
                }
                WaveTextButton({editSongs=false;error=""},enabled=!pending){Text(displayLabel("返回歌单信息"))}
            }
            list==null || info!=null -> Column(Modifier.verticalScroll(rememberScrollState()).imePadding(),
                verticalArrangement=Arrangement.spacedBy(10.dp)) {
                if(list==null) Text(displayLabel("仅创建私人歌单"))
                OutlinedTextField(name,{name=it},Modifier.fillMaxWidth(),enabled=!pending,singleLine=true,label={Text(word(R.string.s_list))})
                OutlinedTextField(description,{description=it},Modifier.fillMaxWidth(),enabled=!pending,maxLines=3,label={Text(word(R.string.s_description))})
                NightButton({
                    submit(list,if(list==null)"已创建私人歌单" else "歌单信息已更新"){
                        c.playlistTask { session ->
                            val body=playlistText(name,description,list==null).toString()
                            if(list==null) session.call("/me/playlists","POST",body)
                            else {
                                session.checkPlaylist(list,requireNotNull(info))
                                session.call(list.playlistPath,"PUT",body)
                            }
                        }
                        if(list!=null && c.detailSource?.uri==list.uri) {
                            c.detailSource=list.copy(title=name.trim());c.detailTitle=name.trim()
                        }
                    }
                },enabled=editable && name.isNotBlank() && (list==null || name!=info?.name || description!=info?.description)) {
                    Text(if(list==null)displayLabel("创建私人歌单") else displayLabel("保存歌单信息"))
                }
                if(list!=null) {
                    Rule()
                    WaveTextButton({editSongs=true;error=""},enabled=!pending && songs.isNotEmpty()){Text(displayLabel("调整顺序与移除歌曲"))}
                    if(!c.canUpload) WaveTextButton({ close();c.requestEditing(cover=true) },enabled=editable && !c.pending){
                        Text(displayLabel("授权上传歌单封面"))
                    } else {
                        WaveTextButton({picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))},enabled=!pending){Text(word(R.string.s_select_cover))}
                        image?.let { uri ->
                            AsyncImage(uri,"封面预览",Modifier.size(120.dp).clip(RoundedCornerShape(14.dp)),contentScale=ContentScale.Crop)
                            NightButton({
                                submit(list,"已提交封面，Spotify 可能延迟显示"){
                                    val bytes=playlistCover(c.activity,uri)
                                    c.playlistTask { session ->
                                        session.checkPlaylist(list,requireNotNull(info))
                                        session.call(list.playlistPath+"/images","PUT",bytes,"image/jpeg")
                                    }
                                }
                            },enabled=editable){Text(displayLabel("上传并替换封面"))}
                        }
                    }
                }
            }
        }
    }
}
