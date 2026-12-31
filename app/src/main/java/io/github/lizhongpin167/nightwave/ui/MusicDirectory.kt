package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.R
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.github.lizhongpin167.nightwave.data.*
import kotlinx.coroutines.*

private const val Instructions="在内部存储的 Music 下新建或选择 NightWave 文件夹，点击「使用此文件夹」。"
@Composable internal fun DownloadPermission(model:PlayerModel) {
    val show by model.askDirectory.collectAsState()
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u->
        val ok=u!=null && runCatching { MusicFiles.grant(model.app,u) }.isSuccess
        if(!ok && u!=null)model.message.value="请选择内部存储 Music/NightWave 文件夹"
        model.directoryResult(ok)
    }
    if(show)VoyageDialog(onDismissRequest={model.directoryResult(false)},title={Text(word(R.string.choose_download))},
        text={Text(displayLabel(Instructions))},confirmButton={WaveTextButton({
            picker.launch(android.provider.DocumentsContract.buildDocumentUri(MusicFiles.authority,"primary:Music"))
        }){Text(word(R.string.choose_folder))}},dismissButton={WaveTextButton({model.directoryResult(false)}){Text(word(R.string.cancel))}})
}
@Composable internal fun MusicDirectory(model:PlayerModel) {
    val show by model.askDirectory.collectAsState()
    Column(Modifier.fillMaxWidth().padding(18.dp),verticalArrangement=Arrangement.spacedBy(18.dp)){
        Text("/storage/emulated/0/Music/NightWave/",color=Accent)
        Text(displayLabel(Instructions))
        SidecarSwitch()
        NightButton({model.askDirectory.value=true}) {Text(if(!show && MusicFiles.tree(model.app)!=null)displayLabel("重新授权") else displayLabel("选择目录"))}
    }
}
@Composable internal fun GroupBrowser(active:Boolean,kind:String,songs:List<Track>,model:PlayerModel,add:(Track)->Unit) {
    val groups by produceState<Map<String,List<Track>>?>(null,kind,songs) {
        value=withContext(Dispatchers.IO){
            val field=when {
                kind=="风格" -> if(android.os.Build.VERSION.SDK_INT>=30)"genre" else null
                android.os.Build.VERSION.SDK_INT>=29 -> "relative_path"
                else -> "_data"
            }
            val labels=mutableMapOf<String,String>()
            if(field!=null && songs.any{it.sourceId=="local"})runCatching{
                model.app.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,arrayOf("_id",field),"is_music!=0",null,null)?.use { c->
                    while(c.moveToNext()) labels[c.getString(0)]=c.getString(1).orEmpty().let{if(field=="_data")it.substringBeforeLast('/') else it}
                }
            }
            songs.groupBy { t->
                val v=if(t.sourceId=="local")labels[t.path.substringAfterLast('/')].orEmpty()
                    else if(kind=="风格") "" else Uri.decode(t.path).substringBefore('?').substringBeforeLast('/',"").substringAfter("/document/")
                v.trimEnd('/').ifBlank{if(kind=="风格")"未标注风格" else "根目录"}
            }.toSortedMap()
        }
    }
    var selected by rememberSaveable{mutableStateOf("")}
    SlidePage(selected,"",active,{selected=""}) { shown ->
    val queue=groups?.get(shown).orEmpty()
    LazyColumn(contentPadding=PaddingValues(18.dp,8.dp,18.dp,LocalLibraryBottomPadding.current+18.dp)) {
        when {
            groups==null -> item{CircularProgressIndicator()}
            groups.isNullOrEmpty() -> item{Text(displayLabel("暂无歌曲"))}
            shown.isEmpty() -> items(groups.orEmpty().keys.toList()){name->
                ListItem(headlineContent={Text(name,maxLines=2,overflow=TextOverflow.Ellipsis)},
                    trailingContent={Text(quantityLabel(R.plurals.song_count, groups?.get(name)?.size ?: 0))},
                    modifier=Modifier.waveClick{selected=name},colors=ListItemDefaults.colors(containerColor=Color.Transparent))
            }
            else -> {
                item{WaveTextButton({selected=""}){Icon(WaveIcons.Back,null);Text(shown)}}
                items(queue,key={it.id}){t->TrackRow(t,model,{model.play(t,queue)},{add(t)})}
            }
        }
    }
}
}
