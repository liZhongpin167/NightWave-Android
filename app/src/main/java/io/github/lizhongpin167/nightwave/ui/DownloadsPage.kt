@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.R
import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.repeatOnLifecycle
import io.github.lizhongpin167.nightwave.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Composable internal fun DownloadsPage(
    downloads: List<Download>, tracks: List<Track>, model: PlayerModel,
    showTasks: Boolean, closeTasks: () -> Unit,
    reportTasks: (Boolean) -> Unit, notification: () -> Unit
) {
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val offline by produceState<List<Track>?>(null, tracks, lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            value = withContext(Dispatchers.IO) {
                tracks.filter { io.github.lizhongpin167.nightwave.data.MusicFiles.readable(model.app,it.downloadPath) }
            }
        }
    }
    val list = offline.orEmpty()
    val offlineIds = remember(list) { list.map(Track::id).toSet() }
    val tasks = remember(downloads, offlineIds, offline != null) {
        downloads.filter { it.state != "complete" || (offline != null && it.trackId !in offlineIds) }
    }
    LaunchedEffect(tasks.isNotEmpty()) { reportTasks(tasks.isNotEmpty()) }
    val byId = remember(tracks) { tracks.associateBy(Track::id) }
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(
        start = 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp + LocalLibraryBottomPadding.current
    ), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (offline == null) item { Text(displayLabel("正在读取已下载歌曲")) }
        else if (list.isEmpty()) item { Text(displayLabel("暂无已下载歌曲，可在曲库的歌曲菜单中下载。")) }
        items(list, key = Track::id) { track ->
            TrackRow(track, model, play = { model.play(track, list) }, offline = true)
        }
    }
    if (showTasks) WaveSheet(close = closeTasks) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 560.dp),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text(word(R.string.tasks), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                if (Build.VERSION.SDK_INT >= 33) WaveTextButton(onClick = notification) { Text(displayLabel("允许下载通知")) }
            }
            if (tasks.isEmpty()) item { Text(displayLabel("暂无下载任务")) }
            items(tasks, key = Download::trackId) { task ->
                val track = byId[task.trackId]
                val status = when (task.state) {
                    "queued" -> "等待网络"
                    "running" -> "下载中"
                    "paused" -> "已暂停"
                    "failed" -> "下载失败"
                    "complete" -> "离线文件缺失"
                    else -> task.state
                }
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Glass).padding(12.dp)) {
                    Text(track?.title ?: displayLabel("已移除的曲目"), fontWeight = FontWeight.Medium)
                    Text(displayLabel(status), fontSize = 12.sp, color = MaterialTheme.colorScheme.onBackground.copy(alpha = .72f))
                    if (task.state != "complete" && task.total > 0) {
                        LinearProgressIndicator(progress = { (task.bytes.toFloat() / task.total).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    }
                    Row {
                        if (task.state == "running" || task.state == "queued") {
                            WaveTextButton(onClick = { model.pauseDownload(task.trackId) }) { Text(displayLabel("暂停")) }
                        } else if (track != null) {
                            WaveTextButton(onClick = { model.download(track) }) { Text(displayLabel("重试 / 继续")) }
                        }
                        val spoken=displayLabel("取消下载")+" "+(track?.title ?: displayLabel("已移除的曲目"))
                        WaveTextButton(onClick = { model.cancelDownload(task.trackId) },
                            modifier = Modifier.semantics { contentDescription = spoken }) {
                            Text(word(R.string.cancel))
                        }
                    }
                }
            }
        }
    }
}
