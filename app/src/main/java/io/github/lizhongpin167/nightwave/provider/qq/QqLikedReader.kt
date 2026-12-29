package io.github.lizhongpin167.nightwave.provider.qq

import io.github.lizhongpin167.nightwave.data.Track
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A prefix proves presence, never absence. Only a complete read or a confirmed edit can
 * turn an unknown heart into an empty one. Keep the owner's namespace with the index. */
internal data class QqLikes(
    val owner: String, val listId: String, val ids: Set<String>, val complete: Boolean,
    val removed: Set<String> = emptySet()
) {
    fun status(track: Track, directory: String?): Boolean? = when {
        track.sourceId != owner || listId != directory || track.remoteId.isBlank() -> null
        track.remoteId in ids -> true
        complete || track.remoteId in removed -> false
        else -> null
    }

    fun confirmed(change: QqLikeChange) = copy(ids = change.applyTo(ids),
        removed = if (complete || change.save) removed - change.mid else removed + change.mid)
}

internal data class LikedPage(val rows: List<Track>, val rawCount: Int, val total: Long?, val more: Boolean?)
internal const val LIKED_PAGE = 100

/** Session-only retry cursor, owned by one gateway and one system directory.
 * Progress is for display only. A partial read always throws before the cache commits. */
internal class QqLikedReader(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private data class Prefix(val rows: List<Track>, val total: Long?, val saved: Long)
    private var checkpoint: Prefix? = null

    suspend fun read(fetch: suspend (Int) -> LikedPage, show: (List<Track>) -> Unit) {
        val saved = checkpoint?.takeIf { now() - it.saved in 0L..90_000L }
        checkpoint = saved
        // The overlap tests the boundary without a separate round-trip. A changed boundary
        // or length means a different revision: discard the cursor and start at the head.
        var offset = saved?.rows?.size ?: 0
        var total = saved?.total
        var resume = offset > 0
        val rows = saved?.rows?.toMutableList() ?: mutableListOf()
        val seen = rows.mapTo(hashSetOf()) { it.remoteId }
        var gap = false
        var promised = false
        while (true) {
            currentCoroutineContext().ensureActive()
            val page = fetch(if (resume) offset - 1 else offset)
            currentCoroutineContext().ensureActive()
            if (page.rawCount !in page.rows.size..LIKED_PAGE) throw IOException("Invalid QQ page length")
            if (resume && (page.rows.firstOrNull()?.remoteId != rows.last().remoteId ||
                    page.rawCount != page.rows.size || (total != null && page.total != total))) {
                checkpoint = null
                resume = false
                rows.clear()
                seen.clear()
                total = null
                offset = 0
                continue
            }
            if (total != null && page.total != null && total != page.total) {
                checkpoint = null
                throw IOException("QQ playlist changed during read")
            }
            total = page.total ?: total
            val skip = if (resume) 1 else 0
            resume = false
            val advanced = page.rawCount - skip
            if (advanced == 0 && (promised || page.more == true || (total != null && offset.toLong() != total) ||
                    (offset == 0 && total == null && page.more == null))) throw IOException("Missing QQ page")
            val before = rows.size
            for (i in skip until page.rows.size) {
                val track = page.rows[i]
                if (track.remoteId.isNotBlank() && seen.add(track.remoteId)) rows.add(track)
            }
            if (advanced > 0 && before == rows.size) throw IOException("No new QQ rows")
            offset += advanced
            if (offset.toLong() > (total ?: Long.MAX_VALUE)) {
                checkpoint = null
                throw IOException("Invalid QQ playlist length")
            }
            // A bad slot must not hide all later playable songs. Retain only the prefix
            // before the first gap for a future retry; never certify a negative from it.
            gap = gap || rows.size != offset
            val snapshot = rows.toList()
            show(snapshot)
            val more = total?.let { offset.toLong() < it } ?: page.more ?: (page.rawCount == LIKED_PAGE)
            if (!more) {
                if (gap || page.more == true) throw IOException("Unconfirmed QQ playlist tail")
                checkpoint = null
                return
            }
            if (!gap) checkpoint = Prefix(snapshot, total, now())
            promised = page.more == true
        }
    }
}
