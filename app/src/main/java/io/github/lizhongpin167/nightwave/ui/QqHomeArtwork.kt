package io.github.lizhongpin167.nightwave.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lladlam.melox.core.provider.qqmusic.musicToday
import io.github.lizhongpin167.nightwave.provider.qq.QqBrowseCache
import io.github.lizhongpin167.nightwave.provider.qq.QqGateway
import io.github.lizhongpin167.nightwave.provider.qq.QqKind
import io.github.lizhongpin167.nightwave.provider.qq.QqResult
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One pair per signed-in hub, outside the lazy list. Keep URLs, not bitmaps or playback queues. */
internal class QqHomeArtwork(
    private val owner: String,
    private val cache: QqBrowseCache,
    private val read: suspend (QqKind) -> QqResult
) {
    constructor(gateway: QqGateway) : this(gateway.owner, gateway.browseCache, { gateway.catalog.load(it) })

    val daily = Tile(QqKind.DAILY)
    val radio = Tile(QqKind.RADIO)

    suspend fun prepare(today: LocalDate = musicToday(), readMissing: Boolean = true): Unit = coroutineScope {
        launch { daily.prepare(today, readMissing) }
        launch { radio.prepare(today, readMissing) }
    }

    fun retryMissing() {
        daily.retryMissing()
        radio.retryMissing()
    }

    inner class Tile(val kind: QqKind) {
        private val lock = Mutex()
        private var checked: LocalDate? = null
        private var selected by mutableStateOf<String?>(null)
        private var failed by mutableStateOf(false)
        val cover get() = if (failed) null else selected

        fun onError(url: String) {
            if (selected == url) failed = true
        }

        fun retryMissing() {
            if (selected == null) checked = null
            failed = false
        }

        suspend fun prepare(today: LocalDate, readMissing: Boolean) = lock.withLock {
            val cached = cache[kind, ""]?.rows
            if (cached == null && (!readMissing || checked == today)) return@withLock
            val rows = cached ?: try {
                val preview = read(kind)
                currentCoroutineContext().ensureActive()
                // A detail page opened during the request wins. Only Daily is a complete page;
                // a single radio batch must never replace or shorten the actual station feed.
                cache[kind, ""]?.rows ?: preview.also {
                    if (kind == QqKind.DAILY && it.tracks.isNotEmpty() && it.tracks.all { song -> song.sourceId == owner })
                        cache[kind, ""] = QqBrowseCache.Page(1, it)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                QqResult()
            }
            val covers = rows.tracks.asSequence().filter { it.sourceId == owner }
                .map { it.cover }.filter { it.startsWith("https://") }.distinct().toList()
            if (checked != today || covers.none { it == selected }) {
                selected = covers.randomOrNull()
                failed = false
            }
            checked = today
        }
    }
}
