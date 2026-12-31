package io.github.lizhongpin167.nightwave.sync

import org.json.JSONArray

/** Identity and permission are separate. A known ID from an uncertain pre-write
 * snapshot can identify a direct action, never authorize a reverse deletion. */
internal data class LikePoint(
    val platform: Platform, val account: String, val song: Recording, val key: String?,
    val reversible: Boolean = true
) {
    val pick get() = key?.takeIf { reversible && it.isNotBlank() && platform != Platform.LOCAL }?.let { Pick(it, song) }
    val identity get() = Triple<Platform, String, Any>(platform, account,
        if (key == null) song else if (platform == Platform.KUGOU) key.lowercase() else key)

    // Unlike search, undo requires exact metadata, including edition, album and duration.
    fun matches(other: LikePoint) = !key.isNullOrBlank() && sameItem(other) && song == other.song

    fun sameItem(other: LikePoint) = identity == other.identity
}

/**
 * Each group is one explicit add and only its ADDED receipts. Groups are independent:
 * two editions or accounts must not get connected transitively by a shared search hit.
 * Read/write this small, installation-private journal on IO, not from the UI thread.
 */
internal class LikeLedger(private val read: () -> String?, private val save: (String) -> Unit) {
    private var cached: List<List<LikePoint>>? = null
    private fun groups(): List<List<LikePoint>> = cached ?: run {
        val rows = try {
            val json = JSONArray(read() ?: "[]")
            List(json.length()) { index ->
                val group = json.getJSONArray(index)
                List(group.length()) { n ->
                    val row = group.getJSONArray(n)
                    LikePoint(Platform.valueOf(row.getString(0)), row.getString(1),
                        Recording(row.getString(2), row.getString(3), row.getString(4), row.getLong(5)),
                        row.getString(6), row.getBoolean(7))
                }.also { points ->
                    require(points.size in 2..Platform.entries.size)
                    require(points.distinctBy { it.platform }.size == points.size)
                    require(points.all { it.account.isNotBlank() && !it.key.isNullOrBlank() &&
                        it.song.title.isNotBlank() && it.song.artists.isNotBlank() })
                    require(points.drop(1).all { it.pick != null })
                }
            }
        } catch (_: Exception) {
            // No valid receipt means no authority to delete anything.
            emptyList()
        }
        rows.also { cached = it }
    }

    private fun replace(rows: List<List<LikePoint>>) {
        if (rows == cached) return
        val json = JSONArray()
        for (group in rows) {
            val points = JSONArray()
            for (p in group) points.put(JSONArray().put(p.platform.name).put(p.account)
                .put(p.song.title).put(p.song.artists).put(p.song.album).put(p.song.ms).put(p.key).put(p.reversible))
            json.put(points)
        }
        save(json.toString())
        cached = rows
    }

    @Synchronized fun record(source: LikePoint, target: LikePoint, receipt: LikeResult) {
        if (receipt != LikeResult.ADDED || source.key.isNullOrBlank() || target.pick == null ||
            source.platform == target.platform || source.account.isBlank() || target.account.isBlank()) return
        val previous = groups()
        val siblings = previous.firstOrNull { it.first() == source }.orEmpty().drop(1)
            .filterNot { it.platform == target.platform }
        // A newly acquired ID supersedes any stale assignment to another group.
        val others = previous.filterNot { it.first() == source }
            .map { group -> group.filterNot { it.sameItem(target) } }.filter { it.size >= 2 }
        replace(others + listOf(listOf(source) + siblings + target))
    }

    /** Consume before network IO. A second tap, manual retry or restart must not
     * replay an old deletion against a subsequently re-added favorite. */
    @Synchronized fun take(source: LikePoint): List<LikePoint> {
        val (matches, rest) = groups().partition { group -> group.any { it.matches(source) } }
        if (matches.isNotEmpty()) replace(rest)
        return matches.singleOrNull().orEmpty()
    }

    @Synchronized fun retire(point: LikePoint) {
        replace(groups().map { group -> group.filterNot { it.sameItem(point) } }.filter { it.size >= 2 })
    }

    @Synchronized fun forget(platform: Platform? = null) {
        if (platform == null) replace(emptyList())
        else replace(groups().map { group -> group.filterNot { it.platform == platform } }.filter { it.size >= 2 })
    }
}
