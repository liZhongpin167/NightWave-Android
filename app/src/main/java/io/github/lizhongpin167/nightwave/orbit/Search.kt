package io.github.lizhongpin167.nightwave.orbit

import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.provider.ProviderSearch
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Row as Line
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import io.github.lizhongpin167.nightwave.ui.*
import io.github.lizhongpin167.nightwave.ui.Text
import kotlinx.coroutines.*

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalSoftwareKeyboardController

internal fun searchHeading(catalog:Boolean) =
    if (catalog) "搜索" else io.github.lizhongpin167.nightwave.provider.Section.SAVED.label

@Composable internal fun SearchPane(c:OrbitController,service:ProviderSearch) {
    var type by rememberSaveable{mutableStateOf(SearchGroup.ALL)}
    // Back clears the controller immediately. Keep the last query painted until
    // its page leaves, instead of replacing matches with history during the exit.
    var lastInput by remember(c) { mutableStateOf(c.search) }
    val input = if (c.searching) c.search else lastInput
    if (c.searching) SideEffect { lastInput = input }
    val term=input.trim()
    val keyboard=LocalSoftwareKeyboardController.current
    fun rememberQuery(){
        if(term.isNotEmpty() && sharedMusic(term)==null)c.saveTerms(rememberTerm(c.history,term))
        keyboard?.hide()
    }
    val local=remember(c.saved,term,c.catalog) {
        if(c.catalog)emptyList() else c.saved?.rows.orEmpty().filter{
            it.title.contains(term,true) || it.subtitle.contains(term,true)
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal=18.dp)) {
        OutlinedTextField(input,{if(c.searching)c.search=it.take(120).dropLastWhile { ch -> ch.isHighSurrogate() }},
            Modifier.fillMaxWidth().nightSearchField(c.searching),
            placeholder={Text(if(c.catalog)displayLabel("搜索音乐或粘贴 Spotify 链接") else displayLabel("筛选收藏歌曲"),fontSize=14.sp)},singleLine=true,
            shape=RoundedCornerShape(22.dp),keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),
            keyboardActions=KeyboardActions(onSearch={if(c.catalog)rememberQuery() else keyboard?.hide()}),
            trailingIcon={if(input.isNotEmpty()) WaveFieldAction({c.search=""}){Icon(Icons.Outlined.Close,displayLabel("清空"))}})
        if(c.catalog) SearchFilters(type){type=it}
        when{
            !c.catalog->LazyColumn{items(local){row->Track(c,row){c.start(row,local)}}}
            term.isEmpty()->LazyColumn{
                if(c.history.isNotEmpty())item{
                    Line(verticalAlignment=Alignment.CenterVertically) {
                        SectionLabel("搜索历史")
                        Spacer(Modifier.weight(1f))
                        WaveTextButton({c.saveTerms(emptyList())}){Text(word(R.string.s_clear))}
                    }
                }
                items(c.history){query-> Entry(Icons.Outlined.History,query){c.search=query}}
            }
            sharedMusic(term)!=null -> {
                val row=sharedRow(requireNotNull(sharedMusic(term)))
                Entry(Icons.AutoMirrored.Outlined.OpenInNew,"打开分享的"+row.title){c.push(row)}
            }
            else->key(term,type){
                CatalogResults(service,term,type,::rememberQuery,active=c.searching,openItem={row,key,songs->
                    when(row.uri?.split(':')?.getOrNull(1)){
                        "track"->c.start(row,if(row in songs)songs else listOf(row)+songs)
                        "playlist"->c.playlist(row, key.takeIf { !row.image.isNullOrBlank() })
                        "artist"->c.push(row)
                        "album"->c.push(row,key)
                    }
                }) {row,click-> Track(c,row,click)}
            }
        }
    }
}

@Composable internal fun SearchFilters(type:SearchGroup,select:(SearchGroup)->Unit) {
    Line(Modifier.horizontalScroll(rememberScrollState()).padding(vertical=10.dp),
        horizontalArrangement=Arrangement.spacedBy(7.dp)) {
        SearchGroup.entries.forEach{group->
            val on=type==group
            Text(displayLabel(group.label),Modifier.filterPill(on)
                .waveClick{select(group)}.padding(horizontal=13.dp,vertical=10.dp),
                color=if(on)MaterialTheme.colorScheme.onPrimary else LocalContentColor.current,fontSize=14.sp)
        }
    }
}

@Composable internal fun CatalogResults(service:ProviderSearch,term:String,type:SearchGroup,commit:()->Unit,active:Boolean,
    openItem:(Row,String,List<Row>)->Unit, track:@Composable (Row,()->Unit)->Unit) {
    var offset by rememberSaveable{mutableIntStateOf(0)}
    var loaded by remember{mutableIntStateOf(-10)}
    var retry by remember{mutableIntStateOf(0)}
    var data by remember{mutableStateOf(Hits(null,emptyMap(),false))}
    var pending by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf("")}
    LaunchedEffect(term,type,offset,retry,active) {
        if (!active) return@LaunchedEffect
        pending=true;error=""
        try{
            if(loaded<0)delay(350)
            while(loaded<offset){
                val next=loaded+10
                val page=service.results(term,type,next)
                ensureActive()
                data=data.append(page);loaded=next
                if(!page.more)break
            }
        }catch(e:Exception){if(e is CancellationException)throw e;error=reason(e)}
        finally{if(isActive)pending=false}
    }
    val songs=data.groups[SearchGroup.SONG].orEmpty()
    fun open(row:Row,key:String){
        commit()
        openItem(row,key,songs)
    }
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=20.dp)) {
        if(type==SearchGroup.ALL)data.best?.let{best->
            item("best"){
                SectionLabel("最佳匹配")
                val key = best.playlistKey(PlaylistEntry.BEST) ?: ("best"+best.uri)
                CatalogLine(best,key){open(best,key)}
            }
        }
        data.groups.forEach { (group,all)->
            val rows=if(type==SearchGroup.ALL)all.filterNot{it.uri==data.best?.uri} else all
            if(rows.isNotEmpty()){
                if(type==SearchGroup.ALL)item{SectionLabel(group.label)}
                items(rows,key={it.uri!!}){item->
                    val key=item.playlistKey(PlaylistEntry.RESULT) ?: ("result"+item.uri)
                    if(group==SearchGroup.SONG) track(item){open(item,key)}
                    else CatalogLine(item,key){open(item,key)}
                }
            }
        }
        item {
            when {
                pending->LinearProgressIndicator(Modifier.fillMaxWidth())
                error.isNotBlank()->{Text(displayLabel(error));WaveTextButton({retry++}){Text(word(R.string.s_retry))}}
                data.more->WaveTextButton({commit();offset+=10},Modifier.fillMaxWidth()){Text(word(R.string.more))}
                data.best==null && data.groups.values.all{it.isEmpty()}->Text(word(R.string.s_no_matches))
            }
        }
    }
}
