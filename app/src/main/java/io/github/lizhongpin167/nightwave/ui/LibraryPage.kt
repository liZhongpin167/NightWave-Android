package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.orbit.coverTravel

import io.github.lizhongpin167.nightwave.R
import androidx.core.content.edit
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lizhongpin167.nightwave.data.*
import org.json.JSONArray
import org.json.JSONException

private val libraryModes = listOf("全部", "歌单", "专辑", "歌手", "收藏", "最近")

internal fun directoryPlaylists(lists: List<Playlist>, source: String, descending: Boolean): List<Playlist> {
    val scoped = if (source.isBlank()) lists else lists.filter { it.sourceId == source }
    val byName: Comparator<Playlist> = compareBy(String.CASE_INSENSITIVE_ORDER, Playlist::name)
    return scoped.sortedWith(if (descending) byName.reversed() else byName)
}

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
    entryPlaylist: String?, leaveEntry: () -> Unit,
    toolbarFilter: PlaylistFilter? = null,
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
    // The directory (including search, chips and pager) and the selected collection are
    // peers in one ArtworkPage. Keep the actual pager outside it for the return trip.
    var destination by rememberSaveable(stateSaver = LibraryDetailSaver) {
        val prefix = "detail-$initialMode-"
        fun saved(key: String) = page.getString(prefix + key, page.getString(key, "")).orEmpty()
        val album = saved("album")
        mutableStateOf(LibraryDetail(album,
            if (album.isEmpty()) "" else saved("albumOwner"),
            if (album.isEmpty()) "" else saved("albumSource").ifEmpty { source },
            saved("artist"), saved("playlist")))
    }
    var collectionSort by rememberSaveable { mutableStateOf(sort) }
    var artistSort by rememberSaveable { mutableStateOf(sort) }
    LaunchedEffect(lists, destination.playlist) {
        if (destination.playlist.isNotEmpty() && lists.none { it.id == destination.playlist })
            destination = LibraryDetail()
    }
    LaunchedEffect(page) {
        snapshotFlow { libraryModes[mode] to destination }.collect { (current, detail) ->
            val prefix = "detail-$current-"
            page.edit {
                putString(prefix + "album", detail.album)
                putString(prefix + "albumOwner", detail.albumOwner)
                putString(prefix + "albumSource", detail.albumSource)
                putString(prefix + "artist", detail.artist)
                putString(prefix + "playlist", detail.playlist)
            }
        }
    }
    var queryEdge by remember { mutableFloatStateOf(0f) }
    var outgoingQuery by remember { mutableStateOf("") }
    val filtering = backTransition(search.isNotEmpty(), false, canGoBack && destination.directory, { search = "" }) {
        outgoingQuery = search
        queryEdge = it
    }
    LaunchedEffect(filtering.currentState, filtering.targetState) {
        if (filtering.currentState == filtering.targetState) {
            queryEdge = 0f
            outgoingQuery = ""
        }
    }
    val clearing = queryEdge != 0f && filtering.currentState && !filtering.targetState
    val query = if (clearing) outgoingQuery else search
    val useCloud = source.isBlank() && query.isNotBlank() && typed && installed.any { it.enabled }
    val ink by filtering.animateFloat({
        if (clearing) tween(timing.duration(NightMotion.PAGE), easing = LinearEasing) else tween(200)
    }, label = "query") { if (it) 1f else 0f }
    val pager = rememberNavigationPager(mode, libraryModes.size, motion) { mode = it }
    LaunchedEffect(sources) {
        if (source.isNotEmpty() && sources.none { it.id == source }) {
            source = ""
            destination = LibraryDetail()
        }
    }
    LaunchedEffect(page) {
        snapshotFlow { listOf(source, search, sort, libraryModes[mode]) }.collect { values ->
            page.edit { putString("source", values[0]).putString("search", values[1])
                .putString("sort", values[2]).putString("mode", values[3]) }
        }
    }
    val categories = rememberLazyListState((mode - 3).coerceAtLeast(0))
    val visiblePage = pager.currentPage
    val category = if (useCloud && scope != 1) null else libraryModes[visiblePage]
    if (canGoBack) SideEffect { onVisibleMode(if (destination.artist.isNotEmpty()) "歌手" else category) }
    val revealPage = if (pager.isScrollInProgress) pager.targetPage else visiblePage
    LaunchedEffect(revealPage, destination.directory) {
        if (!destination.directory) return@LaunchedEffect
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
    val entryArt = LocalTabArtwork.current
    val focus = LocalFocusManager.current
    val current = destination
    val parent = current.parent(entryPlaylist)
    // The detail search belongs to this playlist, not to the directory's persisted
    // query. A nested artist can return to it; the next playlist must start clean.
    if (current.playlist.isNotEmpty() && toolbarFilter != null) {
        DisposableEffect(current.playlist, toolbarFilter) {
            onDispose { toolbarFilter.close() }
        }
    }
    val editingList = current.playlist.isNotEmpty() && !current.playlistArtist && toolbarFilter?.expanded == true
    androidx.activity.compose.BackHandler(canGoBack && editingList) { toolbarFilter?.close() }
    ArtworkPage(current, parent, canGoBack && !editingList, {
        if (canGoBack && destination == current) {
            if (current == parent) leaveEntry() else destination = parent
        }
    }, playlistCover = { from, to -> from.playlist != to.playlist || from.album != to.album },
        artistLift = { from, to -> from.playlist == to.playlist && from.playlistArtist != to.playlistArtist }) { shown ->
        val direct = shown.playlist == entryPlaylist && !shown.playlistArtist
        val host = LocalTabArtwork.current ?: entryArt.takeIf { direct }
        val body: @Composable (Int, Boolean) -> Unit = { index, unfiltered ->
            val active = !unfiltered && canGoBack && current == shown && pager.settledPage == index
            val order = when {
                shown.directory -> sort
                shown.artist.isNotEmpty() -> artistSort
                else -> collectionSort
            }
            LibraryPage(tracks, sources, lists, model, page, active, libraryModes[index], shown, if (unfiltered) null else host,
                open = { next ->
                    if (active && destination == shown && !pager.isScrollInProgress && mode == index) {
                        if (shown.directory) focus.clearFocus()
                        if (next.artist.isNotEmpty()) artistSort = order else if (!next.directory) collectionSort = order
                        destination = next
                    }
                },
                source = source,
                changeSource = { source = it; model.chooseLibrary(it.takeUnless { it.startsWith("js:") }.orEmpty()) },
                // A match in the directory opens the whole album, without losing the original query.
                search = if (shown.directory && !unfiltered) query else "", sort = order,
                changeSort = {
                    when {
                        shown.directory -> sort = it
                        shown.artist.isNotEmpty() -> artistSort = it
                        else -> collectionSort = it
                    }
                }, addPlaylist = addPlaylist, scan = scan, folder = folder, preview = unfiltered,
                playlistFilter = toolbarFilter?.takeIf {
                    shown.playlist.isNotEmpty() && shown.playlist == current.playlist && !shown.playlistArtist
                })
        }
        // Keep the editor and any cloud search mounted until commit. The page
        // underneath is read-only: no second pager, requests or saved offsets.
        val section: @Composable (Boolean) -> Unit = { unfiltered ->
            val cloud = !unfiltered && useCloud
            val field = if (unfiltered) "" else query
            val chips = if (unfiltered) rememberLazyListState(
                categories.firstVisibleItemIndex, categories.firstVisibleItemScrollOffset
            ) else categories
            Column(Modifier.fillMaxSize().readingPane(LocalTablet.current && (!cloud || scope == 1))) {
                if (!shown.directory) {
                    body(pager.settledPage, false)
                    return@Column
                }
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val light = isLightGlass()
                    val searchFill = if (light) MaterialTheme.colorScheme.surface.copy(alpha = .80f)
                        else MaterialTheme.colorScheme.onBackground.copy(alpha = .06f)
                    TextField(value = field, onValueChange = { if (!clearing) { search = it; typed=true } },
                        readOnly = unfiltered, singleLine = true,
                        placeholder = { Text(word(R.string.search_music), fontSize = 14.sp) },
                        leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(20.dp)) },
                        modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = if (field.isEmpty() || clearing) 1f else .35f + ink * .65f }, shape = RoundedCornerShape(18.dp),
                        textStyle = LocalTextStyle.current.copy(fontSize = 14.sp),
                        colors = TextFieldDefaults.colors(
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                            focusedContainerColor = searchFill,
                            unfocusedContainerColor = searchFill
                        ))
                    if (cloud) Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        listOf("综合","我的曲库","云端音乐").forEachIndexed { i,label ->
                            WaveFilterChip(scope==i,{scope=i},{Text(displayLabel(label))})
                        }
                    }
                    if (!cloud || scope==1) LazyRow(state = chips, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(libraryModes.size) { index ->
                            LibraryModeButton(libraryModes[index], visiblePage == index) {
                                mode = index
                            }
                        }
                    }
                }
                if (unfiltered) body(visiblePage, true)
                else if (cloud && scope!=1) CloudSearch(model,field.trim(),tracks,scope==2) else HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth()) { index ->
                    Box(Modifier.fillMaxSize().graphicsLayer {
                        if (motion) {
                            val distance = kotlin.math.abs(pager.currentPage - index + pager.currentPageOffsetFraction)
                            alpha = 1f - .48f * distance.coerceIn(0f, 1f)
                        }
                    }) {
                        body(index, false)
                    }
                }
            }
        }
        Box(Modifier.fillMaxSize().pageInput(!clearing)) {
            if (clearing && shown.directory) {
                Box(Modifier.fillMaxSize().graphicsLayer { translationX = -size.width * queryEdge * ink }
                    .predictivePageDepth(true, queryEdge) { ink }) {
                    CompositionLocalProvider(LocalTabArtwork provides null) { section(true) }
                }
            }
            val outgoing = if (clearing) Modifier.graphicsLayer {
                translationX = size.width * queryEdge * (1f - ink)
            } else Modifier
            Box(Modifier.fillMaxSize().then(outgoing)) { section(false) }
        }
    }
}

