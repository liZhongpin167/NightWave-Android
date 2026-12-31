package io.github.lizhongpin167.nightwave.unified

import io.github.lizhongpin167.nightwave.sync.Platform

internal fun List<UnifiedQueueSlot>.queueOwners() = buildSet {
    for (slot in this@queueOwners) {
        for (source in slot.group.sources) add(source.platform to source.owner)
    }
}

internal fun Set<Pair<Platform, String>>.matchesQueueOwners(owners: Map<Platform, String?>) =
    all { (platform, owner) -> owner.isNotBlank() && owners[platform] == owner }

internal fun Set<Pair<Platform, String>>.canInsertNative(track: UnifiedTrack?): Boolean =
    track != null && none { it.first == track.platform && it.second != track.owner } &&
        UnifiedGroup(listOf(track)).ranked(null).isNotEmpty()

// A playlist may contain the same recording more than once. A drag refers to the
// occurrence that received the original touch, never to a potentially reused index.
internal class UnifiedQueueSlot(
    val id: Long, val group: UnifiedGroup, val pinned: UnifiedTrack? = null
) {
    fun choices(preferred: Platform?) = group.ranked(preferred).filter {
        pinned == null || it == pinned
    }

    fun label(preferred: Platform?) = pinned ?: choices(preferred).firstOrNull() ?: group.sources.firstOrNull()

    // A confirmed KuGou preview may have been advertised as a full track.
    // Only look forward in the ranked list: never retry a failed source in a loop.
    fun previewAlternatives(choices: List<UnifiedTrack>, at: Int): List<UnifiedTrack> =
        if (pinned == null && choices.getOrNull(at)?.platform == Platform.KUGOU)
            choices.drop(at + 1).filter { it.platform != Platform.KUGOU }
        else emptyList()

    fun sameSelection(other: UnifiedQueueSlot) = pinned == other.pinned && group.sources.any { a ->
        other.group.sources.any { b -> a.platform == b.platform && a.owner == b.owner && a.key == b.key }
    }
}

internal data class UnifiedOrder(
    val rows: List<UnifiedQueueSlot> = emptyList(), val index: Int = -1
) {
    val selected get() = rows.getOrNull(index)

    fun add(row: UnifiedQueueSlot, next: Boolean): UnifiedOrder {
        val position = if (next) index + 1 else rows.size
        // Like the native provider queues, Play next moves the first matching
        // future occurrence. Append still allows explicit repeats.
        if (next) for (at in position until rows.size) {
            if (rows[at].sameSelection(row)) return edit(rows[at], remove = false)
        }
        return copy(rows = rows.toMutableList().apply { add(position, row) })
    }

    fun edit(row: UnifiedQueueSlot, remove: Boolean): UnifiedOrder {
        val at = rows.indexOf(row)
        if (at <= index || (!remove && at == index + 1)) return this
        return copy(rows = rows.toMutableList().apply {
            removeAt(at)
            if (!remove) add(index + 1, row)
        })
    }

    // NightWave wraps only on an explicit Next, not after the natural end.
    fun successor(manual: Boolean): Int? = when {
        index + 1 < rows.size -> index + 1
        manual && rows.isNotEmpty() -> 0
        else -> null
    }
}
