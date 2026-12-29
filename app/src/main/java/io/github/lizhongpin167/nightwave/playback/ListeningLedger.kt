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
    val spotifyArt: SpotifyListeningArt? = null
)

internal data class ListeningDay(val date: LocalDate, val songs: List<ListeningSong> = emptyList()) {
    val songCount get() = songs.size
    val totalMs = songs.sumOf { it.listenedMs }
}

// The real source ID is used only in the digest. Never expose an account or server ID as a label.
internal fun listeningSource(sourceId: String): String = when (val kind = sourceId.substringBefore(':')) {
    "qqmusic", "spotify", "local", "apple", "js" -> kind
    else -> "server"
}

private val privateData = Regex(
    """(?i)^(?:/[^/]+/|//|[a-z]:[\\/]|\\\\)|://|bearer\s+|(?:token|cookie|authorization|password|secret)\s*[:=]"""
)

internal fun String.listeningLabel(fallback: String) = trim().take(256)
    .takeUnless { it.isBlank() || privateData.containsMatchIn(it) } ?: fallback

// Only this small projection crosses the player boundary, never a Track, path or provider payload.
internal data class ListeningTrack(val sourceId: String, val id: String, val title: String, val artist: String,
                                   val spotifyArt: SpotifyListeningArt? = null) {
    fun entry() = ListeningSong(
        key = trackId(sourceId, id),
        sourceId = listeningSource(sourceId),
        title = title.listeningLabel("未命名歌曲"),
        artist = artist.listeningLabel("未知歌手"),
        listenedMs = 0,
        lastPlayedAtMs = 0,
        spotifyArt = spotifyArt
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
            val before = songs.firstOrNull { it.key == active.key }?.listenedMs ?: 0L
            val updated = active.copy(listenedMs = before + delta, lastPlayedAtMs = wallMs)
            day = ListeningDay(date, listOf(updated) + songs.filterNot { it.key == active.key })
        }

        // A delayed pause/destroy from another engine must not stop the new owner.
        if (sender == null || (track == null && sender !== owner)) return rolled
        current = track?.entry()
        owner = if (current == null) null else sender
        return rolled || active?.key != current?.key
    }
}
