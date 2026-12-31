package io.github.lizhongpin167.nightwave.provider.kugou

import com.musicone.source.sdk.SourceTrackDetails
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A short display-only view, never a membership index or a source for writes. */
internal class KgDisplayWindow {
    private val active = MutableStateFlow<String?>(null)
    val writing: StateFlow<String?> get() = active
    private val recent = MutableStateFlow<List<SourceTrackDetails>>(emptyList())
    val rows: StateFlow<List<SourceTrackDetails>> get() = recent

    fun busy(owner: String) = active.value == owner
    fun begin(owner: String) { check(owner.isNotBlank() && active.compareAndSet(null, owner)) }
    fun end(owner: String) { active.compareAndSet(owner, null) }

    @Synchronized fun remember(owner: String, track: SourceTrackDetails, present: Boolean) {
        if (owner.isBlank() || track.track.identity.accountId != owner ||
            track.track.identity.sourceId != "com.musicone.source.kugou") return
        val key = track.track.identity.remoteId
        if (key.isBlank()) return
        val left = forOwner(owner).filterNot { it.track.identity.remoteId.equals(key, true) }
        recent.value = if (present) (listOf(track) + left).take(100) else left
    }

    fun forOwner(owner: String) = recent.value.filter { it.track.identity.accountId == owner }
    @Synchronized fun forget() { recent.value = emptyList() }
}
