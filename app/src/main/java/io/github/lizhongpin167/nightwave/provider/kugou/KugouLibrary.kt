package io.github.lizhongpin167.nightwave.provider.kugou

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lizhongpin167.nightwave.orbit.CatalogLine
import io.github.lizhongpin167.nightwave.orbit.LibraryArt
import io.github.lizhongpin167.nightwave.orbit.Row as CardRow
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.ui.*
import io.github.lizhongpin167.nightwave.ui.Text

private val categories = listOf(
    NightSearchGroup(KgKind.SONG, R.string.qq_search_songs, R.string.qq_search_song_hint),
    NightSearchGroup(KgKind.ARTIST, R.string.artists, R.string.qq_search_artist_hint),
    NightSearchGroup(KgKind.ALBUM, R.string.albums, R.string.qq_search_album_hint),
    NightSearchGroup(KgKind.PLAYLIST, R.string.playlist, R.string.qq_search_playlist_hint)
)
private val charts = listOf(8888L to R.string.kg_top, 6666L to R.string.kg_rising,
    74534L to R.string.kg_new, 87786L to R.string.kg_city)

@Composable internal fun KugouWelcome(preview: Boolean, next: () -> Unit) {
    val account = androidx.lifecycle.viewmodel.compose.viewModel<KgAccount>()
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            if (!preview && account.profile == null) LibrarySignIn(account)
            else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(word(if (preview) R.string.kg_intro else R.string.kg_connected))
            }
        }
        NightButton({ account.dismiss(); next() }, Modifier.fillMaxWidth().padding(16.dp)) {
            Text(word(R.string.action_continue))
        }
    }
}

@Composable private fun LibrarySignIn(vm: KgAccount) {
    // Match QQ's two-pane sign-in on tablets, stack the same two elements on compact screens.
    val heading: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Image(painterResource(R.drawable.kg_tide), null, Modifier.size(if (LocalPageWidth.current >= 710) 92.dp else 64.dp))
            Text(word(R.string.kg_title), fontWeight = FontWeight.Bold, fontSize = 26.sp, textAlign = TextAlign.Center)
        }
    }
    val form: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier) {
            GlassGroup(26.dp, MaterialTheme.colorScheme.surface, PaddingValues(20.dp)) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(word(R.string.kg_login_title), fontWeight = FontWeight.SemiBold, fontSize = 21.sp,
                        textAlign = TextAlign.Center)
                    KgMethods(vm)
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().imePadding().padding(bottom = LocalLibraryBottomPadding.current + 4.dp)) {
        val wide = maxWidth >= 710.dp
        val height = maxHeight
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = height).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            if (wide) Row(Modifier.widthIn(max = 920.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(36.dp), verticalAlignment = Alignment.CenterVertically) {
                heading(Modifier.weight(1f))
                form(Modifier.weight(1.1f))
            } else {
                val compact = Modifier.widthIn(max = 432.dp).fillMaxWidth()
                heading(compact)
                Spacer(Modifier.height(24.dp))
                form(compact)
            }
        }
    }
}


@Composable internal fun KugouLibrary(vm: KgAccount, tab: Int, active: Boolean,
    scroll: androidx.compose.foundation.lazy.LazyListState, greet: Boolean,
    welcome: (Boolean) -> Unit, open: (String) -> Unit, sleep: () -> Unit,
    library: () -> Unit, play: KgPlay, route: String) {
    val picker = LocalModePicker.current
    val pad = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = LocalLibraryBottomPadding.current + 24.dp)
    BackHandler(active && vm.step != KgStep.START) { vm.dismiss() }
    if (tab != 2 && vm.profile != null && route.isNotEmpty()) {
        KgDestination(vm, route, active, pad, open, play)
        return
    }
    LibraryLanding(tab == 1) {
        if (tab == 1 && vm.profile == null) {
            LibrarySignIn(vm)
        } else if (tab != 2 && vm.profile != null) {
            KgLanding(vm, tab, active, scroll, pad, open, play)
        } else LazyColumn(Modifier.fillMaxSize(), scroll, pad, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // Home already renders KgHeading in its collapsing toolbar.
            if (vm.profile == null) item("login") {
                Panel { Entry(Icons.Outlined.AccountCircle, word(R.string.kg_account), word(R.string.kg_title), library) }
            }
            if (tab == 2) {
                if (vm.profile != null) item("manage-account") { KgIdentity(vm) }
                item { Panel {
                    Entry(Icons.Outlined.Headphones, word(R.string.switch_provider), word(R.string.kg_title), picker)
                    Rule()
                    CommonPreferences(greet, welcome, open)
                    Rule()
                    Entry(WaveIcons.Lyrics, "歌词显示") { open("歌词显示") }
                    Rule()
                    Entry(Icons.Outlined.Bedtime, "睡眠定时", action = sleep)
                } }
                item { Panel { AboutEntry({ open(ABOUT_TITLE) }) } }
            } else {
                if (vm.loading) item("refreshing") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                item("catalog") { Panel { Entry(Icons.Outlined.Search, word(R.string.kg_catalog)) { open("kg:catalog") } } }
            }
        }
    }
}

