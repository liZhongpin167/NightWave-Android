package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.sync.recording
import io.github.lizhongpin167.nightwave.sync.Platform as LikePlatform
import androidx.core.content.edit
import android.app.Application
import io.github.lizhongpin167.nightwave.cloud.*
import android.content.ComponentName
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.*
import androidx.media3.session.*
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.data.*
import io.github.lizhongpin167.nightwave.download.DownloadWorker
import io.github.lizhongpin167.nightwave.playback.*
import io.github.lizhongpin167.nightwave.source.HostKeyConfirmation
import io.github.lizhongpin167.nightwave.source.FtpsCertificateConfirmation
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import java.io.File

/** Media3 time range, never used to estimate bytes stored on disk. */
internal data class PlaybackBuffer(val track: String, val untilMs: Long)

// "Previous track" is a queue step even late in the song. Media3's generic
// seekToPrevious() restarts it after the threshold; keep that fallback at the head.
internal fun Player.previousTrack() {
    if (isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM) && hasPreviousMediaItem())
        seekToPreviousMediaItem()
    else if (isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS)) seekToPrevious()
}

internal fun playbackFailureLabel(hasError: Boolean, playRequested: Boolean, source: String?): String = when {
    !hasError || playRequested -> ""
    source?.startsWith("kugou:") == true -> "酷狗音乐暂时无法播放这首歌"
    source?.startsWith("qqmusic:") == true -> "QQ 音乐暂时无法播放这首歌，请检查账号权益或网络"
    else -> "音频无法读取，请检查来源或编码"
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlayerModel(application: Application) : AndroidViewModel(application), PlayerPort {
    val app = application as NightWaveApp
    val repo = app.repository
    val tracks: StateFlow<List<Track>?> = combine(repo.dao.tracks(), app.kugou.rows) { local, kg ->
        if (kg.isEmpty()) local else local + kg
    }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val sources = repo.dao.sources().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val libraryPrefs = app.getSharedPreferences("last_page", 0)
    val libraryScope = MutableStateFlow(libraryPrefs.getString("privateScope", "").orEmpty())
    fun chooseLibrary(id: String) {
        libraryScope.value = id
        libraryPrefs.edit { putString("privateScope", id) }
    }
    init {
        viewModelScope.launch {
            sources.collect { rows ->
                val id = libraryScope.value
                if (rows.isNotEmpty() && id.isNotBlank() && rows.none { it.id == id } &&
                    withContext(Dispatchers.IO) { repo.dao.source(id) } == null && libraryScope.value == id)
                    chooseLibrary("")
            }
        }
    }
    val lists = repo.dao.playlists().map<List<Playlist>, List<Playlist>?> { it }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val downloads = repo.dao.downloads().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val appearance = app.preferences.appearance.stateIn(viewModelScope, SharingStarted.Eagerly, Appearance())
    override val actions = PlayerActions(lyrics = true, favorite = { favorite(it) }, mode = ::cycleMode)
    override val state = MutableStateFlow(Playing())
    override val position = MutableStateFlow(0L)
    internal val playbackBuffer = MutableStateFlow<PlaybackBuffer?>(null)

    private fun updateClock(player: Player) {
        position.value = player.currentPosition.coerceAtLeast(0L)
        val id = player.currentMediaItem?.mediaId
        val until = player.bufferedPosition
        playbackBuffer.value = if (!id.isNullOrEmpty() && until > 0L) PlaybackBuffer(id, until) else null
    }
    val message = MutableStateFlow("")
    val confirmation = MutableStateFlow<Pair<Source, String>?>(null)
    val ftpsConfirmation = MutableStateFlow<Pair<Source, FtpsCertificateConfirmation>?>(null)
    val scanning = MutableStateFlow<Set<String>>(emptySet())
    private val jobs = mutableMapOf<String, Job>()
    private val changingSources = mutableSetOf<String>()
    var controller: MediaController? = null
        private set
    private var future: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null

    // This model belongs to the activity, not the visible library page.
    private fun attachPlayback() {
        if (future != null) return
        val request = MediaController.Builder(app,
            SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync()
        future = request
        request.addListener({
            if (future !== request) return@addListener
            runCatching { controller = request.get() }.onSuccess {
                controller?.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) { update() }
                }); update()
            }.onFailure { message.value = "播放器服务连接失败，请重开应用" }
        }, ContextCompat.getMainExecutor(app))
    }

    private fun releasePlayback() {
        val old = future ?: return
        future = null
        controller = null
        MediaController.releaseFuture(old)
    }
    val alternate = MutableStateFlow<Track?>(null)
    private var pendingQueue: Job? = null
    // Enqueuing "play next" is not a playback request. A pause should cancel a late
    // asynchronous start, but leave a separately requested queue edit alone.
    private var pendingInsert: Job? = null
    internal fun unifiedPendingStart(): Job? = pendingQueue
    fun replaceFailed(track:Track) {
        val player=controller ?: return
        val old=alternate.value?.id ?: return
        val index = player.currentMediaItemIndex
        val revision = app.playbackHandoff.spotifyRequestRevision
        alternate.value=null
        pendingQueue?.cancel()
        pendingInsert?.cancel()
        pendingQueue = action {
            if(track.cloud) repo.dao.insertCloud(listOf(track))
            withContext(Dispatchers.Main) { if(player === controller && player.currentMediaItemIndex == index &&
                player.currentMediaItem?.mediaId == old && player.playerError != null && !player.playWhenReady &&
                revision == app.playbackHandoff.spotifyRequestRevision) {
                app.playbackHandoff.requestLibrary()
                player.replaceMediaItem(index,track.mediaItem())
                player.prepare()
                player.play()
            } }
        }
    }
    fun manage(plugin:Plugin,remove:Boolean=false) {
        if(remove || !plugin.enabled) controller?.let { player ->
            val ids=tracks.value.orEmpty().filter { it.sourceId==plugin.id }.map { it.id }.toSet()
            if(player.currentMediaItem?.mediaId in ids) player.pause()
            for(i in player.mediaItemCount-1 downTo 0) if(player.getMediaItemAt(i).mediaId in ids) player.removeMediaItem(i)
        }
        app.cloud.save(plugin,remove)
    }
    init {
        viewModelScope.launch { app.cloud.checkUpdates() }
        attachPlayback()
        viewModelScope.launch {
            combine(state, position.subscriptionCount) { snapshot, observers ->
                (snapshot.playing || snapshot.buffering) && observers > 0
            }.distinctUntilChanged().collectLatest { running ->
                while (running && isActive) {
                    updateClock(controller ?: break)
                    delay(250)
                }
            }
        }
        viewModelScope.launch {
            while(isActive) {
                delay(30000)
                if (future == null) continue
                for(source in repo.dao.allSources().filter { it.kind == "NIGHTWAVE" }) withContext(Dispatchers.IO) { runCatching { repo.sync(source) } }
            }
        }
    }
    fun action(block: suspend () -> Unit) = viewModelScope.launch {
        try { withContext(Dispatchers.IO) { block() } }
        catch(error: CancellationException) { throw error }
        catch(error: Exception) { message.value = if(error is IllegalArgumentException) error.message ?: "输入不正确" else "操作未完成，请检查连接或文件权限" }
    }
    fun scan(source: Source) {
        if (source.id in changingSources || jobs[source.id]?.isActive == true) return
        jobs[source.id] = viewModelScope.launch {
            scanning.value += source.id
            try {
                repo.scan(source) { message.value = it }
                if(source.id=="local") message.value="本机扫描完成，共 ${repo.dao.sourceTracks(source.id).size} 首"
            }
            catch(error: HostKeyConfirmation) { confirmation.value = source to error.fingerprint }
            catch(error: CancellationException) { message.value = "已停止扫描"; throw error }
            catch (error: FtpsCertificateConfirmation) { ftpsConfirmation.value = source to error }
            catch (_: javax.net.ssl.SSLException) { message.value = "TLS 验证失败，请检查主机名与服务器证书" }
            catch(e: Exception) {
                message.value = if (source.sonic && e is io.github.lizhongpin167.nightwave.source.SonicError)
                    e.message ?: "服务器未完成扫描" else if (source.kind == "FNMUSIC" && e.message?.contains("重新授权") == true)
                    "飞牛登录已失效，请在来源中点编辑重新授权" else "${source.name} 扫描失败，已保留现有曲库"
            }
            finally { scanning.value -= source.id }
        }
    }
    fun reindex(source: Source) {
        if (!changingSources.add(source.id)) return
        viewModelScope.launch {
            val updated = try {
                jobs[source.id]?.cancelAndJoin()
                withContext(Dispatchers.IO) {
                    val saved = repo.dao.source(source.id) ?: return@withContext null
                    saved.copy(root = source.root, serviceSource = source.serviceSource, status = "准备索引")
                        .also { repo.dao.saveSource(it) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message.value = "更新扫描目录未完成"
                null
            } finally {
                changingSources.remove(source.id)
            }
            updated?.let(::scan)
        }
    }
    fun cancelScan(id: String) { jobs[id]?.cancel() }
    fun removeSource(source: Source, deleteFiles: Boolean) {
        if (!changingSources.add(source.id)) {
            message.value = "这个来源正在更新，请稍后重试"
            return
        }
        viewModelScope.launch {
            try {
                val scan = jobs[source.id]
                scan?.cancel()
                withContext(Dispatchers.IO) { removeConnection(source, deleteFiles, scan) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message.value = "移除来源未完成"
            } finally {
                changingSources.remove(source.id)
            }
        }
    }
    internal fun saveSource(
        input: RemoteSourceInput, editing: Source?, onSaved: () -> Unit,
        onIdentity: (String, String) -> Unit, onError: (String) -> Unit
    ) {
        val id = editing?.id
        if (id != null && !changingSources.add(id)) {
            onError("这个来源正在更新，请稍后重试")
            return
        }
        viewModelScope.launch {
            val saved = try {
                input.connection()
                id?.let { jobs[it]?.cancelAndJoin() }
                withContext(Dispatchers.IO) {
                    val previous = id?.let { requireNotNull(repo.dao.source(it)) { "来源已移除" } }
                    val next = repo.saveRemoteSource(input, previous)
                    if (previous != null && next.id != previous.id) {
                        try {
                            removeConnection(previous, deleteFiles = false)
                        } catch (error: Exception) {
                            withContext(NonCancellable) {
                                repo.dao.deleteSource(next.id)
                                repo.remote.fnMusic.forget(next.id)
                                repo.secrets.remove(next.id)
                            }
                            throw error
                        }
                    }
                    next
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: HostKeyConfirmation) {
                onIdentity(error.fingerprint, error.fingerprint)
                return@launch
            } catch (error: FtpsCertificateConfirmation) {
                onIdentity(error.fingerprint, error.pin)
                return@launch
            } catch (error: IllegalArgumentException) {
                onError(error.message ?: "请检查连接设置")
                return@launch
            } catch (e: Exception) {
                val detail = e.message.orEmpty()
                onError(when {
                    e is javax.net.ssl.SSLException -> "TLS 验证失败，请检查证书、域名和端口"
                    e is java.net.SocketTimeoutException -> "连接超时，请检查地址和网络"
                    e is java.net.SocketException || e is java.net.UnknownHostException -> "无法连接，请检查地址、端口和网络"
                    "401" in detail || "认证失败" in detail || "LOGON_FAILURE" in detail -> "登录失败，请检查用户名和密码"
                    "403" in detail || "ACCESS_DENIED" in detail -> "当前账号没有读取权限"
                    input.kind == SourceKind.WEBDAV -> "未找到可读取的 WebDAV 目录，请检查地址和路径"
                    input.kind == SourceKind.SMB -> "无法访问共享，请检查共享名、账号和权限"
                    else -> "无法读取${input.kind.label}，请核对服务类型、地址和权限"
                })
                return@launch
            } finally {
                id?.let(changingSources::remove)
            }
            if (editing == null || editing.id == libraryScope.value) chooseLibrary(saved.id)
            onSaved()
            scan(saved)
        }
    }
    private suspend fun removeConnection(source: Source, deleteFiles: Boolean, scan: Job? = null) {
        val tracks = repo.dao.sourceTracks(source.id)
        val sourceIds = tracks.mapTo(mutableSetOf(), Track::id)
        val removed = tracks.filter {
            deleteFiles || it.downloadPath.isBlank() || !MusicFiles.readable(app,it.downloadPath)
        }.mapTo(mutableSetOf(), Track::id)
        withContext(Dispatchers.Main) {
            val player = controller ?: return@withContext
            if (player.currentMediaItem?.mediaId in sourceIds) {
                player.pause()
                player.stop()
            }
            // One controller event per contiguous span instead of one per song.
            var end = player.mediaItemCount
            while (end > 0) {
                var start = end
                while (start > 0 && player.getMediaItemAt(start - 1).mediaId in removed) start--
                if (start < end) player.removeMediaItems(start, end)
                end = start - 1
            }
        }
        scan?.join()
        repo.removeSource(source, deleteFiles)
    }
    fun confirmFtps(source: Source, certificate: FtpsCertificateConfirmation) = action {
        jobs[source.id]?.join()
        if (repo.dao.saveSourcePin(source.id, source.endpoint, source.port, source.kind, certificate.pin) == 0) {
            ftpsConfirmation.value = null
            message.value = "来源已改变，请重新连接确认"
            return@action
        }
        ftpsConfirmation.value = null
        val saved = repo.dao.source(source.id) ?: return@action
        withContext(Dispatchers.Main) { scan(saved) }
    }
    fun confirmHost(source: Source, fingerprint: String) = action {
        confirmation.value = null
        if (repo.dao.saveSourcePin(source.id, source.endpoint, source.port, source.kind, fingerprint) == 0) {
            message.value = "来源已改变，请重新连接确认"
            return@action
        }
        val saved = repo.dao.source(source.id) ?: return@action
        withContext(Dispatchers.Main) { scan(saved) }
    }
    internal fun playKugou(songs: List<com.musicone.source.sdk.SourceTrackDetails?>, index: Int): Boolean {
        val player = controller
        if (player == null || app.kugou.owner() == null) {
            message.value = if (player == null) "播放器准备中，请稍后重试" else "请先登录酷狗音乐"
            return false
        }
        val queue = app.kugou.select(songs, index)
        if (queue == null) {
            message.value = "KG-MISSING"
            return false
        }
        pendingQueue?.cancel()
        pendingInsert?.cancel()
        alternate.value = null
        app.playbackHandoff.requestLibrary()
        player.setMediaItems(queue.rows.map { it.mediaItem() }, queue.start, 0L)
        player.prepare()
        player.play()
        return true
    }

    fun play(track: Track, collection: List<Track>, fromAlbum: Boolean = false) {
        val player = controller ?: return
        if (track.sourceId in changingSources) return
        if (track.sourceId.startsWith("kugou:")) {
            val at = (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).mediaId == track.id } ?: return
            if (!app.kugou.contains(track.id)) return
            player.seekToDefaultPosition(at)
            player.prepare()
            player.play()
            return
        }
        val qq = track.sourceId.startsWith("qqmusic:")
        val available = collection.filter {
            !it.sourceId.startsWith("kugou:") && it.sourceId !in changingSources &&
                (if (qq) it.sourceId == track.sourceId else !it.sourceId.startsWith("qqmusic:"))
        }
        val found = available.indexOfFirst { it === track }.takeIf { it >= 0 }
            ?: available.indexOfFirst { it.id == track.id }
        val queue = if (found < 0) listOf(track) else available
        val index = found.coerceAtLeast(0)
        alternate.value=null
        pendingQueue?.cancel()
        pendingInsert?.cancel()
        val revision = app.playbackHandoff.spotifyRequestRevision
        fun start() {
            if (revision != app.playbackHandoff.spotifyRequestRevision) return
            app.playbackHandoff.requestLibrary()
            player.setMediaItems(queue.map { it.mediaItem(fromAlbum = fromAlbum) }, index, 0L)
            player.prepare(); player.play()
        }
        if (track.sourceId.startsWith("qqmusic:")) {
            if (!queue.all { it.sourceId == track.sourceId }) return
            pendingQueue = action {
                if (!app.qqMusic.owns(track.sourceId)) return@action
                repo.dao.insertCloud(queue)
                withContext(Dispatchers.Main) {
                    if (player === controller && app.qqMusic.owns(track.sourceId)) start()
                }
            }
            return
        }
        val newRows=queue.filter { it.cloud && it.recent==0L && !it.favorite }
        if(newRows.isEmpty()) start() else pendingQueue=action {
            repo.dao.insertCloud(newRows)
            withContext(Dispatchers.Main) { if(!track.cloud || app.cloud.enabled(track.sourceId)!=null) start() }
        }
    }
    // Media3 owns the live queue. Never restart the track or rebuild the list here.
    internal fun queueKugou(song: com.musicone.source.sdk.SourceTrackDetails, sequential: Boolean = false) {
        val player = controller
        val anchor = player?.currentMediaItem?.mediaId
        fun fail() { message.value = "播放队列已变化，请重试" }
        if (player == null || anchor == null || player.playbackState == Player.STATE_ENDED) {
            message.value = "请先播放一首歌"
            return
        }
        val source = app.kugou
        val at = player.currentMediaItemIndex
        if (at < 0 || !source.contains(anchor) || song.track.identity.accountId != source.owner() ||
            !song.access.playable || !player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) return fail()
        fun matches(id: String) = source.details(id)?.track?.identity == song.track.identity
        if (matches(anchor)) { message.value = "正在播放这首歌"; return }
        if (player.shuffleModeEnabled || player.repeatMode == Player.REPEAT_MODE_ONE) {
            if (!sequential) return fail()
            player.shuffleModeEnabled = false
            if (player.repeatMode == Player.REPEAT_MODE_ONE) player.repeatMode = Player.REPEAT_MODE_OFF
        }
        val next = at + 1
        val existing = (next until player.mediaItemCount).firstOrNull { matches(player.getMediaItemAt(it).mediaId) }
        if (existing == null) {
            val row = source.registerNext(anchor, song) ?: return fail()
            player.addMediaItem(next, row.mediaItem())
        } else if (existing != next) player.moveMediaItem(existing, next)
        message.value = "已安排为下一首"
    }

    internal fun playNext(track: Track, sequential: Boolean = false) {
        val player = controller
        val at = player?.currentMediaItemIndex ?: -1
        val anchor = player?.currentMediaItem?.mediaId
        val qq = track.sourceId.startsWith("qqmusic:")
        fun failed() { message.value = "播放队列已变化，请重试" }
        if (player == null || anchor.isNullOrBlank() || at < 0 || player.playbackState == Player.STATE_ENDED) {
            message.value = "请先播放一首歌"
            return
        }
        if (anchor.startsWith("kugou:") || track.sourceId.startsWith("kugou:")) return failed()
        if (anchor == track.id) { message.value = "正在播放这首歌"; return }
        if (pendingQueue?.isActive == true || pendingInsert?.isActive == true || changingSources.contains(track.sourceId) ||
            anchor.startsWith("qqmusic:") != qq || (qq && !app.qqMusic.owns(track.sourceId))) return failed()
        val timeline = player.currentTimeline
        pendingInsert = action {
            if (qq || track.cloud) repo.dao.insertCloud(listOf(track))
            withContext(Dispatchers.Main) {
                if (player !== controller || player.currentMediaItemIndex != at ||
                    player.currentMediaItem?.mediaId != anchor || player.currentTimeline != timeline ||
                    player.playbackState == Player.STATE_ENDED || track.sourceId in changingSources ||
                    (qq && !app.qqMusic.owns(track.sourceId)) ||
                    (track.cloud && app.cloud.enabled(track.sourceId) == null) ||
                    !player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) {
                    failed()
                    return@withContext
                }
                val plan = nextPlacement(player.mediaItemCount, at, track.id) {
                    player.getMediaItemAt(it).mediaId
                } ?: return@withContext failed()
                if (player.shuffleModeEnabled || player.repeatMode == Player.REPEAT_MODE_ONE) {
                    if (!sequential) return@withContext failed()
                    if (player.shuffleModeEnabled) player.shuffleModeEnabled = false
                    if (player.repeatMode == Player.REPEAT_MODE_ONE) player.repeatMode = Player.REPEAT_MODE_OFF
                }
                if (plan.source == null) player.addMediaItem(plan.destination, track.mediaItem())
                else if (plan.source != plan.destination) player.moveMediaItem(plan.source, plan.destination)
                message.value = "已安排为下一首"
            }
        }
    }
    internal fun disconnectQq() {
        pendingQueue?.cancel()
        pendingInsert?.cancel()
        controller?.let { player ->
            if (player.currentMediaItem?.mediaId?.startsWith("qqmusic:") == true) {
                player.stop()
                player.clearMediaItems()
            }
        }
    }
    internal fun changeKgQuality(id: String, tier: String?) {
        val player = controller ?: return
        if (player.currentMediaItem?.mediaId != id || !app.kugou.choose(id, tier)) return
        val position = player.currentPosition.coerceAtLeast(0L)
        val resume = player.playWhenReady
        player.stop()
        player.seekTo(position)
        player.prepare()
        player.playWhenReady = resume
    }

    override fun toggle() {
        pendingQueue?.cancel()
        val player = controller ?: return
        when {
            player.playWhenReady && player.playerError != null -> player.pause()
            player.playbackState == Player.STATE_IDLE -> {
                player.prepare()
                player.play()
            }
            player.playbackState == Player.STATE_ENDED -> {
                player.seekToDefaultPosition()
                player.play()
            }
            player.playWhenReady -> player.pause()
            else -> player.play()
        }
    }
    override fun seek(value: Long) { pendingQueue?.cancel(); controller?.seekTo(value.coerceAtLeast(0)) }
    override fun next() { pendingQueue?.cancel(); controller?.seekToNextMediaItem() }
    override fun previous() { pendingQueue?.cancel(); controller?.previousTrack() }
    fun cycleMode() {
        controller?.let { p ->
            when {
                p.shuffleModeEnabled -> { p.shuffleModeEnabled=false; p.repeatMode=Player.REPEAT_MODE_ALL }
                p.repeatMode == Player.REPEAT_MODE_OFF -> p.shuffleModeEnabled=true
                else -> repeat()
            }
        }
    }
    fun shuffle() { controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } }
    fun repeat() { controller?.let { it.repeatMode = when(it.repeatMode) { Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL; Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF } } }
    fun sleep(minutes: Int) { controller?.sendCustomCommand(SessionCommand("SLEEP", Bundle.EMPTY), Bundle().apply { putInt("minutes", minutes) }); message.value = if(minutes > 0) "$minutes 分钟后渐弱暂停" else "已关闭睡眠定时" }
    fun favorite(track: Track): kotlinx.coroutines.Job {
        val tap = app.likeSync.capture(LikePlatform.LOCAL)
        return action {
            if (track.sourceId.startsWith("kugou:")) {
                app.kugou.details(track.id)?.let { app.likeSync.addKg(it, app.resources) }
                return@action
            }
            val current = repo.dao.track(track.id) ?: track
            repo.favorite(current)
            if (!current.providerManaged) {
                if (!current.favorite) app.likeSync.added(LikePlatform.LOCAL, "local", current.recording(), current.id, tap = tap)
                else app.likeSync.removed(LikePlatform.LOCAL, "local", current.recording(), current.id, tap = tap)
            }
        }
    }
    fun saveAppearance(before: Appearance, value: Appearance) = action { app.preferences.saveChanges(before, value) }
    fun readTrackInfo(track: Track) = action {
        val updated = repo.enrich(track.id, strict = true, refreshMissing = true) ?: return@action
        if (!MetadataCache.needsRead(updated)) {
            repo.dao.setIndexFailure(updated.id, updated.scan, "")
        }
        message.value = if (MetadataCache.known(updated.artist) || MetadataCache.known(updated.album))
            "歌曲资料已更新" else "文件中未读到歌手或专辑标签"
    }

    val askDirectory=MutableStateFlow(false)
    private val waiting=linkedMapOf<String,Track>()
    fun directoryResult(ok:Boolean) {
        askDirectory.value=false
        val batch=waiting.values.toList()
        waiting.clear()
        if(ok)batch.forEach(::download)
    }
    fun download(track: Track) {
        if (track.sourceId in changingSources) return
        if(track.sourceId.startsWith("qqmusic:") || track.sourceId.startsWith("kugou:")) return
        if(track.cloud) { message.value="插件歌曲暂不支持下载"; return }
        if(sources.value.firstOrNull { it.id == track.sourceId }?.kind == "LOCAL") { message.value = "手机文件已可离线播放"; return }
        if(MusicFiles.tree(app)==null) {
            waiting[track.id]=track
            askDirectory.value=true
            return
        }
        action {
            val latest = repo.dao.track(track.id) ?: return@action
            if (repo.dao.source(latest.sourceId) == null) return@action
            if (MusicFiles.readable(app,latest.downloadPath)) {
                message.value = "这首歌已下载"
                return@action
            }
            repo.dao.saveDownload(Download(track.id))
            DownloadWorker.enqueue(app, track.id, appearance.value.wifiOnly)
            message.value = "已加入下载"
        }
    }
    fun pauseDownload(id: String) { DownloadWorker.pause(app, id) }
    fun removeDownload(track: Track) = clearDownload(track.id, deleteComplete = true)
    fun cancelDownload(id: String) = clearDownload(id, deleteComplete = false)

    private fun clearDownload(id: String, deleteComplete: Boolean) = action {
        androidx.work.WorkManager.getInstance(app).cancelUniqueWork("download-$id").result.get()
        app.downloadLocks.getOrPut(id) { kotlinx.coroutines.sync.Mutex() }.withLock {
            val folder = File(app.filesDir, "downloads")
            val complete = File(folder, "$id.audio")
            val track = repo.dao.track(id)
            File(folder, "$id.part").delete()
            File(folder, "$id.identity").delete()
            if(track!=null && track.downloadPath.startsWith("content://")) {
                if(!deleteComplete) return@withLock
                MusicFiles.remove(app,track.downloadPath)
            }
            val saved = track?.downloadPath?.takeIf(String::isNotBlank)?.let(::File)
            if (!deleteComplete && track != null && (complete.isFile || saved?.isFile == true)) {
                val offline = saved?.takeIf(File::isFile) ?: complete
                if (track.downloadPath != offline.absolutePath) {
                    repo.dao.saveTrack(track.copy(downloadPath = offline.absolutePath))
                }
                repo.dao.saveDownload(Download(id, "complete", offline.length(), offline.length()))
                return@withLock
            }
            if (complete.isFile && !complete.delete()) throw java.io.IOException("无法删除离线副本")
            if (track != null) {
                if (repo.dao.source(track.sourceId) == null) repo.dao.deleteTrack(id)
                else repo.dao.saveTrack(track.copy(downloadPath = ""))
            }
            repo.dao.deleteDownload(id)
        }
    }
    private fun update() {
        val p = controller ?: return
        updateClock(p)
        val item = p.currentMediaItem
        val id = item?.mediaId.orEmpty()
        val recovering = p.playerError != null && p.playWhenReady
        // The service owns automatic retries. Offer a manual plugin choice only at the end,
        // and don't stack a snackbar over the inline terminal error for every failed track.
        val error = if (id.startsWith("kugou:") && p.playerError != null && !p.playWhenReady) {
            app.kugou.lastError?.takeIf { it.first == id }?.second ?: "KG-MEDIA-" + p.playerError?.errorCode
        } else playbackFailureLabel(p.playerError != null, p.playWhenReady, item.librarySource)
        if (error.isEmpty()) alternate.value = null
        else if (state.value.id != id || state.value.error.isEmpty())
            alternate.value = tracks.value?.find { it.id == id && it.cloud }
        state.value = Playing(id, p.isPlaying,
            p.duration.coerceAtLeast(0), p.playbackState == Player.STATE_BUFFERING || recovering,
            p.shuffleModeEnabled, p.repeatMode, error,
            playRequested = p.playWhenReady && p.playbackState != Player.STATE_ENDED &&
                (p.playbackState != Player.STATE_IDLE || recovering),
            canToggle = p.isCommandAvailable(Player.COMMAND_PLAY_PAUSE),
            canNext = p.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM),
            canPrevious = p.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM) ||
                p.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS),
            canSeek = p.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
    }
    override fun onCleared() { releasePlayback(); super.onCleared() }
}
