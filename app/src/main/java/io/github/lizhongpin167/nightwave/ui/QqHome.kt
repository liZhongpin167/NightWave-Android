package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import io.github.lizhongpin167.nightwave.orbit.Thumb
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.*
import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.orbit.LibraryArt
import io.github.lizhongpin167.nightwave.provider.qq.*
import io.github.lizhongpin167.nightwave.provider.SourceNote
import io.github.lizhongpin167.nightwave.orbit.SectionLabel
import coil.compose.AsyncImage
import androidx.compose.ui.res.painterResource

@Composable internal fun QqHome(state: QqScreen, tab: Int, root: LazyListState, pad: PaddingValues, hub: QqHub) {
    val shelf = state.shelf
    val columns = (LocalPageWidth.current / 208).coerceIn(2, 4)
    val width = LocalPageWidth.current
    val vm = hub.vm
    val directory = remember(shelf.lists) { QqDirectory(shelf.lists) }
    if (tab == 1) {
        QqLibraryShelf(state, directory, root, pad, hub)
        return
    }
    LazyColumn(Modifier.fillMaxSize(), root, pad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item("account") { Panel {
            Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                val fallback = painterResource(R.drawable.qq_wave)
                AsyncImage(model = shelf.avatar, contentDescription = null, placeholder = fallback,
                    error = fallback, fallback = fallback, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.size(44.dp).clip(CircleShape))
                Column(Modifier.weight(1f).padding(horizontal = 11.dp)) { QqBenefits(shelf, state.syncing) }
                if (state.syncing || state.writing) CircularProgressIndicator(Modifier.size(24.dp))
                else WaveIconButton(vm::refresh) { Icon(Icons.Outlined.Refresh, word(R.string.qq_refresh)) }
            }
        } }
        item("explore") { QqShortcuts(hub) }
        item("mine") { SectionLabel(word(R.string.q4_library)) }
        val pinned = (listOfNotNull(directory.liked) + directory.mine + shelf.saved).distinctBy { it.id }.take(columns * 2)
        if (pinned.isEmpty() && !state.syncing && !state.syncError)
            item("empty") { SourceNote(word(R.string.qq_empty)) }
        if (pinned.isNotEmpty()) item("pinned") {
            // Only the bounded home shelf is grouped. Library and radio stay lazy.
            val split = width >= 600 && pinned.size > 2
            val perGroup = if (split) (pinned.size + 1) / 2 else pinned.size
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pinned.chunked(perGroup).forEach { group ->
                    Column(Modifier.weight(1f)) {
                        GlassGroup(22.dp, MaterialTheme.colorScheme.surface, PaddingValues(vertical = 3.dp)) {
                            group.forEachIndexed { index, list ->
                                if (index > 0) HorizontalDivider(Modifier.padding(start = 69.dp), .5.dp,
                                    LocalContentColor.current.copy(alpha = .12f))
                                PinnedRow(list) { hub.playlist(list) }
                            }
                        }
                    }
                }
            }
        }
        if (shelf.albums.isNotEmpty()) item("saved-albums") {
            Column {
                SectionLabel(word(R.string.q4_albums))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(shelf.albums.take(10), key = { it.id }) { album ->
                        LibraryArt(album.asRow(), false, Modifier.width(126.dp), qqArtKey(LocalCardPage.current, false, album.id)) { hub.open(QqKind.ALBUM, album) }
                    }
                }
            }
        }
        if (state.syncError) item { QqRetry(R.string.qq_read_error, vm::refresh) }
    }
}

@Composable private fun PinnedRow(list: MusicPlaylistSummary, open: () -> Unit) {
    val liked = list.dirId == 201
    Row(Modifier.fillMaxWidth().waveClick(onClick = open).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (liked) Box(Modifier.size(43.dp).background(
            Brush.linearGradient(listOf(Color(0xff6658bd), Color(0xffa4b7fa))), waveShape(11.dp)),
            contentAlignment = Alignment.Center) {
            Icon(WaveIcons.Favorite, null, Modifier.size(22.dp), tint = Color.White)
        } else Thumb(list.artworkUrl, 43.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(if (liked) word(R.string.q4_liked) else list.title, fontSize = 15.sp,
                fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val detail = list.trackCount?.let { quantityLabel(R.plurals.song_count, it) } ?: list.creatorName
            if (!detail.isNullOrBlank()) Text(detail, fontSize = 12.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, color = LocalContentColor.current.copy(alpha = .66f))
        }
        Icon(Icons.Outlined.ChevronRight, null, Modifier.size(18.dp),
            tint = LocalContentColor.current.copy(alpha = .48f))
    }
}
