package io.github.lizhongpin167.nightwave.unified

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.sync.Platform
import io.github.lizhongpin167.nightwave.ui.*

@Composable internal fun pagePlatform(platform: Platform) = when (platform) {
    Platform.QQ -> word(R.string.sync_qq)
    Platform.KUGOU -> word(R.string.kg_title)
    Platform.SPOTIFY -> "Spotify"
    Platform.LOCAL -> word(R.string.sync_local)
}

// Length prefix handles provider IDs containing ':' without conflating accounts.
internal val UnifiedTrack.unifiedRowId get() = "${platform.name}:${owner.length}:$owner:$key"

@Composable internal fun UnifiedPageSong(
    group: UnifiedGroup, queue: UnifiedQueue, play: (UnifiedTrack?) -> Unit
) {
    val id = group.sources.first().unifiedRowId
    var menu by remember(id) { mutableStateOf(false) }
    val preferred = queue.preferred
    val choices = remember(group, preferred) { group.ranked(preferred) }
    val activeTrack = queue.current?.takeIf { current ->
        choices.any { it.platform == current.platform && it.owner == current.owner && it.key == current.key }
    }
    val active = activeTrack != null
    val primary = activeTrack ?: choices.firstOrNull() ?: return
    val art = primary.cover.ifBlank { choices.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty() }
    val shape = RoundedCornerShape(18.dp)
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val nextMessage = word(R.string.queue_added)
    val lastMessage = word(R.string.unified13_added)
    fun add(next: Boolean) {
        menu = false
        queue.add(group, next = next)
        Toast.makeText(context, if (next) nextMessage else lastMessage, Toast.LENGTH_SHORT).show()
    }

    QueueSwipe(enabled = true, remove = null, next = { add(true) }, leftNextId = id) {
        Row(Modifier.fillMaxWidth().clip(shape)
            .background(when {
                active -> Accent.copy(alpha = .11f)
                LocalMiuix.current -> scheme.surface
                else -> Color.Transparent
            }).waveClick { play(null) }.padding(horizontal = 5.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            SurfaceContent {
                val frame = Modifier.size(52.dp).clip(RoundedCornerShape(12.dp))
                if (art.isBlank()) {
                    Box(frame.background(Accent.copy(alpha = .1f)), contentAlignment = Alignment.Center) {
                        Icon(WaveIcons.Album, null, tint = Accent)
                    }
                } else Cover(art, frame)
                Column(Modifier.weight(1f).padding(horizontal = 11.dp)) {
                    Text(primary.song.title, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                        color = if (active) Accent else LocalContentColor.current,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(primary.song.artists.ifBlank { primary.song.album }, fontSize = 13.sp,
                        color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val platforms = (listOf(primary) + choices).map { pagePlatform(it.platform) }.distinct()
                    Text(platforms.joinToString(" · "), fontSize = 11.sp, color = Accent,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (active) PlayingMark(queue.playing, Accent)
                Box {
                    WaveIconButton({ menu = true }, quiet = true) {
                        Icon(Icons.Default.MoreVert, word(R.string.unified13_actions))
                    }
                    WaveMenu(menu, { menu = false }, songActions = true) {
                        MenuChoice({ Text(word(R.string.queue_play_next)) }, { add(true) },
                            icon = WaveIcons.SkipNext)
                        MenuChoice({ Text(word(R.string.unified13_enqueue)) }, { add(false) },
                            icon = WaveIcons.Queue)
                        Text(word(R.string.unified13_once), Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            color = scheme.onSurfaceVariant, fontSize = 12.sp)
                        for (source in choices) {
                            MenuChoice({
                                val timing = if (source.song.ms > 0) " · " + clock(source.song.ms) else ""
                                val preview = if (source.kg?.access?.trialAvailable == true)
                                    " · " + word(R.string.unified13_preview) else ""
                                Text(pagePlatform(source.platform) + timing + preview)
                            }, {
                                menu = false
                                play(source)
                            }, icon = WaveIcons.PlayArrow)
                        }
                    }
                }
            }
        }
    }
}
