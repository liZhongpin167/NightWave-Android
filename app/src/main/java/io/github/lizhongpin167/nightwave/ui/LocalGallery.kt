package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Playlist
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.orbit.coverTravel

@Composable internal fun LocalDirectoryEntry(
    modifier: Modifier, icon: ImageVector, route: String, count: Int, open: (String) -> Unit
) {
    val shape = waveShape(16.dp)
    Row(modifier.heightIn(min = 60.dp).clip(shape).glassPanel(shape, MaterialTheme.colorScheme.surface)
        .waveClick { open(route) }.padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp), tint = Accent)
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(displayLabel(route), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(count.toString(), fontSize = 12.sp, lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = .68f))
        }
    }
}

@Composable internal fun LocalShortcuts(
    songs: List<Track>, lists: List<Playlist>, space: Dp, fontScale: Float, open: (String) -> Unit
) {
    val byId = remember(songs) { songs.associateBy(Track::id) }
    GalleryStrip(lists, space, fontScale, { it.id }) { list ->
        LocalPlaylistShortcut(list, byId, open)
    }
}

@Composable internal fun LocalPlaylistShortcut(list: Playlist, byId: Map<String, Track>, open: (String) -> Unit) {
    val cover = remember(list.trackIds, byId) { localPlaylistCover(list.localSongOrder(), byId) }
    GalleryShortcut(list.name, Modifier.fillMaxWidth(), artwork = { art ->
        if (cover.isNotBlank()) Cover(cover, art.coverTravel("playlist:" + list.id)) else RecordSleeve(art)
    }) { open("list:" + list.id) }
}
// Keep the same favorite sleeve on Home and in the library, even if the first track lacks art.
internal fun localFavoriteArt(songs: List<Track>): Track? =
    songs.asSequence().filter { it.favorite && it.cover.isNotBlank() }
        .minByOrNull { it.title.lowercase() }

/** Both inputs have already been narrowed by the active local/server filter. */
@Composable internal fun LocalGallery(
    songs: List<Track>, lists: List<Playlist>, likedCount: Int, open: (String) -> Unit
) {
    val byId = remember(songs, lists.isEmpty()) {
        if (lists.isEmpty()) emptyMap() else songs.associateBy(Track::id)
    }
    val offset = if (likedCount > 0) 1 else 0
    GalleryShelf(lists.size + offset, { i ->
        if (i < offset) "favorites" else "playlist:" + lists[i - offset].id
    }) { i ->
        if (i < offset) {
            val cover = remember(songs) { localFavoriteArt(songs)?.cover.orEmpty() }
            GalleryCover(word(R.string.q4_liked), quantityLabel(R.plurals.song_count, likedCount), true,
                artwork = { if (cover.isNotBlank()) Cover(cover, it) else RecordSleeve(it) },
                open = { open("我的收藏") })
        } else {
            // Use the detail page's insertion order and count only tracks available in this scope.
            val list = lists[i - offset]
            val order = remember(list.trackIds) { list.localSongOrder() }
            val count = remember(order, byId) { order.keys.count(byId::containsKey) }
            val cover = remember(order, byId) { localPlaylistCover(order, byId) }
            GalleryCover(list.name, quantityLabel(R.plurals.song_count, count), false,
                artwork = { if (cover.isNotBlank()) Cover(cover, it.coverTravel("playlist:" + list.id)) else RecordSleeve(it) },
                open = { open("list:" + list.id) })
        }
    }
}
