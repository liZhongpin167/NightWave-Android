package io.github.lizhongpin167.nightwave.provider.qq

import com.lladlam.melox.core.provider.qqmusic.QQServiceError
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class QqWriteResult131Test {
    @Test fun onlyAnAmbiguousWriteGetsOneReadBack() = runBlocking {
        for (desired in listOf(true, false)) {
            val action = QqLikeChange("track", desired)
            val previous = if (desired) emptySet() else setOf("track")
            var writes = 0
            var reads = 0
            val result = submitQqChange({
                writes++
                throw SocketTimeoutException()
            }) {
                reads++
                action.matches(action.applyTo(previous))
            }
            assertEquals(QqWriteResult.CONFIRMED, result)
            assertEquals(1, writes)
            assertEquals(1, reads)
        }
    }

    @Test fun unconfirmedIsNotSuccessWhenServerStateDidNotChange() = runBlocking {
        val result = submitQqChange({ throw IOException() }) { false }
        assertEquals(QqWriteResult.UNKNOWN, result)
        assertEquals(QqWriteResult.UNKNOWN, submitQqChange({ throw IOException() }) { throw IOException() })
    }

    @Test fun definitiveResultsDoNotRetry() = runBlocking {
        val noRead: suspend () -> Boolean = { throw AssertionError("unexpected verification") }
        assertEquals(QqWriteResult.CONFIRMED, submitQqChange({}, noRead))
        assertEquals(QqWriteResult.INVALID, submitQqChange({ throw IllegalArgumentException() }, noRead))
        assertEquals(QqWriteResult.REJECTED, submitQqChange({ throw QqWriteRejected() }, noRead))
        assertEquals(QqWriteResult.REJECTED, submitQqChange({ throw QQServiceError(business = 1000) }, noRead))
        assertEquals(QqWriteResult.REJECTED, submitQqChange({ throw QQServiceError(http = 429) }, noRead))
    }

    @Test fun cancelledChangeCannotUpdateAnotherSession() {
        assertThrows(CancellationException::class.java) {
            runBlocking { submitQqChange({ throw IOException() }) { throw CancellationException() } }
        }
    }

    @Test fun shortAndRepeatedLikedPagesAreNotCachedAsComplete() {
        for (page2 in listOf(emptyList(), listOf("one"))) {
            assertThrows(IOException::class.java) {
                runBlocking {
                    collectPages(1, { page -> Slice(if (page == 1) listOf("one") else page2, 2L) },
                        { it }, keepRepeats = true, strict = true) { }
                }
            }
        }
    }
}
