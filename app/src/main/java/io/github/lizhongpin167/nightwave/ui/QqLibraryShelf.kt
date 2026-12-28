package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.orbit.CatalogLine
import io.github.lizhongpin167.nightwave.orbit.LibraryArt
import io.github.lizhongpin167.nightwave.orbit.Row as CardRow
import io.github.lizhongpin167.nightwave.orbit.SectionLabel
import io.github.lizhongpin167.nightwave.provider.SourceNote
import io.github.lizhongpin167.nightwave.provider.qq.QqGroup
import io.github.lizhongpin167.nightwave.provider.qq.QqKind
import io.github.lizhongpin167.nightwave.provider.qq.QqScreen

// QQ returns Liked Songs as a synthetic playlist, not a user-created list.
internal class QqDirectory(lists: List<MusicPlaylistSummary>) {
    val liked = lists.firstOrNull { it.dirId == 201 }
    val mine = lists.filterNot { it.dirId == 201 }
}

internal enum class QqLibrarySection(val label: Int, private val group: QqGroup?) {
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

@Composable internal fun QqLibraryShelf(state: QqScreen, directory: QqDirectory, root: LazyListState,
                                        pad: PaddingValues, hub: QqHub) {
    fun count(section: QqLibrarySection) = section.count(state, directory)?.toString().orEmpty()
    LazyColumn(Modifier.fillMaxSize(), root, pad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "quickSources") { LibrarySwitcher() }
        item("collections") {
            ShelfPair({
                Panel {
                    directory.liked?.let { liked ->
                        val detail = liked.trackCount?.takeIf { it >= 0 }?.let { quantityLabel(R.plurals.song_count, it) }
                        Entry(WaveIcons.FavoriteBorder, word(R.string.q4_liked), detail.orEmpty()) { hub.playlist(liked) }
                        Rule()
                    }
                    Entry(Icons.AutoMirrored.Outlined.QueueMusic, word(R.string.q4_mine), count(QqLibrarySection.MINE)) {
                        hub.library(QqLibrarySection.MINE)
                    }
                    Rule()
                    Entry(WaveIcons.LibraryMusic, word(R.string.q4_saved), count(QqLibrarySection.SAVED)) {
                        hub.library(QqLibrarySection.SAVED)
                    }
                }
            }, {
                Panel {
                    Entry(WaveIcons.Album, word(R.string.q4_albums), count(QqLibrarySection.ALBUMS)) {
                        hub.library(QqLibrarySection.ALBUMS)
                    }
                    Rule()
                    Entry(Icons.Outlined.Person, word(R.string.q4_artists), count(QqLibrarySection.ARTISTS)) {
                        hub.library(QqLibrarySection.ARTISTS)
                    }
                    Rule()
                    Entry(Icons.Outlined.Add, word(R.string.q4_create)) { hub.prompt = QqPrompt.Name(null) }
                }
            })
        }
        if (state.syncing) item("sync") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        else if (state.syncError || state.shelf.missing.isNotEmpty())
            item("retry") { QqRetry(R.string.qq_read_error, hub.vm::refresh) }
        if (directory.mine.isNotEmpty()) item("my-playlists") {
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SectionLabel(word(R.string.q4_mine)) }
                    WaveTextButton({ hub.library(QqLibrarySection.MINE) }) { Text(word(R.string.all_arrow)) }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(directory.mine.take(12), key = { it.id.value }) { list ->
                        val detail = list.trackCount?.let { quantityLabel(R.plurals.song_count, it) }
                        LibraryArt(list.row(detail.orEmpty()), false, Modifier.width(116.dp)) { hub.playlist(list) }
                    }
                }
            }
        }
    }
}

// A category is a normal hub destination. SlidePage owns the only transition, including predictive back.
@Composable internal fun QqLibrarySectionPage(state: QqScreen, section: QqLibrarySection,
                                              pad: PaddingValues, hub: QqHub) {
    val shelf = state.shelf
    val columns = (LocalPageWidth.current / 154).coerceIn(2, 6)
    val mine = remember(shelf.lists) { QqDirectory(shelf.lists).mine }
    val issue = section.missing(state)
    val showEmpty = !state.syncing && !issue
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.syncing) item("sync") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        else if (issue) item("retry") { QqRetry(R.string.qq_read_error, hub.vm::refresh) }
        when (section) {
            QqLibrarySection.MINE, QqLibrarySection.SAVED -> {
                val lists = if (section == QqLibrarySection.MINE) mine else shelf.saved
                if (section == QqLibrarySection.MINE) item("create") {
                    WaveTextButton({ hub.prompt = QqPrompt.Name(null) }) {
                        Icon(Icons.Outlined.Add, null)
                        Text(word(R.string.q4_create))
                    }
                }
                items(lists, key = { "list:" + it.id.value }) { list ->
                    val count = list.trackCount?.let { quantityLabel(R.plurals.song_count, it) }
                    CatalogLine(list.row(count ?: list.creatorName.orEmpty())) { hub.playlist(list) }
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
                            else LibraryArt(card.asRow(artist), artist, Modifier.weight(1f), qqArtKey(LocalCardPage.current, artist, card.id)) {
                                hub.open(if (artist) QqKind.ARTIST else QqKind.ALBUM, card)
                            }
                        }
                    }
                }
            }
        }
    }
}
