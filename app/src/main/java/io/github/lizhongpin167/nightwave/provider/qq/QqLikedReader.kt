package io.github.lizhongpin167.nightwave.provider.qq

import io.github.lizhongpin167.nightwave.data.Track
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

// A song may arrive under a different MID on recommendation and collection pages.
// Keep identifiers typed; never use the audio file MID, title or artist for membership.
internal data class QqSongKey(val mid: String, val numeric: Long?, val local: String) {
    constructor(track: Track) : this(track.remoteId,
        track.metadataKey.substringBefore('|').toLongOrNull()?.takeIf { it > 0 }, track.id)

    fun matches(other: QqSongKey): Boolean = (mid.isNotBlank() && mid == other.mid) ||
        (numeric != null && numeric == other.numeric) || (local.isNotBlank() && local == other.local)
}

internal data class QqLikes(
    val owner: String, val listId: String, val ids: Set<String>, val complete: Boolean,
    val removed: Set<String> = emptySet(), val checkedSongIds: Set<Long>? = null,
    private val keys: Set<QqSongKey> = emptySet()
) {
    private val numeric = keys.mapNotNullTo(hashSetOf()) { it.numeric }
    private val local = keys.mapTo(hashSetOf()) { it.local }

    fun contains(key: QqSongKey): Boolean = key.mid in ids ||
        (key.local.isNotBlank() && key.local in local) ||
        (key.numeric != null && (key.numeric in numeric || checkedSongIds?.contains(key.numeric) == true))

    fun status(track: Track, directory: String?): Boolean? {
        if (track.sourceId != owner || listId != directory || track.remoteId.isBlank()) return null
        val key = QqSongKey(track)
        return when {
            contains(key) -> true
            complete || key.mid in removed || (checkedSongIds != null && key.numeric != null) -> false
            else -> null
        }
    }

    fun confirmed(change: QqLikeChange): QqLikes {
        val key = change.key
        val affected = keys.filter { it.matches(key) }
        val mids = affected.mapTo(hashSetOf(key.mid)) { it.mid }
        val updated = if (change.save) keys + key else keys - affected.toSet()
        val numbers = affected.mapNotNullTo(hashSetOf()) { it.numeric }
        key.numeric?.let(numbers::add)
        return copy(ids = if (change.save) ids + key.mid else ids - mids, keys = updated,
            checkedSongIds = checkedSongIds?.let { if (change.save) it + numbers else it - numbers },
            removed = if (complete || change.save) removed - mids else removed + mids)
    }

    companion object {
        fun index(owner: String, listId: String, rows: List<Track>, complete: Boolean, checkedIds: Set<Long>? = null): QqLikes {
            val keys = rows.filter { it.sourceId == owner }.mapTo(hashSetOf()) { QqSongKey(it) }
            return QqLikes(owner, listId, keys.mapTo(hashSetOf()) { it.mid }, complete, keys = keys, checkedSongIds = checkedIds)
        }
    }
}

internal data class LikedPage(val rows: List<Track>, val rawCount: Int, val total: Long?, val more: Boolean?,
                              val songIds: List<Long?> = emptyList())
internal const val LIKED_PAGE = 100

internal enum class QqLikedFault { PAGE_LENGTH, CHANGED, MISSING_PAGE, NO_PROGRESS, OVERRUN, GAPS, MORE_AT_END }
internal class QqLikedReadFailure(val reason: QqLikedFault) : IOException(reason.name)

/** Session-only retry cursor, owned by one gateway and one system directory.
 * Progress is for display only. A partial read always throws before the cache commits. */
