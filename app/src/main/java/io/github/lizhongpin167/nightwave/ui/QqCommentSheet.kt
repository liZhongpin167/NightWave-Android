package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.provider.qq.QqComments
import io.github.lizhongpin167.nightwave.provider.qq.QqDiscussion
import io.github.lizhongpin167.nightwave.provider.qq.QqGateway
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private data class CommentsState(
    val discussion: QqDiscussion = QqDiscussion(),
    val loading: Boolean = true,
    val failed: Boolean = false
)

/** Lives only as long as the manually opened sheet. Neither list is stored in the music database. */
@Composable internal fun QqCommentSheet(gateway: QqGateway, track: Track, close: () -> Unit) {
    val songId = track.metadataKey.substringBefore('|').toLongOrNull()?.takeIf { it > 0L }
    WaveSheet(close, queue = true, frost = true) {
        key(track.sourceId, track.id, songId) {
            var hot by remember { mutableStateOf(true) }
            val popular = remember { mutableStateOf(CommentsState()) }
            val latest = remember { mutableStateOf(CommentsState()) }
            val popularScroll = rememberLazyListState()
            val latestScroll = rememberLazyListState()
            val tab = if (hot) popular else latest
            val page = tab.value
            val colors = MaterialTheme.colorScheme
            val locale = language().res.configuration.locales[0]
            val dates = remember(locale) {
                DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).withZone(ZoneId.systemDefault())
            }
            LaunchedEffect(hot, page.loading) {
                if (!page.loading || songId == null) return@LaunchedEffect
                try {
                    val result = QqComments(gateway::call).load(songId, hot, page.discussion)
                    tab.value = CommentsState(result, loading = false)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    tab.value = page.copy(loading = false, failed = true)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(word(R.string.qq_comments), fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    Text(track.title, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = colors.onSurface.copy(alpha = .7f))
                }
                WaveIconButton(close) { Icon(WaveIcons.Down, word(R.string.close_action)) }
            }
            if (songId == null) {
                Text(word(R.string.qq_comments_unavailable), Modifier.padding(vertical = 16.dp))
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    WaveFilterChip(hot, { hot = true }, { Text(word(R.string.qq_comments_hot)) })
                    WaveFilterChip(!hot, { hot = false }, { Text(word(R.string.qq_comments_new)) })
                }
                LazyColumn(state = if (hot) popularScroll else latestScroll, modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = 20.dp)) {
                    items(page.discussion.comments, key = { it.id }) { comment ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(comment.nickname.ifBlank { word(R.string.qq_comments_listener) },
                                    Modifier.weight(1f).padding(end = 10.dp), color = colors.primary,
                                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                                if (comment.seconds > 0) Text(dates.format(Instant.ofEpochSecond(comment.seconds)),
                                    color = colors.onSurface.copy(alpha = .6f), fontSize = 12.sp)
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(comment.text, fontSize = 15.sp, lineHeight = 23.sp)
                        }
                        HorizontalDivider(color = colors.onSurface.copy(alpha = .1f))
                    }
                    item {
                        Column(Modifier.fillMaxWidth().padding(vertical = 18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            when {
                                page.loading -> CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
                                page.failed -> {
                                    Text(word(R.string.qq_comments_unavailable))
                                    WaveTextButton({ tab.value = page.copy(loading = true, failed = false) }) {
                                        Text(word(R.string.qq_retry))
                                    }
                                }
                                page.discussion.comments.isEmpty() -> Text(word(R.string.qq_comments_empty))
                                page.discussion.more -> WaveTextButton({ tab.value = page.copy(loading = true) }) {
                                    Text(word(R.string.more))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
