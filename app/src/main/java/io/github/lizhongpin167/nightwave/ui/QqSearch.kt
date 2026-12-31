package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.orbit.CatalogLine
import io.github.lizhongpin167.nightwave.orbit.LibraryArt
import io.github.lizhongpin167.nightwave.orbit.Row as CardRow
import io.github.lizhongpin167.nightwave.orbit.SectionLabel
import io.github.lizhongpin167.nightwave.provider.qq.QqCard
import io.github.lizhongpin167.nightwave.provider.qq.QqGateway
import io.github.lizhongpin167.nightwave.provider.qq.QqKind
import io.github.lizhongpin167.nightwave.provider.qq.QqResult
import java.util.WeakHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

internal data class NightSearchGroup<K>(val kind: K, val label: Int, val hint: Int)

private val qqSearchGroups = listOf(
    NightSearchGroup(QqKind.SONG, R.string.qq_search_songs, R.string.qq_search_song_hint),
    NightSearchGroup(QqKind.ARTIST, R.string.artists, R.string.qq_search_artist_hint),
    NightSearchGroup(QqKind.ALBUM, R.string.albums, R.string.qq_search_album_hint),
    NightSearchGroup(QqKind.PLAYLIST, R.string.playlist, R.string.qq_search_playlist_hint),
    NightSearchGroup(QqKind.LYRIC, R.string.lyrics, R.string.qq_search_lyric_hint)
)

private data class SearchPage(val number: Int, val rows: QqResult)

// Main thread only. Back from a detail uses the last query's pages without replaying
// the requests. Neither a gateway nor a context is captured by a cache value.
private class SearchMemory {
    var hot: List<String>? = null
    private var term = ""
    private val pages = mutableMapOf<QqKind, SearchPage>()

    fun select(query: String) {
        if (term == query) return
        term = query
        pages.clear()
    }

    fun previous(query: String, kind: QqKind) = pages[kind]?.takeIf { query == term }

    fun keep(query: String, kind: QqKind, result: SearchPage) {
        if (query != term) return
        if (result.number <= 5) pages[kind] = result else pages.remove(kind)
    }
}

private val searchMemory = WeakHashMap<QqGateway, SearchMemory>()

@Composable internal fun <K> NightSearchControls(
    input: String, kind: K, groups: List<NightSearchGroup<K>>, edit: (String) -> Unit, submit: (K) -> Unit
) {
    val term = input.trim()
    val motion = LocalNightMotion.current
    val activeHost = LocalSearchHostActive.current
    OutlinedTextField(input, { text ->
        if (activeHost) edit(text.take(120).dropLastWhile { it.isHighSurrogate() })
    }, Modifier.fillMaxWidth().nightSearchField(), singleLine = true, shape = RoundedCornerShape(22.dp),
        textStyle = MaterialTheme.typography.bodyLarge,
        placeholder = {
            Text(word(groups.first { it.kind == kind }.hint),
                style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        leadingIcon = {
            WaveFieldAction({ submit(kind) }, enabled = term.isNotEmpty()) {
                Icon(Icons.Outlined.Search, word(R.string.search))
            }
        },
        trailingIcon = { NightSearchClear(input.isNotEmpty(), activeHost) { edit("") } },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { if (activeHost) submit(kind) }))
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        groups.forEach { (group, label) ->
            val active = kind == group
            val surface by animateColorAsState(
                if (active) Accent else LocalContentColor.current.copy(alpha = .09f),
                motion.transition(175), label = "search category surface")
            val ink by animateColorAsState(
                if (active) MaterialTheme.colorScheme.onPrimary else LocalContentColor.current,
                motion.transition(175), label = "search category label")
            Text(word(label), Modifier.filterPill(active, surface)
                .waveClick { submit(group) }
                .padding(horizontal = 13.dp, vertical = 10.dp),
                color = ink, fontSize = 14.sp)
        }
    }
}

internal fun searchColumns(width: Int, artist: Boolean): Int =
    if (width < 600) 1 else (width / (if (artist) 138 else 172)).coerceIn(3, 6)

