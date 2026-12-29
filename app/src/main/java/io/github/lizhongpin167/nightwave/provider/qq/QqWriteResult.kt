package io.github.lizhongpin167.nightwave.provider.qq

import com.lladlam.melox.core.provider.qqmusic.QQServiceError
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

internal enum class QqWriteResult { CONFIRMED, REJECTED, INVALID, UNKNOWN }
internal data class QqLikeChange(val mid: String, val save: Boolean) {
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
