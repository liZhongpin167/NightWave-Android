package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Source
import io.github.lizhongpin167.nightwave.data.SourceKind
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.orbit.coverTravel

// Device files already work offline. A mixed-source collection should not enqueue
// local files or overwrite the NAS download result with "already on this phone".
internal fun localCollectionDownloads(tracks: List<Track>, sources: List<Source>): List<Track> {
    val remote = sources.filter { source ->
        SourceKind.entries.any { it != SourceKind.LOCAL && it.name == source.kind }
    }.mapTo(HashSet(), Source::id)
    return if (remote.isEmpty()) emptyList() else tracks.filter { it.sourceId in remote }
}

/** Part of the song list, not a fixed panel. Short windows can scroll the whole header away. */
@Composable internal fun LocalCollectionHeader(
    title: String, subtitle: String, cover: String, artworkKey: String?, host: TabArtPage?,
    enabled: Boolean, play: () -> Unit, download: (() -> Unit)?
) {
    CollectionStage(artwork = { side ->
        // A direct Home card lives in the outer ArtworkPage rather than the directory.
        CompositionLocalProvider(LocalTabArtwork provides host) {
            val artist = artworkKey == null
            val frame = Modifier.size(side).coverTravel(artworkKey,
                shape = if (artist) CircleShape else artworkShape())
            if (artworkKey?.startsWith("playlist:") == true && cover.isNotBlank()) {
                ImmersivePlaylistCover(cover = cover, modifier = frame)
            } else Box(frame.testTag("local-collection-cover"), contentAlignment = Alignment.Center) {
                Cover(cover, Modifier.fillMaxSize())
                if (cover.isBlank()) {
                    Icon(if (artist) Icons.Default.Person else Icons.Default.Album, null,
                        Modifier.size(side * .38f), tint = androidx.compose.ui.graphics.Color.White.copy(alpha = .54f))
                }
            }
        }
    }) { split, space ->
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val align = if (split) TextAlign.Start else TextAlign.Center
        Column(Modifier.fillMaxWidth(), horizontalAlignment = if (split) Alignment.Start else Alignment.CenterHorizontally) {
            Column(Modifier.fillMaxWidth().playlistArrival(host, 0)) {
                Text(title, Modifier.fillMaxWidth(), fontSize = if (split) 27.sp else 23.sp,
                    lineHeight = if (split) 34.sp else 29.sp, fontWeight = FontWeight.Bold,
                    textAlign = align, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotBlank()) Text(subtitle, Modifier.fillMaxWidth().padding(top = 5.dp),
                    fontSize = 14.sp, lineHeight = 19.sp, textAlign = align,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = .7f),
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(16.dp))
            Box(Modifier.widthIn(max = 446.dp).fillMaxWidth().playlistArrival(host, 1)) {
                val primary: @Composable (Modifier) -> Unit = { button ->
                    NightButton(play, button.heightIn(min = 48.dp), enabled = enabled,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)) {
                        if (LocalMiuix.current) {
                            Icon(Icons.Default.PlayArrow, null, Modifier.size(22.dp))
                            Spacer(Modifier.width(5.dp))
                        }
                        Text(word(R.string.s_play_all), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                val secondary: @Composable (Modifier) -> Unit = { button ->
                    if (download != null) NightButton(download, button.heightIn(min = 48.dp), tonal = true,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)) {
                        Icon(Icons.Default.Download, null, Modifier.size(19.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(word(R.string.download_all), fontSize = 14.sp)
                    }
                }
                if (download == null) primary(Modifier.fillMaxWidth())
                else if (minOf(space, 446.dp).value < 288 * scale) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        primary(Modifier.fillMaxWidth())
                        secondary(Modifier.fillMaxWidth())
                    }
                } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    primary(Modifier.weight(.46f))
                    secondary(Modifier.weight(.54f))
                }
            }
        }
    }
}
