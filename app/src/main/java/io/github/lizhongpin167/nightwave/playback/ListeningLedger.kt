package io.github.lizhongpin167.nightwave.playback

import io.github.lizhongpin167.nightwave.data.trackId
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// Spotify has no Room row. This hint is only held in today's memory, never written to the day file.
internal data class SpotifyListeningArt(val owner: String, val image: String)

internal data class ListeningSong(
    val key: String,
    val sourceId: String,
    val title: String,
    val artist: String,
    val listenedMs: Long,
    val lastPlayedAtMs: Long,
    val spotifyArt: SpotifyListeningArt? = null,
    val kugouArt: KgListeningArt? = null
)

internal data class ListeningDay(val date: LocalDate, val songs: List<ListeningSong> = emptyList()) {
    val songCount get() = songs.size
    val totalMs = songs.sumOf { it.listenedMs }
}

// The real source ID is used only in the digest. Never expose an account or server ID as a label.
internal fun listeningSource(sourceId: String): String = when (val kind = sourceId.substringBefore(':')) {
    "qqmusic", "spotify", "local", "apple", "js", "kugou" -> kind
    else -> "server"
}

private val privateData = Regex(
    """(?i)^(?:/[^/]+/|//|[a-z]:[\\/]|\\\\)|://|bearer\s+|(?:token|cookie|authorization|password|secret)\s*[:=]"""
)

internal fun String.listeningLabel(fallback: String) = trim().take(256)
    .takeUnless { it.isBlank() || privateData.containsMatchIn(it) } ?: fallback

// Only this small projection crosses the player boundary, never a Track, path or provider payload.
internal data class ListeningTrack(val sourceId: String, val id: String, val title: String, val artist: String,
                                   val spotifyArt: SpotifyListeningArt? = null,
                                   val kugouArt: KgListeningArt? = null,
                                   val legacyKey: String? = null) {
    fun entry() = ListeningSong(
        key = trackId(sourceId, id),
        sourceId = listeningSource(sourceId),
        title = title.listeningLabel("未命名歌曲"),
        artist = artist.listeningLabel("未知歌手"),
        listenedMs = 0,
        lastPlayedAtMs = 0,
        spotifyArt = spotifyArt,
        kugouArt = kugouArt
    )
}

/** A single consumer owns this ledger. Restoring it never restores an open playing interval. */
internal class ListeningLedger(initial: ListeningDay) {
    var day = initial
        private set
    private var current: ListeningSong? = null
    private var owner: Any? = null
    private var previousMs = 0L
    val playing get() = current != null

    // A null owner is a clock tick. A null track from the active owner closes its interval.
    // Return true at a day/track boundary so the writer can checkpoint immediately.
    fun accept(
        elapsedMs: Long, wallMs: Long, zone: ZoneId,
        sender: Any? = null, track: ListeningTrack? = null
    ): Boolean {
        val date = Instant.ofEpochMilli(wallMs).atZone(zone).toLocalDate()
        val rolled = day.date != date
        var delta = (elapsedMs - previousMs).coerceAtLeast(0L)
        previousMs = elapsedMs
        if (rolled) {
            day = ListeningDay(date)
            // The sample can straddle local midnight, including days with a DST change.
            val midnight = date.atStartOfDay(zone).toInstant().toEpochMilli()
            delta = minOf(delta, wallMs - midnight)
        }

        val active = current
        if (active != null && delta > 0) {
            val songs = day.songs
            val before = songs.firstOrNull { it.key == active.key }
            val updated = active.copy(listenedMs = (before?.listenedMs ?: 0L) + delta, lastPlayedAtMs = wallMs,
                kugouArt = active.kugouArt?.withFallback(before?.kugouArt))
            day = ListeningDay(date, listOf(updated) + songs.filterNot { it.key == active.key })
        }

        // A delayed pause/destroy from another engine must not stop the new owner.
        if (sender == null || (track == null && sender !== owner)) return rolled
        current = track?.entry()
        // KG12 stored a digest of the temporary Media3 queue id as a "server" song.
        // Only an exact old queue key is evidence; never infer an origin from a title.
        val next = current
        if (next?.sourceId == "kugou" && track?.legacyKey != null) {
            val previous = day.songs.firstOrNull { it.sourceId == "server" && it.key == track.legacyKey }
            if (previous != null) {
                val same = day.songs.firstOrNull { it.key == next.key }
                val merged = next.copy(listenedMs = previous.listenedMs + (same?.listenedMs ?: 0L),
                    lastPlayedAtMs = maxOf(previous.lastPlayedAtMs, same?.lastPlayedAtMs ?: 0L))
                day = ListeningDay(date, (day.songs.filterNot { it == previous || it == same } + merged)
                    .sortedByDescending { it.lastPlayedAtMs })
            }
        }
        owner = if (current == null) null else sender
        return rolled || active?.key != current?.key
    }
}
