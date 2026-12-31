package io.github.lizhongpin167.nightwave.unified

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.ui.*

@Composable
private fun queueSource(track: UnifiedTrack?) = track?.let { pagePlatform(it.platform) }.orEmpty()

@Composable
internal fun UnifiedQueueBar(queue: UnifiedQueue, modifier: Modifier = Modifier) {
    val order = queue.order
    if (order.rows.isEmpty()) return
    var opened by rememberSaveable { mutableStateOf(false) }
    val row = order.selected ?: order.rows.first()
    val track = queue.current ?: row.label(queue.preferred)
    val colors = MaterialTheme.colorScheme
    val title = word(R.string.queue13_title)
    Column(modifier.fillMaxWidth().padding(vertical = 6.dp)
        .clip(RoundedCornerShape(20.dp)).background(colors.surfaceVariant.copy(alpha = .74f))) {
        if (queue.problem != 0) {
            Text(word(queue.problem), Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp),
                fontSize = 13.sp, color = colors.error)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 5.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                .waveClick(title) { opened = true }.padding(4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (LocalConfiguration.current.screenWidthDp >= 384) {
                    Cover(track?.cover.orEmpty(), Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)))
                }
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text(track?.song?.title ?: title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
                    val label = if (queue.preview) word(R.string.kg_playing_preview) + " · " else ""
                    Text(label + queueSource(track) + " · " + track?.song?.artists.orEmpty(),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontSize = 12.sp, color = colors.onSurfaceVariant)
                }
            }
            WaveIconButton(queue::previous, quiet = true) {
                Icon(WaveIcons.SkipPrevious, word(R.string.nw_media_previous))
            }
            val pause = queue.playing || queue.loading
            WaveIconButton(queue::toggle, quiet = true) {
                Icon(if (pause) WaveIcons.Pause else WaveIcons.PlayArrow,
                    word(when {
                        queue.loading && queue.current == null -> R.string.queue13_cancel
                        pause -> R.string.nw_media_pause
                        else -> R.string.nw_media_play
                    }))
            }
            WaveIconButton(queue::next, quiet = true) {
                Icon(WaveIcons.SkipNext, word(R.string.nw_media_next))
            }
            WaveIconButton({ opened = true }, quiet = true) {
                Icon(WaveIcons.Queue, title)
            }
        }
        val line = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(3.dp)
        if (queue.loading) LinearProgressIndicator(line)
        else LinearProgressIndicator(progress = { queue.fraction }, modifier = line)
    }
    if (opened) UnifiedQueueSheet(queue) { opened = false }
}

@Composable
internal fun UnifiedQueueSheet(queue: UnifiedQueue, close: () -> Unit) {
    val order = queue.order
    val title = word(R.string.queue13_title)
    val colors = MaterialTheme.colorScheme
    if (order.rows.isEmpty()) {
        LaunchedEffect(queue) { close() }
        return
    }
    QueueSheet(close = close) { dismiss ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(quantityLabel(R.plurals.song_count, order.rows.size), fontSize = 12.sp,
                    color = colors.onSurfaceVariant)
            }
            WaveTextButton({ queue.clear(); close() }) {
                Text(word(R.string.queue13_stop), fontSize = 13.sp)
            }
            WaveIconButton({ dismiss { close() } }, quiet = true) {
                Icon(WaveIcons.Down, word(R.string.queue13_close))
            }
        }
        Text(word(R.string.queue13_hint), Modifier.padding(10.dp), fontSize = 13.sp,
            color = colors.onSurfaceVariant)
        val scroll = rememberQueueScroll(QueueCursor(order.rows.size, order.index),
            playingId = order.selected?.id?.toString())
        LazyColumn(state = scroll, contentPadding = PaddingValues(bottom = 20.dp)) {
            itemsIndexed(order.rows, key = { _, slot -> slot.id }) { index, slot ->
                val selected = slot === order.selected
                val item = (if (selected) queue.current else null) ?: slot.label(queue.preferred)
                val tint = if (selected) colors.primary else colors.onSurface
                QueueSwipe(index > order.index,
                    remove = { queue.edit(slot, remove = true) },
                    next = { queue.edit(slot, remove = false) }, reverse = true) {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(if (selected) colors.primary.copy(alpha = .10f) else Color.Transparent)
                        .waveClick { queue.jump(slot) }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Cover(item?.cover.orEmpty(), Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)))
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Text(item?.song?.title.orEmpty(), color = tint, fontSize = 15.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val trial = if (selected && queue.preview) word(R.string.kg_playing_preview) + " · " else ""
                            Text(trial + queueSource(item) + " · " + item?.song?.artists.orEmpty(),
                                color = tint.copy(alpha = .72f), fontSize = 12.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (selected) PlayingMark(queue.playing, tint)
                    }
                }
            }
        }
    }
}
