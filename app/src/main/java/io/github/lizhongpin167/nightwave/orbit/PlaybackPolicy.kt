package io.github.lizhongpin167.nightwave.orbit

import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.ui.Playing
import io.github.lizhongpin167.nightwave.ui.PlaybackDevice
import io.github.lizhongpin167.nightwave.ui.QueueOwner
import io.github.lizhongpin167.nightwave.ui.QueueCursor

/** SDK events remain live. Polling is only a fallback; null suspends it entirely. */
internal fun samplePeriod(local: Boolean, visible: Boolean, playing: Boolean): Long? = when {
    !visible && (!local || !playing) -> null
    !visible -> 5000L
    local -> if (playing) 1500L else 7500L
    else -> if (playing) 4500L else 12000L
}

/** Entries, not URIs, are ordered. A confirmed renderer owns exactly one window. */
internal class OrbitQueue private constructor(
    val rows: List<Row>, val ids: List<String>, val index: Int,
    private val start: Int, private val device: String?
) {
    constructor(input: List<Row>, startIndex: Int = 0) : this(
        if (input.getOrNull(startIndex)?.uri.isNullOrBlank()) -1
        else input.subList(0, startIndex).count { !it.uri.isNullOrBlank() },
        input.filterNot { it.uri.isNullOrBlank() }
    )
    private constructor(selected: Int, rows: List<Row>) :
        this(rows, rows.map { requireNotNull(it.uri) }, selected, selected, null)

    fun at(selected: Int): OrbitQueue = if (selected in ids.indices)
        OrbitQueue(rows, ids, selected, selected, device) else OrbitQueue(emptyList())

    fun shuffled(): OrbitQueue {
        if (index !in ids.indices) return this
        val rest = rows.toMutableList()
        val head = rest.removeAt(index)
        rest.shuffle()
        rest.add(0, head)
        return OrbitQueue(rest)
    }

    fun window(loop: Boolean = false) = playWindow(ids, index, loop)

    private fun matches(now: Now, at: Int) = now.context == null && (device == null || now.phone == device) &&
        ids.getOrNull(at)?.let { it == now.original || it == now.row.uri } == true

    fun cursor(now: Now?) = QueueCursor(rows.size, if (now != null && matches(now, index)) index else -1)

    fun stepIndex(now: Now, forward: Boolean): Int? {
        if (now.shuffle || !matches(now, index)) return null
        if (forward) return (index + 1) % rows.size
        return if (index > 0) index - 1 else rows.lastIndex.takeIf { now.repeat == "context" }
    }

    // Do not reattach by searching for the URI: another playlist can contain the same song.
    fun observe(previous: Now?, current: Now): OrbitQueue {
        if (ids.isEmpty()) return this
        val same = matches(current, index)
        if (previous == null) return if (same) OrbitQueue(rows, ids, index, start, current.phone) else OrbitQueue(emptyList())
        if (previous.phone != current.phone || !matches(previous, index)) return OrbitQueue(emptyList())
        val next = if (index == rows.lastIndex && current.repeat == "context") 0 else index + 1
        // The SDK only supplies a track URI. A restart near the end disambiguates adjacent copies.
        val atEnd = previous.row.duration > 0 && previous.pos >= previous.row.duration - 8000
        val restarted = current.pos <= 4000 && current.pos < previous.pos
        if (atEnd && current.repeat != "track" && !current.shuffle && matches(current, next) &&
            (!same || restarted)) return OrbitQueue(rows, ids, next, start, current.phone)
        if (!same) return OrbitQueue(emptyList())
        return if (device != null) this else OrbitQueue(rows, ids, index, start, current.phone)
    }

    fun needsRefill(now: Now): Boolean {
        if (!now.playing || now.shuffle || now.repeat == "track" || !matches(now, index) ||
            device != now.phone || now.pos < 0 || now.row.duration - now.pos < 1600) return false
        val loop = now.repeat == "context"
        if (ids.size <= WINDOW_SIZE || (!loop && start + WINDOW_SIZE >= ids.size)) return false
        val offset = Math.floorMod(index - start, ids.size)
        return offset in (WINDOW_SIZE - 3) until WINDOW_SIZE
    }
}

private fun Row.metadata() = Track(id = uri.orEmpty(), sourceId = "spotify", path = "", title = title,
    artist = subtitle, cover = image.orEmpty(), duration = duration.toLong(), album = album.orEmpty())

internal fun standby(rows: List<Row>, last: String?): Playing {
    val recent = last?.takeIf { it.isNotBlank() }?.let { id -> rows.firstOrNull { it.uri == id } }
    val row = recent ?: rows.firstOrNull { !it.uri.isNullOrBlank() && !it.image.isNullOrBlank() }
        ?: rows.firstOrNull { !it.uri.isNullOrBlank() } ?: return Playing()
    val item = row.metadata()
    return Playing(id = item.id, metadata = item, duration = item.duration, canSeek = false,
        canNext = false, canPrevious = false, standbyLabel = if (recent != null) "上次播放" else "最近收藏")
}

internal fun Now.snapshot(cursor: QueueCursor): Playing {
    val item = row.metadata()
    // A Connect session started elsewhere has its own navigation, not our last playlist.
    return Playing(id = item.id, playing = playing, playRequested = playing, duration = item.duration,
        shuffle = shuffle, repeat = repeat.mediaRepeat(),
        canNext = cursor.valid || row.uri != null, canSeek = item.duration > 0, metadata = item)
}

/** The foreground UI can control Connect without owning a local media session. */
internal fun previewState(now: Now, device: String, data: com.google.gson.JsonObject? = null): Playing {
    fun allowed(op: String) = data != null && remoteAllowed(data, now.phone, op)
    return now.snapshot(QueueCursor(0, -1)).copy(previewDevice = device,
        device = PlaybackDevice(now.phone, device, true), queueOwner = QueueOwner.REMOTE_DEVICE,
        canToggle = allowed(if (now.playing) "pause" else "play"),
        canSeek = now.row.duration > 0 && allowed("seek"),
        canChangeMode = allowed("mode"),
        canNext = allowed("next"), canPrevious = allowed("previous"))
}

internal fun remoteAllowed(data: com.google.gson.JsonObject, id: String, op: String): Boolean {
    val device = data.obj("device") ?: return false
    if (id.isBlank() || device.str("id") != id || device.str("is_active") != "true" ||
        previewDevice(data) == null || data.str("currently_playing_type")?.let { it != "track" } == true
    ) return false
    val restriction = when (op) {
        "play" -> "resuming"
        "pause" -> "pausing"
        "previous" -> "skipping_prev"
        "next" -> "skipping_next"
        "seek" -> "seeking"
        "mode" -> {
            val denied = data.obj("actions")?.obj("disallows")
            return data.str("shuffle_state") in setOf("true","false") &&
                data.str("repeat_state") in setOf("off","context","track") &&
                listOf("toggling_shuffle","toggling_repeat_context","toggling_repeat_track")
                    .none { denied?.str(it) == "true" }
        }
        else -> return false
    }
    return data.obj("actions")?.obj("disallows")?.str(restriction) != "true"
}

internal fun previewDevice(data: com.google.gson.JsonObject): String? {
    val device = data.obj("device") ?: return null
    if (device.str("is_private_session") != "false" || device.str("is_restricted") != "false") return null
    return device.str("name")?.takeIf { it.isNotBlank() } ?: "Spotify Connect"
}
