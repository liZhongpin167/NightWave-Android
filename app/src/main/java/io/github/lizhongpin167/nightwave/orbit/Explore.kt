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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.github.lizhongpin167.nightwave.ui.*
import io.github.lizhongpin167.nightwave.ui.Text
import kotlinx.coroutines.*

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import android.content.Intent

internal class Links(val scope:SharedTransitionScope,val visibility:AnimatedVisibilityScope)
internal val LocalArt=staticCompositionLocalOf<Links?>{null}

@Composable internal fun Modifier.coverTravel(
    key: String?, staticArt: Boolean = false, shape: Shape = artworkShape()
): Modifier {
    // Clip outside the recorded layer. The flight draws its own mask in the
    // current frame, not a second rounded edge baked into the thumbnail.
    val frame = clip(shape)
    val motion = LocalNightMotion.current
    if (key == null || !motion.decorative) return frame
    val links = LocalArt.current ?: return frame.tabArtwork(key, staticArt)
    return with(links.scope) {
        val mask = remember(links.scope, shape) { OverlayClip(shape) }
        frame.sharedElement(rememberSharedContentState(key),links.visibility,
            clipInOverlayDuringTransition = mask,
            boundsTransform=BoundsTransform { _,_-> motion.travel(NightMotion.ART) })
    }
}

