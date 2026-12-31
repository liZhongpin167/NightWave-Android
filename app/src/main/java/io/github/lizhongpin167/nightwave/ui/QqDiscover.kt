package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.orbit.AlbumHero
import io.github.lizhongpin167.nightwave.orbit.CatalogLine
import io.github.lizhongpin167.nightwave.orbit.LibraryArt
import io.github.lizhongpin167.nightwave.orbit.Row as CardRow
import io.github.lizhongpin167.nightwave.orbit.SectionLabel
import io.github.lizhongpin167.nightwave.orbit.Thumb
import io.github.lizhongpin167.nightwave.provider.qq.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

// Only localize known provider cadence labels. Dates and other catalog text stay verbatim.
internal fun chartFrequency(raw: String): Int? = when (raw.trim()) {
    "每日更新" -> R.string.chart_daily
    "每周更新" -> R.string.chart_weekly
    else -> null
}

@Composable internal fun QqCard.chartRow(): CardRow {
    val caption = chartFrequency(subtitle)?.let { word(it) } ?: subtitle
    return CardRow(title, caption, "qq:chart:$id", cover)
}

@Composable internal fun qqDiscoveryTitle(kind: QqKind) = word(when (kind) {
    QqKind.DAILY -> R.string.qq_disc_daily
    QqKind.RADIO -> R.string.qq_disc_radio
    QqKind.RANKS, QqKind.RANK -> R.string.qq_disc_charts
    QqKind.NEW_ALBUMS -> R.string.qq_disc_releases
    QqKind.NEW_SONGS -> R.string.qq_disc_new_tracks
    QqKind.RECOMMENDED -> R.string.qq_disc_recommended
    QqKind.ARTIST -> R.string.qq_disc_artist
    QqKind.ALBUM -> R.string.qq_disc_album
    QqKind.ARTIST_ALBUMS -> R.string.albums
    QqKind.SIMILAR -> R.string.qq_disc_similar
    QqKind.SONG -> R.string.qq_search_songs
    QqKind.LYRIC -> R.string.lyrics
    QqKind.PLAYLIST -> R.string.playlist
})

private class DiscoveryFeed(cached: QqBrowseCache.Page?) {
    var current by mutableStateOf(cached ?: QqBrowseCache.Page())
    var loading by mutableStateOf(cached == null)
    var failed by mutableStateOf(false)
    var request by mutableIntStateOf(0)
    var stalled by mutableStateOf(false)
    fun load() {
        if (loading) return
        stalled = false
        failed = false
        loading = true
        request++
    }
}

