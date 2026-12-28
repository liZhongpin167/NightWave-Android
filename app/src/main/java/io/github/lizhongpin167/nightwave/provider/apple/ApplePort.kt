package io.github.lizhongpin167.nightwave.provider.apple

import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.ui.*
import kotlinx.coroutines.flow.MutableStateFlow

internal val appleEnabled get() = io.github.lizhongpin167.nightwave.BuildConfig.MUSIC_TOKEN_ENDPOINT.isNotBlank()

internal interface AppleAudio {
    val playing: Boolean
    val position: Long
    fun start(catalogId: String)
    fun resume()
    fun pause()
    fun seek(ms: Long)
    fun release()
}

// Only an explicit song tap or a transport action starts the SDK. Library identifiers
// (i.xxx) and artwork URLs are not playable media.
internal class ApplePort : PlayerPort {
    override val state = MutableStateFlow(Playing())
    override val position = MutableStateFlow(0L)
    override val actions = PlayerActions(source = "Apple Music")
    private var audio: AppleAudio? = null
    private var queue = emptyList<Track>()
    private var index = -1

    fun attach(engine: AppleAudio) {
        clear()
        audio = engine
    }

    fun select(rows: List<Track>, track: Track) {
        if (audio == null || track.remoteId.isBlank()) return
        val playable = rows.filter { it.remoteId.isNotBlank() }
        val at = playable.indexOfFirst { it.id == track.id }
        if (at < 0) return
        queue = playable
        start(at)
    }

    private fun start(at: Int) {
        val track = queue.getOrNull(at) ?: return
        val engine = audio ?: return
        index = at
        position.value = 0
        state.value = Playing(id = track.id, duration = track.duration, metadata = track,
            buffering = true, canPrevious = at > 0, canNext = at < queue.lastIndex,
            canChangeMode = false, canSeek = track.duration > 0, canToggle = false)
        guarded { engine.start(track.remoteId) }
    }

    private inline fun guarded(block: () -> Unit) {
        try { block() } catch (_: Exception) { failed() }
    }

    fun failed() {
        if (audio == null) return
        state.value = state.value.copy(playing = false, buffering = false, canToggle = false,
            canSeek = false, error = "播放失败，请检查 Apple Music 订阅、网络或歌曲可用性。")
    }

    fun update() {
        val engine = audio ?: return
        val old = state.value
        if (index < 0 || old.error.isNotEmpty()) return
        guarded {
            val playing = engine.playing
            if (old.buffering && !playing) return
            position.value = engine.position.coerceAtLeast(0)
            state.value = old.copy(playing = playing, buffering = false, canToggle = true)
        }
    }

    override fun toggle() = guarded {
        val engine = audio ?: return
        if (state.value.capabilities.canToggle) {
            if (engine.playing) engine.pause() else engine.resume()
        }
    }
    override fun seek(value: Long) = guarded {
        val old = state.value
        if (old.capabilities.canSeek && !old.buffering) audio?.seek(value.coerceIn(0L, old.duration))
    }
    override fun previous() = start(index - 1)
    override fun next() = start(index + 1)
    fun clear(signOut: Boolean = false) {
        val last = audio
        audio = null
        queue = emptyList()
        index = -1
        position.value = 0
        state.value = Playing()
        runCatching { if (signOut && last is AppleWeb) last.signOut() else last?.release() }
    }
}
