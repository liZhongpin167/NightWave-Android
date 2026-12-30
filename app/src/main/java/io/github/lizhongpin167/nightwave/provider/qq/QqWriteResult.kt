package io.github.lizhongpin167.nightwave.provider.qq

import com.lladlam.melox.core.provider.qqmusic.QQServiceError
import io.github.lizhongpin167.nightwave.data.Track
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

internal enum class QqWriteResult { CONFIRMED, REJECTED, ACCOUNT, INVALID, UNKNOWN }
internal data class QqLikeChange(val key: QqSongKey, val save: Boolean) {
    constructor(mid: String, save: Boolean) : this(QqSongKey(mid, null, ""), save)
    private val mid get() = key.mid
    // Unknown is not "unliked". A confirmed add is safe; removal needs evidence of presence.
    fun allowed(likes: QqLikes?, owner: String, listId: String): Boolean {
        val current = likes?.takeIf { it.owner == owner && it.listId == listId }
        val present = current?.contains(key) == true
        return mid.isNotBlank() && save != present
    }

    // A fresh positive row is enough even when the end of a long list is unreadable.
    // A missing row is evidence of removal only after the whole read succeeds.
    suspend fun verifyFresh(reader: QqLikedReader? = null, read: suspend ((List<Track>) -> Unit) -> Unit): Boolean {
        var present: Boolean? = null
        try {
            read { rows -> present = rows.any { key.matches(QqSongKey(it)) } }
        } catch (_: IOException) {
            if (present == true) return save
            val checked = reader?.checkedSongIds ?: return false
            return key.numeric != null && (key.numeric in checked) == save
        }
        return present == save
    }

    fun matches(ids: Set<String>) = (mid in ids) == save
    fun applyTo(ids: Set<String>): Set<String> = if (save) ids + mid else ids - mid
}

/** One confirmed user action = at most one write. A missing receipt allows a read, never a replay. */
internal suspend fun submitQqChange(
    write: suspend () -> Unit,
    verify: (suspend () -> Boolean)? = null
): QqWriteResult {
    try {
        currentCoroutineContext().ensureActive()
        write()
        currentCoroutineContext().ensureActive()
        return QqWriteResult.CONFIRMED
    } catch (e: CancellationException) {
        throw e
    } catch (_: IllegalArgumentException) {
        return QqWriteResult.INVALID
    } catch (_: QqWriteRejected) {
        return QqWriteResult.REJECTED
    } catch (e: IOException) {
        if (e is QQServiceError && e.qqIssue().problem == QqProblem.ACCOUNT)
            return QqWriteResult.ACCOUNT
        if (e is QQServiceError && (e.business?.let { it != -1 } == true || e.http?.let { it in 400..499 } == true))
            return QqWriteResult.REJECTED
    }
    if (verify == null) return QqWriteResult.UNKNOWN
    currentCoroutineContext().ensureActive()
    val matched = try {
        withTimeoutOrNull(15_000) { verify() } == true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }
    currentCoroutineContext().ensureActive()
    return if (matched) QqWriteResult.CONFIRMED else QqWriteResult.UNKNOWN
}
