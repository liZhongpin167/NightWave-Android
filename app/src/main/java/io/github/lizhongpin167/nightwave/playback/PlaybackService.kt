package io.github.lizhongpin167.nightwave.playback

import androidx.core.net.toUri
import androidx.core.content.edit
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.*
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.*
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.R
import java.io.File
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.data.RadioCandidate
import kotlinx.coroutines.*
import org.json.JSONArray

internal fun List<RadioCandidate>.nextRadio(history: Set<String>, current: String, join: Boolean): Pair<String, Boolean>? {
    val unheard = filterNot { it.id in history }
    val pool = unheard.ifEmpty { filterNot { it.id == current } }
    // Bridge local albums with a local track; subsequent choices span all sources.
    val pick = if (join && any { it.id == current && it.offline }) pool.filter { it.offline }.randomOrNull() else null
    return (pick ?: pool.randomOrNull())?.let { it.id to unheard.isEmpty() }
}

private const val ROAM = "nightwave.roam"
private val MediaItem?.roam get() = this?.mediaMetadata?.extras?.getString(ROAM)
fun Track.mediaItem(fromAlbum: Boolean = false, radio: Boolean = false): MediaItem = MediaItem.Builder().setMediaId(id).setUri("nightwave://track/$id")
    .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(artist).setAlbumTitle(album)
        .apply {
            if (fromAlbum || radio) setExtras(Bundle().apply { putString(ROAM, if (fromAlbum) "album" else "radio") })
            if (cover.isNotBlank()) {
                // Cached covers are raw paths; a literal # or ? is part of the filename.
                setArtworkUri(if (cover.startsWith('/')) Uri.fromFile(File(cover)) else cover.toUri())
            }
        }.build()).build()

internal fun restoredQueueIndex(order: List<String>, index: Int, id: String?, available: Set<String>): Int {
    // Older versions only stored currentId. Preserve the exact occurrence when an index is available.
    val original = if (index in order.indices && (id == null || order[index] == id)) index
        else order.indexOfFirst { it == id }
    if (original < 0 || order[original] !in available) return 0
    return (0 until original).count { order[it] in available }
}

internal fun manualWrapIndex(
    count: Int, first: Int, hasNext: Boolean, canJump: Boolean, radio: Boolean
): Int? = first.takeIf { !hasNext && canJump && !radio && it in 0 until count }

