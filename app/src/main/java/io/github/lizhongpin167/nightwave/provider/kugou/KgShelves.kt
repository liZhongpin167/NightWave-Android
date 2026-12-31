package io.github.lizhongpin167.nightwave.provider.kugou

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicone.source.sdk.*
import com.musicone.source.sdk.SourceLibrarySection.*
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.orbit.coverTravel
import io.github.lizhongpin167.nightwave.provider.SourceNote
import io.github.lizhongpin167.nightwave.ui.*
import io.github.lizhongpin167.nightwave.ui.Text

internal class KgVisit(val route: String, val parent: String, val item: SourceCollection, val key: String,
                       val filter: PlaylistFilter = PlaylistFilter()) {
    var cover by mutableStateOf(kgCover(item.artwork.url))
    var compact by mutableStateOf(false)
    fun covers(from: String, to: String) =
        (from == parent && to == route) || (to == parent && from == route)
}

internal fun kgColumns(width: Float, scale: Float): Int = homePlaylistColumns(width, scale)

private val kgCategories = mapOf("kg:mine" to CREATED_COLLECTIONS, "kg:saved" to SAVED_COLLECTIONS,
    "kg:albums" to SAVED_ALBUMS)
private fun KgAccount.personal() = listOf(FAVORITE_TRACKS, CREATED_COLLECTIONS, SAVED_COLLECTIONS)
    .flatMap { sections[it].orEmpty() }.distinctBy { it.stableId }

@Composable internal fun SourceCollection.kgName() = if (accountFavorites) word(R.string.kg_likes) else title

@Composable internal fun kgTitle(route: String, visit: KgVisit?): String = when (route) {
    "kg:catalog" -> word(R.string.kg_catalog)
    "kg:all" -> qqPersonalTitle()
    "kg:recent" -> word(R.string.kg_recent)
    "kg:radio" -> word(R.string.kg_radio)
    "kg:latest" -> word(R.string.kg_latest)
    "kg:daily" -> word(R.string.kg_songs)
    "kg:top" -> word(R.string.kg_chart)
    "kg:picks" -> word(R.string.kg_picks)
    in kgCategories -> word(kgPart(kgCategories.getValue(route)))
    else -> if (visit != null && visit.route == route && visit.compact) visit.item.kgName()
        else word(R.string.kg_list)
}

@Composable internal fun KgTile(row: SourceCollection, key: String, modifier: Modifier) {
    val vm = androidx.lifecycle.viewmodel.compose.viewModel<KgAccount>()
    val owner = vm.profile?.id
    val primary = kgCover(row.artwork.url)
    val stale = vm.loading || vm.paused || row.stableId in vm.staleShelves
    var failed by remember(owner, row.stableId, primary, stale) { mutableStateOf(false) }
    val url = vm.artwork[row.stableId] ?: primary.takeUnless { failed }.orEmpty()
    val local by key(owner, row.stableId, stale, url) {
        produceState<java.io.File?>(null) {
            if (owner != null && (stale || url.isBlank()) && !key.startsWith("kg:recommended:"))
                value = vm.savedPhoto(owner, row.stableId)
        }
    }
    val frame = modifier.coverTravel(key)
    LaunchedEffect(row.stableId, primary, failed, vm.loading, vm.profile?.id) {
        if (vm.loading || vm.profile == null) return@LaunchedEffect
        val needsArt = url.isBlank()
        if (needsArt || row.accountFavorites || key.startsWith("kg:shortcut:") || key.startsWith("kg:recommended:")) {
            if (!needsArt) kotlinx.coroutines.delay(330)
            vm.warm(row, needsArt)
        }
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    val disk = local
    when {
        disk != null -> coil.compose.AsyncImage(model = disk, contentDescription = null, modifier = frame,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        url.isBlank() -> RecordSleeve(frame)
        else -> coil.compose.AsyncImage(model = remember(context, url, stale) {
            coil.request.ImageRequest.Builder(context).data(url).allowHardware(false).apply {
                // While restoring or rate limited, use only already available pixels.
                if (stale) networkCachePolicy(coil.request.CachePolicy.DISABLED)
            }.build()
        }, contentDescription = null, modifier = frame, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            onSuccess = {
                if (!stale && owner != null && !key.startsWith("kg:recommended:"))
                    vm.keepPhoto(owner, row.stableId, url, it.result.drawable)
            },
            onError = { if (url == primary) failed = true })
    }
}

@Composable private fun LibraryNotice(vm: KgAccount, problem: KgLibraryIssue, cached: Boolean) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            SourceNote(word(problem.label))
            if (cached) SourceNote(word(R.string.kg_library_cached))
        }
        if (!vm.checkRequired && !vm.migrating) WaveTextButton(vm::reload) { Text(word(R.string.kg_retry)) }
    }
}