@Composable internal fun QqSearch(
    gateway: QqGateway, player: PlayerModel, pad: PaddingValues,
    open: (QqKind, QqCard) -> Unit, playlist: (MusicPlaylistSummary) -> Unit
) = key(gateway.owner) {
    val memory = remember(gateway) { searchMemory.getOrPut(gateway) { SearchMemory() } }
    val focus = LocalFocusManager.current
    var input by rememberSaveable { mutableStateOf("") }
    var submitted by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf(QqKind.SONG) }
    val term = input.trim()

    fun commit(raw: String) {
        val value = raw.trim().take(120).dropLastWhile { it.isHighSurrogate() }
        if (value.isEmpty()) return
        focus.clearFocus(force = true)
        input = value
        submitted = value
        memory.select(value)
    }

    Column(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding()) {
        NightSearchControls(input, kind, qqSearchGroups, edit = {
            input = it
            if (input.isBlank()) { submitted = ""; memory.select("") }
        }) { group -> kind = group; commit(term) }
        val hints = term.isEmpty() || submitted != term
        // Keep the animation owner outside key(term): typing more letters cancels
        // obsolete requests, but should not lift the whole list on every keystroke.
        val hintFrame = Modifier.fillMaxSize().scopeArrival(when {
            !hints -> "submitted"
            term.isEmpty() -> "hot"
            else -> "typing"
        })
        if (hints) {
            key(term) { SearchHints(gateway, memory, term, hintFrame, ::commit) }
        } else {
            key(submitted, kind) { SearchMatches(gateway, memory, player, submitted, kind, open, playlist) }
        }
    }
}

@Composable private fun SearchHints(
    gateway: QqGateway, memory: SearchMemory, term: String, frame: Modifier, commit: (String) -> Unit
) {
    val hot = term.isEmpty()
    var options by remember { mutableStateOf(if (hot) memory.hot.orEmpty() else emptyList()) }
    var retry by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf(options.isEmpty()) }
    LaunchedEffect(retry) {
        if (!pending) return@LaunchedEffect
        try {
            if (!hot) delay(320)
            val results = gateway.catalog.suggestions(term)
            ensureActive()
            options = results.filterNot { it.equals(term, ignoreCase = true) }.take(if (hot) 12 else 8)
            if (hot && options.isNotEmpty()) memory.hot = options
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { ensureActive(); failed = true }
        pending = false
    }
    val cols = if (hot && LocalPageWidth.current >= 600) 2 else 1
    LazyColumn(frame) {
        if (hot) item { SectionLabel(word(R.string.qq_search_hot)) }
        else item { HintLine(term, null) { commit(term) } }
        items((options.size + cols - 1) / cols) { line ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(cols) { i ->
                    val index = line * cols + i
                    val label = options.getOrNull(index)
                    Box(Modifier.weight(1f)) {
                        if (label != null) HintLine(label, if (hot) index + 1 else null) { commit(label) }
                    }
                }
            }
        }
        if (pending && hot) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (failed) item { SearchRetry { pending = true; failed = false; retry++ } }
        else if (hot && !pending && options.isEmpty()) item { Text(word(R.string.qq_search_hot_empty)) }
    }
}