internal class QqLikedReader(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private data class Prefix(val rows: List<Track>, val total: Long?, val saved: Long)
    private var checkpoint: Prefix? = null

    var checkedSongIds: Set<Long>? = null
        private set

    // A repeated MID can be a real duplicate or a shifted page. Re-read only on a
    // gapped tail, using different boundaries, and require the entire ordered sequence.
    // Do not cache an incomplete playable list just because all numeric IDs were read.
    suspend fun readVerified(fetch: suspend (Int, Int) -> LikedPage, show: suspend (List<Track>) -> Unit) {
        checkedSongIds = null
        val ids = mutableListOf<Long?>()
        val mids = mutableListOf<String>()
        var expected: Long? = null
        var contiguous = true
        try {
            read({ offset ->
                val page = fetch(offset, LIKED_PAGE)
                if (offset == 0) {
                    ids.clear()
                    mids.clear()
                    contiguous = true
                }
                contiguous = contiguous && offset == ids.size && page.songIds.size == page.rawCount
                expected = page.total
                ids.addAll(page.songIds)
                page.rows.mapTo(mids) { it.remoteId }
                page
            }, show)
        } catch (failure: QqLikedReadFailure) {
            if (failure.reason != QqLikedFault.GAPS) throw failure
            checkpoint = null
            android.util.Log.i("NightWaveQQ", "Liked slots=" + ids.size + " missingMID=" +
                (ids.size - mids.size) + " duplicateMID=" + (mids.size - mids.distinct().size) +
                " missingID=" + ids.count { it == null })
            if (!contiguous || ids.isEmpty() || expected != ids.size.toLong() || ids.any { it == null }) throw failure
            var offset = 0
            var accepted = 0
            while (offset < ids.size) {
                currentCoroutineContext().ensureActive()
                val page = fetch(offset, 200)
                val end = offset + page.rawCount
                val rowEnd = accepted + page.rows.size
                if (page.rawCount !in 1..200 || end > ids.size || page.total != expected ||
                    (end == ids.size && page.more == true) || ids.subList(offset, end) != page.songIds ||
                    rowEnd > mids.size || mids.subList(accepted, rowEnd) != page.rows.map { it.remoteId }) throw failure
                offset = end
                accepted = rowEnd
            }
            if (accepted != mids.size) throw failure
            val inventory = ids.filterNotNull().toSet()
            if (mids.size < ids.size && inventory.size != ids.size) throw failure
            checkedSongIds = inventory
            android.util.Log.i("NightWaveQQ", "Liked sequence verified: slots=" + ids.size + " distinctIDs=" + checkedSongIds?.size)
            if (mids.size != ids.size) throw failure
        }
    }

    suspend fun read(fetch: suspend (Int) -> LikedPage, show: suspend (List<Track>) -> Unit) {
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
            if (page.rawCount !in page.rows.size..LIKED_PAGE) throw QqLikedReadFailure(QqLikedFault.PAGE_LENGTH)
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
                throw QqLikedReadFailure(QqLikedFault.CHANGED)
            }
            total = page.total ?: total
            val skip = if (resume) 1 else 0
            resume = false
            val advanced = page.rawCount - skip
            if (advanced == 0 && (promised || page.more == true || (total != null && offset.toLong() != total) ||
                    (offset == 0 && total == null && page.more == null))) throw QqLikedReadFailure(QqLikedFault.MISSING_PAGE)
            val before = rows.size
            for (i in skip until page.rows.size) {
                val track = page.rows[i]
                if (track.remoteId.isNotBlank() && seen.add(track.remoteId)) rows.add(track)
            }
            if (advanced > 0 && before == rows.size) throw QqLikedReadFailure(QqLikedFault.NO_PROGRESS)
            offset += advanced
            if (offset.toLong() > (total ?: Long.MAX_VALUE)) {
                checkpoint = null
                throw QqLikedReadFailure(QqLikedFault.OVERRUN)
            }
            // A bad slot must not hide all later playable songs. Retain only the prefix
            // before the first gap for a future retry; never certify a negative from it.
            gap = gap || rows.size != offset
            val snapshot = rows.toList()
            show(snapshot)
            val more = total?.let { offset.toLong() < it } ?: page.more ?: (page.rawCount == LIKED_PAGE)
            if (!more) {
                if (page.more == true) throw QqLikedReadFailure(QqLikedFault.MORE_AT_END)
                if (gap) throw QqLikedReadFailure(QqLikedFault.GAPS)
                checkpoint = null
                return
            }
            if (!gap) checkpoint = Prefix(snapshot, total, now())
            promised = page.more == true
        }
    }
}
