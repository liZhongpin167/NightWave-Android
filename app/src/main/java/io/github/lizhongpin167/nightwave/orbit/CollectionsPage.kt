package io.github.lizhongpin167.nightwave.orbit

import io.github.lizhongpin167.nightwave.R
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Row as Line
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import io.github.lizhongpin167.nightwave.ui.*
import io.github.lizhongpin167.nightwave.ui.Text

@Composable internal fun LibraryArt(item:Row, artist:Boolean, modifier: Modifier, key:String?=null,open:()->Unit) {
    Column(modifier.waveClick(onClick=open),horizontalAlignment=if(artist) Alignment.CenterHorizontally else Alignment.Start) {
        val frame = Modifier.fillMaxWidth().aspectRatio(1f)
        val artwork = if (artist) frame.coverTravel(key, shape = CircleShape) else frame.orbitArtwork(key)
        Box(artwork
            .background(Accent.copy(alpha=.12f)), contentAlignment=Alignment.Center) {
            if(item.image.isNullOrBlank()) Icon(WaveIcons.Album,null,Modifier.size(36.dp),tint=Accent)
            else if (artist) ArtistPortrait(item.image, Modifier.fillMaxSize())
            else AsyncImage(item.image,null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
        }
        Text(item.title,Modifier.padding(top=8.dp),fontSize=15.sp,fontWeight=FontWeight.SemiBold,
            maxLines=1,overflow=TextOverflow.Ellipsis)
        if(item.subtitle.isNotBlank()) Text(item.subtitle,fontSize=12.sp,maxLines=1,
            overflow=TextOverflow.Ellipsis,color=LocalContentColor.current.copy(alpha=.65f))
    }
}

@Composable internal fun CollectionPane(c:OrbitController) {
    val category=c.libraryTab
    val timing = LocalNightMotion.current
    val pages = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    Column(Modifier.fillMaxSize().padding(horizontal=18.dp)) {
        Line(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical=8.dp),
            horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            CollectionTab.entries.forEach { tab ->
                val selected=category==tab
                Text(displayLabel(tab.label),Modifier.filterPill(selected)
                    .waveClick{ c.libraryTab=tab;c.search="" }
                    .padding(horizontal=14.dp,vertical=10.dp),
                    color=if(selected) MaterialTheme.colorScheme.onPrimary else LocalContentColor.current,
                    fontWeight=if(selected) FontWeight.Bold else FontWeight.Normal,fontSize=14.sp)
            }
        }
        NightSearchReveal(c.filterLibrary, focusOnOpen = true) { focus ->
            OutlinedTextField(c.search,{c.search=it},Modifier.fillMaxWidth().then(focus),
                singleLine=true,placeholder={Text(language().res.getString(R.string.s_filter, displayLabel(category.label)))},shape=RoundedCornerShape(20.dp),
                trailingIcon={WaveFieldAction({c.search="";c.filterLibrary=false}){Icon(Icons.Outlined.Close,displayLabel("结束筛选"))}})
        }
        AnimatedContent(category, Modifier.weight(1f).fillMaxWidth(), transitionSpec = {
            orbitSlide(timing, targetState.ordinal > initialState.ordinal, NightMotion.PEER)
        }, label = "Spotify collection") { tab ->
            pages.SaveableStateProvider(tab.name) {
                Box(Modifier.fillMaxSize().pageInput(tab == category)) {
                    CollectionRows(c, tab)
                }
            }
        }
    }
}

