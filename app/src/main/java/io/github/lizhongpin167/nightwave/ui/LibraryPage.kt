package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.orbit.coverTravel

import io.github.lizhongpin167.nightwave.R
import androidx.core.content.edit
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lizhongpin167.nightwave.cloud.cloud
import io.github.lizhongpin167.nightwave.data.*
import kotlinx.coroutines.flow.map
import org.json.JSONArray

private val libraryModes = listOf("全部", "歌单", "专辑", "歌手", "收藏", "最近")

@Composable internal fun LibraryModeButton(label: String, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    WaveTextButton(
        onClick = onClick, shape = RoundedCornerShape(16.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        selectedGlass = selected,
        colors = ButtonDefaults.textButtonColors(
            containerColor = if (selected) scheme.primary.copy(alpha = .14f) else Color.Transparent,
            contentColor = if (selected) scheme.primary else scheme.onBackground.copy(alpha = .6f)
        )
    ) {
        Text(displayLabel(label), fontSize = 13.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}

// Keep the navigation route as the back-stack key; the heading follows the visible filter.
internal fun libraryHeading(entry: String, mode: String?): String = when (mode) {
    "歌单" -> "我的歌单"
    "收藏" -> "我的收藏"
    "最近" -> "最近播放"
    "专辑", "歌手" -> mode
    "全部" -> when (entry) {
        "搜索", "本机音乐", "最近添加" -> entry
        else -> "全部歌曲"
    }
    else -> if (entry.startsWith("list:")) "我的歌单" else entry
}

@Composable internal fun LibraryPager(
    tracks: List<Track>, sources: List<Source>, lists: List<Playlist>, model: PlayerModel,
    page: android.content.SharedPreferences, canGoBack: Boolean, motion: Boolean,
    addPlaylist: (Track) -> Unit, scan: () -> Unit, folder: () -> Unit,
    onVisibleMode: (String?) -> Unit
) {
    val timing = LocalNightMotion.current
    val initialMode = remember { page.getString("mode", "全部") }
    var mode by rememberSaveable { mutableIntStateOf(libraryModes.indexOf(initialMode).coerceAtLeast(0)) }
    var source by rememberSaveable { mutableStateOf(page.getString("source", "").orEmpty()) }
    var search by rememberSaveable { mutableStateOf(page.getString("search", "").orEmpty()) }
    var sort by rememberSaveable { mutableStateOf(page.getString("sort", "标题") ?: "标题") }
    val installed by model.app.cloud.plugins.collectAsState()
    var scope by rememberSaveable { mutableIntStateOf(0) }
    var typed by rememberSaveable { mutableStateOf(false) }
    val useCloud = source.isBlank() && search.isNotBlank() && typed && installed.any { it.enabled }
    val filtering = backTransition(search.isNotEmpty(), false, canGoBack, { search = "" })
    val ink by filtering.animateFloat({ tween(200) }, label = "query") { if (it) 1f else 0f }
    val pager = rememberNavigationPager(mode, libraryModes.size, motion) { mode = it }
    LaunchedEffect(sources) {
        if (source.isNotEmpty() && sources.none { it.id == source }) source = ""
    }
    LaunchedEffect(page) {
        snapshotFlow { listOf(source, search, sort, libraryModes[mode]) }.collect { values ->
            page.edit { putString("source", values[0]).putString("search", values[1])
                .putString("sort", values[2]).putString("mode", values[3]) }
        }
    }
    val categories = rememberLazyListState((mode - 3).coerceAtLeast(0))
    var reopenRoot by remember { mutableIntStateOf(0) }
    val visiblePage = pager.currentPage
    val category = if (useCloud && scope != 1) null else libraryModes[visiblePage]
    if (canGoBack) SideEffect { onVisibleMode(category) }
    val revealPage = if (pager.isScrollInProgress) pager.targetPage else visiblePage
    LaunchedEffect(revealPage) {
        val item = categories.layoutInfo.visibleItemsInfo.firstOrNull { it.index == revealPage }
        if (item == null) {
            if (motion) categories.animateScrollToItem(revealPage) else categories.scrollToItem(revealPage)
        } else {
            val layout = categories.layoutInfo
            val delta = when {
                item.offset < layout.viewportStartOffset -> item.offset - layout.viewportStartOffset
                item.offset + item.size > layout.viewportEndOffset -> item.offset + item.size - layout.viewportEndOffset
                else -> 0
            }
            if (delta != 0) {
                if (motion) categories.animateScrollBy(delta.toFloat(), timing.transition(240)) else categories.scrollToItem(revealPage)
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val light = isLightGlass()
            val searchFill = if (light) MaterialTheme.colorScheme.surface.copy(alpha = .80f)
                else MaterialTheme.colorScheme.onBackground.copy(alpha = .06f)
            TextField(value = search, onValueChange = { search = it; typed=true }, singleLine = true,
                placeholder = { Text(word(R.string.search_music), fontSize = 14.sp) },
                leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(20.dp)) },
                modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = if (search.isEmpty()) 1f else .35f + ink * .65f }, shape = RoundedCornerShape(18.dp),
                textStyle = LocalTextStyle.current.copy(fontSize = 14.sp),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = searchFill,
                    unfocusedContainerColor = searchFill
                ))
            if (useCloud) Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                listOf("综合","我的曲库","云端音乐").forEachIndexed { i,label ->
                    WaveFilterChip(scope==i,{scope=i},{Text(displayLabel(label))})
                }
            }
            if (!useCloud || scope==1) LazyRow(state = categories, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                items(libraryModes.size) { index ->
                    LibraryModeButton(libraryModes[index], visiblePage == index) {
                        if (pager.settledPage == index && !pager.isScrollInProgress) reopenRoot++ else mode = index
                    }
                }
            }
        }
        if (useCloud && scope!=1) CloudSearch(model,search.trim(),tracks,scope==2) else HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth()) { index ->
            Box(Modifier.fillMaxSize().graphicsLayer {
                if (motion) {
                    val distance = kotlin.math.abs(pager.currentPage - index + pager.currentPageOffsetFraction)
                    alpha = 1f - .48f * distance.coerceIn(0f, 1f)
                }
            }) {
                LibraryPage(tracks, sources, lists, model, page, canGoBack && pager.settledPage == index,
                    libraryModes[index], initialMode == libraryModes[index], mode == index, reopenRoot, motion,
                    { mode = libraryModes.indexOf(it) }, source, { source = it; model.chooseLibrary(it.takeUnless { it.startsWith("js:") }.orEmpty()) }, search,
                    sort, { sort = it }, addPlaylist, scan, folder)
            }
        }
    }
}

