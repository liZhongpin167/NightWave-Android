@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package io.github.lizhongpin167.nightwave.orbit

import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.provider.ProviderCatalog
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Row as Line
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.*
import io.github.lizhongpin167.nightwave.ui.*
import kotlinx.coroutines.*

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import android.content.Intent

internal data class Destination(val item:Row, val origin:String?=null,val fromSong:Boolean=false) {
    // Keep loaded pages only while this navigation entry is on the stack.
    var history:HistoryPage?=null
}
internal class Links(val scope:SharedTransitionScope,val visibility:AnimatedVisibilityScope)
internal val LocalArt=staticCompositionLocalOf<Links?>{null}

@Composable internal fun Modifier.coverTravel(key:String?):Modifier {
    val motion = LocalNightMotion.current
    if(key==null || !motion.decorative)return this
    val links = LocalArt.current ?: return this.tabArtwork(key)
    return with(links.scope) {
        this@coverTravel.sharedElement(rememberSharedContentState(key),links.visibility,
            boundsTransform=BoundsTransform { _,_-> motion.travel(NightMotion.ART) })
    }
}

@Composable internal fun BrowseHost(c:OrbitController,catalog:ProviderCatalog,active:Boolean,back:()->Unit,content:@Composable ()->Unit) {
    val current=c.trail.lastOrNull()
    val parent=c.trail.getOrNull(c.trail.size-2)
    val motion=LocalNightMotion.current
    val saved=rememberSaveableStateHolder()
    val pages=backTransition(current,parent,active && current!=null,back)
    SharedTransitionLayout {
        pages.AnimatedContent(Modifier.fillMaxSize(),transitionSpec={
            (fadeIn(motion.transition(260))+slideInVertically(motion.transition(300)){it/18})
                .togetherWith(fadeOut(motion.transition(210)))
        }) { page->
            CompositionLocalProvider(LocalArt provides Links(this@SharedTransitionLayout,this)) {
                saved.SaveableStateProvider(page?.let{it.item.uri.orEmpty()+it.item.title+it.origin+it.fromSong} ?: "hub") {
                    // AnimatedContent forces a full-size child. Do not propagate its
                    // minimum height to progress bars, messages or other leaf widgets.
                    Box(Modifier.fillMaxSize(),propagateMinConstraints=false) {
                        when {
                            page==null -> content()
                            page.fromSong -> ArtistFromSong(c,page.item)
                            page.item.uri?.startsWith("spotify:album:")==true -> AlbumDetail(c,page)
                            page.item.uri.kind()=="artist" && page.item.subtitle.isNotBlank() -> ArtistDetail(c,page.item,page.origin)
                            page.item.uri!=null -> LinkedDetail(c,catalog,page.item,page.origin)
                            else -> ListeningList(c,page)
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun AlbumStrip(c:OrbitController,rows:List<Row>,origin:String) {
    LazyRow(horizontalArrangement=Arrangement.spacedBy(14.dp)) {
        items(rows) { item->
            val key=origin+item.uri
            LibraryArt(item,false,Modifier.width(126.dp),key){c.push(item,key)}
        }
    }
}

@Composable private fun Problem(error:String, retry:()->Unit) {
    Line(verticalAlignment=Alignment.CenterVertically) {
        Text(displayLabel(error),Modifier.weight(1f),fontSize=14.sp)
        WaveTextButton(retry){Text(word(R.string.s_retry))}
    }
}

private fun share(c:OrbitController,item:Row) {
    val url="https://open.spotify.com/album/"+item.spotifyId("album")
    val intent=Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,url)
    runCatching { c.activity.startActivity(Intent.createChooser(intent,"分享专辑")) }
        .onFailure{ c.status="暂无可用的分享应用" }
}

// Resolve only the selected destination. Opening a link never starts a track or transfers playback.
@Composable private fun LinkedDetail(c:OrbitController,catalog:ProviderCatalog, source:Row, origin:String?) {
    val knownPlaylist=source.uri.kind()=="playlist" && source.ownerId!=null
    var item by remember(source) { mutableStateOf(source.takeIf { knownPlaylist }) }
    var contents by remember(source) { mutableStateOf<Shelf?>(null) }
    var failure by remember { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(source,retry) {
        failure=""
        try {
            if(item==null)item=try { catalog.resolve(source) } catch(e:java.io.IOException) {
                if(source.uri.kind()!="playlist" || !e.canUseSnapshot()) throw e
                source
            }
            if(source.uri.kind()=="playlist") contents=catalog.playlist(source)
        } catch(e:Exception) {
            if(e is CancellationException)throw e
            failure=if(e is HttpError && e.status in listOf(403,404))"这个来源暂时不可访问" else reason(e)
        }
    }
    val row=item
    val page=contents
    when {
        failure.isNotEmpty()->LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(18.dp)){
            item {
                if(row!=null && row.uri.kind()=="playlist"){
                    LaunchedEffect(row.uri,c.permissions){c.checkSaved(requireNotNull(row.uri))}
                    CollectionHeading(c,row,true,null)
                    Problem("曲目暂时无法读取 · $failure"){retry++}
                } else {
                    Problem(failure){retry++}
                    WaveTextButton({c.original(source.uri)}){Text(word(R.string.s_open))}
                }
            }
        }
        row==null -> LinearProgressIndicator(Modifier.fillMaxWidth())
        row.uri.kind()=="artist" -> ArtistDetail(c,row,origin)
        row.uri.kind()=="track" -> LazyColumn(contentPadding=PaddingValues(18.dp)){
            item {
                LibraryArt(row,false,Modifier.widthIn(max=240.dp)){c.albumFor(row)}
                SaveButton(c,row)
                if(row.album!=null)WaveTextButton({c.albumFor(row)}){Text(displayLabel("专辑 · ")+row.album+"  ›")}
                if(row.subtitle.isNotBlank())WaveTextButton({c.artistFor(row.uri,row.subtitle)}){Text(row.subtitle+"  ›")}
                NightButton({c.start(row,listOf(row))}){Text(word(R.string.s_play_track))}
            }
        }
        page!=null -> DetailPane(c,page,row,linked=true)
        else -> Column(Modifier.fillMaxWidth().padding(18.dp)){
            CollectionHeading(c,row,true,null)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

/** Shared by Spotify and QQ Music. Album names are metadata, not localization keys. */
@Composable internal fun AlbumHero(title: String, image: String?, origin: String? = null) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Image(rememberPlayerArt(image), word(R.string.album_cover_description),
            Modifier.widthIn(max=310.dp).fillMaxWidth(.75f).aspectRatio(1f)
                .coverTravel(origin).clip(RoundedCornerShape(22.dp)).background(Accent.copy(alpha=.1f)),
            contentScale=ContentScale.Fit)
    }
    Spacer(Modifier.height(14.dp))
    Text(title, Modifier.padding(vertical = 6.dp),
        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = 20.sp)
}

@Composable private fun AlbumDetail(c:OrbitController,page:Destination) {
    val item=page.item
    var release by remember(item){mutableStateOf<Release?>(null)}
    var error by remember(item){mutableStateOf("")}
    var retry by remember(item){mutableIntStateOf(0)}
    LaunchedEffect(item,retry){
        error=""
        try { release=c.explore.release(item) }
        catch(e:Exception){if(e is CancellationException)throw e;error=reason(e)}
    }
    LaunchedEffect(item.uri,c.permissions){c.checkSaved(requireNotNull(item.uri))}
    val album=release?.album?:item
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(20.dp,8.dp,20.dp,24.dp)) {
        item {
            AlbumHero(album.title, album.image, page.origin)
            Line(Modifier.horizontalScroll(rememberScrollState())) {
                release?.artists?.forEach { artist-> WaveTextButton({c.push(artist)}){Text(artist.title+"  ›")} }
            }
            release?.let{ data->
                Text(listOfNotNull(data.date.takeIf{it.isNotBlank()}, displayLabel("${data.total} 首"),
                    data.duration?.let{ displayLabel("${it/60000} 分 ${it/1000%60} 秒") }).joinToString("  ·  "),fontSize=14.sp)
            }
            if(error.isNotBlank()) Problem(error){retry++}
            else if(release==null) LinearProgressIndicator(Modifier.fillMaxWidth())
            release?.let { CollectionPlayActions(c,it.rows,album.uri,Modifier.padding(top=14.dp)) }
            Line(Modifier.horizontalScroll(rememberScrollState())) {
                SaveButton(c,album,true)
                WaveTextButton({share(c,album)}){Text(word(R.string.s_share_album))}
                WaveTextButton({c.original(album.uri)}){Text(word(R.string.s_open))}
            }
        }
        release?.let { data->
            val discs=data.rows.indices.groupBy { data.discs[it] }
            discs.forEach { (disc,indices)->
                if(discs.size>1)item{ SectionLabel("碟 "+disc) }
                itemsIndexed(indices) { slot, i ->
                    val song = data.rows[i]
                    SongCell(slot, indices.size) { Track(c,song) { c.start(song,data.rows,index=i,contextUri=album.uri) } }
                }
            }
        }
    }
}

@Composable private fun ArtistFromSong(c:OrbitController,source:Row) {
    var artists by remember(source){mutableStateOf<List<Row>?>(null)}
    var error by remember(source){mutableStateOf("")}
    var retry by remember{mutableIntStateOf(0)}
    LaunchedEffect(source,retry) {
        error=""
        try {
            val choices=if(source.uri?.startsWith("spotify:track:")==true)
                c.explore.get("/tracks/"+source.spotifyId("track")).entriesOf("artists").mapNotNull{it.face("artist")}
            else parseHits(c.explore.get(searchPath(source.title,SearchGroup.ARTIST,0)),SearchGroup.ARTIST,0)
                .groups[SearchGroup.ARTIST].orEmpty().filter{it.title.equals(source.title,true)}
            if(choices.isEmpty()) error="暂时未找到对应的歌手" else artists=choices
        } catch(e:Exception){if(e is CancellationException)throw e;error=reason(e)}
    }
    val rows=artists.orEmpty()
    when {
        error.isNotBlank()-> Problem(error){retry++}
        rows.isEmpty()->LinearProgressIndicator(Modifier.fillMaxWidth())
        rows.size==1->ArtistDetail(c,rows.first())
        else->LazyColumn(contentPadding=PaddingValues(20.dp)){
            item{SectionLabel("选择歌手")}
            items(rows){artist->CatalogLine(artist){c.push(artist)}}
        }
    }
}

@Composable private fun ArtistDetail(c:OrbitController,item:Row,origin:String? = null) {
    val path="/artists/"+item.spotifyId("artist")
    var artist by remember(item){mutableStateOf(item)}
    val saved=remember(c.saved,item){savedBy(c.saved?.rows.orEmpty(),item.title,item.uri)}
    var works by remember(item){mutableStateOf(Works(emptyList(),emptyList(),null))}
    var offset by remember(item){mutableIntStateOf(0)}
    var retry by remember(item){mutableIntStateOf(0)}
    var pending by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf("")}
    var sample by remember(item){mutableStateOf<List<Row>>(emptyList())}
    LaunchedEffect(item,c.permissions) {
        if(FOLLOW_READ in c.permissions)c.checkSaved(requireNotNull(item.uri))
    }
    LaunchedEffect(item) {
        if(item.image.isNullOrBlank())try {artist=c.explore.get(path).face("artist")?:item}
        catch(e:Exception){if(e is CancellationException)throw e}
        if(saved.isEmpty())try {
            val data=c.explore.get(searchPath("artist:"+item.title,SearchGroup.SONG,0))
            sample=data.obj("tracks")?.entriesOf("items").orEmpty()
                .filter{t->t.entriesOf("artists").any{it.str("uri")==item.uri}}.mapNotNull{it.face("track")}
        } catch(e:Exception){if(e is CancellationException)throw e}
    }
    LaunchedEffect(item,offset,retry){
        pending=true;error=""
        try {
            val data=c.explore.get("$path/albums?include_groups=album%2Csingle%2Cappears_on%2Ccompilation&limit=10&offset=$offset")
            val next=worksPage(data,offset)
            works=works.append(next)
        } catch(e:Exception){if(e is CancellationException)throw e;error=reason(e)}
        finally {pending=false}
    }
    val tracks=saved.ifEmpty{sample}
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=22.dp)) {
        item { ArtistHero(artist.title, artist.image, origin) }
        item {
            val followed=c.membership[item.uri]
            Line(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal=12.dp,vertical=6.dp),
                verticalAlignment=Alignment.CenterVertically) {
                if(FOLLOW_READ !in c.permissions) WaveTextButton({c.login(setOf(FOLLOW_READ))}){Text(displayLabel("读取关注状态"))}
                else if(followed!=null) WaveTextButton({c.changeFollow(item,!followed)},enabled=!c.followBusy){
                    Text(if(FOLLOW_WRITE !in c.permissions)displayLabel("授权管理关注") else if(followed)displayLabel("取消关注") else displayLabel("关注"))
                } else {
                    val scope=rememberCoroutineScope()
                    WaveTextButton({scope.launch{c.checkSaved(requireNotNull(item.uri))}}){Text(displayLabel("刷新关注状态"))}
                }
                if(tracks.isNotEmpty())WaveTextButton({c.start(tracks.first(),tracks)}){Text(word(R.string.s_play))}
                WaveTextButton({c.original(item.uri)}){Text(word(R.string.s_open))}
            }
        }
        val inset = Modifier.padding(horizontal = 18.dp)
        if(works.albums.isNotEmpty()) item {
            Column(inset) { SectionLabel("专辑"); AlbumStrip(c,works.albums,"studio") }
        }
        if(works.singles.isNotEmpty()) item {
            Column(inset) { SectionLabel("单曲与 EP"); AlbumStrip(c,works.singles,"singles") }
        }
        if(works.features.isNotEmpty()) item {
            Column(inset) { SectionLabel("参与作品"); AlbumStrip(c,works.features,"features") }
        }
        if(works.compilations.isNotEmpty()) item {
            Column(inset) { SectionLabel("精选与合辑"); AlbumStrip(c,works.compilations,"compilations") }
        }
        item {
            Box(inset) {
                if(error.isNotBlank()) Problem("作品暂时无法读取 · "+error){retry++}
                else if(pending)LinearProgressIndicator(Modifier.fillMaxWidth())
                else works.next?.let{next-> WaveTextButton({offset=next}){Text(displayLabel("加载更多作品"))} }
            }
        }
        if(tracks.isNotEmpty()) {
            item { Box(inset) { SectionLabel(if(saved.isEmpty())"歌手作品" else "你收藏的歌曲") } }
            itemsIndexed(tracks) { i, song -> SongCell(i, tracks.size, inset) { Track(c,song){c.start(song,tracks)} } }
        }
    }
}
