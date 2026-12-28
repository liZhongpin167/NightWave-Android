package io.github.lizhongpin167.nightwave.ui

// A queue can contain the same recording more than once. Preserve history and
// promote at most one future occurrence. A missing source means insert a copy.
internal data class QueuePlacement(val destination: Int, val source: Int?)

internal inline fun nextPlacement(count: Int, current: Int, key: String?, id: (Int) -> String?): QueuePlacement? {
    if (current !in 0 until count || key.isNullOrBlank() || id(current) == key) return null
    val dest = current + 1
    return QueuePlacement(dest, (dest until count).firstOrNull { id(it) == key })
}