/** Session-only manual next: don't invent a timeline successor for preload, crossfade or auto-advance. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class ManualNextPlayer(engine: Player) : ForwardingSimpleBasePlayer(engine) {
    private fun wrapIndex(): Int? = with(player) {
        manualWrapIndex(mediaItemCount, currentTimeline.getFirstWindowIndex(shuffleModeEnabled),
            hasNextMediaItem(), !isPlayingAd && isCommandAvailable(Player.COMMAND_SEEK_TO_MEDIA_ITEM),
            currentMediaItem.roam == "radio")
    }

    override fun getState(): SimpleBasePlayer.State {
        val state = super.getState()
        if (wrapIndex() == null) return state
        val commands = state.availableCommands.buildUpon()
            .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM).add(Player.COMMAND_SEEK_TO_NEXT).build()
        return state.buildUpon().setAvailableCommands(commands).build()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        if (seekCommand == Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM || seekCommand == Player.COMMAND_SEEK_TO_NEXT) {
            val first = wrapIndex()
            if (first != null) return super.handleSeek(first, C.TIME_UNSET, Player.COMMAND_SEEK_TO_MEDIA_ITEM)
        }
        return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private lateinit var player: ExoPlayer
    private var session: MediaSession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private var lastId = ""
    private var sleepEnd = 0L
    private var normalVolume = 1f
    private var restoringQueue = false
    private val app get() = application as NightWaveApp
    private val pulse = object : Runnable {
        override fun run() {
            if(sleepEnd > 0) {
                val left = sleepEnd - android.os.SystemClock.elapsedRealtime()
                if(left <= 0) { player.pause(); player.volume = normalVolume; sleepEnd = 0 }
                else if(left < 30000) player.volume = normalVolume * (left / 30000f)
            }
            handler.postDelayed(this, mix())
        }
    }
    override fun onCreate() {
        super.onCreate()
        // Keep Media3's existing channel, notification id and command routing.
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this)
            .setChannelName(R.string.nw_media_channel).build().apply {
                setSmallIcon(R.drawable.ic_nw_media)
            })
        setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_NEVER)
        player = engine(true)
        val covers = DataSourceBitmapLoader(DataSourceBitmapLoader.DEFAULT_EXECUTOR_SERVICE.get(),
            DefaultDataSource.Factory(this), null, 512)
        session = MediaSession.Builder(this, ManualNextPlayer(player))
            .setSessionActivity(playbackActivity())
            .setBitmapLoader(CacheBitmapLoader(covers))
            .setCallback(object : MediaSession.Callback {
            override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
                MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(
                    MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(SessionCommand("SLEEP", Bundle.EMPTY)).build()).build()
            override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
                if(customCommand.customAction == "SLEEP") {
                    cancelMix()
                    val minutes = args.getInt("minutes").coerceIn(0, 180)
                    if(sleepEnd > 0) player.volume = normalVolume
                    normalVolume = player.volume
                    sleepEnd = if(minutes > 0) android.os.SystemClock.elapsedRealtime() + minutes * 60000L else 0
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
            }
        }).build()
        player.addListener(observer)
        scope.launch {
            app.preferences.appearance.collect { a ->
                tone = Tone(a)
                if (overlap != a.fadeSeconds*1000L || preload != a.preload) {
                    cancelMix()
                    overlap = a.fadeSeconds*1000L
                    preload = a.preload
                    player.preloadConfiguration = preloadConfig()
                }
            }
        }
        scope.launch {
            val prefs = getSharedPreferences("queue", MODE_PRIVATE)
            val ids = runCatching { JSONArray(prefs.getString("ids", "[]")) }.getOrDefault(JSONArray())
            val currentId = prefs.getString("currentId", null)
            val savedIndex = prefs.getInt("index", -1)
            val order = (0 until ids.length()).map { ids.optString(it) }
            val (tracks, startIndex) = withContext(Dispatchers.IO) {
                val byId = order.chunked(500).flatMap { app.repository.dao.tracksByIds(it) }.associateBy(Track::id)
                order.mapNotNull(byId::get) to restoredQueueIndex(order, savedIndex, currentId, byId.keys)
            }
            if(tracks.isNotEmpty() && player.mediaItemCount == 0) {
                restoringQueue = true
                player.repeatMode = prefs.getInt("repeat", Player.REPEAT_MODE_OFF)
                player.shuffleModeEnabled = prefs.getBoolean("shuffle", false)
                val albumIds = prefs.getStringSet("album", emptySet()).orEmpty()
                val roam = prefs.getBoolean(ROAM, false)
                player.setMediaItems(tracks.map { it.mediaItem(it.id in albumIds, roam) }, startIndex, 0L)
                restoringQueue = false
                saveQueue()
            }
        }
        handler.post(pulse)
    }
    @Volatile private var tone = Tone(1f,1f,1f,false)
    private var preload = false
    private var overlap = 0L
    private var pending: ExoPlayer? = null
    private var outgoing: ExoPlayer? = null
    private var fadeDuration = 0L
    private var mixBase = 1f
    private val music = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()
    private fun engine(primary:Boolean) = ExoPlayer.Builder(this, Studio(this) { tone })
        .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory { TrackDataSource(app) })
        .build().apply {
            setAudioAttributes(music, primary)
            setHandleAudioBecomingNoisy(primary)
            setWakeMode(C.WAKE_MODE_LOCAL)
            preloadConfiguration = preloadConfig()
        }
    private fun preloadConfig() = if (preload && overlap == 0L) ExoPlayer.PreloadConfiguration(5_000_000L)
        else ExoPlayer.PreloadConfiguration.DEFAULT

    private fun cancelMix() {
        pending?.release()
        pending = null
        outgoing?.let {
            it.release()
            player.volume = mixBase
        }
        outgoing = null
    }

    // A standby decoder is prepared only near the end. Switch the session instead
    // of re-seeking the audible stream. A late decoder leaves normal playback intact.
    private fun mix(): Long {
        if (!player.isPlaying || overlap == 0L || sleepEnd > 0L) return 500
        outgoing?.let { old ->
            val p = (player.currentPosition.toFloat()/fadeDuration).coerceIn(0f,1f)
            if(p>=1f || !old.isPlaying) cancelMix()
            else {
                old.volume = mixBase * kotlin.math.sqrt(1f-p)
                player.volume = mixBase * kotlin.math.sqrt(p)
            }
            return 25
        }
        val next = player.nextMediaItemIndex
        val left = player.duration - player.currentPosition
        val warmup = if (preload) 6000 else 1200
        if(next < 0 || next == player.currentMediaItemIndex || player.repeatMode == Player.REPEAT_MODE_ONE ||
            left <= 0 || player.duration < overlap*2 || left > overlap+warmup) return 350
        val incoming = pending ?: engine(false).also { standby ->
            pending = standby
            standby.volume = 0f
            standby.setMediaItems(List(player.mediaItemCount) { player.getMediaItemAt(it) }, next, 0L)
            standby.shuffleModeEnabled = player.shuffleModeEnabled
            standby.repeatMode = player.repeatMode
            standby.prepare()
        }
        if (left <= overlap && left >= 350 && incoming.playbackState == Player.STATE_READY &&
            incoming.duration > left*2 && incoming.currentMediaItemIndex == next) {
            val old = player
            mixBase = old.volume
            fadeDuration = left
            old.removeListener(observer)
            old.setPauseAtEndOfMediaItems(true)
            old.setAudioAttributes(music,false)
            incoming.setAudioAttributes(music,true)
            incoming.setHandleAudioBecomingNoisy(true)
            pending = null
            player = incoming
            player.volume = .01f * mixBase
            player.play()
            session?.setPlayer(ManualNextPlayer(player))
            player.addListener(observer)
            observer.onMediaItemTransition(player.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
            extendAlbum()
            outgoing = old
            if (!player.isPlaying) cancelMix()
        }
        return if (left > overlap + 300) 180 else 25
    }
    private var refill: Job? = null
    private val unreachable = mutableSetOf<String>()

    // Stay in the service so screen-off playback, the lock screen and crossfade
    // all see the same queue. Never infer an album from a one-song playlist.
    private fun extendAlbum() {
        refill?.cancel()
        val current = player.currentMediaItem ?: return
        if (current.roam == null) return
        val retry = current.roam == "radio" && player.playerError?.let { error ->
            generateSequence<Throwable>(error) { it.cause }.any { it is java.net.ConnectException ||
                it is java.net.SocketTimeoutException || it is java.net.UnknownHostException }
        } == true
        if (current.roam == "album" && (player.repeatMode != Player.REPEAT_MODE_OFF || player.shuffleModeEnabled)) {
            val tail = (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).roam == "radio" }
            if (tail != null) player.removeMediaItems(tail, player.mediaItemCount)
        }
        if (!player.playWhenReady || (!retry && player.playbackState == Player.STATE_IDLE) ||
            player.repeatMode != Player.REPEAT_MODE_OFF || player.hasNextMediaItem()) return
        // Media3 may insert shuffled additions *before* the current song.
        // In shuffle mode wait for the real end, then start a fresh shuffled list.
        val shuffle = player.shuffleModeEnabled
        if (shuffle && !retry && player.playbackState != Player.STATE_ENDED) return
        val history = (0 until player.mediaItemCount).mapTo(hashSetOf()) { player.getMediaItemAt(it).mediaId }
        refill = scope.launch {
            val dao = app.repository.dao
            val plugins = app.cloud.plugins.value.filter { it.enabled }.map { it.id }
            val candidates = dao.radioCandidates(plugins)
            if (retry) {
                val failed = candidates.find { it.id == current.mediaId && !it.offline } ?: return@launch
                unreachable.add(failed.sourceId)
            }
            val blocked = unreachable.toSet()
            val (id, restart) = withContext(Dispatchers.Default) {
                candidates.filter { it.offline || it.sourceId !in blocked }
                    .nextRadio(history, current.mediaId, current.roam == "album")
            } ?: return@launch
            val next = dao.track(id)?.mediaItem(radio = true) ?: return@launch
            if (!player.playWhenReady || player.currentMediaItem != current) return@launch
            // Keep the current decoder running, even across the round boundary.
            val ended = player.playbackState == Player.STATE_ENDED
            if (restart && player.currentMediaItemIndex > 0 && !shuffle)
                player.removeMediaItems(0, player.currentMediaItemIndex)
            if (shuffle || retry) {
                player.setMediaItem(next)
                player.prepare()
            } else {
                player.addMediaItem(next)
                if (ended) player.seekToNextMediaItem()
            }
        }
    }

    private val observer = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED,
                    Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                    Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED)) extendAlbum()
            }
            override fun onIsPlayingChanged(isPlaying:Boolean) {
                if (!isPlaying) cancelMix()
            }
            override fun onPositionDiscontinuity(oldPosition:Player.PositionInfo,newPosition:Player.PositionInfo,reason:Int) {
                if(reason == Player.DISCONTINUITY_REASON_SEEK) cancelMix()
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                cancelMix(); saveQueue()
                if (mediaItem.roam != "radio") unreachable.clear()
                val id = mediaItem?.mediaId.orEmpty()
                val previousId = lastId
                lastId = id
                if (id.isEmpty() || id == previousId || restoringQueue) return
                scope.launch {
                    val track = withContext(Dispatchers.IO) { app.repository.dao.track(id) } ?: return@launch
                    withContext(Dispatchers.IO) { app.repository.recordRecent(track)
                        if (track.sourceId.startsWith("qqmusic:")) return@withContext
                        if (track.sourceId.startsWith("js:")) {
                            val plugin = app.cloud.enabled(track.sourceId)
                            if (plugin != null && track.lyrics.isBlank()) runCatching {
                                val lyrics = app.cloud.provider(plugin).lyrics(track)
                                if (lyrics.isNotBlank()) app.repository.dao.cloudLyrics(id,lyrics)
                            }
                        } else {
                            val source = app.repository.dao.source(track.sourceId)
                            if (source?.kind == "FNMUSIC" && track.lyrics.isBlank()) {
                                val lyrics = try { app.remote.fnMusic.lyrics(source, track.remoteId) }
                                    catch (_: java.io.IOException) { "" }
                                if (lyrics.isNotBlank()) app.repository.dao.cloudLyrics(id, lyrics)
                            }
                            app.repository.enrich(id)
                        } }
                }
            }
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                // Appending the next radio song must not chop off an active fade.
                if (outgoing == null) cancelMix()
                saveQueue()
            }
            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) { cancelMix(); saveQueue() }
            override fun onRepeatModeChanged(repeatMode: Int) { cancelMix(); saveQueue() }
        }
    private fun saveQueue() {
        if (restoringQueue) return
        val ids = JSONArray()
        val album = mutableSetOf<String>()
        for (i in 0 until player.mediaItemCount) {
            val item = player.getMediaItemAt(i)
            ids.put(item.mediaId)
            if (item.roam == "album") album.add(item.mediaId)
        }
        getSharedPreferences("queue", MODE_PRIVATE).edit { putString("ids", ids.toString())
            .putBoolean(ROAM, player.currentMediaItem.roam != null).putStringSet("album", album)
            .putInt("index", player.currentMediaItemIndex)
            .putString("currentId", player.currentMediaItem?.mediaId).remove("position")
            .putInt("repeat", player.repeatMode).putBoolean("shuffle", player.shuffleModeEnabled) }
    }
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session
    override fun onTaskRemoved(rootIntent: Intent?) { if(!player.playWhenReady) stopSelf() }
    override fun onDestroy() { handler.removeCallbacks(pulse); cancelMix(); session?.release(); player.release(); scope.cancel(); super.onDestroy() }
}
