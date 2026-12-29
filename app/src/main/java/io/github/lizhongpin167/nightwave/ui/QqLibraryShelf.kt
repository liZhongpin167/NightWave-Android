package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.orbit.coverTravel
import io.github.lizhongpin167.nightwave.orbit.CatalogLine
import io.github.lizhongpin167.nightwave.orbit.LibraryArt
import io.github.lizhongpin167.nightwave.orbit.SectionLabel
import io.github.lizhongpin167.nightwave.orbit.Row as CardRow
import io.github.lizhongpin167.nightwave.provider.SourceNote
import io.github.lizhongpin167.nightwave.provider.qq.QqCard
import io.github.lizhongpin167.nightwave.provider.qq.QqGroup
import io.github.lizhongpin167.nightwave.provider.qq.QqKind
import io.github.lizhongpin167.nightwave.provider.qq.QqProblem
import io.github.lizhongpin167.nightwave.provider.qq.QqLibrary
import io.github.lizhongpin167.nightwave.provider.qq.QqScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

// QQ returns Liked Songs as a synthetic playlist, not a user-created list.
internal class QqDirectory(lists: List<MusicPlaylistSummary>) {
    val liked = lists.firstOrNull { it.dirId == 201 }
    val mine = lists.filterNot { it.dirId == 201 }

    fun featured(saved: List<MusicPlaylistSummary>): Sequence<MusicPlaylistSummary> =
        (listOfNotNull(liked).asSequence() + mine.asSequence() + saved.asSequence())
            .distinctBy { it.id }
}

internal enum class QqLibrarySection(val label: Int, val group: QqGroup?) {
    MINE(R.string.q4_mine, null),
    SAVED(R.string.q4_saved, QqGroup.SAVED),
    ALBUMS(R.string.q4_albums, QqGroup.ALBUMS),
    ARTISTS(R.string.q4_artists, QqGroup.ARTISTS);

    fun missing(state: QqScreen): Boolean =
        if (group == null) state.syncError else group in state.shelf.missing

    // A partial refresh can leave useful cached entries. An unread collection is not empty.
    fun count(state: QqScreen, directory: QqDirectory): Int? {
        val size = when (this) {
            MINE -> directory.mine.size
            SAVED -> state.shelf.saved.size
            ALBUMS -> state.shelf.albums.size
            ARTISTS -> state.shelf.artists.size
        }
        return size.takeUnless { it == 0 && (state.syncing || missing(state)) }
    }
}

private fun MusicPlaylistSummary.row(detail: String = "") =
    CardRow(title, detail, "qq:playlist:" + id.value, artworkUrl)

@Composable internal fun LibraryRetry(section: QqLibrarySection, state: QqScreen, vm: QqLibrary) {
    val group = section.group
    val issue = if (group == null) state.shelf.directoryIssue else state.shelf.issues[group]
    val message = when (issue?.problem) {
        QqProblem.ACCOUNT_ID -> R.string.qq_panel_id
        QqProblem.NETWORK -> R.string.qq_panel_network
        QqProblem.BUSY -> R.string.qq_panel_busy
        QqProblem.ACCOUNT -> R.string.qq_panel_account
        QqProblem.INCOMPLETE -> R.string.qq_panel_incomplete
        QqProblem.FORMAT -> R.string.qq_panel_format
        else -> R.string.qq_panel_service
    }
    Panel {
        Spacer(Modifier.height(14.dp))
        SourceNote(word(section.label) + " · " + word(message))
        WaveTextButton({ vm.retry(group) }, enabled = !state.writing && !state.syncing) {
            Text(word(R.string.qq_retry))
        }
    }
}

// Outside both lazy containers: horizontal swipes and recycling must not restart the read.
@Composable private fun LikedPreview(state: QqScreen, list: MusicPlaylistSummary, hub: QqHub) {
    if (state.gateway !== hub.gateway) return
    val opened = state.opened?.let { it.dirId == 201 && it.id == list.id } == true
    val first = if (opened) state.songs.firstOrNull()?.takeIf { it.sourceId == hub.gateway.owner } else null
    val ready = !state.syncing && !state.writing && !(opened && state.loading)
    LaunchedEffect(hub, list.id, list.trackCount, first?.cover, ready) {
        if (hub.vm.screen.value.gateway !== hub.gateway) return@LaunchedEffect
        if (first != null) {
            hub.likedArtwork = first.cover
        } else if (ready) {
            val url = try {
                hub.gateway.likedCover(list)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                return@LaunchedEffect // Retain the last real cover on transient failure.
            }
            ensureActive()
            if (hub.vm.screen.value.gateway === hub.gateway) hub.likedArtwork = url
        }
    }
}

@Composable private fun CollectionCard(raw: QqCard, artist: Boolean, hub: QqHub, modifier: Modifier) {
    val card = if (raw.title.isEmpty()) raw.copy(title = word(
        if (artist) R.string.qq_unknown_artist else R.string.qq_unknown_album)) else raw
    LibraryArt(card.asRow(artist), artist, modifier, qqArtKey(LocalCardPage.current, artist, card.id)) {
        hub.open(if (artist) QqKind.ARTIST else QqKind.ALBUM, card)
    }
}

@Composable private fun CollectionRail(section: QqLibrarySection, entries: List<QqCard>, hub: QqHub) {
    val artist = section == QqLibrarySection.ARTISTS
    val preview = remember(entries) { entries.asSequence().distinctBy { it.id }.take(10).toList() }
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).waveClick { hub.library(section) },
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { SectionLabel(word(section.label)) }
            Text(word(R.string.all_arrow), color = Accent)
        }
        if (preview.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(preview, key = { it.id }) { card -> CollectionCard(card, artist, hub, Modifier.width(126.dp)) }
        }
    }
}