private data class LibraryDetail(
    val album: String, val albumOwner: String, val albumSource: String,
    val artist: String, val playlist: String
)

@Composable private fun LibraryPage(
    tracks: List<Track>, sources: List<Source>, lists: List<Playlist>, model: PlayerModel,
    page: android.content.SharedPreferences, canGoBack: Boolean, mode: String, restoreDetail: Boolean,
    active: Boolean, reopenRoot: Int, motion: Boolean, selectMode: (String) -> Unit,
    source: String, changeSource: (String) -> Unit,
    search: String, sort: String, changeSort: (String) -> Unit,
    addPlaylist: (Track) -> Unit, scan: () -> Unit, folder: () -> Unit
) {
    val prefix = "detail-$mode-"
    fun saved(key: String, default: String = "") =
        page.getString(prefix + key, if (restoreDetail) page.getString(key, default) else default).orEmpty()
    var sourceMenu by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    var album by rememberSaveable { mutableStateOf(saved("album")) }
    var albumOwner by rememberSaveable { mutableStateOf(saved("albumOwner")) }
    var albumSource by rememberSaveable { mutableStateOf(saved("albumSource", source)) }
    var selectedArtist by rememberSaveable { mutableStateOf(saved("artist")) }
    var listId by rememberSaveable { mutableStateOf(saved("playlist")) }
    var create by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var editList by remember { mutableStateOf<Playlist?>(null) }
    val list = lists.firstOrNull { it.id == listId }
    fun closeDetail() {
        album = ""
        listId = ""
        selectedArtist = ""
    }
    val previousSource = remember { mutableStateOf(source) }
    LaunchedEffect(source) {
        if (previousSource.value != source) closeDetail()
        previousSource.value = source
    }
    LaunchedEffect(lists, listId) {
        if (listId.isNotEmpty() && list == null) listId = ""
    }
    LaunchedEffect(page, mode) {
        snapshotFlow { mapOf("artist" to selectedArtist, "album" to album,
            "albumOwner" to albumOwner, "albumSource" to albumSource, "playlist" to listId) }
            .collect { state -> page.edit { state.forEach { (key, value) -> putString(prefix + key, value) } } }
    }
    var handledRoot by remember { mutableIntStateOf(reopenRoot) }
    LaunchedEffect(reopenRoot) {
        if (active && reopenRoot != handledRoot) closeDetail()
        handledRoot = reopenRoot
    }
    fun openPlaylist(id: String) { listId = id; album = "" }
    fun openArtist(artist: String) { selectedArtist = artist }
    fun openAlbum(track: Track) {
        album = track.album
        albumOwner = track.albumArtist.ifBlank { track.artist }
        albumSource = track.sourceId
    }
    val destination = LibraryDetail(album, albumOwner.takeIf { album.isNotEmpty() }.orEmpty(),
        albumSource.takeIf { album.isNotEmpty() }.orEmpty(), selectedArtist, listId)
    ArtworkPage(destination, LibraryDetail("","","","",""), canGoBack, ::closeDetail,
        anchored = { _, _ -> mode == "专辑" }) { shown ->
        val (album, albumOwner, albumSource, selectedArtist, listId) = shown
        val list = lists.firstOrNull { it.id == listId }
        val scrollKey = trackId("library-scroll", JSONArray(listOf(
            source, mode, album, albumOwner.takeIf { album.isNotEmpty() }.orEmpty(),
            albumSource.takeIf { album.isNotEmpty() }.orEmpty(), listId, selectedArtist, search, sort
        )).toString())
        val scrollIndexKey = "$scrollKey-body-index"
        val scrollOffsetKey = "$scrollKey-body-offset"
        val scroll = key(scrollKey) {
            rememberLazyListState(page.getInt(scrollIndexKey, page.getInt("$scrollKey-index", 0) - 2).coerceAtLeast(0),
                page.getInt(scrollOffsetKey, if (page.getInt("$scrollKey-index", 0) >= 2) page.getInt("$scrollKey-offset", 0) else 0).coerceAtLeast(0))
        }
        LaunchedEffect(scroll) {
            snapshotFlow {
                if (scroll.layoutInfo.totalItemsCount == 0) null
                else scroll.firstVisibleItemIndex to scroll.firstVisibleItemScrollOffset
            }.collect { location ->
                location?.let { (index, offset) ->
                    page.edit { putInt(scrollIndexKey, index).putInt(scrollOffsetKey, offset) }
                }
            }
        }
        val selectedIds = remember(list?.trackIds) { list?.trackIds?.let { json ->
            val ids = JSONArray(json)
            (0 until ids.length()).associateBy { ids.getString(it) }
        } }
        val sortedTracks=remember(tracks, source, selectedArtist, mode, album, albumOwner, albumSource, selectedIds, list?.syncedList, search, sort) {
            tracks.filter { (source.isBlank()||it.sourceId==source) && (selectedArtist.isBlank() || it.artist==selectedArtist) && (mode!="收藏"||it.favorite) && (mode!="最近"||it.recent>0) && (album.isBlank()||it.sourceId==albumSource && it.album==album && it.albumArtist.ifBlank {it.artist}==albumOwner) &&
            (selectedIds==null||it.id in selectedIds) && (search.isEmpty() || it.title.contains(search,true) || it.artist.contains(search,true) || it.album.contains(search,true)) }.let { when {
                list?.syncedList == true -> it.sortedBy { song -> selectedIds?.get(song.id) }
                mode=="最近" -> it.sortedByDescending(Track::recent);sort=="歌手" -> it.sortedWith(compareBy(Track::artist,Track::title));sort=="最近添加" -> it.sortedByDescending(Track::modified);else -> it.sortedBy {track->track.title.lowercase()} } }
        }
        var priorOrder by remember(scrollKey) { mutableStateOf(emptyList<String>()) }
        val visible = remember(sortedTracks, priorOrder, mode) {
            if (mode != "全部" || priorOrder.isEmpty()) sortedTracks else {
                val current = sortedTracks.associateByTo(LinkedHashMap(), Track::id)
                priorOrder.mapNotNull(current::remove) + current.values
            }
        }
        if (mode == "全部") {
            val order = remember(visible) { visible.map(Track::id) }
            SideEffect { if (priorOrder != order) priorOrder = order }
        }
        val artists = if (mode == "歌手" && selectedArtist.isBlank()) remember(visible) {
            visible.groupBy(Track::artist).entries.sortedBy { it.key }
        } else emptyList()
        val columns=(LocalPageWidth.current / 153).coerceIn(3,6)
        val albumRows = if (mode == "专辑" && album.isBlank()) remember(visible,columns) {
            visible.filter { it.hasAlbum }
                .groupBy { it.albumIdentity }.values.toList().chunked(columns)
        } else emptyList()
        val playlists = if (mode == "歌单" && list == null) remember(lists, source) {
            if (source.isBlank()) lists else lists.filter { it.sourceId == source }
        } else emptyList()
        if (active && canGoBack && destination == shown) {
            val byId = remember(visible) { visible.associateBy(Track::id) }
            LaunchedEffect(scroll, byId.keys) {
                try {
                    snapshotFlow {
                        scroll.layoutInfo.visibleItemsInfo.mapNotNull { item ->
                            (item.key as? String)?.takeIf(byId::containsKey)
                        }
                    }.collect { model.repo.visibleMetadataIds = it }
                } finally {
                    model.repo.visibleMetadataIds = emptyList()
                }
            }
        }
        val isDirectory = (mode == "歌单" && list == null) || (mode == "歌手" && selectedArtist.isBlank()) ||
            (mode == "专辑" && album.isBlank())
        LazyColumn(state=scroll, modifier = Modifier.fillMaxSize().scopeArrival(source), contentPadding=PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp + LocalLibraryBottomPadding.current),
            verticalArrangement = Arrangement.spacedBy(if (isDirectory || LocalMiuix.current) 6.dp else 0.dp)) {
            item { Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    WaveTextButton(onClick={sourceMenu=true},contentPadding=PaddingValues(horizontal=4.dp)) {Text(sources.firstOrNull {it.id==source}?.let { shownSource(sources,it) }?:word(R.string.all_sources),fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis);MenuArrow(sourceMenu)}
                    WaveMenu(expanded=sourceMenu,onDismissRequest={sourceMenu=false}) {
                        MenuChoice(text={Text(word(R.string.all_sources))},onClick={changeSource("");closeDetail();sourceMenu=false}, checked=source.isBlank())
                        sources.forEach {item -> MenuChoice(text={Text(shownSource(sources,item))},onClick={changeSource(item.id);closeDetail();sourceMenu=false}, checked=source==item.id)}
                    }
                }
                Text(quantityLabel(R.plurals.song_count, visible.size),fontSize=11.sp,color=MaterialTheme.colorScheme.onBackground.copy(alpha=.45f))
                Spacer(Modifier.width(8.dp))
                Box {
                    if (list?.syncedList != true) WaveIconButton(onClick={sortMenu=true}) {Icon(Icons.AutoMirrored.Filled.Sort,displayLabel("歌曲排序"),Modifier.size(20.dp))}
                    WaveMenu(expanded=sortMenu,onDismissRequest={sortMenu=false}) {listOf("标题","歌手","最近添加").forEach {value->MenuChoice(text={Text(displayLabel(value))},onClick={changeSort(value);sortMenu=false}, checked=value==sort)}}
                }
                if (visible.isNotEmpty() && list?.syncedList != true) Spacer(Modifier.width(8.dp))
                if (visible.isNotEmpty()) WaveIconButton(onClick={visible.randomOrNull()?.let {model.play(it,visible, fromAlbum = album.isNotBlank())}}) {Icon(Icons.Default.Shuffle,displayLabel("漫游播放"),Modifier.size(20.dp))}
            } }
            if(mode=="歌单" && list==null) {
                item {Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {Text(word(R.string.playlists),Modifier.weight(1f),fontWeight=FontWeight.Bold);WaveTextButton(onClick={if(source.isBlank() || source.startsWith("js:"))model.message.value="先选择一个存储来源，再新建歌单" else create=true}){Text(word(R.string.add_playlist))}}}
                items(playlists,key={it.id}) { playlist ->
                    val ids=remember(playlist.trackIds) {JSONArray(playlist.trackIds).let {array->(0 until array.length()).map(array::getString).toSet()}}
                    val songs = remember(tracks, ids) { tracks.filter { it.id in ids } }
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface.copy(alpha=if(LocalMiuix.current)1f else .45f)).waveClick {openPlaylist(playlist.id)}.padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
                        Cover(songs.firstOrNull {it.cover.isNotBlank()}?.cover.orEmpty(),Modifier.size(58.dp).clip(RoundedCornerShape(12.dp)))
                        Column(Modifier.weight(1f).padding(horizontal=14.dp)){Text(playlist.name,fontWeight=FontWeight.Medium);Text(displayLabel(if (playlist.syncedList) "${sources.find { it.id == playlist.sourceId }?.name ?: "服务器"} · 只读 · ${songs.size} 首" else "歌单 · ${songs.size} 首"),fontSize=12.sp,color=MaterialTheme.colorScheme.onBackground.copy(alpha=.55f))}
                        Icon(Icons.Default.ChevronRight,null)
                    }
                }
            }
            if(album.isNotBlank()||list!=null||selectedArtist.isNotBlank()) item { Row(verticalAlignment=Alignment.CenterVertically) {
                if (mode == "专辑" && album.isNotBlank()) {
                    val first = remember(visible) { visible.firstOrNull { it.cover.isNotBlank() } }
                    if (first != null) {
                        Cover(first.cover, Modifier.size(64.dp).coverTravel("album:"+first.albumIdentity).clip(RoundedCornerShape(14.dp)))
                        Spacer(Modifier.width(10.dp))
                    }
                }
                Text(list?.name?:album.ifBlank {selectedArtist},Modifier.weight(1f),fontWeight=FontWeight.Bold)
                list?.takeUnless { it.syncedList }?.let { selected -> WaveIconButton(onClick={editList=selected;name=selected.name}) {Icon(Icons.Default.Edit,displayLabel("编辑歌单"))} }
                WaveTextButton(onClick={visible.forEach(model::download)}){Text(word(R.string.download_all))}
                WaveIconButton(onClick=::closeDetail){Icon(Icons.AutoMirrored.Filled.ArrowBack,displayLabel("返回曲库"))}
            } }
            if (visible.isEmpty() && list?.syncedList == true) item {
                Text(displayLabel(if (search.isBlank()) "这份歌单暂无可播放歌曲" else "未找到匹配歌曲"))
            } else if(visible.isEmpty() && source.isNotBlank()) item {
                Column(Modifier.fillMaxWidth().padding(vertical=32.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                    Text(displayLabel(if(search.isNotBlank()) "当前来源没有匹配的歌曲" else if(mode!="全部") "当前来源暂无此类内容" else "该来源暂时没有歌曲"))
                    Text(displayLabel(sources.find { it.id==source }?.status.orEmpty()),fontSize=13.sp)
                    if(source=="local" && mode=="全部" && search.isBlank()) NightButton(scan){Text(word(R.string.scan))}
                    WaveTextButton({changeSource("");closeDetail()}) { Text(word(R.string.view_all_sources)) }
                }
            } else if(visible.isEmpty()) item { Column(Modifier.fillMaxWidth().padding(vertical=32.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                Icon(Icons.Default.MusicNote,null,Modifier.size(44.dp),tint=Accent)
                Text(word(R.string.start_lib),Modifier.padding(12.dp),fontSize=18.sp)
                Text(word(R.string.start_lib_hint), Modifier.padding(horizontal=10.dp), fontSize=13.sp,
                    lineHeight=20.sp, textAlign=androidx.compose.ui.text.style.TextAlign.Center,
                    color=MaterialTheme.colorScheme.onBackground.copy(alpha=.72f))
                Spacer(Modifier.height(10.dp))
                Row { WaveTextButton(onClick=scan){Text(word(R.string.scan_phone))};WaveTextButton(onClick=folder){Text(word(R.string.choose_directory))}}
            } }
            if(mode=="歌手" && selectedArtist.isBlank()) {
                items(artists,key={it.key}) {(artist,songs)->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(if(LocalMiuix.current)MaterialTheme.colorScheme.surface else Color.Transparent).waveClick {openArtist(artist)}.padding(10.dp),verticalAlignment=Alignment.CenterVertically) {
                        ArtistPortrait(songs.firstOrNull {it.cover.isNotBlank()}?.cover, Modifier.size(54.dp))
                        Column(Modifier.weight(1f).padding(start=14.dp)){Text(artist,fontWeight=FontWeight.Medium);Text(displayLabel("歌手 · ${songs.size} 首"),fontSize=12.sp,color=MaterialTheme.colorScheme.onBackground.copy(alpha=.55f))}
                        Icon(Icons.Default.ChevronRight,null)
                    }
                }
            } else if(mode=="专辑" && album.isBlank()) {
                items(albumRows) { row ->
                    Row(Modifier.fillMaxWidth().padding(vertical=6.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        row.forEach { songs -> val entry=songs.albumFace()
                            Column(Modifier.weight(1f).waveClick {openAlbum(entry)}) {
                                key(entry.id,entry.cover){ Cover(entry.cover,Modifier.fillMaxWidth().aspectRatio(1f).coverTravel("album:"+entry.albumIdentity).clip(RoundedCornerShape(14.dp))) }
                                Text(entry.album,fontSize=13.sp,fontWeight=FontWeight.Medium,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.padding(top=6.dp))
                                Text(displayLabel("${entry.albumArtist.ifBlank {entry.artist}} · ${songs.size} 首"),fontSize=10.sp,maxLines=1,overflow=TextOverflow.Ellipsis,color=MaterialTheme.colorScheme.onBackground.copy(alpha=.55f))
                            }
                        }
                        repeat(columns-row.size){Spacer(Modifier.weight(1f))}
                    }
                }
            } else if(mode!="歌单" || list!=null) itemsIndexed(visible, key = { _, song -> song.id }) { index, track ->
                SongCell(index, visible.size) {
                    TrackRow(track,model,{model.play(track,visible, fromAlbum = album.isNotBlank())},{addPlaylist(track)},list)
                }
            }
        }
    }
    if(create) VoyageDialog(onDismissRequest={create=false},title={Text(word(R.string.new_playlist))},text={OutlinedTextField(value=name,onValueChange={name=it},label={Text(word(R.string.playlist_name))})},
        confirmButton={WaveTextButton(onClick={model.action { model.repo.createPlaylist(source,name) };create=false;name=""}){Text(word(R.string.create))}},dismissButton={WaveTextButton(onClick={create=false}){Text(word(R.string.cancel))}})
    editList?.let { selected -> VoyageDialog(onDismissRequest={editList=null},title={Text(word(R.string.edit_playlist))},text={Column {
        OutlinedTextField(value=name,onValueChange={name=it},label={Text(word(R.string.playlist_name))})
        WaveTextButton(onClick={model.action {model.repo.editPlaylist(selected,delete=true)};editList=null;listId=""}){Text(word(R.string.delete_playlist))}
    }},confirmButton={WaveTextButton(onClick={model.action {model.repo.editPlaylist(selected,name)};editList=null}){Text(word(R.string.save))}},dismissButton={WaveTextButton(onClick={editList=null}){Text(word(R.string.cancel))}}) }
}