@Composable internal fun KgLanding(vm: KgAccount, tab: Int, active: Boolean, scroll: LazyListState,
                                    pad: PaddingValues, open: (String) -> Unit, play: KgPlay) {
    val catalog = androidx.lifecycle.viewmodel.compose.viewModel<KugouState>()
    val lists = remember(vm.sections) { vm.personal() }
    LaunchedEffect(active, tab, vm.profile?.id, vm.loading, vm.migrating) {
        if (active && !vm.loading) {
            if (tab == 0) {
                vm.home()
                vm.recentSongs()
            } else vm.loadLatest()
        }
    }
    LazyColumn(Modifier.fillMaxSize(), scroll, pad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val problem = vm.issue
        if (!vm.loading && problem != null) item("libraryIssue") {
            LibraryNotice(vm, problem, vm.cached)
        }
        fun songs(route: String, rows: List<SourceTrackDetails>) {
            if (rows.isEmpty()) return
            item(route) {
                Column {
                    HomeRailHeader(kgTitle(route, null), action = {
                        if (route == "kg:radio") WaveIconButton(
                            vm::refreshRadio, enabled = active && !vm.migrating && !vm.paused, quiet = true
                        ) { Icon(Icons.Outlined.Refresh, word(R.string.kg_refresh)) }
                    }) {
                        if (route == "kg:top") {
                            catalog.input = ""
                            catalog.search(KgQuery(KgKind.CHART, collection = 8888))
                            open("kg:catalog")
                        } else open(route)
                    }
                    val preview = remember(rows) { rows.take(12) }
                    HomeTrackGroups(preview, { it.track.identity.remoteId }) { song, index ->
                        KgSong(song) { play(rows, index) }
                    }
                }
            }
        }
        if (tab == 1) {
            if (lists.isNotEmpty()) item("sleeves") {
                GalleryShelf(minOf(lists.size, 12), { lists[it].stableId }) { index ->
                    val row = lists[index]
                    val key = "kg:gallery:" + row.stableId
                    val count = row.count?.takeIf { it >= 0 }?.let { quantityLabel(R.plurals.song_count, it) }
                    GalleryCover(row.kgName(), count ?: row.subtitle, false,
                        artwork = { KgTile(row, key, it) }) { vm.enter(row, "", key, open) }
                }
            }
            item("groups") {
                Panel {
                    kgCategories.entries.forEachIndexed { index, (route, part) ->
                        if (index != 0) Rule()
                        val icon = when (part) {
                            CREATED_COLLECTIONS -> Icons.AutoMirrored.Outlined.QueueMusic
                            SAVED_COLLECTIONS -> WaveIcons.LibraryMusic
                            else -> Icons.Outlined.Album
                        }
                        Entry(icon, word(kgPart(part)), vm.sections[part]?.size?.toString().orEmpty()) { open(route) }
                    }
                }
            }
            songs("kg:latest", vm.latest)
        } else {
            item("personal") {
                Column {
                    HomePersonalHeader(vm.loading, vm::reload, active && !vm.migrating) { open("kg:all") }
                    HomePersonalTiles(lists.size) { index, cell ->
                        val row = lists[index]
                        val key = "kg:shortcut:" + row.stableId
                        GalleryShortcut(row.kgName(), cell, artwork = { KgTile(row, key, it) }) {
                            vm.enter(row, "", key, open)
                        }
                    }
                    if (!vm.loading && vm.failures.isEmpty() && lists.isEmpty()) SourceNote(word(R.string.kg_no_items))
                }
            }
            songs("kg:daily", vm.daily)
            songs("kg:radio", vm.radio)
            songs("kg:recent", vm.recent)
            if (!vm.homeBusy && vm.radio.isEmpty()) item("radio-retry") {
                WaveTextButton(vm::refreshRadio) { Text(word(R.string.kg_radio) + " · " + word(R.string.kg_retry)) }
            }
            if (vm.dailyFailed) item("daily-retry") {
                WaveTextButton(vm::retryDaily, enabled = !vm.homeBusy) {
                    Text(word(R.string.kg_songs) + " · " + word(R.string.kg_retry))
                }
            }
            if (vm.picks.isNotEmpty()) item("picks") {
                Column {
                    HomeRailHeader(word(R.string.kg_picks)) { open("kg:picks") }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(vm.picks, key = { it.stableId }) { row ->
                            val key = "kg:recommended:" + row.stableId
                            Column(Modifier.width(146.dp).waveClick { vm.enter(row, "", key, open) }) {
                                KgTile(row, key, Modifier.size(146.dp))
                                Text(row.kgName(), Modifier.padding(top = 8.dp), maxLines = 1,
                                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold, overflow = TextOverflow.Ellipsis)
                                if (row.subtitle.isNotBlank()) Text(row.subtitle, fontSize = 12.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, color = LocalContentColor.current.copy(alpha = .65f))
                            }
                        }
                    }
                }
            }
            songs("kg:top", vm.top)
        }
        if ((tab == 1 && vm.loading) || (tab == 0 && vm.homeBusy)) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
    }
}

