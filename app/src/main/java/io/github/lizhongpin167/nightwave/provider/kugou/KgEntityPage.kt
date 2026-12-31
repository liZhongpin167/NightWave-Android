package io.github.lizhongpin167.nightwave.provider.kugou

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicone.source.sdk.*
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.orbit.AlbumHero
import io.github.lizhongpin167.nightwave.orbit.LibraryArt
import io.github.lizhongpin167.nightwave.orbit.Row as CardRow
import io.github.lizhongpin167.nightwave.orbit.SectionLabel
import io.github.lizhongpin167.nightwave.ui.*
import io.github.lizhongpin167.nightwave.ui.Text

internal fun kgDescription(value: String?, name: String): String =
    value.orEmpty().replace(Regex("(?i)<br\\s*/?>|</?p>"), " ")
        .replace("&nbsp;", " ").replace("&amp;", "&")
        .replace(Regex("[\\s\\u00a0]+"), " ").trim()
        .takeUnless { it.equals(name.trim(), true) || it.equals("null", true) || it == "暂无简介" }.orEmpty()

@Composable private fun KgDescription(page: KgExplorerPage, name: String) {
    val bio = remember(page.profile, name) { kgDescription(page.profile?.description, name) }
    if (bio.isEmpty()) return
    val motion = LocalNightMotion.current
    Text(bio, Modifier.fillMaxWidth().waveClick { page.expandedBio = !page.expandedBio }
        .animateContentSize(motion.transition(230)).padding(vertical = 9.dp),
        fontSize = 13.sp, lineHeight = 19.sp, color = LocalContentColor.current.copy(alpha = .76f),
        maxLines = if (page.expandedBio) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
}

private fun SourceEntity.card() = CardRow(reference.name, description,
    "kg:" + reference.kind + ":" + reference.id, kgCover(artwork.url))

@Composable private fun KgReleases(page: KgExplorerPage, artist: SourceEntityRef, explorer: KgExplorer) {
    val albums = page.albums ?: return
    if (albums.links.isEmpty() && !albums.loading && !albums.failed) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { SectionLabel(word(R.string.albums)) }
        if (albums.failed) WaveTextButton(albums::next) { Text(word(R.string.kg_retry)) }
        else WaveTextButton({ explorer.open(KgTarget.Albums(artist)) }) { Text(word(R.string.qq_disc_see_all)) }
    }
    if (albums.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    LazyRow(state = page.releases, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(albums.links.take(10), key = { it.reference.id }) { entity ->
            val row = entity.card()
            val origin = page.route + ":release:" + entity.reference.id
            LibraryArt(row, false, Modifier.width(126.dp), origin) {
                explorer.open(KgTarget.Detail(entity.reference), row.image.orEmpty(), origin)
            }
        }
    }
}

@Composable private fun KgAlbumCredits(page: KgExplorerPage, explorer: KgExplorer) {
    val songs = page.songs
    val credits = remember(songs) {
        songs.flatMap { it.artists }.filter { it.kind == "artist" && it.kgId() != null && it.name.isNotBlank() }
            .distinctBy { it.kgId() }
    }
    if (credits.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState())) {
        credits.forEach { ref ->
            WaveTextButton({ explorer.open(KgTarget.Detail(ref)) }) { Text(ref.name + "  ›") }
        }
    } else {
        val first = songs.firstOrNull { it.artistsText.isNotBlank() }
        if (first != null) WaveTextButton({ explorer.artist(first) }) { Text(first.artistsText + "  ›") }
    }
    if (songs.isNotEmpty() && !page.more) Text(quantityLabel(R.plurals.song_count, songs.size), fontSize = 14.sp)
}