@Composable internal fun QqLibraryShelf(state: QqScreen, directory: QqDirectory, root: LazyListState,
                                        pad: PaddingValues, hub: QqHub) {
    fun count(section: QqLibrarySection) = section.count(state, directory)?.toString().orEmpty()
    val featured = remember(directory, state.shelf.saved) {
        directory.featured(state.shelf.saved).take(12).toList()
    }
    directory.liked?.let { LikedPreview(state, it, hub) }
    LazyColumn(Modifier.fillMaxSize(), root, pad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (featured.isNotEmpty()) item("my-playlists") {
            GalleryShelf(featured.size, { featured[it].id.value }) { index ->
                val list = featured[index]
                val liked = list.dirId == 201
                val cover = if (liked) hub.likedArtwork.takeIf { state.gateway === hub.gateway }.orEmpty()
                    else list.realCover
                val detail = list.trackCount?.let { quantityLabel(R.plurals.song_count, it) }
                    ?: list.creatorName.orEmpty()
                GalleryCover(list.displayName(), detail, liked = false, artwork = { modifier ->
                    val travel = modifier.coverTravel(qqPlaylistKey(LocalCardPage.current, list.id.value))
                    val art = if (liked) travel.testTag("liked-cover") else travel
                    if (cover.isNotBlank()) Cover(cover, art) else RecordSleeve(art)
                }) { hub.playlist(list) }
            }
        }
        item("collections") {
            Panel {
                Entry(Icons.AutoMirrored.Outlined.QueueMusic, word(R.string.q4_mine), count(QqLibrarySection.MINE)) {
                    hub.library(QqLibrarySection.MINE)
                }
                Rule()
                Entry(WaveIcons.LibraryMusic, word(R.string.q4_saved), count(QqLibrarySection.SAVED)) {
                    hub.library(QqLibrarySection.SAVED)
                }
                Rule()
                Entry(Icons.Outlined.Add, word(R.string.q4_create)) { hub.prompt = QqPrompt.Name(null) }
            }
        }
        item("albums") { CollectionRail(QqLibrarySection.ALBUMS, state.shelf.albums, hub) }
        item("artists") { CollectionRail(QqLibrarySection.ARTISTS, state.shelf.artists, hub) }
        if (state.syncing) item("sync") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        else QqLibrarySection.entries.filter { it.missing(state) }.forEach { section ->
            item("retry:" + section.name) { LibraryRetry(section, state, hub.vm) }
        }
    }
}

// A category is a normal hub destination. ArtworkPage owns both preview and commit.
@Composable internal fun QqLibrarySectionPage(state: QqScreen, section: QqLibrarySection,
                                              pad: PaddingValues, hub: QqHub) {
    val shelf = state.shelf
    val tablet = LocalTablet.current
    val columns = detailColumns(LocalPageWidth.current, tablet, androidx.compose.ui.platform.LocalDensity.current.fontScale)
    val directory = remember(shelf.lists) { QqDirectory(shelf.lists) }
    val issue = section.missing(state)
    val showEmpty = !state.syncing && !issue
    val grid = section == QqLibrarySection.ARTISTS || section == QqLibrarySection.ALBUMS
    val leading = (if (!showEmpty) 1 else 0) + (if (section == QqLibrarySection.MINE) 1 else 0)
    // A refresh may briefly expose only the progress/create rows during a back
    // preview. Keep the same tapped row as the return endpoint on phones too.
    val scroll = rememberGridVisitScroll(if (grid) columns else 1, leading,
        section.count(state, directory) == null)
    LazyColumn(Modifier.fillMaxSize().readingPane(tablet), state = scroll,
        contentPadding = pad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.syncing) item("sync") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        else if (issue) item("retry") { LibraryRetry(section, state, hub.vm) }
        when (section) {
            QqLibrarySection.MINE, QqLibrarySection.SAVED -> {
                val lists = if (section == QqLibrarySection.MINE) directory.mine else shelf.saved
                if (section == QqLibrarySection.MINE) item("create") {
                    WaveTextButton({ hub.prompt = QqPrompt.Name(null) }) {
                        Icon(Icons.Outlined.Add, null)
                        Text(word(R.string.q4_create))
                    }
                }
                items(lists, key = { "list:" + it.id.value }) { list ->
                    val count = list.trackCount?.let { quantityLabel(R.plurals.song_count, it) }
                    CatalogLine(list.row(count ?: list.creatorName.orEmpty()),
                        qqPlaylistKey(LocalCardPage.current, list.id.value)) { hub.playlist(list) }
                }
                if (lists.isEmpty() && showEmpty) item { SourceNote(word(R.string.q4_empty)) }
            }
            QqLibrarySection.ARTISTS, QqLibrarySection.ALBUMS -> {
                val artist = section == QqLibrarySection.ARTISTS
                val entries = if (artist) shelf.artists else shelf.albums
                if (entries.isEmpty() && showEmpty) item { SourceNote(word(R.string.q4_empty)) }
                items((entries.size + columns - 1) / columns, key = { "row:" + entries[it * columns].id }) { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        repeat(columns) { offset ->
                            val card = entries.getOrNull(row * columns + offset)
                            if (card == null) Spacer(Modifier.weight(1f))
                            else CollectionCard(card, artist, hub, Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}
