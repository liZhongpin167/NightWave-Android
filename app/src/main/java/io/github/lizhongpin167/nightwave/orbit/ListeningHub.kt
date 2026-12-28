package io.github.lizhongpin167.nightwave.orbit

import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.provider.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Row as Line
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import io.github.lizhongpin167.nightwave.ui.*
import kotlinx.coroutines.*

internal const val FOLLOWING="关注歌手"
internal const val RECENT="最近播放"

@Composable internal fun CatalogLine(item:Row,key:String?=null,open:()->Unit) {
    Line(Modifier.fillMaxWidth().waveClick(onClick=open).padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
        if (item.uri?.substringAfter(':')?.startsWith("artist:")==true) ArtistPortrait(item.image, Modifier.size(50.dp).coverTravel(key))
        else Box(Modifier.coverTravel(key)) { Thumb(item.image,50.dp) }
        Caption(item,Modifier.weight(1f).padding(horizontal=12.dp))
        Icon(Icons.Outlined.ChevronRight,null,tint=Accent)
    }
}

// Both layouts consume one account feed. Hiding a home shortcut does not hide a library category.
private val libraryFeeds = listOf(Block.ARTISTS, Block.TOP, Block.HISTORY)

internal fun onlineFeeds(home: List<Slot>, includeLibrary: Boolean = true): Set<Block> =
    home.filter { it.enabled }.mapTo(linkedSetOf()) { it.block } + if (includeLibrary) libraryFeeds else emptyList()

@Composable internal fun LibraryHub(c:OrbitController,library:ProviderLibrary) {
    var artists by remember { mutableStateOf(false) }
    if (artists) FeedSheet(Block.ARTISTS, c.feeds[Block.ARTISTS].orEmpty(), { artists=false }) { c.push(it) }
    LaunchedEffect(c) { c.fetchAlbums() }
    LibraryBrowser(library, open={ section ->
        when(section) {
            Section.SAVED -> c.library(CollectionTab.TRACKS)
            Section.LISTS -> c.library(CollectionTab.LISTS)
            Section.ALBUMS -> c.library(CollectionTab.ALBUMS)
            else -> c.pushList(section.label)
        }
    }, playlist={c.playlist(it)}, albumRail={AlbumStrip(c,it,"hub")}, extra={
        ShelfPair({
            Entry(Icons.Outlined.Person,"收藏中的歌手"){c.library(CollectionTab.ARTISTS)}
        },{
            Entry(WaveIcons.Album,"收藏歌曲的专辑"){c.library(CollectionTab.ALBUMS,fromSongs=true)}
        })
    }) {
        if(c.albumLoading)item{LinearProgressIndicator(Modifier.fillMaxWidth())}
        libraryFeeds.forEach { block ->
            val rows = c.feeds[block].orEmpty()
            val artist = block == Block.ARTISTS
            if (rows.isNotEmpty() || artist && c.artistPeriod != Period.SHORT) {
                item("library-" + block.name) {
                    if (rows.isEmpty()) SectionLabel(block.title)
                    else RailTitle(block.title) {
                        if (artist) artists = true else c.showSongs(block.title, rows)
                    }
                    if (artist) {
                        ArtistPeriods(c)
                        Spacer(Modifier.height(8.dp))
                    }
                    if (rows.isNotEmpty()) PlaylistRail(rows.take(12), artist) {
                        if (artist) c.push(it) else c.start(it,rows)
                    } else Text(if (c.feeds.containsKey(block)) displayLabel("这一时段还没有排行")
                        else displayLabel(c.feedError.ifBlank { "正在读取排行…" }))
                }
            }
        }
    }
}

@Composable internal fun LibraryBrowser(
    library:ProviderLibrary, open:(Section)->Unit, playlist:(Row)->Unit,
    albumRail:@Composable (List<Row>)->Unit, extra:(@Composable ()->Unit)?=null,
    tail:LazyListScope.()->Unit={}
) {
    val shortcuts=library.shortcuts
    val lists=library.playlists
    val albums=library.albums
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(18.dp,6.dp,18.dp,24.dp),
        verticalArrangement=Arrangement.spacedBy(12.dp)){
        item(key = "quickSources") { LibrarySwitcher() }
        if(shortcuts.isNotEmpty()) item {
            if(shortcuts.size<=3) LibraryLinks(shortcuts,open)
            else ShelfPair({LibraryLinks(shortcuts.take(3),open)}, {LibraryLinks(shortcuts.drop(3),open)})
        }
        extra?.let { content -> item { content() } }
        if(lists.isNotEmpty()) item {
            RailTitle(Section.LISTS.label){open(Section.LISTS)}
            PlaylistRail(lists.take(12),false,playlist)
        }
        if(albums.isNotEmpty()) item {
            RailTitle(Section.ALBUMS.label){open(Section.ALBUMS)}
            albumRail(albums.take(12))
        }
        tail()
    }
}