@Composable internal fun KgEntityPage(page: KgExplorerPage, explorer: KgExplorer, owner: String,
                                     active: Boolean, play: KgPlay) {
    val releases = page.albums
    LaunchedEffect(page, owner, active) { if (active) page.loadProfile(explorer.playback, owner) }
    LaunchedEffect(page, owner, active, page.requested) { if (active) page.load(explorer.playback, owner) }
    LaunchedEffect(releases, owner, active, releases?.requested) {
        if (active && releases != null) releases.load(explorer.playback, owner)
    }
    val songs = page.songs
    val playable = remember(songs) { songs.filter { it.access.playable } }
    val detail = (page.target as? KgTarget.Detail)?.ref
    val playlist = (page.target as? KgTarget.Playlist)?.item
    val artist = detail?.kind == "artist"
    val title = page.profile?.reference?.name.orEmpty().ifBlank { detail?.name ?: playlist?.title.orEmpty() }
    val image = kgCover(page.profile?.artwork?.url).ifBlank { page.art }.ifBlank {
        if (artist) "" else songs.firstOrNull()?.coverUrl.orEmpty()
    }
    val tablet = LocalTablet.current
    val cols = detailColumns(LocalPageWidth.current, tablet, androidx.compose.ui.platform.LocalDensity.current.fontScale)
    val inset = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
    val buttons: @Composable () -> Unit = {
        if (playable.isNotEmpty()) CollectionButtons(
            play = { if (active) play(playable, 0) },
            shuffle = { if (active) play(playable.shuffled(), 0) },
            modifier = Modifier.padding(vertical = 10.dp), more = page.more)
    }
    LazyColumn(Modifier.fillMaxSize().readingPane(tablet), state = page.scroll,
        contentPadding = PaddingValues(bottom = LocalLibraryBottomPadding.current + 24.dp)) {
        if (detail?.kind == "artist") {
            item("artist-summary") {
                val portrait: @Composable () -> Unit = { ArtistHero(title, image, page.origin) }
                val info: @Composable () -> Unit = {
                    KgDescription(page, title)
                    buttons()
                    KgReleases(page, detail, explorer)
                }
                if (tablet) TabletArtistSummary(portrait, info)
                else Column { portrait(); Column(inset) { info() } }
            }
            if (songs.isNotEmpty()) item("top") { Box(inset) { SectionLabel(word(R.string.qq_disc_popular)) } }
        } else if (detail != null || playlist != null) {
            item("album-summary") {
                Column(inset.padding(top = 8.dp)) {
                    AlbumHero(title, image, page.origin)
                    if (detail != null) {
                        KgAlbumCredits(page, explorer)
                        KgDescription(page, title)
                    } else if (!playlist?.subtitle.isNullOrBlank()) Text(playlist?.subtitle.orEmpty(), fontSize = 14.sp)
                    buttons()
                }
            }
        } else if (playable.isNotEmpty()) item("actions") { Box(inset) { buttons() } }
        items((page.links.size + cols - 1) / cols) { line ->
            Row(inset.padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                repeat(cols) { col ->
                    val entity = page.links.getOrNull(line * cols + col)
                    if (entity == null) Spacer(Modifier.weight(1f))
                    else {
                        val ref = entity.reference
                        val row = entity.card()
                        val origin = page.route + ":card:" + ref.id
                        LibraryArt(row, ref.kind == "artist", Modifier.weight(1f), origin) {
                            if (active && ref.kgId() != null) explorer.open(KgTarget.Detail(ref), row.image.orEmpty(), origin)
                        }
                    }
                }
            }
        }
        itemsIndexed(songs) { index, song ->
            SongCell(index, songs.size, modifier = inset, groupMiuix = true) {
                KgSong(song) { if (active) play(songs, index) }
            }
        }
        if (page.loading) item { LinearProgressIndicator(inset) }
        else {
            if (page.failed || (page.links.isEmpty() && songs.isEmpty())) item {
                Text(word(if (page.failed) R.string.kg_failed else R.string.kg_no_items), inset.padding(vertical = 12.dp))
            }
            if (page.failed || page.more) item {
                WaveTextButton(page::next, inset, enabled = active) {
                    Text(word(when {
                        page.failed -> R.string.kg_retry
                        page.target == KgTarget.Radio -> R.string.qq_disc_next
                        else -> R.string.more
                    }))
                }
            }
        }
    }
}