@Composable internal fun KgSearchPage(owner: String, active: Boolean, play: KgPlay) {
    val state = androidx.lifecycle.viewmodel.compose.viewModel<KugouState>(key = "kg-search:" + owner)
    val focus = LocalFocusManager.current
    val root = state.root
    val term = state.input.trim()
    val category = state.category
    val matches = term.isNotEmpty() && root.term == term && root.kind == category
    if (active) DisposableEffect(state) {
        if (matches) state.display()
        onDispose { state.stop() }
    }
    fun submit(kind: KgKind, text: String = term) {
        if (!active) return
        state.category = kind
        if (text.isEmpty()) return
        focus.clearFocus(force = true)
        state.input = text
        state.search(KgQuery(kind, text))
    }
    Column(Modifier.fillMaxSize().readingPane(LocalTablet.current).padding(horizontal = 16.dp)
        .padding(top = 6.dp).imePadding()) {
        NightSearchControls(state.input, category, categories, edit = { value ->
            state.input = value
            if (value.trim() != root.term) state.stop()
            else if (value.isNotBlank() && root.kind == category) state.display()
        }) { submit(it) }
        if (matches) key(root) { KgResults(state, owner, active, play) }
        else {
            val hints = state.hints(term)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalLibraryBottomPadding.current)) {
                if (term.isNotEmpty()) item { HintLine(term, null) { submit(category) } }
                items(hints.size) { index -> HintLine(hints[index], null) { submit(category, hints[index]) } }
            }
        }
    }
}

@Composable internal fun KugouBrowse(state: KugouState, active: Boolean, owner: String?, play: KgPlay) {
    if (active) DisposableEffect(state) {
        state.display()
        onDispose { state.stop() }
    }
    var showCharts by remember { mutableStateOf(false) }
    val root = state.root
    Column(Modifier.fillMaxSize().readingPane(LocalTablet.current).padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            LibraryModeButton(word(R.string.kg_directory), charts.none { it.first == root.collection }) {
                state.loadCharts()
                showCharts = true
            }
            charts.forEach { (id, label) ->
                LibraryModeButton(word(label), root.collection == id) {
                    state.search(KgQuery(KgKind.CHART, collection = id))
                }
            }
        }
        if (active && showCharts) KgChartSheet(state, close = { showCharts = false }) { id ->
            showCharts = false
            state.search(KgQuery(KgKind.CHART, collection = id))
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 50.dp), verticalAlignment = Alignment.CenterVertically) {
            val heading = when (val match = charts.firstOrNull { it.first == root.collection }) {
                null -> state.directory.firstOrNull { it.id == root.collection }?.title() ?: word(R.string.kg_directory)
                else -> word(if (root.collection == 8888L) R.string.kg_chart else match.second)
            }
            Text(heading, Modifier.weight(1f).padding(horizontal = 8.dp), fontSize = 17.sp, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            WaveIconButton({ state.fetch(1) }, enabled = !state.loading) {
                Icon(Icons.Outlined.Refresh, word(R.string.kg_refresh))
            }
        }
        key(root) { KgResults(state, owner, active, play) }
    }
}

