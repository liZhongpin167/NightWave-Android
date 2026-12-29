package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import io.github.lizhongpin167.nightwave.orbit.coverTravel
import io.github.lizhongpin167.nightwave.orbit.LibraryArt
import io.github.lizhongpin167.nightwave.orbit.SectionLabel
import io.github.lizhongpin167.nightwave.provider.qq.*
import io.github.lizhongpin167.nightwave.provider.SourceNote
import io.github.lizhongpin167.nightwave.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.orbit.Row as CardRow

private const val PERSONAL_SHORTCUTS = 4

@Composable internal fun qqPersonalTitle() =
    if (language().current == Language.EN) "My playlists" else "个人歌单"

@Composable internal fun QqHome(state: QqScreen, tab: Int, root: LazyListState, pad: PaddingValues, hub: QqHub,
                                player: PlayerModel, activeTab: Boolean = true) {
    val shelf = state.shelf
    val vm = hub.vm
    val directory = remember(shelf.lists) { QqDirectory(shelf.lists) }
    if (tab == 1) {
        QqLibraryShelf(state, directory, root, pad, hub)
        return
    }
    // Two pairs on phones; use a single row only when all four tiles fit.
    val columns = if (LocalPageWidth.current >= 186 * PERSONAL_SHORTCUTS) PERSONAL_SHORTCUTS else 2
    val pinned = remember(directory, shelf.saved) {
        directory.featured(shelf.saved).take(PERSONAL_SHORTCUTS).toList()
    }
    val foreground = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.STARTED)
    val ready = foreground && activeTab && !state.syncing && state.gateway === hub.gateway
    val sections = cloudHomeOrder("qq")
    // Keep requests outside LazyColumn: scrolling away or reordering a shelf must not restart it.
    val daily = rememberCatalogPage(hub, ready && "daily" in sections, QqKind.DAILY)
    val radio = rememberCatalogPage(hub, ready && "radio" in sections, QqKind.RADIO)
    val picks = rememberCatalogPage(hub, ready && "picks" in sections, QqKind.RECOMMENDED).playlists
    val ranks = rememberCatalogPage(hub, ready && "ranks" in sections, QqKind.RANKS).ranks
    val releases = rememberCatalogPage(hub, ready && "albums" in sections, QqKind.NEW_ALBUMS).albums
    val songs = rememberCatalogPage(hub, ready && "new" in sections, QqKind.NEW_SONGS)
    val english = language().current == Language.EN
    val name = shelf.name.trim().ifBlank { if (english) "you" else "你" }
    val personalIds = remember(pinned, sections) {
        if ("lists" in sections) pinned.mapTo(hashSetOf()) { it.id.value } else emptySet<String>()
    }

    LazyColumn(Modifier.fillMaxSize(), root, pad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        sections.forEach { section ->
            when (section) {
                "daily" -> item(section) { QqSongRail(QqKind.DAILY, daily.tracks, hub, player) }
                "radio" -> item(section) { QqSongRail(QqKind.RADIO, radio.tracks, hub, player) }
                "picks" -> item(section) {
                    Column {
                        QqRailHeader(if (english) "Playlists for $name" else "专属于${name}的歌单") {
                            hub.explore(QqKind.RECOMMENDED)
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(picks.distinctBy { it.id }, key = { it.id.value }) { list ->
                                val id = list.id.value
                                // The same playlist can already own a shared cover in the personal grid.
                                val travel = if (id in personalIds) null else qqPlaylistKey(LocalCardPage.current, id)
                                val row = CardRow(list.displayName(), list.creatorName.orEmpty(), "qq:playlist:$id", list.realCover)
                                LibraryArt(row, false, Modifier.width(146.dp), travel) { hub.playlist(list) }
                            }
                        }
                    }
                }
                "lists" -> item(section) {
                    Column {
                        QqRailHeader(qqPersonalTitle(), action = {
                            if (state.syncing || state.writing) {
                                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(Modifier.size(22.dp))
                                }
                            } else WaveIconButton(vm::refresh, quiet = true) {
                                Icon(Icons.Outlined.Refresh, word(R.string.qq_refresh))
                            }
                        }) { hub.library(QqLibrarySection.MINE) }
                        HomeTiles(pinned.size, columns) { index, cell ->
                            val list = pinned[index]
                            GalleryShortcut(list.displayName(), cell, artwork = { modifier ->
                                val travel = modifier.coverTravel(qqPlaylistKey(LocalCardPage.current, list.id.value))
                                PlaylistArtwork(list, 50.dp, travel)
                            }) { hub.playlist(list) }
                        }
                        if (pinned.isEmpty() && !state.syncing && !state.syncError && QqGroup.SAVED !in shelf.missing)
                            SourceNote(word(R.string.qq_empty))
                        if (state.syncError && !state.syncing) LibraryRetry(QqLibrarySection.MINE, state, vm)
                        if (!state.syncing && QqGroup.SAVED in shelf.missing && pinned.isEmpty())
                            LibraryRetry(QqLibrarySection.SAVED, state, vm)
                    }
                }
                "ranks" -> item(section) {
                    Column {
                        QqRailHeader(qqDiscoveryTitle(QqKind.RANKS)) { hub.explore(QqKind.RANKS) }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(ranks, key = { it.id }) { rank ->
                                LibraryArt(CardRow(rank.title, rank.subtitle, "qq:chart:" + rank.id, rank.cover),
                                    false, Modifier.width(146.dp)) { hub.open(QqKind.RANK, rank) }
                            }
                        }
                    }
                }
                "albums" -> item(section) {
                    Column {
                        QqRailHeader(qqDiscoveryTitle(QqKind.NEW_ALBUMS)) { hub.explore(QqKind.NEW_ALBUMS) }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(releases.distinctBy { it.id }, key = { it.id }) { raw ->
                                val album = if (raw.title.isEmpty()) raw.copy(title = word(R.string.qq_unknown_album)) else raw
                                LibraryArt(album.asRow(), false, Modifier.width(126.dp),
                                    qqArtKey(LocalCardPage.current, false, album.id)) { hub.open(QqKind.ALBUM, album) }
                            }
                        }
                    }
                }
                "new" -> item(section) { QqSongRail(QqKind.NEW_SONGS, songs.tracks, hub, player) }
            }
        }
    }
}

