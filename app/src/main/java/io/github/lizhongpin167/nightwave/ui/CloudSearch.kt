package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.R
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lizhongpin167.nightwave.cloud.*
import io.github.lizhongpin167.nightwave.data.Track
import kotlinx.coroutines.*

private data class Results(val rows:List<Track>,val status:String,val more:Boolean)

@Composable private fun results(model:PlayerModel,query:String,exclude:String="",page:Int=1):Results {
    val cloud=model.app.cloud
    val plugins by cloud.plugins.collectAsState()
    val providers=plugins.filter { it.enabled && it.id!=exclude }
    val rows=remember(providers,query) { mutableStateListOf<Track>() }
    val ended=remember(providers,query) { mutableStateListOf<String>() }
    var status by remember(providers,query) { mutableStateOf("") }
    LaunchedEffect(providers,query,page) {
        if(providers.isEmpty()) { status="没有其他已启用的音乐插件"; return@LaunchedEffect }
        status="正在搜索云端…"
        delay(450)
        val errors=mutableListOf<String>()
        providers.filterNot { it.id in ended }.map { p -> launch {
            try {
                val list=cloud.provider(p).search(query.take(150),page)
                if(list.end) ended.add(p.id)
                rows.addAll(list.songs.filterNot { t -> rows.any { it.id==t.id } })
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { errors+=p.name + if(e.message=="音源搜索接口格式已变化") "（接口格式变化）" else "" }
        } }.joinAll()
        status=when {
            errors.isNotEmpty() -> errors.joinToString()+" 请求失败，请检查插件版本和网络权限"
            rows.isEmpty() -> "云端没有匹配的歌曲"
            else -> ""
        }
    }
    return Results(rows.toList(),status,providers.any { it.id !in ended })
}

@Composable internal fun CloudSearch(model:PlayerModel,query:String,local:List<Track>,onlineOnly:Boolean) {
    var page by remember(query) { mutableIntStateOf(1) }
    val (remote,status,more)=results(model,query,page=page)
    val saved by model.tracks.collectAsState()
    val lookup=remember(saved) { saved.orEmpty().filter { it.cloud }.associateBy { it.id } }
    val songs=remote.map { lookup[it.id] ?: it }
    val offline=if(onlineOnly) emptyList() else local.filter { !it.cloud &&
        listOf(it.title,it.album,it.artist).any { field -> field.contains(query,true) } }
    val queue=offline+songs
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(start=16.dp,end=16.dp,bottom=LocalLibraryBottomPadding.current)) {
        if(offline.isNotEmpty()) item { Text(displayLabel("我的曲库 · ")+offline.size,Modifier.padding(10.dp),fontSize=13.sp) }
        items(offline,key=Track::id) { t -> TrackRow(t,model,{model.play(t,queue)}) }
        item { Text(displayLabel("云端音乐 · ")+songs.size,Modifier.padding(10.dp),fontSize=13.sp) }
        items(songs,key=Track::id) { t -> TrackRow(t,model,{model.play(t,queue)}) }
        if(status.isNotEmpty()) item { Text(displayLabel(status),Modifier.padding(10.dp),fontSize=13.sp) }
        if(more && songs.isNotEmpty() && page<10 && !status.startsWith("正在")) item {
            WaveTextButton({page++}) { Text(word(R.string.more)) }
        }
    }
}

@Composable internal fun AlternateDialog(model:PlayerModel) {
    val track by model.alternate.collectAsState()
    val failed=track ?: return
    val (choices,status)=results(model,failed.title,failed.sourceId)
    val close={model.alternate.value=null}
    VoyageDialog(onDismissRequest=close,title={Text(word(R.string.switch_sources))},text={
        LazyColumn {
            item { Text(displayLabel("当前来源不可用，曲库中未找到同名同歌手的版本。")) }
            items(choices) { t ->
                WaveTextButton({model.replaceFailed(t)}) { Text(t.title+" · "+t.artist+" · "+t.metadataKey) }
            }
            if(status.isNotBlank()) item { Text(displayLabel(status)) }
        }
    },confirmButton={WaveTextButton(close){Text(word(R.string.cancel))}})
}