@Composable private fun KgResults(state: KugouState, owner: String?, active: Boolean, play: KgPlay) {
    val explorer = LocalKgExplorer.current
    val root = state.root
    val artist = root.kind == KgKind.ARTIST
    val cards = artist || root.kind == KgKind.ALBUM || root.kind == KgKind.PLAYLIST
    val cols = if (!cards || root.kind == KgKind.PLAYLIST) 1 else searchColumns(LocalPageWidth.current, artist)
    val rows = state.listing.rows
    val songs = remember(rows, owner) { rows.map { it.details(owner.orEmpty()) } }
    val arrival = Modifier.fillMaxSize().scopeArrival(if (state.listing.last == 0) "waiting" else "results",
        animateFirst = state.listing.last > 0 && LocalTabArtwork.current == null)
    LazyColumn(arrival, contentPadding = PaddingValues(bottom = LocalLibraryBottomPadding.current + 28.dp)) {
        if (cards) {
            items((rows.size + cols - 1) / cols) { line ->
                Row(Modifier.fillMaxWidth().padding(bottom = if (cols == 1) 0.dp else 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    repeat(cols) { i ->
                        val index = line * cols + i
                        val entry = rows.getOrNull(index)
                        if (entry == null) Spacer(Modifier.weight(1f))
                        else {
                            val subtitle = entry.subtitle.ifBlank {
                                entry.size?.let { quantityLabel(R.plurals.song_count, it) }.orEmpty()
                            }
                            val row = CardRow(entry.title, subtitle, "kg:" + root.kind.name.lowercase() + ":" +
                                entry.children?.collection, entry.artwork)
                            val origin = "kg:search:" + entry.key + ":" + index
                            val open: () -> Unit = {
                                if (active) entry.destination()?.let { explorer?.open(it, entry.artwork, origin) }
                            }
                            if (cols == 1) CatalogLine(row, origin, open)
                            else LibraryArt(row, artist, Modifier.weight(1f), origin, open)
                        }
                    }
                }
            }
        } else itemsIndexed(rows, key = { index, item -> item.key + ":" + index }) { index, item ->
            val song = songs[index]
            if (song != null && owner != null) {
                SongCell(index, rows.size, groupMiuix = true) {
                    KgSong(song) { if (active) play(songs, index) }
                }
            } else KgLine(item) { if (active) play(songs, index) }
        }
        item {
            when {
                state.loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                state.failedPage > 0 -> Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(word(when {
                        state.failedPage > 1 -> R.string.kg_more_failed
                        state.rejected -> R.string.kg_unavailable
                        else -> R.string.kg_failed
                    }), Modifier.weight(1f))
                    WaveTextButton({ state.fetch(state.failedPage) }) { Text(word(R.string.kg_retry)) }
                }
                state.listing.more -> WaveTextButton({ state.fetch(state.listing.last + 1) }, Modifier.fillMaxWidth()) {
                    Text(word(R.string.more))
                }
                rows.isEmpty() -> Text(word(R.string.s_no_matches), Modifier.padding(vertical = 18.dp))
                else -> Unit
            }
        }
    }
}

private fun timeLabel(seconds: Int) = "${seconds / 60}:" + (seconds % 60).toString().padStart(2, '0')

@Composable internal fun VipLabel() {
    val color = MaterialTheme.colorScheme.primary
    Text("VIP", Modifier.border(1.dp, color.copy(alpha = .72f), RoundedCornerShape(5.dp))
        .padding(horizontal = 5.dp, vertical = 1.dp), fontSize = 11.sp, fontWeight = FontWeight.Bold,
        maxLines = 1, color = color)
}

@Composable private fun KgLine(row: KgItem, click: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).waveClick { click() }
        .padding(horizontal = 10.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        KgArtwork(row.artwork, row.albumId, row.children?.kind == KgKind.ARTIST)
        Column(Modifier.weight(1f).padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(row.title, Modifier.weight(1f, fill = false), fontWeight = FontWeight.Medium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (row.vip) VipLabel()
            }
            val subtitle = listOfNotNull(row.subtitle.takeIf { it.isNotBlank() },
                row.size?.let { quantityLabel(R.plurals.song_count, it) }).joinToString(" · ")
            if (subtitle.isNotBlank()) Text(subtitle, color = ink.copy(alpha = .72f),
                fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (row.duration > 0) Text(timeLabel(row.duration), fontSize = 13.sp, color = ink.copy(alpha = .7f))
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(20.dp), tint = ink.copy(alpha = .6f))
    }
    HorizontalDivider(color = ink.copy(alpha = .09f))
}
