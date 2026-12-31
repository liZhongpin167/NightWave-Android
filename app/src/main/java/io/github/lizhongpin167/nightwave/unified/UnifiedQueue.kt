package io.github.lizhongpin167.nightwave.unified

import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.media3.common.Player
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.playback.mediaItem
import io.github.lizhongpin167.nightwave.provider.SpotifyProvider
import io.github.lizhongpin167.nightwave.sync.Platform
import io.github.lizhongpin167.nightwave.ui.PlayerModel
import io.github.lizhongpin167.nightwave.ui.PlayerPort
import kotlinx.coroutines.*

internal val LocalMixedQueue = compositionLocalOf<UnifiedQueue?> { null }

private class LibraryReplaced : CancellationException()

internal fun queueLibraryState(code: Int, requested: Boolean, playing: Boolean, error: Boolean) = when {
    error && !requested -> UnifiedStatus.FAILED
    !requested -> UnifiedStatus.PAUSED
    code == Player.STATE_ENDED -> UnifiedStatus.ENDED
    playing -> UnifiedStatus.PLAYING
    else -> UnifiedStatus.STARTING
}

@Composable
internal fun rememberUnifiedQueue(model: PlayerModel, spotify: () -> SpotifyProvider?): UnifiedQueue {
    val provider by rememberUpdatedState(spotify)
    val queue = remember(model) { MixedSession.queue ?: UnifiedQueue(model.app) }
    DisposableEffect(queue, model) {
        val release = queue.attach(model) { provider() }
        onDispose { release() }
    }
    if (queue.active) LaunchedEffect(queue) { queue.watchAccounts() }
    return queue
}

