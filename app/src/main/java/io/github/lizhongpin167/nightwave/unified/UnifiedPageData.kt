package io.github.lizhongpin167.nightwave.unified

import androidx.compose.runtime.*
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.sync.NeedPermission
import io.github.lizhongpin167.nightwave.sync.Platform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

internal val unifiedPagePlatforms = listOf(Platform.QQ, Platform.KUGOU, Platform.SPOTIFY)

// Immutable snapshots keep comparison and recomposition independent of library size.
internal class UnifiedPageSlice(
    val rows: List<UnifiedTrack> = emptyList(),
    val next: String? = null,
    val skipped: Int = 0,
    private val visited: Set<String> = emptySet()
) {
    // A page can overlap the previous one completely. Stop on a cursor loop,
    // not a duplicate song, and only mark a cursor consumed after success.
    fun appendSearch(page: UnifiedSearchPage): UnifiedPageSlice {
        val consumed = if (next == null) visited else visited + next
        val all = if (page.songs.isEmpty()) rows else (rows + page.songs).distinctBy { it.searchId }
        return UnifiedPageSlice(all, page.next?.takeUnless { it in consumed }, skipped, consumed)
    }
}

internal class UnifiedPageLane(
    val platform: Platform,
    val owner: String,
    private val term: String? = null
) {
    var slice by mutableStateOf(UnifiedPageSlice())
        private set
    var loading by mutableStateOf(true)
        private set
    var issue by mutableStateOf<Int?>(null)
        private set

    fun request() {
        issue = null
        loading = true
    }

    // Append atomically. A failed page keeps its old cursor; retry cannot erase prior hits.
    suspend fun load(catalog: UnifiedCatalog, search: UnifiedSearch) {
        val before = slice
        try {
            val result = withContext(Dispatchers.IO) {
                if (term == null) {
                    var skipped = 0
                    val rows = catalog.likes(platform, owner) { skipped = it }
                    UnifiedPageSlice(rows, skipped = skipped)
                } else {
                    before.appendSearch(search.page(platform, owner, term, before.next))
                }
            }
            coroutineContext.ensureActive()
            slice = result
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            coroutineContext.ensureActive()
            issue = if (error is NeedPermission) R.string.unified13_read
            else when ((error as? UnifiedSearchError)?.reason) {
                UnifiedSearchFailure.LOGIN, UnifiedSearchFailure.CHANGED -> {
                    // A rejected identity invalidates previously loaded pages, not just this request.
                    slice = UnifiedPageSlice()
                    R.string.unified13_login_again
                }
                UnifiedSearchFailure.DENIED -> R.string.unified13_denied
                UnifiedSearchFailure.VERIFY -> R.string.unified13_verify
                UnifiedSearchFailure.BUSY -> R.string.unified13_busy
                UnifiedSearchFailure.NETWORK -> R.string.unified13_offline
                else -> R.string.unified13_failed
            }
        }
        loading = false
    }
}

internal class UnifiedPageRows(
    val parts: List<UnifiedPageSlice>,
    val groups: List<UnifiedGroup>,
    val skipped: Int
)

internal suspend fun joinUnifiedPage(
    owners: Map<Platform, String>,
    parts: List<UnifiedPageSlice>
): UnifiedPageRows = withContext(Dispatchers.Default) {
    // Interleave by provider rank so a large library cannot bury the other sources.
    val ordered = buildList {
        for (i in 0 until (parts.maxOfOrNull { it.rows.size } ?: 0)) {
            for (part in parts) {
                val track = part.rows.getOrNull(i) ?: continue
                if (track.belongsTo(owners)) add(track)
            }
        }
    }
    coroutineContext.ensureActive()
    val merged = mergeTracks(ordered)
    coroutineContext.ensureActive()
    val playable = merged.filter { it.ranked(null).isNotEmpty() }
    UnifiedPageRows(parts, playable, parts.sumOf { it.skipped } + merged.size - playable.size)
}