@Composable private fun LibraryLinks(links:List<LibraryItem>,open:(Section)->Unit) {
    GlassGroup(24.dp,MaterialTheme.colorScheme.surface,PaddingValues(horizontal=15.dp,vertical=5.dp)){
        links.forEachIndexed { index, link ->
            if(index>0) Rule()
            val icon=when(link.section) {
                Section.SAVED -> Icons.Outlined.FavoriteBorder
                Section.LISTS -> Icons.AutoMirrored.Outlined.QueueMusic
                Section.ALBUMS -> WaveIcons.Album
                Section.FOLLOWING -> Icons.Outlined.Person
                Section.RECENT -> Icons.Outlined.History
                Section.FREQUENT -> Icons.Outlined.GraphicEq
            }
            Entry(icon,link.section.label,link.caption){open(link.section)}
        }
    }
}

@Composable private fun RailTitle(title:String,all:()->Unit) {
    Line(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        SectionLabel(title)
        Spacer(Modifier.weight(1f))
        WaveTextButton(all){Text(word(R.string.all_arrow))}
    }
}

@Composable internal fun ListeningList(c:OrbitController,destination:Destination) {
    val title=destination.item.title
    val follow=title==FOLLOWING
    if(title==RECENT){ ListeningHistory(c,destination);return }
    val block=Block.TOP
    val scope=if(follow)FOLLOW_READ else TASTE
    val allowed=scope in c.permissions
    var after by remember(title){mutableStateOf<String?>(null)}
    var next by remember(title){mutableStateOf<String?>(null)}
    var rows by remember(title){mutableStateOf(if(follow)emptyList() else c.feeds[block].orEmpty())}
    var error by remember(title){mutableStateOf("")}
    var busy by remember(title){mutableStateOf(false)}
    var retry by remember(title){mutableIntStateOf(0)}
    LaunchedEffect(title,allowed,after,retry,c.followRevision){
        if(!allowed)return@LaunchedEffect
        busy=true;error=""
        try{
            if(follow){
                val disk=c.readCached("following")
                if(after==null && disk!=null) {
                    rows=disk.shelf.rows
                    next=disk.cursor
                    if(retry==0 && disk.fresh(System.currentTimeMillis(),RECENT_MS))return@LaunchedEffect
                }
                val suffix=after?.let{"&"+form("after" to it)}.orEmpty()
                val page=c.explore.get("/me/following?type=artist&limit=50"+suffix,fresh=true).obj("artists")?:throw Incomplete()
                val part=page.entriesOf("items").mapNotNull{it.face("artist")}
                rows=(if(after==null)part else rows+part).distinctBy{it.uri}
                next=page.obj("cursors")?.str("after")?.takeIf{it!=after && !page.str("next").isNullOrBlank()}
                if(rows.size<=250 && (after==null || disk?.cursor==after))
                    c.storeShelf("following",Shelf(rows,1,rows.size),
                        time=if(after==null)System.currentTimeMillis() else disk?.time ?: 0L,cursor=next)
            }else{
                val cached=c.readCached("feed_"+block.name)
                if(cached!=null) {
                    rows=cached.shelf.rows
                    if(retry==0 && cached.fresh(System.currentTimeMillis(),block.freshFor()))return@LaunchedEffect
                }
                val path=block.feed(c.permissions)?:return@LaunchedEffect
                rows=parseFeed(block,c.explore.get(path))
                c.feeds[block]=rows
                c.storeShelf("feed_"+block.name,Shelf(rows,1,rows.size))
            }
        }catch(e:Exception){if(e is CancellationException)throw e;error=reason(e)}
        finally{busy=false}
    }
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(18.dp)){
        if(!allowed)item {
            Text(if(follow)displayLabel("需要 Spotify 的关注列表读取权限。收藏歌曲中的歌手不会算作已关注。")
                else displayLabel("需要读取听歌偏好与播放记录。"))
            WaveTextButton({c.login(if(follow)setOf(FOLLOW_READ) else emptySet())}){Text(word(R.string.s_auth))}
        }else{
            if(!follow)item{Text(displayLabel("近四周 · 按偏好排名"),color=Accent)}
            if(error.isNotEmpty()) item{
                if(!(error.contains("可重试") && c.status.contains("可重试")))Text(displayLabel(error))
                WaveTextButton({retry++}){Text(word(R.string.s_retry))}
            }
            if(busy)item{LinearProgressIndicator(Modifier.fillMaxWidth())}
            if(rows.isEmpty() && !busy && error.isEmpty())item{Text(word(R.string.s_no_history))}
            items(rows){row->
                if(follow)CatalogLine(row,"following"+row.uri){c.push(row,"following"+row.uri)}
                else Track(c,row){c.start(row,rows)}
            }
            if(next!=null && !busy && error.isBlank())item{WaveTextButton({after=next}){Text(word(R.string.more))}}
        }
    }
}
