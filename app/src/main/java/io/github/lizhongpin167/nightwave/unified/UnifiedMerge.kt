package io.github.lizhongpin167.nightwave.unified

import io.github.lizhongpin167.nightwave.sync.Platform
import io.github.lizhongpin167.nightwave.sync.Signature
import io.github.lizhongpin167.nightwave.sync.exactKgId

private val spotifyTrack = Regex("spotify:track:[A-Za-z0-9]{22}")
private val UnifiedTrack.sourceKey get() = Triple(platform, owner, key)

// Check the payload as well as the wrapper: a cache entry from a prior login must
// not become playable just because its wrapper now bears the new account's name.
private val UnifiedTrack.hasIdentity: Boolean
    get() = owner.isNotBlank() && key.isNotBlank() && key == key.trim() && when (platform) {
        Platform.QQ -> qq?.let { it.sourceId == owner && it.remoteId == key } == true
        Platform.KUGOU -> kg?.track?.identity?.let {
            it.sourceId == "com.musicone.source.kugou" && it.accountId == owner && it.remoteId == key
        } == true
        Platform.SPOTIFY -> spotify?.uri == key
        Platform.LOCAL -> false
    }

internal fun UnifiedTrack.belongsTo(owners: Map<Platform, String?>): Boolean =
    owners[platform] == owner && hasIdentity

// Static eligibility only. Account entitlements, the actual stream quality and
// whether the stream is a preview are resolved by the provider at playback.
private val UnifiedTrack.playable: Boolean
    get() = hasIdentity && when (platform) {
        Platform.QQ -> !qq?.id.isNullOrBlank()
        Platform.KUGOU -> kg?.access?.playable == true && exactKgId(key)
        Platform.SPOTIFY -> spotifyTrack.matches(key)
        Platform.LOCAL -> false
    }

internal fun UnifiedGroup.ranked(preferred: Platform?): List<UnifiedTrack> =
    sources.filter { it.playable }.sortedBy {
        when {
            it.platform == preferred -> 0
            it.kg?.access?.trialAvailable == true -> 2
            else -> 1
        }
    }

private const val MAX_DELTA_MS = 2_000L
private const val AMBIGUITY_MS = 8_000L

private class MergeEntry(val index: Int, val row: UnifiedTrack) {
    val signature = Signature(row.song)
    val matches = ArrayList<MergeEntry>(2)
    var used = false
}

// Same windows as selectRecording: an unknown duration or another candidate
// within 8 s can prevent a confident match. Only a unique hit within 2 s wins.
// Binary search works even for thousands of identically titled entries.
private fun List<MergeEntry>.uniqueNear(ms: Long): MergeEntry? {
    if (first().signature.ms <= 0) return null
    var low = 0
    var high = size
    while (low < high) {
        val mid = (low + high) ushr 1
        if (this[mid].signature.ms < ms - AMBIGUITY_MS) low = mid + 1 else high = mid
    }
    val first = getOrNull(low) ?: return null
    if (kotlin.math.abs(first.signature.ms - ms) > MAX_DELTA_MS) return null
    if (low + 1 < size && this[low + 1].signature.ms - ms <= AMBIGUITY_MS) return null
    return first
}

private fun linkRecordings(bucket: List<MergeEntry>) {
    if (bucket.size < 2) return
    val platforms = bucket.sortedBy { it.signature.ms }.groupBy { it.row.platform }
    if (platforms.size == 1) return
    for ((platform, candidates) in platforms) {
        val albums = candidates.groupBy { it.signature.album }
        for (entry in bucket) {
            if (entry.row.platform == platform) continue
            val song = entry.signature
            if (song.ms <= 0 || song.album.isEmpty()) continue
            val other = albums[song.album]?.uniqueNear(song.ms) ?: candidates.uniqueNear(song.ms) ?: continue
            if (song.sameEdition(other.signature)) entry.matches.add(other)
        }
    }
}

// Callers filter with belongsTo against the current account snapshot before merging.
// Preserve shelf order, including for singletons with incomplete recording metadata.
internal fun mergeTracks(rows: List<UnifiedTrack>): List<UnifiedGroup> {
    val unique = linkedMapOf<Triple<Platform, String, String>, UnifiedTrack>()
    val conflicting = hashSetOf<Triple<Platform, String, String>>()
    for (row in rows) {
        if (!row.hasIdentity) continue
        val id = row.sourceKey
        val old = unique[id]
        if (old != null && old.song != row.song) conflicting.add(id)
        if (old == null || (!old.playable && row.playable)) unique[id] = row
    }
    val entries = unique.values.mapIndexed(::MergeEntry)
    entries.filter { it.signature.valid && (conflicting.isEmpty() || it.row.sourceKey !in conflicting) }
        .groupBy { it.signature.title to it.signature.artists }
        .values.forEach(::linkRecordings)

    return buildList {
        for (first in entries) {
            if (first.used) continue
            first.used = true
            val group = arrayListOf(first)
            // A ~ B and B ~ C need not imply A ~ C. Each source must uniquely
            // choose every other member in both directions. At most one per platform.
            for (other in first.matches.sortedBy { it.index }) {
                if (!other.used && group.all { other in it.matches && it in other.matches }) {
                    other.used = true
                    group.add(other)
                }
            }
            add(UnifiedGroup(group.map { it.row }))
        }
    }
}
