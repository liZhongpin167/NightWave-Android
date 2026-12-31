@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.unified.LocalMixedQueue
import io.github.lizhongpin167.nightwave.unified.unified

import io.github.lizhongpin167.nightwave.R
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lizhongpin167.nightwave.cloud.cloud
import io.github.lizhongpin167.nightwave.data.*
import io.github.lizhongpin167.nightwave.orbit.coverTravel
import io.github.lizhongpin167.nightwave.provider.qq.QQ_PREFIX
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

// QQ Music manages its own library. A local file, download or favourite is not a substitute.
internal val Track.providerManaged get() = sourceId.startsWith(QQ_PREFIX)

@Composable internal fun TrackRow(track: Track, model: PlayerModel, play: ()->Unit, addPlaylist: (() -> Unit)? = null,
    list: Playlist?=null, offline: Boolean = false, openArtist: ((String) -> Unit)? = null,
    albumTravelKey: String? = null, swipeNext: Boolean = true) {
    val managed = track.providerManaged
    val source = if (managed) null else model.sources.collectAsStateWithLifecycle().value.firstOrNull { it.id == track.sourceId }
    val task = if (managed) null else remember(model, track.id) {
        model.downloads.map { tasks -> tasks.firstOrNull { it.trackId == track.id } }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = null).value
    val inferred = remember(track) {
        if (managed || MetadataCache.known(track.artist)) null else MetadataCache.filenameTags(track)
    }
    val filenameTitle = inferred?.second?.takeIf {
        track.title == track.fileName.substringBeforeLast('.') || track.title == track.path.substringAfterLast('/').substringBeforeLast('.')
    } ?: track.title
    val displayTitle = MetadataCache.displayTitle(filenameTitle)
    val subtitle = when {
        MetadataCache.known(track.artist) -> track.artist
        inferred != null -> inferred.first
        MetadataCache.known(track.album) -> track.album
        track.indexFailure.isNotBlank() -> displayLabel("资料读取失败")
        track.metadataKey.isBlank() && source?.kind != "LOCAL" -> displayLabel("信息待补齐")
        else -> displayLabel("缺少歌手和专辑标签")
    }
    val touch = LocalTouch.current
    var downloadInQq by remember(track.id) { mutableStateOf(false) }
    var menu by remember(track.id) { mutableStateOf(false) };var info by remember(track.id) {mutableStateOf(false)}
    val playing = LocalRowPlayback.current
    var askOrder by remember(track.id) { mutableStateOf<Int?>(null) }
    val mixed = LocalMixedQueue.current
    val requestNext = {
        val state = model.state.value
        val repeatOne = state.repeat == androidx.media3.common.Player.REPEAT_MODE_ONE
        when {
            managed && mixed != null -> mixed.insertNative(track.unified(track.sourceId))
            state.shuffle && repeatOne -> askOrder = R.string.queue_order_confirm
            state.shuffle -> askOrder = R.string.queue_disable_shuffle
            repeatOne -> askOrder = R.string.queue_disable_repeat
            else -> model.playNext(track)
        }
    }
    val shape = RoundedCornerShape(18.dp)
    QueueSwipe(managed && swipeNext, remove = null, next = requestNext, leftNextId = track.id) {
    Row(Modifier.fillMaxWidth().surfacePull(shape).clip(shape).background(if(LocalMiuix.current) MaterialTheme.colorScheme.surface else Color.Transparent).clickable(interactionSource=null, indication=null) { touch.play(); play() }.padding(horizontal=4.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
        SurfaceContent {
        Cover(track.cover,Modifier.size(46.dp).coverTravel(albumTravelKey))
        Column(Modifier.weight(1f).padding(horizontal=12.dp)) {
            Text(displayTitle,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Medium)
            Text(subtitle + if(track.cloud) " · "+track.metadataKey else if(!managed && track.downloadPath.isNotBlank()) displayLabel(" · 已下载") else "",maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=12.sp,color=MaterialTheme.colorScheme.onBackground.copy(alpha=.55f))
            if (!offline && task != null && task.state != "complete") {
                val download = task
                if (download.state == "failed" || download.state == "paused") {
                    WaveTextButton(onClick = { model.download(track) }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Text(if (download.state == "failed") displayLabel("下载失败 · 重试") else displayLabel("下载已暂停 · 继续"), fontSize = 12.sp)
                    }
                } else {
                    val percent = if (download.total > 0) (100.0 * download.bytes / download.total).toInt().coerceIn(0, 100) else null
                    Text(displayLabel(when {
                        download.state == "queued" -> "等待下载"
                        percent != null -> "下载中 · $percent%"
                        else -> "下载中"
                    }), fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                    if (percent != null) LinearProgressIndicator(progress = { percent / 100f },
                        modifier = Modifier.fillMaxWidth().padding(top = 3.dp))
                }
            }
        }
        if(playing.id==track.id && playing.standbyLabel==null)
            PlayingMark(playing.playing,MaterialTheme.colorScheme.primary)
        Box {
            WaveIconButton(onClick={menu=true}, quiet=true){Icon(Icons.Default.MoreVert,displayLabel("歌曲操作"))}
            WaveMenu(expanded=menu,onDismissRequest={menu=false},songActions=true) {
                MenuChoice({ Text(word(R.string.queue_play_next)) }, {
                    menu = false
                    requestNext()
                }, icon = WaveIcons.SkipNext)
                if (track.sourceId.startsWith(QQ_PREFIX)) LocalQqHub.current?.Menu(track, albumTravelKey) { menu = false }
                if (openArtist != null && !managed && MetadataCache.known(track.artist)) {
                    MenuChoice({ Text(word(R.string.q4_artist)) }, {
                        menu = false
                        openArtist(track.artist)
                    }, icon = Icons.Default.Person)
                }
                if (!managed) MenuChoice(text={Text(if(track.favorite)displayLabel("取消收藏") else displayLabel("收藏歌曲"))},onClick={model.favorite(track);menu=false}, icon=WaveIcons.FavoriteBorder)
                if (track.sourceId.startsWith(QQ_PREFIX)) MenuChoice(
                    text = { Text(word(R.string.q7_download)) },
                    onClick = { menu = false; downloadInQq = true }, icon = WaveIcons.Download)
                MenuChoice(text={Text(word(R.string.song_metadata))},onClick={info=true;menu=false}, icon=WaveIcons.Album)
                if (source != null && source.kind != "LOCAL" &&
                    (track.metadataKey.isBlank() || track.indexFailure.isNotBlank() || !MetadataCache.complete(track))) {
                    MenuChoice(text = { Text(word(R.string.metadata)) }, onClick = {
                        model.readTrackInfo(track)
                        menu = false
                    })
                }
                if (!managed) {
                    if (offline) MenuChoice(text = { Text(word(R.string.offline_copy)) },
                        onClick = { model.removeDownload(track); menu = false })
                    else if (!track.cloud && task?.state !in setOf("queued", "running", "paused", "failed")) MenuChoice(text={Text(word(R.string.download_song))},onClick={model.download(track);menu=false}, icon=WaveIcons.Download)
                    if (!track.cloud && addPlaylist != null) MenuChoice(text={Text(word(R.string.add_to_playlist))},onClick={addPlaylist();menu=false}, icon=WaveIcons.LibraryMusic)
                    if(list!=null && !list.syncedList) MenuChoice(text={Text(word(R.string.remove_track))},onClick={model.action { model.repo.playlistTrack(list,track,false) };menu=false})
                }
            }
        }
        }
    }
    }
    askOrder?.let { prompt ->
        VoyageDialog({ askOrder = null }, { Text(word(R.string.queue_play_next)) },
            { Text(word(prompt)) },
            { WaveTextButton({ askOrder = null; model.playNext(track, sequential = true) }) { Text(word(R.string.queue_confirm)) } },
            { WaveTextButton({ askOrder = null }) { Text(word(R.string.cancel)) } })
    }
    if (downloadInQq) QqDownloadDialog(track) { downloadInQq = false }
    if(info)SongInfo(track,source,model){info=false}
}

@Composable private fun SongInfo(track: Track, source: Source?, model: PlayerModel, close: ()->Unit) {
    val managed = track.providerManaged
    val local = !managed && !track.cloud && source?.kind == SourceKind.LOCAL.name
    val probe = local && track.needsLocalInfo(source)
    val details = key(track.id, track.path, track.modified, track.size, probe) {
        if (probe) produceState<AudioInfo?>(null) {
            value = model.app.readLocalInfo(track, source)
        }.value else null
    }
    val audio = AudioInfo(track.bitrate, track.sampleRate, track.duration, track.size)
        .merge(details ?: AudioInfo())
    val cachedBytes by produceState(0L, track.id, track.size, track.modified) {
        if (managed || local) return@produceState
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { model.app.cachedTrackBytes(track) }
                .getOrDefault(0L)
        }
    }
    WaveSheet(close = close, frost = true, reading = true) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=24.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
            Text(word(R.string.song_metadata),fontSize=24.sp,fontWeight=FontWeight.Bold)
            fun size(bytes: Long) = if(bytes>0) "%.2f MB".format(bytes/1048576.0) else "尚未读取"
            val missing = when {
                !local -> "尚未读取"
                probe && details == null -> word(R.string.reading)
                else -> word(R.string.audio_info_unavailable)
            }
            val rows = if (managed) listOf("歌曲" to track.title, "歌手" to track.artist, "专辑" to track.album,
                "歌曲来源" to word(R.string.qq_title), "时长" to clock(track.duration))
                .filterNot { it.second.isBlank() }
            else listOf("歌曲" to track.title,"歌手" to track.artist,"专辑" to track.album,
                "歌曲来源" to if(track.cloud) track.metadataKey else (source?.name?:"来源已移除"),
                "本机音频" to when {
                    local -> word(R.string.audio_on_device)
                    track.downloadPath.isNotBlank() -> "已下载"
                    cachedBytes > 0 && track.size > 0 && cachedBytes >= track.size -> "已缓存整首"
                    cachedBytes > 0 -> "已缓存 ${size(cachedBytes)}"
                    else -> word(R.string.audio_streamed)
                },"连接类型" to (source?.kind?:"未知"),
                "文件名" to if(track.cloud) "在线音乐" else track.fileName.ifBlank {track.path.substringAfterLast('/')},"格式" to track.format.ifBlank {"尚未读取"},
                "时长" to if (local && audio.durationMs <= 0) missing else clock(audio.durationMs),
                "文件大小" to if (local && audio.bytes <= 0) missing else size(audio.bytes),
                "码率" to if (local && probe && details == null && audio.bitrate <= 0) missing
                    else if (local) audio.bitrateLabel() ?: missing
                    else if (track.bitrate > 0) "${track.bitrate / 1000} kbps" else missing,
                "采样率" to if (audio.sampleRate > 0) "${audio.sampleRate} Hz" else missing
            ) + if (local) emptyList() else listOf("离线副本" to if(track.downloadPath.isNotBlank()) "已保存在手机" else "未下载")
            rows.forEach {(name,value)->Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(18.dp)) {
                val label = when (name) {
                    "歌曲" -> word(R.string.metadata_title)
                    "歌手" -> word(R.string.qq_disc_artist)
                    "专辑" -> word(R.string.qq_disc_album)
                    "本机音频" -> word(R.string.local_availability)
                    else -> displayLabel(name)
                }
                Text(label, Modifier.width(80.dp), fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = .75f))
                Text(if(name in setOf("本机音频","离线副本","连接类型","文件大小","码率","采样率","格式") || (name=="文件名" && track.cloud) || (name=="歌曲来源" && source==null && !track.cloud && !managed)) displayLabel(value) else value,Modifier.weight(1f),fontSize=13.sp)
            }}
            WaveTextButton(onClick=close,modifier=Modifier.fillMaxWidth().padding(bottom=18.dp)){Text(word(R.string.close_action))}
        }
    }
}