// Only one item is handed to a renderer. Neither renderer is allowed to decide
// what comes after it. The ordered list stays intact across an engine switch.
internal class UnifiedQueue(private val app: NightWaveApp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var model: PlayerModel? = null
    private var spotify: () -> SpotifyProvider? = { null }
    private var backgroundWatch: Job? = null
    private var shuffleOrder = MixedShuffle()
    var repeatMode = Player.REPEAT_MODE_OFF
    var preferred by mutableStateOf<Platform?>(null)
    var order by mutableStateOf(UnifiedOrder())
        private set
    val active get() = order.rows.isNotEmpty()
    private var ownerKeys by mutableStateOf(emptySet<Pair<Platform, String>>())
    private val involvedOwners get() = current?.let { ownerKeys + (it.platform to it.owner) } ?: ownerKeys
    private var ownerReadFailed by mutableStateOf(false)
    val art get() = if (ownerReadFailed) "" else current?.cover.orEmpty()
    var preview by mutableStateOf(false)
        private set
    var current by mutableStateOf<UnifiedTrack?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var problem by mutableIntStateOf(0)
        private set
    var fraction by mutableFloatStateOf(0f)
        private set
    private var serial = 0L
    private var drive: Job? = null
    private var pending: Job? = null
    private var mediaId: String? = null
    private var libraryJob: Job? = null
    private var remote: SpotifyProvider? = null
    private var stopping = false
    private var pauseAfterStop = false

    // A paused leftover renderer (e.g. Media3 while listening on Connect) must
    // not borrow the transport controls of the active queue.
    fun controls(port: PlayerPort, id: String): Boolean {
        val now = current ?: return false
        if (id.isBlank() || ownerReadFailed || !active) return false
        return if (now.platform == Platform.SPOTIFY) {
            val engine = remote?.controller ?: return false
            port === engine && engine.state.value.id == id &&
                (now.key == id || now.key == engine.track?.original || now.key == engine.track?.row?.uri)
        } else port === model && ownsLibraryItem(id)
    }

    fun ownsLibraryItem(id: String) = active && !ownerReadFailed && current != null &&
        remote == null && id == mediaId && library() != null

    fun shuffle(enabled: Boolean) { order = shuffleOrder.apply(order, enabled) }

    fun insertNative(track: UnifiedTrack?) {
        val valid = active && current != null && !ownerReadFailed && ownerKeys.canInsertNative(track)
        if (valid && track != null) add(UnifiedGroup(listOf(track)), next = true, source = track)
        android.widget.Toast.makeText(app, if (valid) R.string.queue_added else R.string.queue13_unavailable,
            android.widget.Toast.LENGTH_SHORT).show()
    }

    fun matchesAccounts(owners: Map<Platform, String?>) =
        !ownerReadFailed && involvedOwners.matchesQueueOwners(owners)

    fun validateAccounts(owners: Map<Platform, String?>) {
        ownerReadFailed = false
        if (matchesAccounts(owners)) return
        cancelDrive()
        restoreMode()
        library()?.let { player -> player.pause(); player.clearMediaItems() }
        current?.let { track ->
            if (remote === spotify()) runCatching { remote?.unifiedPause(track) }
        }
        detach()
        order = UnifiedOrder()
        ownerKeys = emptySet()
        problem = 0
        fraction = 0f
        if (model == null) release()
    }

    suspend fun verifyOwners(): Boolean {
        val expected = involvedOwners
        val live = withContext(Dispatchers.IO) {
            try {
                expected.associate { (platform, _) -> platform to app.likeSync.api.owner(platform) }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { null }
        }
        if (expected != involvedOwners) return false
        // Failure to read an account is not a sign-out. Hide and retry;
        // only a confirmed switch or sign-out may discard the user's queue.
        if (live == null) {
            ownerReadFailed = true
            return false
        }
        validateAccounts(live)
        return true
    }

    // This is mounted at the Activity level, including while the sheet is
    // closed, playback is paused, or songs have only been enqueued.
    suspend fun watchAccounts() {
        while (active) {
            verifyOwners()
            delay(2_000L)
        }
    }

    fun play(groups: List<UnifiedGroup>, index: Int, source: UnifiedTrack? = null) {
        if (index !in groups.indices) return
        if (source != null && source !in groups[index].sources) return
        order = UnifiedOrder(groups.mapIndexed { i, group ->
            UnifiedQueueSlot(++serial, group, source.takeIf { i == index })
        })
        shuffleOrder = MixedShuffle()
        ownerKeys = order.rows.queueOwners()
        select(index)
    }

    fun add(group: UnifiedGroup, next: Boolean = false, source: UnifiedTrack? = null) {
        if (group.sources.isEmpty() || source != null && source !in group.sources) return
        order = order.add(UnifiedQueueSlot(++serial, group, source), next)
        ownerKeys = order.rows.queueOwners()
    }

    fun edit(row: UnifiedQueueSlot, remove: Boolean) {
        order = order.edit(row, remove)
        if (remove) ownerKeys = order.rows.queueOwners()
    }

    fun jump(row: UnifiedQueueSlot) = select(order.rows.indexOf(row))
    fun previous() = select((order.index - 1).coerceAtLeast(0))
    fun next() { order.successor(manual = true)?.let(::select) }

    private fun library(): Player? = (model?.controller ?: MixedSession.player)?.takeIf {
        mediaId != null && it.mediaItemCount == 1 && it.currentMediaItem?.mediaId == mediaId &&
            (libraryJob == null || model?.unifiedPendingStart() === libraryJob)
    }

    private fun restoreMode() {
        if (library() == null) return
        MixedSession.player?.takeIf { it.currentMediaItem?.mediaId == mediaId && it.mediaItemCount == 1 }
            ?.repeatMode = repeatMode
    }

    private fun detach() {
        preview = false
        restoreMode()
        remote = null
        mediaId = null
        libraryJob = null
        current = null
        playing = false
        loading = false
        MixedSession.refresh?.invoke()
    }

    private fun cancelDrive() {
        drive?.cancel()
        stopping = false
        pauseAfterStop = false
        pending?.cancel()
        pending = null
    }

    // A library queue can continue on the service's own ExoPlayer. Never hold
    // an Activity, WebView, composition or cleared ViewModel in the service.
    fun attach(host: PlayerModel, provider: () -> SpotifyProvider?): () -> Unit {
        backgroundWatch?.cancel()
        model = host
        spotify = provider
        return {
            if (spotify === provider) {
                val keep = MixedSession.queue === this && drive?.isActive == true &&
                    mediaId != null && MixedSession.player?.currentMediaItem?.mediaId == mediaId &&
                    library() != null
                model = null
                spotify = { null }
                libraryJob = null
                if (keep) backgroundWatch = scope.launch { watchAccounts() }
                else release()
            }
        }
    }

    fun serviceStopped() {
        if (model == null) release()
    }

    private fun release() {
        if (MixedSession.queue === this) MixedSession.queue = null
        backgroundWatch?.cancel()
        cancelDrive()
        detach()
        scope.cancel()
    }

    private suspend fun stopOwned(clearTimeline: Boolean = false): Boolean {
        val track = current
        val provider = remote
        if (track != null && provider != null && provider === spotify() &&
            provider.unifiedStatus(track) != UnifiedStatus.REPLACED && !provider.unifiedStop(track)) {
            problem = R.string.queue13_stop_failed
            loading = false
            playing = provider.unifiedStatus(track) == UnifiedStatus.PLAYING
            return false
        }
        library()?.let { player ->
            player.pause()
            if (clearTimeline) {
                restoreMode()
                player.clearMediaItems()
            }
        }
        detach()
        return true
    }

    fun clear() {
        cancelDrive()
        drive = scope.launch {
            try {
                if (stopOwned(clearTimeline = true)) {
                    order = UnifiedOrder()
                    ownerKeys = emptySet()
                    fraction = 0f
                    problem = 0
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { problem = R.string.queue13_stop_failed }
        }
    }

    fun toggle() {
        if (stopping) {
            pauseAfterStop = true
            return
        }
        val track = current
        if (track == null || drive?.isActive != true) {
            if (loading) {
                cancelDrive()
                loading = false
            } else select(order.index.coerceAtLeast(0))
            return
        }
        val provider = remote
        if (provider != null && provider === spotify()) {
            provider.unifiedToggle(track)
        } else if (library() != null) {
            model?.toggle()
        } else select(order.index)
    }

    private fun select(index: Int) {
        if (index !in order.rows.indices) return
        cancelDrive()
        MixedSession.queue = this
        order = order.copy(index = index)
        if (current == null) repeatMode = (model?.controller ?: MixedSession.player)?.repeatMode ?: Player.REPEAT_MODE_OFF
        shuffle((model?.controller ?: MixedSession.player)?.shuffleModeEnabled == true)
        problem = 0
        loading = true
        fraction = 0f
        drive = scope.launch(start = CoroutineStart.LAZY) {
            try {
                stopping = true
                val stopped = stopOwned()
                stopping = false
                if (!stopped || pauseAfterStop) return@launch
                runOrder()
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                stopping = false
                loading = false
                problem = R.string.queue13_failed
            } finally {
                if (drive === coroutineContext.job && model == null && isActive) release()
            }
        }
        drive?.start()
    }

    private suspend fun valid(track: UnifiedTrack) = withContext(Dispatchers.IO) {
        val owner = runCatching { app.likeSync.api.owner(track.platform) }.getOrNull()
        track.belongsTo(mapOf(track.platform to owner))
    }

    private suspend fun runOrder() {
        while (true) {
            val slot = order.selected ?: return
            loading = true
            fraction = 0f
            var ended = false
            var eligible = false
            val choices = slot.choices(preferred)
            for ((at, track) in choices.withIndex()) {
                // Do not let a delayed owner lookup replace a new native selection.
                val before = model?.unifiedPendingStart()
                val selection = app.kugou.selectionRevision
                val revision = MixedSession.revision
                val detached = model == null
                val spotifyRequest = app.playbackHandoff.spotifyRequestRevision
                val authorized = valid(track)
                if (MixedSession.queue !== this || before !== model?.unifiedPendingStart() ||
                    selection != app.kugou.selectionRevision ||
                    spotifyRequest != app.playbackHandoff.spotifyRequestRevision ||
                    (detached && (revision != MixedSession.revision || model != null))) {
                    detach()
                    return
                }
                if (!authorized) continue
                eligible = true
                loading = true
                fraction = 0f
                val started = try { start(track) }
                catch (_: LibraryReplaced) { detach(); return }
                catch (interrupted: UnifiedSpotifyInterrupted) {
                    currentCoroutineContext().ensureActive()
                    detach()
                    if (!interrupted.replaced) problem = R.string.queue13_stop_failed
                    return
                }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { false }
                currentCoroutineContext().ensureActive()
                if (!started) continue
                current = track
                MixedSession.refresh?.invoke()
                when (observe(track, slot.previewAlternatives(choices, at))) {
                    UnifiedStatus.ENDED -> {
                        detach()
                        ended = true
                        break
                    }
                    UnifiedStatus.FAILED -> if (!stopOwned()) return
                    else -> {
                        // Another library/device took over, or this account changed.
                        // Never restart a stale queue or pause the new selection.
                        detach()
                        return
                    }
                }
            }
            if (!ended) {
                loading = false
                problem = if (eligible) R.string.queue13_failed else R.string.queue13_unavailable
                return
            }
            fraction = 1f
            val next = order.afterEnd(repeatMode) ?: return
            order = order.copy(index = next)
        }
    }

    private suspend fun start(track: UnifiedTrack): Boolean {
        val model = model ?: return startInService(track)
        if (track.platform == Platform.SPOTIFY) {
            val provider = withTimeoutOrNull(3_000L) {
                while (spotify() == null) delay(75)
                spotify()
            } ?: return false
            val prior = model.controller?.currentMediaItem?.mediaId
            val accepted = provider.playUnified(track)
            if (provider !== spotify()) throw UnifiedSpotifyInterrupted(replaced = true)
            if (!accepted) return false
            // Local SDK starts go through PlaybackHandoff. Connect controls an
            // external renderer and only hands off after its own start receipt.
            if (!provider.controller.local && prior != null) {
                model.controller?.takeIf { it.currentMediaItem?.mediaId == prior }?.pause()
            }
            remote = provider
            return true
        }
        val player = withTimeoutOrNull(3_000L) {
            while (model.controller == null) delay(75)
            model.controller
        } ?: return false
        if (this.model !== model) throw LibraryReplaced()
        val before = model.unifiedPendingStart()
        val selection = app.kugou.selectionRevision
        val revision = model.app.playbackHandoff.spotifyRequestRevision
        if (!valid(track)) return false
        if (this.model !== model || before !== model.unifiedPendingStart() ||
            selection != app.kugou.selectionRevision || revision != app.playbackHandoff.spotifyRequestRevision)
            throw LibraryReplaced()
        when (track.platform) {
            Platform.QQ -> {
                val qq = track.qq ?: return false
                val old = model.unifiedPendingStart()
                model.play(qq, listOf(qq))
                val job = model.unifiedPendingStart()?.takeUnless { it === old } ?: return false
                pending = job
                try {
                    withTimeoutOrNull(12_000L) { job.join() } ?: return false
                    // A new song, pause or seek outside this queue cancels the
                    // pending job. A replacement is never a provider failure.
                    if (job.isCancelled || model.unifiedPendingStart() !== job ||
                        revision != model.app.playbackHandoff.spotifyRequestRevision) throw LibraryReplaced()
                    if (player.currentMediaItem?.mediaId != qq.id) return false
                    libraryJob = job
                } finally {
                    if (!job.isCompleted) job.cancel()
                    if (pending === job) pending = null
                }
            }
            Platform.KUGOU -> {
                val kg = track.kg ?: return false
                if (!model.playKugou(listOf(kg), 0)) return false
                val id = player.currentMediaItem?.mediaId ?: return false
                if (model.app.kugou.details(id)?.track?.identity != kg.track.identity) return false
            }
            else -> return false
        }
        if (player.mediaItemCount != 1 ||
            revision != model.app.playbackHandoff.spotifyRequestRevision) throw LibraryReplaced()
        mediaId = player.currentMediaItem?.mediaId ?: return false
        MixedSession.player?.repeatMode = Player.REPEAT_MODE_OFF
        return true
    }

    // There is no controller or Activity once the task is dismissed. Use only
    // the existing service and authenticated sources. A new playlist, new
    // account, UI takeover or Spotify request wins over delayed Room work.
    private suspend fun startInService(track: UnifiedTrack): Boolean {
        val player = MixedSession.player ?: throw LibraryReplaced()
        val revision = MixedSession.revision
        val spotifyRequest = app.playbackHandoff.spotifyRequestRevision
        fun checkOwner() {
            if (model != null || MixedSession.queue !== this || player !== MixedSession.player ||
                revision != MixedSession.revision || spotifyRequest != app.playbackHandoff.spotifyRequestRevision)
                throw LibraryReplaced()
        }
        val row = when (track.platform) {
            Platform.QQ -> {
                val qq = track.qq ?: return false
                if (!app.qqMusic.owns(qq.sourceId)) return false
                withContext(Dispatchers.IO) { app.repository.dao.insertCloud(listOf(qq)) }
                checkOwner()
                if (!app.qqMusic.owns(qq.sourceId)) return false
                qq
            }
            Platform.KUGOU -> {
                checkOwner()
                val song = track.kg ?: return false
                app.kugou.select(listOf(song), 0)?.rows?.singleOrNull() ?: return false
            }
            else -> return false // Spotify requires its Activity-owned provider.
        }
        app.playbackHandoff.requestLibrary()
        player.repeatMode = Player.REPEAT_MODE_OFF
        player.setMediaItem(row.mediaItem())
        mediaId = row.id
        player.prepare()
        player.play()
        return true
    }

    private suspend fun observe(track: UnifiedTrack, previewAlternatives: List<UnifiedTrack>): UnifiedStatus {
        var checkedPreview = false
        var waitingSince = SystemClock.elapsedRealtime()
        while (true) {
            val now = SystemClock.elapsedRealtime()
            val provider = remote
            val state: UnifiedStatus
            val duration: Long
            val position: Long
            if (provider != null) {
                if (provider !== spotify()) return UnifiedStatus.REPLACED
                state = provider.unifiedStatus(track)
                if (state == UnifiedStatus.SUSPENDED) {
                    problem = R.string.queue13_stop_failed
                    return state
                }
                duration = track.song.ms
                position = provider.unifiedPosition(track)
            } else {
                val player = library() ?: return UnifiedStatus.REPLACED
                state = queueLibraryState(player.playbackState, player.playWhenReady,
                    player.isPlaying, player.playerError != null)
                preview = track.platform == Platform.KUGOU &&
                    player.currentMediaItem?.mediaId?.let { it in app.kugou.previews.value } == true
                if (preview && !checkedPreview && state != UnifiedStatus.PAUSED) {
                    checkedPreview = true
                    // An actual trial is known only after stream resolution.
                    // Stop it before starting an eligible copy of the same
                    // recording, even if this poll already caught STATE_ENDED.
                    if (previewAlternatives.any { valid(it) }) {
                        if (library() !== player) return UnifiedStatus.REPLACED
                        if (player.playWhenReady || player.playbackState == Player.STATE_ENDED) {
                            return UnifiedStatus.FAILED
                        }
                        checkedPreview = false
                    }
                }
                duration = player.duration.takeIf { it > 0 } ?: track.song.ms
                position = player.currentPosition
            }
            if (duration > 0L) fraction = (position.toFloat() / duration).coerceIn(0f, 1f)
            playing = state == UnifiedStatus.PLAYING
            loading = state == UnifiedStatus.STARTING
            if (!loading && !playing && state != UnifiedStatus.PAUSED) return state
            if (!loading) waitingSince = now
            else if (now - waitingSince > 30_000L) return UnifiedStatus.FAILED
            delay(400L)
        }
    }
}