internal data class LibraryDetail(
    val album: String = "", val albumOwner: String = "", val albumSource: String = "",
    val artist: String = "", val playlist: String = ""
) {
    val artworkKey get() = when {
        artist.isNotEmpty() -> null
        playlist.isNotEmpty() -> "playlist:" + playlist
        album.isNotEmpty() -> "album:" + Triple(albumSource, album, albumOwner)
        else -> null
    }
    val directory get() = artist.isEmpty() && album.isEmpty() && playlist.isEmpty()
    val playlistArtist get() = playlist.isNotEmpty() && artist.isNotEmpty()
    // A playlist opened from Home has no intervening directory in its history.
    fun parent(entry: String?) = when {
        playlistArtist -> copy(artist = "")
        playlist.isNotEmpty() && playlist == entry -> this
        else -> LibraryDetail()
    }
}

internal fun Track.albumDetail() = LibraryDetail(album, albumArtist.ifBlank { artist }, sourceId)

// Keep the playlist's insertion order, not the library's current title/date order.
// Home also skips missing tracks and blank covers before choosing its first image.
internal fun Playlist.localSongOrder(): Map<String, Int> = try {
    val ids = JSONArray(trackIds)
    (0 until ids.length()).associateBy { ids.optString(it) }
} catch (_: JSONException) {
    emptyMap()
}