@Composable private fun CollectionRows(c: OrbitController, category: CollectionTab) {
    val query=c.search.trim()
    val songs=c.saved?.rows.orEmpty()
    val artist=category==CollectionTab.ARTISTS
    val albums=category==CollectionTab.ALBUMS
    var records by rememberSaveable { mutableStateOf(c.albumGroups) }
    val grouped=artist || albums && records
    val available=when {
        category==CollectionTab.LISTS -> c.lists!=null
        albums && !records -> Block.ALBUMS in c.feeds
        else -> c.saved!=null
    }
    val groups=remember(songs,artist,grouped){ if(grouped) groupsOf(songs,artist) else emptyList() }
    val source=when {
        grouped -> remember(groups){groups.map{it.face}}
        albums -> c.feeds[Block.ALBUMS].orEmpty()
        category==CollectionTab.LISTS -> c.lists?.rows.orEmpty()
        else -> songs
    }
    val rows=remember(source,query) { if(query.isEmpty()) source else source.filter {
        it.title.contains(query,true) || it.subtitle.contains(query,true) || it.album?.contains(query,true)==true
    } }
    LaunchedEffect(albums,records,c.tab) { if(albums && !records && c.tab==1 && c.libraryTab==category) c.fetchAlbums() }
    val cols = (LocalPageWidth.current / (if (artist) 134 else 176)).coerceIn(if (artist) 3 else 2,6)
    key(category,records,query) {
        val state=rememberLazyListState()
        val extra=if(grouped || category==CollectionTab.TRACKS)
            visibleMetadata(c,rows,state,1,if(grouped)cols else 1,grouped) else emptyMap()
        LazyColumn(Modifier.fillMaxSize(),state=state,contentPadding=PaddingValues(bottom=18.dp)) {
            item(key="section-title") {
                Line(Modifier.fillMaxWidth().heightIn(min=50.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text((if(albums) if(records)displayLabel("来自收藏歌曲") else displayLabel("已收藏专辑") else displayLabel(category.label))+if(available)" · "+rows.size else "",
                        Modifier.weight(1f),fontSize=15.sp,fontWeight=FontWeight.SemiBold)
                    if(category==CollectionTab.LISTS) PlaylistTools(c)
                    if(albums) WaveTextButton({records=!records;c.search=""}){Text(if(records)displayLabel("已收藏专辑") else displayLabel("来自收藏歌曲"))}
                }
            }
            if(albums && !records && c.albumLoading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if(rows.isEmpty()) item {
                Text(displayLabel(when {
                    !available && albums && !records && c.albumLoading -> "正在读取专辑…"
                    !available && c.loading.isNotEmpty() -> c.loading
                    !available -> "本机暂无这部分缓存，暂时无法显示。"
                    query.isNotEmpty() -> "没有匹配的内容"
                    else -> "这里还没有"+category.label
                }),Modifier.padding(vertical=22.dp))
            }
            if(category==CollectionTab.TRACKS) {
                itemsIndexed(rows) { i,song -> SongCell(i, rows.size) { Track(c,extra[song.uri] ?: song){c.start(song,rows,index=i)} } }
            } else {
                items((rows.size+cols-1)/cols){line ->
                    Line(Modifier.fillMaxWidth().padding(bottom=17.dp),horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                        repeat(cols){ i->
                            val basic=rows.getOrNull(line*cols+i)
                            val item=basic?.let { row ->
                                extra[row.uri]?.let { if(artist)it.copy(subtitle=row.subtitle) else it } ?: row
                            }
                            val origin = if ((albums || artist) && item?.uri != null) "grid" + item.uri
                                else item?.playlistKey(PlaylistEntry.GRID)
                            if(item==null) Spacer(Modifier.weight(1f))
                            else LibraryArt(item,artist,Modifier.weight(1f),origin) {
                                when {
                                    artist && item.uri!=null -> c.push(item,"grid"+item.uri)
                                    artist -> c.artistFor(null,item.title)
                                    albums && item.uri!=null -> c.push(item,"grid"+item.uri)
                                    grouped -> {
                                        val group=groups.first{it.face===item}
                                        c.albumFor(group.tracks.first())
                                    }
                                    else -> c.playlist(item, origin)
                                }
                            }
                        }
                    }
                }
            }
            if(albums && !records && c.moreAlbums && !c.albumLoading)
                item { WaveTextButton({c.fetchAlbums(true)},Modifier.fillMaxWidth()){Text(word(R.string.s_more))} }
        }
    }
}

internal const val PLAYLIST_TRACK_ART = "orbit:playlist-track:"

@Composable internal fun DetailPane(c:OrbitController, page:Shelf, source:Row?, linked:Boolean=false,
                                    art: OrbitPlaylistArt? = null, visitKey: Long = 0L,
                                    filter: PlaylistFilter? = null) {
    val query=filter?.query?.trim() ?: c.search
    val rows=remember(page,query) { page.rows.matching(query) }
    val playlist=source?.uri.kind()=="playlist"
    val album=source?.uri.kind()=="album"
    val context=if(query.isBlank() && (playlist || album))source?.uri else null
    LaunchedEffect(source,c.permissions){ if(album || playlist)c.checkSaved(requireNotNull(source?.uri)) }
    val state=playlistScroll(filter, rememberLazyListState())
    val extra=visibleMetadata(c,rows,state,1)
    val artwork = if (playlist) source?.playlistArt(art?.key) ?: art else null
    PlaylistFilterFrame(artwork?.image.orEmpty(), state, null, filter, artwork != null && LocalTablet.current) {
        DetailRows(rows,state,query,heading={
            if(source!=null) {
                CollectionHeading(c,source,linked,page.total,artwork) {
                    if (playlist) CollectionPlayActions(c,rows,context,Modifier.padding(bottom=10.dp))
                }
            }
            if (!playlist) OutlinedTextField(query,{c.search=it},Modifier.fillMaxWidth(),
                placeholder={Text(word(R.string.s_search))},singleLine=true,
                leadingIcon={Icon(Icons.Outlined.Search,null)},shape=RoundedCornerShape(22.dp))
        }) { i,song ->
            val row = extra[song.uri] ?: song
            // A playlist can repeat a track, and two visits can coexist during a pop.
            val origin = if (playlist && row.uri != null && !row.image.isNullOrBlank() && !row.album.isNullOrBlank())
                "$PLAYLIST_TRACK_ART$visitKey:${source?.uri}:$i:${row.uri}" else null
            Track(c,row,origin) { c.start(song,rows,index=i,contextUri=context) }
        }
    }
}

internal fun List<Row>.matching(query:String) = if(query.isBlank()) this else filter {
    it.title.contains(query,true) || it.subtitle.contains(query,true)
}

@Composable internal fun DetailRows(rows:List<Row>,state:LazyListState,query:String,
    heading:@Composable ()->Unit, track:@Composable (Int,Row)->Unit) {
    LazyColumn(Modifier.fillMaxSize(),state=state,contentPadding=PaddingValues(19.dp,6.dp,19.dp,14.dp)) {
        item {
            heading()
            SectionLabel((if(query.isBlank()) "全部歌曲" else "搜索结果")+" · "+rows.size)
        }
        if (rows.isEmpty() && query.isNotBlank()) item {
            Text(word(R.string.s_no_matches), Modifier.padding(vertical = 16.dp))
        }
        itemsIndexed(rows) { i, song -> SongCell(i, rows.size) { track(i, song) } }
    }
}

@Composable internal fun CollectionHeading(c:OrbitController,source:Row,linked:Boolean,total:Int?,
                                           art: OrbitPlaylistArt? = null, playback: @Composable () -> Unit = {}) {
    CollectionBanner(source,linked,total,art) {
        when(source.uri.kind()){
            "playlist" -> PlaylistActions(c,source,linked)
            "album" -> SaveButton(c,source,true)
        }
        if (art != null) playback()
    }
    if (art == null) playback()
}

@Composable internal fun CollectionBanner(source:Row,linked:Boolean,total:Int?,
                                          art: OrbitPlaylistArt? = null,actions:@Composable ()->Unit={}) {
    if (art != null) {
        val host = LocalTabArtwork.current
        CollectionStage(artwork = { side ->
            ImmersivePlaylistCover(art.image, Modifier.size(side).orbitArtwork(art.key, hero = true))
        }) { split, _ ->
            val align = if (split) TextAlign.Start else TextAlign.Center
            val horizontal = if (split) Alignment.Start else Alignment.CenterHorizontally
            Column(Modifier.fillMaxWidth().playlistArrival(host, 0), horizontalAlignment = horizontal) {
                Text(source.title, fontSize = if (split) 27.sp else 23.sp, lineHeight = if (split) 34.sp else 29.sp,
                    fontWeight = FontWeight.Bold, textAlign = align, maxLines = 3, overflow = TextOverflow.Ellipsis)
                val caption = listOfNotNull(source.subtitle.takeIf { it.isNotBlank() },
                    total?.let { quantityLabel(R.plurals.song_count, it) }).joinToString(" · ")
                if (caption.isNotEmpty()) Text(caption, Modifier.padding(top = 5.dp),
                    fontSize = 14.sp, lineHeight = 19.sp, maxLines = 2, textAlign = align,
                    color = LocalContentColor.current.copy(alpha = .75f), overflow = TextOverflow.Ellipsis)
                Column(Modifier.widthIn(max = 446.dp).fillMaxWidth().padding(top = 5.dp),
                    horizontalAlignment = horizontal) { actions() }
            }
        }
        return
    }
    Line(Modifier.fillMaxWidth().padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
        Thumb(source.image,88.dp)
        Column(Modifier.weight(1f).padding(start=14.dp)) {
            if(linked) Text(source.title,fontSize=19.sp,fontWeight=FontWeight.Bold,maxLines=2,overflow=TextOverflow.Ellipsis)
            val caption=listOfNotNull(source.subtitle.takeIf{it.isNotBlank()},total?.let{"$it 首"})
            if(caption.isNotEmpty()) Text(displayLabel(caption.joinToString(" · ")),maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=14.sp)
            actions()
        }
    }
}

@Composable internal fun CollectionPlayActions(c:OrbitController,rows:List<Row>,context:String?,modifier:Modifier) {
    val songs=remember(rows){rows.filter{it.uri!=null}}
    if(songs.isEmpty())return
    CollectionButtons(
        play = { c.start(songs.first(), rows, Order.LINEAR, contextUri = context) },
        shuffle = { c.start(songs.random(), songs, Order.RANDOM) },
        modifier = modifier
    )
}

@Composable private fun PlaylistActions(c:OrbitController,source:Row,linked:Boolean) {
    val uri=source.uri ?: return
    val scope=rememberCoroutineScope()
    val liked=c.membership[uri]
    val own=source.ownerId!=null && source.ownerId==c.accountId
    val access="playlist-modify-public" in c.permissions
    var confirm by remember(uri){ mutableStateOf(false) }
    Line(Modifier.horizontalScroll(rememberScrollState())) {
        when {
            own && !linked -> PlaylistTools(c,playlist=source)
            own -> Text(word(R.string.playlists),color=Accent)
            c.accountId==null || source.ownerId==null -> WaveTextButton({c.retryPlaylistInfo(source)}){ Text(displayLabel("刷新歌单信息")) }
            liked==null -> WaveTextButton({scope.launch{c.checkSaved(uri)}}){Text(displayLabel("刷新收藏状态"))}
            else -> WaveTextButton({
                if(!access)c.login(setOf("playlist-modify-public"))
                else if(liked)confirm=true else c.saveItem(source,true)
            },enabled=!c.saveBusy){ Text(if(!access)displayLabel("授权收藏歌单") else if(liked)displayLabel("已收藏 ✓") else displayLabel("收藏歌单")) }
        }
        WaveTextButton({c.original(uri)}){Text(word(R.string.s_open))}
    }
    if(confirm) VoyageDialog({confirm=false},{Text(displayLabel("取消收藏歌单？"))},
        {Text(displayLabel("从你的 Spotify 音乐库移除「")+source.title+displayLabel("」，不删除原歌单。"))},
        {WaveTextButton({confirm=false;c.saveItem(source,false)}){Text(word(R.string.s_unlike))}},
        {WaveTextButton({confirm=false}){Text(word(R.string.s_keep))}})
}

@Composable internal fun SaveButton(c:OrbitController,row:Row,album:Boolean=false) {
    val liked=c.membership[row.uri] ?: if(album)c.feeds[Block.ALBUMS].orEmpty().any{it.uri==row.uri}
        else c.saved?.rows.orEmpty().any{it.uri==row.uri}
    WaveTextButton({c.moreSong=null;c.saveItem(row,!liked)},enabled=!c.saveBusy) {
        Text(if(liked)displayLabel("取消收藏") else if(album)displayLabel("收藏专辑") else displayLabel("收藏歌曲"))
    }
}

@Composable internal fun SongOptions(c:OrbitController,song:Row) {
    LaunchedEffect(song.uri){song.uri?.let { c.checkSaved(it) }}
    WaveSheet({c.moreSong=null},frost=true) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=21.dp,vertical=10.dp)) {
            Line(verticalAlignment=Alignment.CenterVertically) {
                Thumb(song.image,54.dp)
                Caption(song,Modifier.weight(1f).padding(start=12.dp))
            }
            Rule()
            SaveButton(c,song)
            WaveTextButton({c.moreSong=null;c.addToConnect(song)},enabled=!c.devicesBusy){Text(word(R.string.s_queue))}
            if(song.subtitle.isNotBlank())WaveTextButton({c.moreSong=null;c.artistFor(song.uri,song.subtitle)}){Text(word(R.string.s_artist))}
            PlaylistTools(c,song=song)
            if(!song.album.isNullOrBlank()) WaveTextButton({
                val origin = c.moreSongOrigin
                c.moreSong=null
                c.albumFor(song,origin)
            }){ Text(displayLabel("查看专辑 · ")+song.album,maxLines=1,overflow=TextOverflow.Ellipsis) }
            WaveTextButton({c.moreSong=null;c.original(song.uri)}){Text(word(R.string.s_open))}
            if(c.status.isNotBlank()) Text(displayLabel(c.status),fontSize=13.sp)
        }
    }
}