@Composable internal fun BrowseHost(c:OrbitController,catalog:ProviderCatalog,active:Boolean,playerOpen:Boolean,
                                    back:()->Unit,content:@Composable ()->Unit) {
    val entries=c.trail.entries
    val current=entries.lastOrNull()
    val parent=entries.getOrNull(entries.size-2)
    val motion=LocalNightMotion.current
    val saved=rememberSaveableStateHolder()
    // Evicting the oldest entry shifts every other index, but those visits can still return.
    DisposableEffect(entries,saved) {
        onDispose {
            for(entry in entries) if(entry.released) saved.removeState(entry.saveKey)
        }
    }
    var edge by remember { mutableFloatStateOf(0f) }
    val pages=backTransition(current,parent,active && current!=null,back) { edge = it }
    LaunchedEffect(pages.currentState, pages.targetState) {
        if (pages.currentState === pages.targetState) edge = 0f
    }
    val sliding = edge != 0f && (pages.targetState?.saveKey ?: 0L) < (pages.currentState?.saveKey ?: 0L)
    val duration = motion.duration(NightMotion.PAGE)
    SharedTransitionLayout {
        pages.AnimatedContent(Modifier.fillMaxSize().clipToBounds(),transitionSpec={
            if (edge != 0f && (targetState?.saveKey ?: 0L) < (initialState?.saveKey ?: 0L)) return@AnimatedContent predictivePagePop(edge, duration)
            val direction = if ((targetState?.saveKey ?: 0L) < (initialState?.saveKey ?: 0L)) -1 else 1
            (fadeIn(motion.transition(265)) + slideInHorizontally(motion.travel(370)) { direction * it / 9 })
                .togetherWith(fadeOut(motion.transition(210)) + slideOutHorizontally(motion.travel(340)) { -direction * it / 11 })
        }) { page->
            val frame = if (sliding) {
                val hidden = transition.animateFloat({ tween(duration, easing = LinearEasing) }, label = "browse depth") {
                    if (it == EnterExitState.Visible) 0f else 1f
                }
                Modifier.fillMaxSize().predictivePageDepth(page === pages.targetState, edge) { hidden.value }
            } else Modifier.fillMaxSize()
            // The shared overlay sits above both clips. During a gesture each cover stays on its page.
            val links = if (sliding) null else Links(this@SharedTransitionLayout,this)
            // 'active' only enables page-pop gestures; an open filter deliberately disables them.
            val interactive = !sliding && page === current
            CompositionLocalProvider(LocalArt provides links,
                LocalSearchHostActive provides (LocalSearchHostActive.current && interactive && !playerOpen)) {
                saved.SaveableStateProvider(page?.saveKey ?: "hub") {
                    // AnimatedContent forces a full-size child. Do not propagate its
                    // minimum height to progress bars, messages or other leaf widgets.
                    Box(frame.pageInput(interactive),propagateMinConstraints=false) {
                        when {
                            page==null -> content()
                            page.fromSong -> ArtistFromSong(c,page)
                            page.item.uri?.startsWith("spotify:album:")==true -> AlbumDetail(c,page)
                            page.item.uri.kind()=="artist" && page.item.subtitle.isNotBlank() -> ArtistDetail(c,page,page.item)
                            page.item.uri!=null -> LinkedDetail(c,catalog,page)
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
@Composable private fun LinkedDetail(c:OrbitController,catalog:ProviderCatalog, visit:Destination) {
    val source=visit.item
    val knownPlaylist=source.uri.kind()=="playlist" && source.ownerId!=null
    // On back, restore the visible row in the first frame, before the playlist refresh finishes.
    val preview = remember(visit) { visit.playlistPreview }
    var item by remember(visit) { mutableStateOf(preview?.first ?: visit.artists?.singleOrNull() ?: source.takeIf { knownPlaylist }) }
    var contents by remember(visit) { mutableStateOf(preview?.second) }
    var failure by remember { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(visit,retry) {
        failure=""
        try {
            if(item==null || (preview!=null && !knownPlaylist))item=try { catalog.resolve(source) } catch(e:java.io.IOException) {
                if(source.uri.kind()!="playlist" || !e.canUseSnapshot()) throw e
                source
            }
            item?.takeIf { it.uri.kind()=="artist" }?.let { visit.rememberArtists(listOf(it)) }
            if(source.uri.kind()=="playlist") {
                val shelf = catalog.playlist(source)
                contents = shelf
                visit.playlistPreview = (item ?: source) to shelf
            }
        } catch(e:Exception) {
            if(e is CancellationException)throw e
            failure=if(e is HttpError && e.status in listOf(403,404))"这个来源暂时不可访问" else reason(e)
        }
    }
    val row=item
    val page=contents
    val art = (row ?: source).playlistArt(visit.origin, source)
    when {
        failure.isNotEmpty()->LinkedPlaceholder(art) {
                if(row!=null && row.uri.kind()=="playlist"){
                    LaunchedEffect(row.uri,c.permissions){c.checkSaved(requireNotNull(row.uri))}
                    CollectionHeading(c,row,true,null,art)
                    Problem("曲目暂时无法读取 · $failure"){retry++}
                } else {
                    if (art != null) CollectionBanner(source,true,null,art)
                    Problem(failure){retry++}
                    WaveTextButton({c.original(source.uri)}){Text(word(R.string.s_open))}
                }
        }
        row == null && art != null -> LinkedPlaceholder(art) {
            CollectionBanner(source,true,null,art)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        row==null -> LinearProgressIndicator(Modifier.fillMaxWidth())
        row.uri.kind()=="artist" -> ArtistDetail(c,visit,row)
        row.uri.kind()=="track" -> LazyColumn(contentPadding=PaddingValues(18.dp)){
            item {
                LibraryArt(row,false,Modifier.widthIn(max=240.dp)){c.albumFor(row)}
                SaveButton(c,row)
                if(row.album!=null)WaveTextButton({c.albumFor(row)}){Text(displayLabel("专辑 · ")+row.album+"  ›")}
                if(row.subtitle.isNotBlank())WaveTextButton({c.artistFor(row.uri,row.subtitle)}){Text(row.subtitle+"  ›")}
                NightButton({c.start(row,listOf(row))}){Text(word(R.string.s_play_track))}
            }
        }
        page!=null -> DetailPane(c,page,row,linked=true,art=art,visitKey=visit.saveKey,
            filter=visit.playlistFilter)
        else -> LinkedPlaceholder(art) {
            CollectionHeading(c,row,true,null,art)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

/** Show the destination at the final bounds while its songs load or a retry is visible.
 * Keep this scroll separate so the one-item preview cannot clamp a restored song index. */
@Composable private fun LinkedPlaceholder(art: OrbitPlaylistArt?, content: @Composable () -> Unit) {
    val scroll = rememberLazyListState()
    PlaylistCoverFrame(art?.image.orEmpty(), scroll, null) {
        LazyColumn(Modifier.fillMaxSize().readingPane(art != null && LocalTablet.current), state = scroll,
            contentPadding = if (art == null) PaddingValues(18.dp) else PaddingValues(19.dp,6.dp,19.dp,14.dp)) {
            item { Column(Modifier.fillMaxWidth()) { content() } }
        }
    }
}

/** Shared by Spotify and QQ Music. Album names are metadata, not localization keys. */
@Composable internal fun AlbumHero(title: String, image: String?, origin: String? = null,
                                   trackPreview: String? = null, titleAction: (@Composable () -> Unit)? = null) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val painter = rememberPlayerArt(image)
        val frame = Modifier.widthIn(max=310.dp).fillMaxWidth(.75f).aspectRatio(1f)
            .coverTravel(origin).background(Accent.copy(alpha=.1f))
        if (trackPreview == null) {
            Image(painter, word(R.string.album_cover_description), frame, contentScale=ContentScale.Fit)
        } else {
            // Reuse the row's cached 48dp request until the master is decoded. Keep the
            // shared node mounted when the image changes during the transition.
            Box(frame, propagateMinConstraints = true) {
                if (painter is ColorPainter) Thumb(trackPreview,48.dp)
                else Image(painter, word(R.string.album_cover_description), contentScale=ContentScale.Fit)
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    Line(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).padding(vertical = 6.dp),
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = 20.sp,
            maxLines = if (titleAction == null) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
        if (titleAction != null) {
            // Let long translated actions wrap rather than squeezing out the title.
            Box(Modifier.widthIn(max = (LocalPageWidth.current * .45f).dp)) { titleAction() }
        }
    }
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
            val preview = item.image?.takeIf { page.origin?.startsWith(PLAYLIST_TRACK_ART) == true }
            AlbumHero(album.title, album.image ?: preview, page.origin, preview)
            Line(Modifier.horizontalScroll(rememberScrollState())) {
                release?.artists?.forEach { artist-> WaveTextButton({c.push(artist)}){Text(artist.title+"  ›")} }
            }
            release?.let{ data->
                Text(listOfNotNull(data.date.takeIf{it.isNotBlank()}, quantityLabel(R.plurals.song_count, data.total),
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

@Composable private fun ArtistFromSong(c:OrbitController,visit:Destination) {
    val source=visit.item
    var artists by remember(visit){mutableStateOf(visit.artists)}
    var error by remember(source){mutableStateOf("")}
    var retry by remember{mutableIntStateOf(0)}
    LaunchedEffect(visit,retry) {
        if(artists!=null)return@LaunchedEffect
        error=""
        try {
            val choices=if(source.uri?.startsWith("spotify:track:")==true)
                c.explore.get("/tracks/"+source.spotifyId("track")).entriesOf("artists").mapNotNull{it.face("artist")}
            else parseHits(c.explore.get(searchPath(source.title,SearchGroup.ARTIST,0)),SearchGroup.ARTIST,0)
                .groups[SearchGroup.ARTIST].orEmpty().filter{it.title.equals(source.title,true)}
            if(choices.isEmpty()) error="暂时未找到对应的歌手" else {
                visit.rememberArtists(choices)
                artists=choices
            }
        } catch(e:Exception){if(e is CancellationException)throw e;error=reason(e)}
    }
    val rows=artists.orEmpty()
    when {
        error.isNotBlank()-> Problem(error){retry++}
        rows.isEmpty()->LinearProgressIndicator(Modifier.fillMaxWidth())
        rows.size==1->ArtistDetail(c,visit,rows.first())
        else->LazyColumn(contentPadding=PaddingValues(20.dp)){
            item{SectionLabel("选择歌手")}
            items(rows){artist->CatalogLine(artist){c.push(artist)}}
        }
    }
}

@Composable private fun ArtistDetail(c:OrbitController,visit:Destination,item:Row) {
    val path="/artists/"+item.spotifyId("artist")
    var artist by remember(visit){mutableStateOf(visit.artists?.singleOrNull() ?: item)}
    val saved=remember(c.saved,item){savedBy(c.saved?.rows.orEmpty(),item.title,item.uri)}
    // Populate the rails on the first frame so LazyRow can restore a later page's cover.
    var works by remember(visit){mutableStateOf(visit.works ?: Works(emptyList(),emptyList(),null))}
    var requested by remember(visit){mutableStateOf(visit.initialWorksOffset)}
    var retry by remember(visit){mutableIntStateOf(0)}
    var pending by remember(visit){mutableStateOf(requested!=null)}
    var error by remember{mutableStateOf("")}
    var sample by remember(item){mutableStateOf<List<Row>>(emptyList())}
    LaunchedEffect(item,c.permissions) {
        if(FOLLOW_READ in c.permissions)c.checkSaved(requireNotNull(item.uri))
    }
    LaunchedEffect(visit) {
        if(artist.image.isNullOrBlank())try {
            artist=c.explore.get(path).face("artist")?:item
            visit.rememberArtists(listOf(artist))
        }
        catch(e:Exception){if(e is CancellationException)throw e}
        if(saved.isEmpty())try {
            val data=c.explore.get(searchPath("artist:"+item.title,SearchGroup.SONG,0))
            sample=data.obj("tracks")?.entriesOf("items").orEmpty()
                .filter{t->t.entriesOf("artists").any{it.str("uri")==item.uri}}.mapNotNull{it.face("track")}
        } catch(e:Exception){if(e is CancellationException)throw e}
    }
    LaunchedEffect(visit,requested,retry){
        val offset=requested ?: return@LaunchedEffect
        pending=true;error=""
        try {
            val data=c.explore.get("$path/albums?include_groups=album%2Csingle%2Cappears_on%2Ccompilation&limit=10&offset=$offset")
            visit.appendWorks(offset,worksPage(data,offset))?.let { works=it }
        } catch(e:Exception){if(e is CancellationException)throw e;error=reason(e)}
        finally {pending=false}
    }
    val tracks=saved.ifEmpty{sample}
    val artPrefix="artist:${visit.saveKey}:"
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=22.dp)) {
        item { ArtistHero(artist.title, artist.image, visit.origin) }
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
        if(works.albums.isNotEmpty()) item("studio") {
            Column(inset) { SectionLabel("专辑"); AlbumStrip(c,works.albums,artPrefix+"studio") }
        }
        if(works.singles.isNotEmpty()) item("singles") {
            Column(inset) { SectionLabel("单曲与 EP"); AlbumStrip(c,works.singles,artPrefix+"singles") }
        }
        if(works.features.isNotEmpty()) item("features") {
            Column(inset) { SectionLabel("参与作品"); AlbumStrip(c,works.features,artPrefix+"features") }
        }
        if(works.compilations.isNotEmpty()) item("compilations") {
            Column(inset) { SectionLabel("精选与合辑"); AlbumStrip(c,works.compilations,artPrefix+"compilations") }
        }
        item {
            Box(inset) {
                if(error.isNotBlank()) Problem("作品暂时无法读取 · "+error){retry++}
                else if(pending)LinearProgressIndicator(Modifier.fillMaxWidth())
                else works.next?.let{next-> WaveTextButton({requested=next}){Text(displayLabel("加载更多作品"))} }
            }
        }
        if(tracks.isNotEmpty()) {
            item { Box(inset) { SectionLabel(if(saved.isEmpty())"歌手作品" else "你收藏的歌曲") } }
            itemsIndexed(tracks) { i, song -> SongCell(i, tracks.size, inset) { Track(c,song){c.start(song,tracks)} } }
        }
    }
}
