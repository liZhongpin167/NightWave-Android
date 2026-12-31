package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.ListeningCoverRow
import io.github.lizhongpin167.nightwave.data.trackId
import io.github.lizhongpin167.nightwave.orbit.Vault
import io.github.lizhongpin167.nightwave.playback.ListeningDay
import io.github.lizhongpin167.nightwave.playback.ListeningSong
import io.github.lizhongpin167.nightwave.playback.TodayListening
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun listeningClock(ms: Long, underSecond: String): String {
    if (ms in 1L..999L) return underSecond
    val seconds = ms.coerceAtLeast(0L) / 1_000
    val minutes = seconds / 60
    val tail = (seconds % 60).toString().padStart(2, '0')
    if (minutes < 60) return "$minutes:$tail"
    val middle = (minutes % 60).toString().padStart(2, '0')
    return "${minutes / 60}:$middle:$tail"
}

internal fun stackListeningRows(innerWidth: Dp, fontScale: Float) =
    innerWidth < 272.dp * fontScale.coerceAtLeast(1f)

@Composable internal fun TodayListeningEntry() {
    val today = TodayListening.get(LocalContext.current).today.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(false) }
    TodayListeningRow(today.value.songCount) { open = true }
    if (open) {
        SettingsSheet(close = { open = false }, reading = true) { finish ->
            TodayListeningContent(today.value, listeningArtwork(today.value)) { finish {} }
        }
    }
}

@Composable internal fun TodayListeningRow(count: Int, open: () -> Unit) {
    Entry(Icons.Outlined.BarChart, word(R.string.listening_today), quantityLabel(R.plurals.song_count, count), open)
}

internal fun matchingListeningCovers(
    keys: Set<String>, rows: List<ListeningCoverRow>, owns: (String) -> Boolean
): Map<String, String> = buildMap {
    for (row in rows) {
        if (row.cover.isBlank() || !owns(row.sourceId)) continue
        val key = trackId(row.sourceId, row.id)
        if (key in keys) put(key, row.cover)
    }
}

