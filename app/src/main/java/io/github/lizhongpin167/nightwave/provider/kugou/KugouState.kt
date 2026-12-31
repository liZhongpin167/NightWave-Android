package io.github.lizhongpin167.nightwave.provider.kugou

import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.IOException

internal data class KgListing(
    val rows: List<KgItem> = emptyList(), val last: Int = 0, val more: Boolean = false,
    val updated: Long = 0L
) {
    fun merge(result: KgPage, page: Int, now: Long): KgListing {
        if (page == 1) return KgListing(result.rows, 1, result.more, now)
        require(page == last + 1)
        // The server can ignore the cursor. Preserve legitimate repeated entries within a playlist.
        val repeated = result.rows.isNotEmpty() && rows.takeLast(result.rows.size) == result.rows
        return if (repeated) copy(more = false) else
            KgListing(rows + result.rows, page, result.more, updated)
    }
}

internal class KugouState : ViewModel() {
    // A website display name is not a provider API identity or an entitlement.
    var webProfile by mutableStateOf<KgWebProfile?>(null)
        private set

    fun onProfile(value: KgWebProfile?) {
        webProfile = value
    }

    private val catalog = KugouCatalog()
    var directory by mutableStateOf<List<KgChart>>(emptyList()); private set
    var chartLoading by mutableStateOf(false); private set
    var chartFailed by mutableStateOf(false); private set

    fun loadCharts() {
        if (chartLoading || directory.isNotEmpty()) return
        chartFailed = false
        chartLoading = true
        viewModelScope.launch {
            try { directory = catalog.charts() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: IOException) { chartFailed = true }
            finally { chartLoading = false }
        }
    }
    // Public metadata only. No cookies, media URLs, search terms or account info on disk.
    private val recent = LinkedHashMap<KgQuery, KgListing>(12, .75f, true)
    var input by mutableStateOf("")
    var root by mutableStateOf(KgQuery(KgKind.CHART, collection = 8888))
        private set
    var category by mutableStateOf(KgKind.SONG)
    fun hints(text: String): List<String> = recent.keys.map { it.term }.asReversed()
        .filter { it.isNotEmpty() && it != text && it.contains(text, ignoreCase = true) }.distinct().take(8)
    private val query get() = root
    var listing by mutableStateOf(KgListing())
        private set
    var loading by mutableStateOf(false)
        private set
    var failedPage by mutableIntStateOf(0)
        private set
    var rejected by mutableStateOf(false)
        private set
    private var sequence = 0L
    private var job: Job? = null

    fun search(next: KgQuery) {
        root = next
        display()
    }

    fun display() {
        stop()
        listing = recent[query] ?: KgListing()
        failedPage = 0
        if (listing.last == 0 || android.os.SystemClock.elapsedRealtime() - listing.updated >= 180_000L)
            fetch(1)
    }

    fun stop() {
        sequence++
        job?.cancel()
        loading = false
    }

    fun fetch(page: Int) {
        if (loading || (page != 1 && (!listing.more || page != listing.last + 1))) return
        val target = query
        val ticket = ++sequence
        failedPage = 0
        loading = true
        job = viewModelScope.launch {
            try {
                val result = catalog.fetch(target, page)
                if (ticket != sequence || target != query) return@launch
                listing = listing.merge(result, page, android.os.SystemClock.elapsedRealtime())
                recent[target] = listing
                if (recent.size > 12) recent.remove(recent.keys.first())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: IOException) {
                if (ticket == sequence) {
                    failedPage = page
                    rejected = error is KgUnavailable
                }
            } finally {
                if (ticket == sequence) loading = false
            }
        }
    }
}
