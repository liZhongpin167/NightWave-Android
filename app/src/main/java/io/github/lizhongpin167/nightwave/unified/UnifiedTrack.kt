package io.github.lizhongpin167.nightwave.unified

import com.musicone.source.sdk.SourceTrackDetails
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.orbit.Row
import io.github.lizhongpin167.nightwave.provider.kugou.coverUrl
import io.github.lizhongpin167.nightwave.sync.Platform
import io.github.lizhongpin167.nightwave.sync.Recording
import io.github.lizhongpin167.nightwave.sync.recording

/** The payload stays scoped to the originating session. No credentials or playback URLs. */
internal data class UnifiedTrack(
    val platform: Platform, val owner: String, val key: String, val song: Recording, val cover: String,
    val qq: Track? = null, val kg: SourceTrackDetails? = null, val spotify: Row? = null
)

internal data class UnifiedGroup(val sources: List<UnifiedTrack>)

internal fun Track.unified(owner: String) =
    UnifiedTrack(Platform.QQ, owner, remoteId, recording(), cover, qq = this)

internal fun SourceTrackDetails.unified(owner: String) =
    UnifiedTrack(Platform.KUGOU, owner, track.identity.remoteId, recording(), coverUrl, kg = this)

internal fun Row.unified(owner: String) =
    UnifiedTrack(Platform.SPOTIFY, owner, uri.orEmpty(), recording(), image.orEmpty(), spotify = this)