// Look up the sheet as a batch, never once per visible row or on every clock tick.
@Composable private fun listeningArtwork(day: ListeningDay): Map<String, String> {
    if (day.songs.isEmpty()) return emptyMap()
    val app = LocalContext.current.applicationContext as NightWaveApp
    val latest = day.songs.first()
    return key(day.date) {
        val covers by produceState<Map<String, String>>(emptyMap(), day.songCount, latest.key, latest.spotifyArt) {
            value = try {
                withContext(Dispatchers.IO) {
                    val songs = day.songs.filterNot { it.sourceId == "spotify" || it.sourceId == "kugou" }
                    val keys = songs.mapTo(hashSetOf(), ListeningSong::key)
                    val titles = songs.map(ListeningSong::title).distinct()
                    buildMap {
                        for (batch in titles.chunked(400)) {
                            val rows = app.repository.dao.listeningCovers(batch)
                            putAll(matchingListeningCovers(keys, rows) { source ->
                                when {
                                    source.startsWith("qqmusic:") -> app.qqMusic.owns(source)
                                    source.startsWith("js:") -> app.cloud.enabled(source) != null
                                    else -> true
                                }
                            })
                        }
                        if (day.songs.any { it.spotifyArt != null }) {
                            val owner = Vault(app).portraitOwner
                            for (song in day.songs) {
                                val art = song.spotifyArt ?: continue
                                if (owner.isNotBlank() && art.owner == owner) put(song.key, art.image)
                            }
                        }
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                emptyMap()
            }
        }
        covers
    }
}

@Composable internal fun TodayListeningContent(
    day: ListeningDay, covers: Map<String, String> = emptyMap(), close: () -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(max = 740.dp)) {
        val inset = if (maxWidth >= 500.dp) 30.dp else 20.dp
        val stacked = stackListeningRows(maxWidth - inset * 2, LocalDensity.current.fontScale)
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(start = inset, end = inset - 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(word(R.string.listening_today), Modifier.weight(1f).semantics { heading() },
                    fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)
                WaveIconButton(close) { Icon(WaveIcons.Down, word(R.string.close_action)) }
            }
            // New days start at the top. Within a day the ledger already puts the latest
            // song first; keep the visible song anchored when another one starts.
            key(day.date) {
                LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false),
                    contentPadding = PaddingValues(start = inset, end = inset, top = 8.dp, bottom = 26.dp)) {
                    item(key = "summary") { ListeningSummary(day.songCount, day.totalMs, stacked) }
                    if (day.songs.isEmpty()) {
                        item(key = "empty") { ListeningEmpty() }
                    } else {
                        item(key = "recent") {
                            Text(word(R.string.recents),
                                Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 4.dp).semantics { heading() },
                                fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        }
                        items(day.songs, key = ListeningSong::key) { song ->
                            ListeningRow(song, covers[song.key].orEmpty(), stacked)
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun ListeningSummary(count: Int, totalMs: Long, stacked: Boolean) {
    val accent = Accent
    val ink = MaterialTheme.colorScheme.onSurface
    val time = listeningClock(totalMs, word(R.string.listening_under_second))
    val songs = quantityLabel(R.plurals.song_count, count)
    Column(Modifier.fillMaxWidth().background(
        Brush.linearGradient(listOf(accent.copy(alpha = .18f), accent.copy(alpha = .055f))), waveShape(22.dp)
    ).padding(horizontal = 18.dp, vertical = 14.dp)) {
        Text(word(R.string.listening_total), color = ink.copy(alpha = .72f), fontSize = 13.sp)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(time, Modifier.weight(1f), fontSize = if (stacked) 24.sp else 32.sp,
                lineHeight = 40.sp, fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"))
            if (!stacked) Text(songs, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        }
        if (stacked) Text(songs, fontWeight = FontWeight.SemiBold)
    }
}

@Composable private fun ListeningEmpty() {
    Column(Modifier.fillMaxWidth().padding(top = 28.dp, bottom = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Outlined.Headphones, null, Modifier.size(36.dp), tint = Accent)
        Text(word(R.string.listening_empty), Modifier.padding(top = 10.dp), fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center)
        Text(word(R.string.listening_empty_hint), Modifier.padding(top = 4.dp), fontSize = 13.sp,
            lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .7f),
            textAlign = TextAlign.Center)
    }
}

// A KuGou queue is never inserted into Room. Resolve a missing album image only
// for visible songs. The player's cover lookup coalesces with its in-memory album cache.
@Composable private fun kgListeningCover(song: ListeningSong): String {
    val hint = song.kugouArt ?: return ""
    val app = LocalContext.current.applicationContext as? NightWaveApp ?: return ""
    val player = app.kugou
    val recent by player.played.collectAsStateWithLifecycle()
    val active = recent.firstOrNull()?.track?.identity?.accountId
    return key(song.key, hint, active) {
        val image by produceState("") {
            value = try {
                withContext(Dispatchers.IO) {
                    val owner = player.owner()
                    if (!hint.belongsTo(song.key, owner)) return@withContext ""
                    val url = hint.image.ifBlank {
                        if (hint.album.isBlank()) "" else player.cover(hint.album)
                    }
                    if (owner == player.owner()) url else ""
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                ""
            }
        }
        image
    }
}

@Composable private fun ListeningRow(song: ListeningSong, cover: String, stacked: Boolean) {
    val title = if (song.title.isBlank() || song.title == "未命名歌曲") word(R.string.listening_untitled) else song.title
    val artist = if (song.artist.isBlank() || song.artist == "未知歌手") word(R.string.listening_unknown_artist) else song.artist
    val source = when (song.sourceId) {
        "local" -> word(R.string.device)
        "qqmusic" -> word(R.string.qq_title)
        "kugou" -> word(R.string.listening_kugou)
        "spotify" -> "Spotify"
        "apple" -> "Apple Music"
        "js" -> word(R.string.music_plugin)
        else -> word(R.string.listening_server)
    }
    val time = listeningClock(song.listenedMs, word(R.string.listening_under_second))
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val image = if (song.sourceId == "kugou") kgListeningCover(song) else cover
        Cover(image, Modifier.size(44.dp).clip(artworkShape()), error = painterResource(R.drawable.nw_disc))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("$artist · $source", fontSize = 13.sp, lineHeight = 19.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = .68f),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (stacked) ListeningTime(time)
        }
        if (!stacked) ListeningTime(time)
    }
}

@Composable private fun ListeningTime(time: String) {
    Text(time, fontWeight = FontWeight.Medium, fontSize = 14.sp,
        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"))
}