@Composable private fun QqRailHeader(title: String, action: @Composable () -> Unit = {}, all: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).waveClick(onClick = all)) { SectionLabel(title) }
        action()
        WaveTextButton(all) { Text(word(R.string.all_arrow)) }
    }
}

@Composable private fun QqSongRail(kind: QqKind, source: List<Track>, hub: QqHub, player: PlayerModel) {
    val tracks = remember(source, hub) { source.filter { it.sourceId == hub.gateway.owner }.distinctBy { it.id } }
    val groups = remember(tracks) { tracks.chunked(3) }
    Column {
        QqRailHeader(qqDiscoveryTitle(kind)) { hub.explore(kind) }
        HomeSongShelf(groups.size, { groups[it].first().id }) { index ->
            val group = groups[index]
            Column {
                group.forEachIndexed { row, track ->
                    SongCell(row, group.size, groupMiuix = true) {
                        TrackRow(track, player, { player.play(track, tracks) }, swipeNext = false)
                    }
                }
            }
        }
    }
}

// The detailed view may have loaded additional pages while Home was starting.
@Composable private fun rememberCatalogPage(hub: QqHub, ready: Boolean, kind: QqKind): QqResult {
    val cache = hub.gateway.browseCache
    var rows by remember(hub, kind) { mutableStateOf(cache[kind, ""]?.rows ?: QqResult()) }
    LaunchedEffect(hub, kind, ready) {
        if (!ready) return@LaunchedEffect
        delay(NightMotion.PAGE.toLong())
        if (hub.vm.screen.value.gateway !== hub.gateway) return@LaunchedEffect
        val page = cache[kind, ""] ?: try {
            val result = hub.gateway.catalog.load(kind)
            ensureActive()
            if (hub.vm.screen.value.gateway !== hub.gateway || result.tracks.any { it.sourceId != hub.gateway.owner })
                return@LaunchedEffect
            if (result.tracks.isEmpty() && result.albums.isEmpty() && result.playlists.isEmpty() && result.ranks.isEmpty())
                return@LaunchedEffect
            cache[kind, ""] ?: QqBrowseCache.Page(1, result).also { cache[kind, ""] = it }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // Keep the header actionable; the detail page has its own retry UI.
            return@LaunchedEffect
        }
        rows = page.rows
    }
    return rows
}