internal fun localPlaylistCover(order: Map<String, Int>, songs: Map<String, Track>): String =
    order.keys.firstNotNullOfOrNull { id -> songs[id]?.cover?.takeIf { it.isNotBlank() } }.orEmpty()

internal fun localPlaylistMatches(songs: List<Track>, query: String): List<Track> {
    val term = query.trim()
    return if (term.isEmpty()) songs else songs.filter { song ->
        song.title.contains(term, true) || song.artist.contains(term, true) || song.album.contains(term, true)
    }
}

private val LibraryDetailSaver = listSaver<LibraryDetail, String>(
    save = { listOf(it.album, it.albumOwner, it.albumSource, it.artist, it.playlist) },
    restore = { LibraryDetail(it[0], it[1], it[2], it[3], it[4]) }
)

@Composable internal fun rememberLibraryScroll(
    page: android.content.SharedPreferences, scrollKey: String, columns: Int, persist: Boolean = true
): LazyListState {
    val albumGrid = columns > 0
    val scrollIndexKey = "$scrollKey-body-index"
    val scrollOffsetKey = "$scrollKey-body-offset"
    val anchorKey = "$scrollKey-body-card"
    // One row (source + sort) precedes the grid. Save its first card as well as
    // the pixel offset so a return in a different window width finds the same row.
    val scroll = key(scrollKey, columns) {
        val oldIndex = page.getInt("$scrollKey-index", 0)
        val index = page.getInt(scrollIndexKey, oldIndex - 2).coerceAtLeast(0)
        val anchor = if (albumGrid) page.getInt(anchorKey, -1) else -1
        rememberLazyListState(if (anchor < 0) index else 1 + anchor / columns,
            page.getInt(scrollOffsetKey, if (oldIndex >= 2) page.getInt("$scrollKey-offset", 0) else 0).coerceAtLeast(0))
    }
    if (persist) LaunchedEffect(scroll) {
        var anchor = if (albumGrid) page.getInt(anchorKey, -1) else -1
        snapshotFlow {
            if (scroll.layoutInfo.totalItemsCount == 0) null
            else scroll.firstVisibleItemIndex to scroll.firstVisibleItemScrollOffset
        }.collect { location ->
            location?.let { (index, offset) ->
                page.edit {
                    putInt(scrollIndexKey, index).putInt(scrollOffsetKey, offset)
                    if (albumGrid) {
                        anchor = gridAnchor(index, 1, columns, anchor)
                        putInt(anchorKey, anchor)
                    }
                }
            }
        }
    }
    return scroll
}