@Composable internal fun KgDestination(vm: KgAccount, route: String, active: Boolean, pad: PaddingValues,
                                         open: (String) -> Unit, play: KgPlay) {
    val visit = vm.visit?.takeIf { it.route == route }
    if (visit != null) {
        KgTracks(vm, visit, active, pad, play)
        return
    }
    val rows = when (route) {
        "kg:all" -> vm.personal()
        "kg:picks" -> vm.picks
        else -> vm.sections[kgCategories[route]].orEmpty()
    }
    val songs = when (route) {
        "kg:recent" -> vm.recent
        "kg:radio" -> vm.radio
        "kg:latest" -> vm.latest
        "kg:daily" -> vm.daily
        "kg:top" -> vm.top
        else -> emptyList()
    }
    LazyColumn(Modifier.fillMaxSize().readingPane(LocalTablet.current), contentPadding = pad) {
        val problem = if (route == "kg:all" || route == "kg:latest") vm.issue else vm.failures[kgCategories[route]]
        if (vm.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        else if (problem != null) item { LibraryNotice(vm, problem, rows.isNotEmpty() && vm.cached) }
        else if (rows.isEmpty() && songs.isEmpty()) item { SourceNote(word(R.string.kg_no_items)) }
        itemsIndexed(rows) { i, row ->
            val key = "kg:$route:$i:" + row.stableId
            SongCell(i, rows.size, groupMiuix = true) {
                Row(Modifier.fillMaxWidth().waveClick { vm.enter(row, route, key, open) }
                    .padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    KgTile(row, key, Modifier.size(56.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(row.kgName(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        row.count?.takeIf { it >= 0 }?.let { Text(quantityLabel(R.plurals.song_count, it), fontSize = 13.sp) }
                    }
                    Icon(Icons.Outlined.ChevronRight, null)
                }
            }
        }
        itemsIndexed(songs) { index, song ->
            SongCell(index, songs.size, groupMiuix = true) {
                KgSong(song) { play(songs, index) }
            }
        }
    }
}
