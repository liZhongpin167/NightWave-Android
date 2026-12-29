package io.github.lizhongpin167.nightwave.orbit

import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.provider.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Row as Line
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import io.github.lizhongpin167.nightwave.ui.*
import io.github.lizhongpin167.nightwave.ui.Text
import kotlinx.coroutines.*

internal const val FOLLOWING="关注歌手"
internal const val RECENT="最近播放"

@Composable internal fun CatalogLine(item:Row,key:String?=null,open:()->Unit) {
    Line(Modifier.fillMaxWidth().waveClick(onClick=open).padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
        if (item.uri?.substringAfter(':')?.startsWith("artist:")==true) ArtistPortrait(item.image, Modifier.size(50.dp).coverTravel(key, shape = CircleShape))
        else Box(Modifier.orbitArtwork(key)) { Thumb(item.image,50.dp) }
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
    val allowed = FOLLOW_READ in c.permissions
    var following by remember(c, c.accountId, allowed, c.followRevision) { mutableStateOf(emptyList<Row>()) }
    LaunchedEffect(c, c.accountId, allowed, c.followRevision, c.connected) {
        if (allowed && c.connected) try {
            c.readFollowing(null, emptyList(), false) { rows, _ -> following = rows.take(12) }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // Keep the cached preview. The full list owns error details and retry.
        }
    }
    val saved = c.saved
    val savedImage = remember(saved) { saved?.rows?.firstOrNull { !it.image.isNullOrBlank() }?.image }
    LibraryBrowser(library, following, savedImage = savedImage, open = { section ->
        when(section) {
            Section.SAVED -> c.library(CollectionTab.TRACKS)
            Section.LISTS -> c.library(CollectionTab.LISTS)
            Section.ALBUMS -> c.library(CollectionTab.ALBUMS)
            else -> c.pushList(section.label)
        }
    }, playlist = { c.playlist(it, it.playlistKey(PlaylistEntry.LIBRARY)) },
        albumRail = { AlbumStrip(c,it,"hub") },
        artistRail = { rows -> PlaylistRail(rows, true) { c.push(it) } },
        hasHistory = !c.feeds[Block.HISTORY].isNullOrEmpty(),
        hasTop = !c.feeds[Block.TOP].isNullOrEmpty(),
        extra = listOf(
            HubLink(WaveIcons.FavoriteBorder, "收藏中的歌手") { c.library(CollectionTab.ARTISTS) },
            HubLink(WaveIcons.Books, "收藏歌曲的专辑") { c.library(CollectionTab.ALBUMS,fromSongs=true) }
        )
    ) {
        if(c.albumLoading)item{LinearProgressIndicator(Modifier.fillMaxWidth())}
        libraryFeeds.forEach { block ->
            val rows = c.feeds[block].orEmpty()
            val artist = block == Block.ARTISTS
            if (rows.isNotEmpty() || artist && c.artistPeriod != Period.SHORT) {
                item("library-" + block.name) {
                    if (rows.isEmpty()) SectionLabel(block.title)
                    else RailTitle(block.title) {
                        when (block) {
                            Block.ARTISTS -> artists = true
                            Block.HISTORY -> c.pushList(RECENT)
                            else -> c.pushList(Section.FREQUENT.label)
                        }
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

private class HubLink(val icon: ImageVector, val title: String, val caption: String = "", val open: () -> Unit)

@Composable private fun LibraryBrowser(
    library: ProviderLibrary, following: List<Row>, savedImage: String?, open: (Section) -> Unit, playlist: (Row) -> Unit,
    artistRail: @Composable (List<Row>) -> Unit, hasHistory: Boolean, hasTop: Boolean,
    albumRail: @Composable (List<Row>) -> Unit, extra: List<HubLink>, tail: LazyListScope.() -> Unit
) {
    val shortcuts = library.shortcuts.associateBy { it.section }
    val saved = shortcuts[Section.SAVED]
    val lists = library.playlists.distinctBy { it.uri }
    // Keep a playlist in just one rail: both use the same shared artwork transition.
    val featured = lists.take(3)
    val more = lists.drop(featured.size).take(12)
    val albums = library.albums
    val links = shortcuts.values.mapNotNull { link ->
        val icon = when (link.section) {
            Section.SAVED, Section.LISTS, Section.ALBUMS, Section.FOLLOWING -> return@mapNotNull null
            Section.RECENT -> if (hasHistory) return@mapNotNull null else Icons.Outlined.History
            Section.FREQUENT -> if (hasTop) return@mapNotNull null else Icons.Outlined.GraphicEq
        }
        HubLink(icon, link.section.label, link.caption) { open(link.section) }
    } + extra
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp,6.dp,18.dp,24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "sleeves") {
            // The first sleeve is the actual saved collection, not the currently playing album.
            val offset = if (saved != null) 1 else 0
            GalleryShelf(featured.size + offset, { i ->
                if (i < offset) "saved" else "playlist:" + featured[i - offset].uri
            }) { i ->
                if (i < offset) {
                    val detail = saved?.count?.let { quantityLabel(R.plurals.song_count, it) }.orEmpty()
                    GalleryCover(displayLabel(Section.SAVED.label), detail, true,
                        artwork = { frame ->
                            if (!savedImage.isNullOrBlank()) AsyncImage(savedImage, null, frame, contentScale = ContentScale.Crop)
                            else RecordSleeve(frame)
                        }) { open(Section.SAVED) }
                } else {
                    val row = featured[i - offset]
                    GalleryCover(row.title, row.subtitle, false, artwork = { frame ->
                        if (!row.image.isNullOrBlank()) AsyncImage(row.image, null,
                            frame.orbitArtwork(row.playlistKey(PlaylistEntry.LIBRARY)), contentScale = ContentScale.Crop)
                        else RecordSleeve(frame)
                    }) { playlist(row) }
                }
            }
        }
        shortcuts[Section.LISTS]?.let { link ->
            item(key = "all-lists") {
                RailTitle(link.section.label, link.caption) { open(link.section) }
                if (more.isNotEmpty()) PlaylistRail(more, false, PlaylistEntry.LIBRARY, playlist)
            }
        }
        shortcuts[Section.ALBUMS]?.let { link ->
            item(key = "albums") {
                RailTitle(link.section.label, link.caption) { open(link.section) }
                if (albums.isNotEmpty()) albumRail(albums.take(12))
            }
        }
        shortcuts[Section.FOLLOWING]?.let { link ->
            item(key = "following") {
                RailTitle(link.section.label) { open(link.section) }
                if (following.isNotEmpty()) artistRail(following)
            }
        }
        item(key = "links") { LibraryLinks(links) }
        tail()
    }
}

@Composable private fun LibraryLinks(links: List<HubLink>) {
    val columns = when {
        LocalPageWidth.current >= 1020 -> 6
        LocalPageWidth.current >= 540 -> 3
        LocalPageWidth.current >= 320 -> 2
        else -> 1
    }
    val shape = waveShape(16.dp)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        links.chunked(columns).forEach { group ->
            Line(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                group.forEach { link ->
                    Line(Modifier.weight(1f).fillMaxHeight().glassPanel(shape, MaterialTheme.colorScheme.surface)
                        .waveClick(onClick = link.open).heightIn(min = 54.dp).padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(link.icon, null, Modifier.size(20.dp), tint = Accent)
                        Column(Modifier.weight(1f).padding(start = 8.dp)) {
                            Text(displayLabel(link.title), fontSize = 14.sp, lineHeight = 18.sp,
                                fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (link.caption.isNotBlank()) Text(displayLabel(link.caption), fontSize = 12.sp,
                                lineHeight = 16.sp, color = LocalContentColor.current.copy(alpha = .68f))
                        }
                    }
                }
                repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable private fun RailTitle(title: String, count: String = "", all: () -> Unit) {
    Line(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SectionLabel(title)
        if (count.isNotBlank()) Text(displayLabel(count), Modifier.padding(start = 8.dp),
            color = LocalContentColor.current.copy(alpha = .68f), fontSize = 13.sp)
        Spacer(Modifier.weight(1f))
        WaveTextButton(all) { Text(word(R.string.all_arrow)) }
    }
}

// Both surfaces use the same account-scoped page and cursor. Never infer follows from saved songs.
private suspend fun OrbitController.readFollowing(
    after: String?, previous: List<Row>, force: Boolean, publish: (List<Row>, String?) -> Unit
) {
    val revision = followRevision
    val disk = readCached("following")
    if (after == null && disk != null) {
        publish(disk.shelf.rows, disk.cursor)
        if (!force && disk.fresh(System.currentTimeMillis(), RECENT_MS)) return
    }
    yieldToPlayer()
    val suffix = after?.let { "&" + form("after" to it) }.orEmpty()
    val page = explore.get("/me/following?type=artist&limit=50" + suffix, fresh = true)
        .obj("artists") ?: throw Incomplete()
    if (revision != followRevision) return
    val part = page.entriesOf("items").mapNotNull { it.face("artist") }
    val rows = (if (after == null) part else previous + part).distinctBy { it.uri }
    val next = page.obj("cursors")?.str("after")?.takeIf { it != after && !page.str("next").isNullOrBlank() }
    publish(rows, next)
    if (rows.size <= 250 && (after == null || disk?.cursor == after))
        storeShelf("following", Shelf(rows, 1, rows.size),
            time = if (after == null) System.currentTimeMillis() else disk?.time ?: 0L, cursor = next)
}

@Composable internal fun ListeningList(c:OrbitController,destination:Destination) {
    val title=destination.item.title
    val follow=title==FOLLOWING
    if(title==RECENT){ ListeningHistory(c,destination);return }
    val block=Block.TOP
    val scope=if(follow)FOLLOW_READ else TASTE
    val allowed=scope in c.permissions
    val revision = if (follow) c.followRevision else 0
    var after by remember(title, c.accountId, revision){mutableStateOf<String?>(null)}
    var next by remember(title, c.accountId, revision){mutableStateOf<String?>(null)}
    var rows by remember(title, c.accountId, revision){mutableStateOf(if(follow)emptyList() else c.feeds[block].orEmpty())}
    var error by remember(title){mutableStateOf("")}
    var busy by remember(title){mutableStateOf(false)}
    var retry by remember(title){mutableIntStateOf(0)}
    LaunchedEffect(title,c.accountId,allowed,after,retry,revision){
        if(!allowed)return@LaunchedEffect
        busy=true;error=""
        try{
            if(follow){
                c.readFollowing(after, rows, retry != 0) { page, cursor ->
                    rows = page
                    next = cursor
                }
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