internal data class EmptySourceNotice(val title: String, val detail: String? = null)

internal fun emptySourceNotice(mode: String, search: String, status: String?): EmptySourceNotice {
    if (search.isNotBlank()) return EmptySourceNotice("当前来源没有匹配的歌曲")
    if (mode != "全部") return EmptySourceNotice("当前来源暂无此类内容")
    if (status == "尚未扫描") return EmptySourceNotice(status)
    val title = "该来源暂时没有歌曲"
    return EmptySourceNotice(title, status?.takeIf { it.isNotBlank() && it != title })
}

@Composable private fun LibraryPage(
    tracks: List<Track>, sources: List<Source>, lists: List<Playlist>, model: PlayerModel,
    page: android.content.SharedPreferences, active: Boolean, mode: String, shown: LibraryDetail,
    host: TabArtPage?, open: (LibraryDetail) -> Unit,
    source: String, changeSource: (String) -> Unit,
    search: String, sort: String, changeSort: (String) -> Unit,
    addPlaylist: (Track) -> Unit, scan: () -> Unit, folder: () -> Unit, preview: Boolean = false,
    playlistFilter: PlaylistFilter?
) {
    var sourceMenu by remember { mutableStateOf(false) }
    var create by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var editList by remember { mutableStateOf<Playlist?>(null) }
    val (album, albumOwner, albumSource, selectedArtist, listId) = shown
    // Keep the parent id in the visit key, but artist results are library songs, not
    // playlist members. They must not expose remove-from-playlist or playlist editing.
    val list = if (shown.playlistArtist) null else lists.firstOrNull { it.id == listId }
    val playlistDirectory = mode == "歌单" && shown.directory
    val albumGrid = mode == "专辑" && shown.directory
    if (!shown.playlistArtist && listId.isNotEmpty() && list == null) return
    val width = if (LocalTablet.current) minOf(LocalPageWidth.current, DETAIL_WIDTH) else LocalPageWidth.current
    val columns = (width / 153).coerceIn(3, 6)
    val scrollKey = trackId("library-scroll", JSONArray(listOf(
        source, mode, album, albumOwner.takeIf { album.isNotEmpty() }.orEmpty(),
        albumSource.takeIf { album.isNotEmpty() }.orEmpty(), listId, selectedArtist, search, sort
    )).toString())
    val originalScroll = rememberLibraryScroll(page, scrollKey, if (albumGrid) columns else 0, persist = !preview)
    // Filtering uses a transient list position, never a preference key per keystroke.
    val scroll = playlistScroll(playlistFilter, originalScroll)
    val selectedIds = remember(list?.trackIds) { list?.localSongOrder() }
    val sortedTracks=remember(tracks, source, selectedArtist, mode, album, albumOwner, albumSource, selectedIds, list?.syncedList, search, sort) {
        tracks.filter { (source.isBlank()||it.sourceId==source) && (selectedArtist.isBlank() || it.artist==selectedArtist) && (mode!="收藏"||it.favorite) && (mode!="最近"||it.recent>0) && (album.isBlank()||it.sourceId==albumSource && it.album==album && it.albumArtist.ifBlank {it.artist}==albumOwner) &&
        (selectedIds==null||it.id in selectedIds) && (search.isEmpty() || it.title.contains(search,true) || it.artist.contains(search,true) || it.album.contains(search,true)) }.let { when {
            list?.syncedList == true -> it.sortedBy { song -> selectedIds?.get(song.id) }
            mode=="最近" -> it.sortedByDescending(Track::recent);sort=="歌手" -> it.sortedWith(compareBy(Track::artist,Track::title));sort=="最近添加" -> it.sortedByDescending(Track::modified);else -> it.sortedBy {track->track.title.lowercase()} } }
    }
    var priorOrder by remember(scrollKey) { mutableStateOf(emptyList<String>()) }
    val ordered = remember(sortedTracks, priorOrder, mode) {
        if (mode != "全部" || priorOrder.isEmpty()) sortedTracks else {
            val current = sortedTracks.associateByTo(LinkedHashMap(), Track::id)
            priorOrder.mapNotNull(current::remove) + current.values
        }
    }
    if (mode == "全部") {
        val order = remember(ordered) { ordered.map(Track::id) }
        SideEffect { if (priorOrder != order) priorOrder = order }
    }
    val term = playlistFilter?.query.orEmpty()
    val visible = if (term.isBlank()) ordered else remember(ordered, term) {
        localPlaylistMatches(ordered, term)
    }
    val artists = if (mode == "歌手" && selectedArtist.isBlank()) remember(visible) {
        visible.groupBy(Track::artist).entries.sortedBy { it.key }
    } else emptyList()
    val albumRows = if (albumGrid) remember(visible, columns) {
        visible.filter { it.hasAlbum }
            .groupBy { it.albumIdentity }.values.toList().chunked(columns)
    } else emptyList()
    var descending by rememberSaveable { mutableStateOf(false) }
    val playlists = if (playlistDirectory) remember(lists, source, descending) {
        directoryPlaylists(lists, source, descending)
    } else emptyList()
    val byId = when {
        // Directory search narrows song matches, not the artwork of a playlist card.
        playlistDirectory || (list != null && search.isNotEmpty()) ->
            remember(tracks, source) { scopedSongs(tracks, source).associateBy(Track::id) }
        active || list != null -> remember(ordered) { ordered.associateBy(Track::id) }
        else -> emptyMap()
    }
    val playlistCover = if (selectedIds == null) "" else remember(selectedIds, byId) {
        localPlaylistCover(selectedIds, byId)
    }
    if (active) {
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
    val isDirectory = playlistDirectory || (mode == "歌手" && selectedArtist.isBlank()) || albumGrid
    val rows: LazyListScope.() -> Unit = {
        if (!shown.directory) item {
            val cover = if (list != null) playlistCover else remember(visible) {
                visible.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty()
            }
            val origin = list?.sourceId ?: albumSource.ifEmpty { source }
            val name = sources.firstOrNull { it.id == origin }?.let { shownSource(sources, it) }.orEmpty()
            val downloads = remember(visible, sources) { localCollectionDownloads(visible, sources) }
            LocalCollectionHeader(
                title = list?.name ?: album.ifBlank { selectedArtist },
                subtitle = listOf(albumOwner, name).filter { it.isNotBlank() }.joinToString(" · "),
                cover = cover, artworkKey = shown.artworkKey, host = host,
                enabled = visible.isNotEmpty(),
                play = { visible.firstOrNull()?.let { model.play(it, visible, fromAlbum = album.isNotBlank()) } },
                download = if (downloads.isEmpty()) null else ({ downloads.forEach(model::download) })
            )
        }
        item { Row(Modifier.fillMaxWidth().playlistArrival(host, 1), verticalAlignment = Alignment.CenterVertically) {
            // Reserve the row's spare width, but anchor the popup and its pivot to the button only.
            if (shown.directory) Box(Modifier.weight(1f).wrapContentWidth(Alignment.Start)) {
                WaveTextButton(onClick = { sourceMenu = true }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Text(sources.firstOrNull { it.id == source }?.let { shownSource(sources, it) } ?: word(R.string.all_sources),
                        Modifier.weight(1f, fill = false), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    MenuArrow(sourceMenu)
                }
                WaveMenu(expanded = sourceMenu, onDismissRequest = { sourceMenu = false }, alignment = Alignment.Start) {
                    MenuChoice(text={Text(word(R.string.all_sources))},onClick={changeSource("");sourceMenu=false}, checked=source.isBlank())
                    sources.forEach {item -> MenuChoice(text={Text(shownSource(sources,item))},onClick={changeSource(item.id);sourceMenu=false}, checked=source==item.id)}
                }
            }
            val countLabel = if (playlistDirectory) quantityLabel(R.plurals.playlist_count, playlists.size)
                else quantityLabel(R.plurals.song_count, visible.size)
            Text(countLabel,
                modifier = if (shown.directory) Modifier else Modifier.weight(1f),
                fontSize = if (shown.directory) 11.sp else 14.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = if (shown.directory) .45f else .72f))
            list?.takeUnless { it.syncedList }?.let { selected ->
                WaveIconButton(onClick = { editList = selected; name = selected.name }) {
                    Icon(Icons.Default.Edit, displayLabel("编辑歌单"))
                }
            }
            Spacer(Modifier.width(8.dp))
            if (playlistDirectory) {
                if (playlists.size > 1) Box {
                    var expanded by remember { mutableStateOf(false) }
                    WaveIconButton(onClick = { expanded = true }) {
                        Icon(Icons.AutoMirrored.Filled.Sort, word(R.string.sort_playlists), Modifier.size(20.dp))
                    }
                    WaveMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        MenuChoice(text = { Text(word(R.string.playlist_ascending)) },
                            onClick = { descending = false; expanded = false }, checked = !descending)
                        MenuChoice(text = { Text(word(R.string.playlist_descending)) },
                            onClick = { descending = true; expanded = false }, checked = descending)
                    }
                }
            } else Box {
                var sortMenu by remember { mutableStateOf(false) }
                if (list?.syncedList != true) WaveIconButton(onClick={sortMenu=true}) {Icon(Icons.AutoMirrored.Filled.Sort,displayLabel("歌曲排序"),Modifier.size(20.dp))}
                WaveMenu(expanded=sortMenu,onDismissRequest={sortMenu=false}) {listOf("标题","歌手","最近添加").forEach {value->MenuChoice(text={Text(displayLabel(value))},onClick={changeSort(value);sortMenu=false}, checked=value==sort)}}
            }
            if (visible.isNotEmpty() && list?.syncedList != true) Spacer(Modifier.width(8.dp))
            if (visible.isNotEmpty()) WaveIconButton(onClick={visible.randomOrNull()?.let {model.play(it,visible, fromAlbum = album.isNotBlank())}}) {Icon(Icons.Default.Shuffle,displayLabel("漫游播放"),Modifier.size(20.dp))}
        } }
        if (playlistDirectory) {
            item {Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {Text(word(R.string.playlists),Modifier.weight(1f),fontWeight=FontWeight.Bold);WaveTextButton(onClick={if(source.isBlank() || source.startsWith("js:"))model.message.value="先选择一个存储来源，再新建歌单" else create=true}){Text(word(R.string.add_playlist))}}}
            items(playlists,key={it.id}) { playlist ->
                val target = LibraryDetail(playlist = playlist.id)
                val order = remember(playlist.trackIds) { playlist.localSongOrder() }
                val count = remember(order, byId) { order.keys.count(byId::containsKey) }
                val cover = remember(order, byId) { localPlaylistCover(order, byId) }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface.copy(alpha=if(LocalMiuix.current)1f else .45f)).waveClick {open(target)}.padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
                    Cover(cover, Modifier.size(58.dp).coverTravel(target.artworkKey))
                    Column(Modifier.weight(1f).padding(horizontal=14.dp)){
                        Text(playlist.name,fontWeight=FontWeight.Medium)
                        val label = if (playlist.syncedList) {
                            val server = sources.find { it.id == playlist.sourceId }?.name ?: word(R.string.listening_server)
                            server + " · " + displayLabel("只读")
                        } else word(R.string.qq_playlist)
                        Text(label + " · " + quantityLabel(R.plurals.song_count, count),fontSize=12.sp,color=MaterialTheme.colorScheme.onBackground.copy(alpha=.55f))
                    }
                    Icon(Icons.Default.ChevronRight,null)
                }
            }
        }
        if (visible.isEmpty() && !shown.directory) item {
            Text(if (term.isNotBlank()) word(R.string.s_no_matches)
                else displayLabel(if (list != null) "这份歌单暂无可播放歌曲" else "未找到匹配歌曲"),
                Modifier.padding(vertical = 14.dp))
        } else if (visible.isEmpty() && source.isNotBlank()) item {
            val notice = emptySourceNotice(mode, search, sources.find { it.id == source }?.status)
            Column(Modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(displayLabel(notice.title), textAlign = TextAlign.Center)
                notice.detail?.let {
                    Text(displayLabel(it), Modifier.padding(top = 6.dp), fontSize = 13.sp, textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = .72f))
                }
                Spacer(Modifier.height(16.dp))
                if (source == "local" && mode == "全部" && search.isBlank()) {
                    NightButton(scan) { Text(word(R.string.scan)) }
                    Spacer(Modifier.height(6.dp))
                }
                WaveTextButton({ changeSource("") }) { Text(word(R.string.view_all_sources)) }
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
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(if(LocalMiuix.current)MaterialTheme.colorScheme.surface else Color.Transparent).waveClick {open(LibraryDetail(artist = artist))}.padding(10.dp),verticalAlignment=Alignment.CenterVertically) {
                    ArtistPortrait(songs.firstOrNull {it.cover.isNotBlank()}?.cover, Modifier.size(54.dp))
                    Column(Modifier.weight(1f).padding(start=14.dp)){Text(artist,fontWeight=FontWeight.Medium);Text(word(R.string.qq_disc_artist) + " · " + quantityLabel(R.plurals.song_count, songs.size),fontSize=12.sp,color=MaterialTheme.colorScheme.onBackground.copy(alpha=.55f))}
                    Icon(Icons.Default.ChevronRight,null)
                }
            }
        } else if(albumGrid) {
            items(albumRows) { row ->
                Row(Modifier.fillMaxWidth().padding(vertical=6.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    row.forEach { songs -> val entry=songs.albumFace()
                        val target = entry.albumDetail()
                        Column(Modifier.weight(1f).waveClick { open(target) }) {
                            key(entry.id,entry.cover){ Cover(entry.cover,Modifier.fillMaxWidth().aspectRatio(1f).coverTravel(target.artworkKey)) }
                            Text(entry.album,fontSize=13.sp,fontWeight=FontWeight.Medium,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.padding(top=6.dp))
                            Text(entry.albumArtist.ifBlank { entry.artist } + " · " + quantityLabel(R.plurals.song_count, songs.size),fontSize=10.sp,maxLines=1,overflow=TextOverflow.Ellipsis,color=MaterialTheme.colorScheme.onBackground.copy(alpha=.55f))
                        }
                    }
                    repeat(columns-row.size){Spacer(Modifier.weight(1f))}
                }
            }
        } else if(!playlistDirectory) itemsIndexed(visible, key = { _, song -> song.id }) { index, track ->
            SongCell(index, visible.size, Modifier.playlistArrival(host, index + 2)) {
                TrackRow(track,model,{model.play(track,visible, fromAlbum = album.isNotBlank())},{addPlaylist(track)},list,
                    openArtist = if (list == null) null else { name -> open(shown.copy(artist = name)) })
            }
        }
    }
    // The pager already constrains the reading width on tablets. Only the active
    // destination can mount an editor, even when two cover frames overlap.
    PlaylistFilterFrame(playlistCover, scroll, host, playlistFilter?.takeIf { active }, tablet = false) {
        // Keep listening through the keyboard's dismissal, not just until the close tap.
        val ime = if (playlistFilter != null) Modifier.imePadding() else Modifier
        LazyColumn(state = scroll, modifier = Modifier.fillMaxSize().then(ime).scopeArrival(source),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp,
                bottom = 10.dp + LocalLibraryBottomPadding.current),
            verticalArrangement = Arrangement.spacedBy(if (isDirectory || LocalMiuix.current) 6.dp else 0.dp),
            content = rows)
    }
    if(create) VoyageDialog(onDismissRequest={create=false},title={Text(word(R.string.new_playlist))},text={OutlinedTextField(value=name,onValueChange={name=it},label={Text(word(R.string.playlist_name))})},
        confirmButton={WaveTextButton(onClick={model.action { model.repo.createPlaylist(source,name) };create=false;name=""}){Text(word(R.string.create))}},dismissButton={WaveTextButton(onClick={create=false}){Text(word(R.string.cancel))}})
    editList?.let { selected -> VoyageDialog(onDismissRequest={editList=null},title={Text(word(R.string.edit_playlist))},text={Column {
        OutlinedTextField(value=name,onValueChange={name=it},label={Text(word(R.string.playlist_name))})
        WaveTextButton(onClick={model.action {model.repo.editPlaylist(selected,delete=true)};editList=null;open(LibraryDetail())}){Text(word(R.string.delete_playlist))}
    }},confirmButton={WaveTextButton(onClick={model.action {model.repo.editPlaylist(selected,name)};editList=null}){Text(word(R.string.save))}},dismissButton={WaveTextButton(onClick={editList=null}){Text(word(R.string.cancel))}}) }
}