@Composable internal fun HintLine(term: String, rank: Int?, commit: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).waveClick(onClick = commit)
        .heightIn(min = 50.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        val color = LocalContentColor.current.copy(alpha = .62f)
        if (rank == null) Icon(Icons.Outlined.Search, null, Modifier.size(20.dp), tint = color)
        else Text(rank.toString(), Modifier.width(20.dp), color = if (rank <= 3) Accent else color,
            fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(term, Modifier.padding(start = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private val QqResult.hitCount get() = tracks.size + artists.size + albums.size + playlists.size

private fun QqResult.withMatches(next: QqResult): QqResult {
    val all = QqResult(
        tracks = (tracks + next.tracks).distinctBy { it.id },
        artists = (artists + next.artists).distinctBy { it.id },
        albums = (albums + next.albums).distinctBy { it.id },
        playlists = (playlists + next.playlists).distinctBy { it.id.value }
    )
    return all.copy(more = next.more && all.hitCount > hitCount)
}

@Composable private fun SearchMatches(
    gateway: QqGateway, memory: SearchMemory, player: PlayerModel, term: String, kind: QqKind,
    open: (QqKind, QqCard) -> Unit, playlist: (MusicPlaylistSummary) -> Unit
) {
    var page by remember { mutableStateOf(memory.previous(term, kind) ?: SearchPage(0, QqResult())) }
    var request by remember { mutableIntStateOf(0) }
    var pending by remember { mutableStateOf(page.number == 0) }
    var failed by remember { mutableStateOf(false) }
    fun next() {
        if (pending) return
        pending = true
        failed = false
        request++
    }
    LaunchedEffect(request) {
        if (!pending) return@LaunchedEffect
        memory.select(term)
        try {
            val number = page.number + 1
            val result = gateway.catalog.load(kind, query = term, page = number)
            ensureActive()
            page = SearchPage(number, page.rows.withMatches(result))
            memory.keep(term, kind, page)
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { ensureActive(); failed = true }
        pending = false
    }

    // Keep a single keyed request/list. Never leave an old, clickable result behind
    // while a different category loads, or replay the entrance on pagination.
    val arrival = Modifier.fillMaxSize().scopeArrival(
        if (page.number == 0) "waiting" else "results",
        animateFirst = page.number > 0 && LocalTabArtwork.current == null
    )
    if (pending && page.number == 0) {
        // Do not flash a skeleton for fast responses. The request starts immediately,
        // and leaving this branch also cancels the pending placeholder.
        var showSkeleton by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { delay(130); showSkeleton = true }
        val shade = LocalContentColor.current.copy(alpha = .08f)
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            if (showSkeleton) repeat(3) {
                Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).background(shade, RoundedCornerShape(12.dp)))
                    Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.fillMaxWidth(.48f).height(12.dp).background(shade, CircleShape))
                        Box(Modifier.fillMaxWidth(.30f).height(9.dp).background(shade, CircleShape))
                    }
                }
            }
        }
        return
    }
    val rows = page.rows
    val artist = kind == QqKind.ARTIST
    val cards = if (artist) rows.artists else rows.albums
    val width = LocalPageWidth.current
    val cols = searchColumns(width, artist)
    val category = if (artist) "artist" else "album"
    LazyColumn(arrival, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(rows.tracks, key = { it.id }) { song ->
            TrackRow(song, player, { player.play(song, rows.tracks) })
        }
        items(rows.playlists, key = { it.id.value }) { list ->
            val detail = list.creatorName?.takeIf { it.isNotBlank() }
                ?: list.trackCount?.let { quantityLabel(R.plurals.song_count, it) }.orEmpty()
            CatalogLine(CardRow(list.title, detail, "qq:playlist:" + list.id.value, list.artworkUrl),
                qqPlaylistKey(LocalCardPage.current, list.id.value)) { playlist(list) }
        }
        items((cards.size + cols - 1) / cols) { line ->
            Row(Modifier.fillMaxWidth().padding(bottom = if (cols == 1) 0.dp else 12.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                repeat(cols) { i ->
                    val card = cards.getOrNull(line * cols + i)
                    if (card == null) Spacer(Modifier.weight(1f))
                    else {
                        val subtitle = if (card.subtitle.isNotBlank() || cols > 1) card.subtitle
                            else word(if (artist) R.string.artists else R.string.albums)
                        val row = CardRow(card.title, subtitle, "qq:$category:" + card.id, card.cover)
                        val origin = qqArtKey(LocalCardPage.current, artist, card.id)
                        if (cols == 1) CatalogLine(row, origin) { open(kind, card) }
                        else LibraryArt(row, artist, Modifier.weight(1f), origin) { open(kind, card) }
                    }
                }
            }
        }
        item {
            when {
                pending -> LinearProgressIndicator(Modifier.fillMaxWidth())
                failed -> SearchRetry(::next)
                rows.more -> WaveTextButton(::next, Modifier.fillMaxWidth()) { Text(word(R.string.more)) }
                rows.hitCount == 0 -> Text(word(R.string.s_no_matches), Modifier.padding(vertical = 18.dp))
                else -> Unit
            }
        }
    }
}

@Composable private fun SearchRetry(retry: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(word(R.string.qq_search_failed), Modifier.weight(1f), fontSize = 14.sp)
        WaveTextButton(retry) { Text(word(R.string.s_retry)) }
    }
}