@Composable private fun rememberFeed(gateway: QqGateway, kind: QqKind, id: String): DiscoveryFeed {
    val cache = gateway.browseCache
    val feed = remember(gateway, kind, id) { DiscoveryFeed(cache[kind, id]) }
    LaunchedEffect(feed, feed.request) {
        if (!feed.loading) return@LaunchedEffect
        val base = feed.current
        fun publish(page: QqBrowseCache.Page) {
            cache[kind, id] = page
            feed.current = page
        }
        try {
            if (kind == QqKind.RADIO) {
                feed.stalled = !gateway.catalog.extendRadio(base.rows.tracks) { tracks ->
                    publish(QqBrowseCache.Page(1, QqResult(tracks = tracks)))
                }
            } else {
                val result = gateway.catalog.load(kind, id = id, page = base.number + 1)
                ensureActive()
                publish(base.next(kind, result))
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            ensureActive()
            feed.failed = true
        }
        feed.loading = false
    }
    return feed
}

private fun QqCard.updated(info: QqCard?) = if (info == null) this else info.copy(
    title = info.title.ifBlank { title }, cover = info.cover.ifBlank { cover },
    subtitle = info.subtitle.ifBlank { subtitle }, numericId = info.numericId.takeIf { it > 0 } ?: numericId
)

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun QqDiscover(
    gateway: QqGateway, kind: QqKind, card: QqCard, player: PlayerModel, pad: PaddingValues,
    open: (QqKind, QqCard) -> Unit, playlist: (MusicPlaylistSummary) -> Unit,
    albumTravelKey: String? = null, actions: @Composable (QqCard) -> Unit
) = key(gateway.owner, kind, card.id) {
    val feed = rememberFeed(gateway, kind, card.id)
    val page = feed.current.rows
    val header = card.updated(page.header)
    val artist = kind == QqKind.ARTIST
    val album = kind == QqKind.ALBUM
    val works = if (artist) rememberFeed(gateway, QqKind.ARTIST_ALBUMS, card.id) else null
    val inset = if (artist) Modifier.padding(horizontal = 18.dp) else Modifier
    val padding = if (artist) PaddingValues(top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding()) else pad
    val tracks = page.tracks
    val artists = kind == QqKind.SIMILAR
    val grid = artists || kind == QqKind.ARTIST_ALBUMS
    val tablet = LocalTablet.current && (artist || grid || album)
    val width = if (tablet) minOf(DETAIL_WIDTH, LocalPageWidth.current) else LocalPageWidth.current
    val columns = if (tablet && artists)
        detailColumns(width, true, androidx.compose.ui.platform.LocalDensity.current.fontScale)
    else (width / if (artists) 134 else 176).coerceIn(if (artists && width >= 360) 3 else 2, 6)
    val loadingFirst = (feed.loading || feed.failed) && feed.current.number == 0
    val scroll = if (tablet && grid) rememberGridVisitScroll(columns, 1, loadingFirst)
        else rememberVisitScroll(loadingFirst)
    if (kind == QqKind.RADIO) LaunchedEffect(scroll, feed) {
        snapshotFlow {
            val layout = scroll.layoutInfo
            val last = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
            scroll.isScrollInProgress && scroll.firstVisibleItemIndex > 0 &&
                last >= layout.totalItemsCount - 5
        }.collect { nearEnd ->
            if (nearEnd && !feed.failed && !feed.stalled && feed.current.rows.tracks.size in 1..79)
                feed.load()
        }
    }
    LazyColumn(Modifier.fillMaxSize().readingPane(tablet), state = scroll, contentPadding = padding) {
        if (artist && works != null) {
            val portrait: @Composable () -> Unit = {
                ArtistHero(header.title, header.cover, qqArtKey(LocalCardParent.current, true, card.id))
            }
            val buttons: @Composable () -> Unit = {
                actions(header)
                if (tracks.isNotEmpty()) WaveTextButton({ player.play(tracks.first(), tracks) }) {
                    Text(word(R.string.s_play))
                }
                WaveTextButton({ open(QqKind.SIMILAR, header) }) { Text(word(R.string.qq_disc_similar)) }
            }
            if (tablet) item("artist-summary") {
                // Keep the shelf's state outside the Row/Column breakpoint.
                val releases = rememberLazyListState()
                TabletArtistSummary(portrait) {
                    FlowRow(Modifier.fillMaxWidth().padding(vertical = 6.dp)) { buttons() }
                    ArtistReleases(header, works, open, releases)
                }
            } else {
                item { portrait() }
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) { buttons() }
                }
                item { Column(inset) { ArtistReleases(header, works, open) } }
            }
            if (tracks.isNotEmpty()) item { Box(inset) { SectionLabel(word(R.string.qq_disc_popular)) } }
        } else if (album) {
            item {
                // Keep the top gutter in the scrolling item, not over the viewport.
                Spacer(Modifier.height(8.dp))
                AlbumHero(header.title, header.cover, albumTravelKey ?: qqArtKey(LocalCardParent.current, false, card.id)) {
                    actions(header)
                }
                if (page.artists.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState())) {
                    page.artists.forEach { singer ->
                        WaveTextButton({ open(QqKind.ARTIST, singer) }) { Text(singer.title + "  ›") }
                    }
                }
                val info = if (page.artists.isNotEmpty()) header.subtitle.substringAfterLast(" · ", "") else header.subtitle
                val summary = listOfNotNull(info.takeIf { it.isNotBlank() },
                    if (tracks.isNotEmpty() && !page.more) quantityLabel(R.plurals.song_count, tracks.size) else null)
                if (summary.isNotEmpty()) Text(summary.joinToString("  ·  "), fontSize = 14.sp)
                if (tracks.isNotEmpty()) {
                    PlaySelection(tracks, player, album = true, more = page.more)
                    Spacer(Modifier.height(12.dp))
                }
            }
        } else {
            if (kind == QqKind.RANK || kind == QqKind.SIMILAR || kind == QqKind.ARTIST_ALBUMS) item {
                Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (kind == QqKind.RANK) Thumb(header.cover, 54.dp)
                    else ArtistPortrait(header.cover, Modifier.size(54.dp))
                    Text(header.title, Modifier.weight(1f).padding(start = 14.dp), fontSize = 19.sp,
                        fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (tracks.isNotEmpty()) item {
                if (kind == QqKind.RADIO) Text(quantityLabel(R.plurals.song_count, tracks.size),
                    Modifier.padding(bottom = 8.dp), fontSize = 14.sp)
                PlaySelection(tracks, player, album = false, more = page.more)
                Spacer(Modifier.height(12.dp))
            }
        }
        if (!album) {
            val cards = if (artists) page.artists else page.albums
            items((cards.size + columns - 1) / columns) { index ->
                Row(Modifier.fillMaxWidth().padding(bottom = 17.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    repeat(columns) { column ->
                        val entry = cards.getOrNull(index * columns + column)
                        if (entry == null) Spacer(Modifier.weight(1f))
                        else LibraryArt(entry.asRow(artists), artists, Modifier.weight(1f), qqArtKey(LocalCardPage.current, artists, entry.id)) {
                            open(if (artists) QqKind.ARTIST else QqKind.ALBUM, entry)
                        }
                    }
                }
            }
        }
        items(page.playlists, key = { "list:" + it.id.value }) { list ->
            val caption = list.creatorName?.takeIf { it.isNotBlank() }
                ?: list.trackCount?.let { quantityLabel(R.plurals.song_count, it) }.orEmpty()
            CatalogLine(CardRow(list.title, caption, "qq:playlist:" + list.id.value, list.artworkUrl),
                qqPlaylistKey(LocalCardPage.current, list.id.value)) { playlist(list) }
        }
        items(page.ranks, key = { "chart:" + it.id }) { rank ->
            CatalogLine(rank.chartRow()) {
                open(QqKind.RANK, rank)
            }
        }
        itemsIndexed(tracks, key = { i, song -> "$i:" + song.id }) { index, song ->
            SongCell(index, tracks.size, inset, groupMiuix = true) {
                TrackRow(song, player, { player.play(song, tracks, fromAlbum = album) })
            }
        }
        item {
            Column(inset.fillMaxWidth().padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                when {
                    feed.loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    feed.failed -> DiscoveryRetry(feed)
                    kind == QqKind.RADIO -> {
                        if (feed.stalled) Text(word(R.string.qq_radio_stalled), fontSize = 13.sp)
                        WaveTextButton({ feed.load() }) { Text(word(R.string.qq_disc_next)) }
                    }
                    page.more -> WaveTextButton({ feed.load() }) { Text(word(R.string.more)) }
                    tracks.isEmpty() && page.playlists.isEmpty() && page.ranks.isEmpty() &&
                        page.albums.isEmpty() && (!artists || page.artists.isEmpty()) ->
                        Text(word(if (album || artist) R.string.qq_no_songs else R.string.empty_category))
                }
            }
        }
    }
}

@Composable private fun ArtistReleases(
    artist: QqCard, feed: DiscoveryFeed, open: (QqKind, QqCard) -> Unit,
    releases: LazyListState = rememberLazyListState()
) {
    val albums = feed.current.rows.albums
    when {
        feed.loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
        feed.failed -> DiscoveryRetry(feed)
        albums.isNotEmpty() -> {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SectionLabel(word(R.string.albums)) }
                WaveTextButton({ open(QqKind.ARTIST_ALBUMS, artist) }) { Text(word(R.string.qq_disc_see_all)) }
            }
            LazyRow(state = releases, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(albums.take(10), key = { it.id }) { release ->
                    LibraryArt(release.asRow(), false, Modifier.width(126.dp), qqArtKey(LocalCardPage.current, false, release.id)) { open(QqKind.ALBUM, release) }
                }
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable private fun PlaySelection(tracks: List<Track>, player: PlayerModel, album: Boolean, more: Boolean) {
    CollectionButtons(
        play = { player.play(tracks.first(), tracks, fromAlbum = album) },
        shuffle = {
            val shuffled = tracks.shuffled()
            player.play(shuffled.first(), shuffled, fromAlbum = album)
        },
        modifier = Modifier.padding(top = 12.dp), more = more
    )
}

@Composable private fun DiscoveryRetry(feed: DiscoveryFeed) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(word(R.string.qq_disc_error), Modifier.weight(1f), fontSize = 14.sp)
        WaveTextButton({ feed.load() }) { Text(word(R.string.qq_retry)) }
    }
}
