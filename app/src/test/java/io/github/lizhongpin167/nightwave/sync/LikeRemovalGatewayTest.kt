package io.github.lizhongpin167.nightwave.sync

import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.provider.kugou.KgItem
import io.github.lizhongpin167.nightwave.provider.kugou.details
import io.github.lizhongpin167.nightwave.orbit.kind
import io.github.lizhongpin167.nightwave.orbit.HttpError
import io.github.lizhongpin167.nightwave.unified.UnifiedSearchError
import io.github.lizhongpin167.nightwave.unified.UnifiedSearchFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class LikeRemovalGatewayTest {
    @Test fun noDeletionRightForMembershipSeenAfterAnUnacknowledgedWrite() = runBlocking {
        for (verify in listOf(true, false)) {
            for (error in listOf(java.net.SocketTimeoutException(), IOException(), IllegalStateException())) {
                var writes = 0
                var reads = 0
                val result = addOnce({ true }, { ++reads > 1 }, { writes++; throw error },
                    verify = verify, requireReceipt = true, onFailure = ::checkLikeService)
                assertEquals(LikeResult.PRESENT, result)
                assertEquals(1, writes)
                assertEquals(2, reads)
                var saved: String? = null
                val ledger = LikeLedger({ saved }, { saved = it })
                val song = Recording("Title", "Artist", "Album", 100000)
                val source = LikePoint(Platform.SPOTIFY, "s", song, "uri")
                ledger.record(source, LikePoint(Platform.QQ, "q", song, "mid"), result)
                assertTrue(ledger.take(source).isEmpty())
                assertNull(saved)
            }
        }
    }

    @Test fun strictAddsNeedAReceiptAndAnyRequestedReadback() = runBlocking {
        var acknowledged = false
        assertEquals(LikeResult.ADDED, addOnce({ true }, { acknowledged }, { acknowledged = true },
            requireReceipt = true))
        assertEquals(LikeResult.ADDED, addOnce({ true }, { false }, {}, verify = false, requireReceipt = true))
        assertEquals(LikeResult.UNKNOWN, addOnce({ true }, { false }, {}, requireReceipt = true))
        assertEquals(LikeResult.UNKNOWN, addOnce({ true }, { false }, { throw IOException() },
            verify = false, requireReceipt = true))
        assertEquals(LikeResult.PRESENT, addOnce({ true }, { true }, { fail() }, requireReceipt = true))
    }

    @Test fun explicitRejectionStopsTheBatchWithoutExtraReads() = runBlocking {
        for ((code, reason) in listOf(401 to UnifiedSearchFailure.LOGIN,
            403 to UnifiedSearchFailure.DENIED, 429 to UnifiedSearchFailure.BUSY)) {
            var reads = 0
            val error = runCatching {
                addOnce({ true }, { reads++; false }, { throw HttpError(code, null) },
                    requireReceipt = true, onFailure = ::checkLikeService)
            }.exceptionOrNull()
            assertEquals(reason, (error as? UnifiedSearchError)?.reason)
            assertEquals(1, reads)
        }
    }

    @Test fun verifiedAbsenceDoesNotIssueAnotherDelete() = runBlocking {
        val result = removeChecked<String>({ true }, { null }, { fail() }, { error("extra read") })
        assertEquals(LikeResult.REMOVED, result)
        assertEquals(LikeResult.MISSING, removeChecked<String>({ true }, { null },
            { fail() }, { error("extra read") }, missing = LikeResult.MISSING))
    }

    @Test fun lostReceiptChecksExactItemOnce() = runBlocking {
        val calls = mutableListOf<String>()
        val result = removeChecked({ true }, { "confirmed-id" },
            { calls += "delete:$it"; throw IOException() }, { calls += "verify:$it"; true })
        assertEquals(LikeResult.REMOVED, result)
        assertEquals(listOf("delete:confirmed-id", "verify:confirmed-id"), calls)
    }

    @Test fun aReceiptIsNotProofOfAbsence() = runBlocking {
        assertEquals(LikeResult.UNKNOWN, removeChecked({ true }, { 1 }, {}, { false }))
        assertEquals(LikeResult.UNKNOWN, removeChecked({ true }, { 1 }, {}, { throw IOException() }))
    }

    @Test fun noWriteAfterFailedOrStaleLookup() = runBlocking {
        assertEquals(LikeResult.CHANGED, removeChecked<Int>({ false }, { error("no lookup") },
            { fail() }, { error("no verification") }))
        var active = true
        assertEquals(LikeResult.CHANGED, removeChecked({ active }, { active = false; "id" },
            { fail() }, { error("no verification") }))
        val error = runCatching { removeChecked<String>({ true }, { throw IOException() }, { fail() }, { true }) }
        assertTrue(error.exceptionOrNull() is IOException)
    }

    @Test fun cancellationAndLateSwitchNeverReportSuccess() = runBlocking {
        val error = runCatching { removeChecked({ true }, { "id" }, { throw CancellationException() },
            { error("no verification") }) }
        assertTrue(error.exceptionOrNull() is CancellationException)
        var allowed = true
        assertEquals(LikeResult.CHANGED, removeChecked({ allowed }, { 1 }, {}, { allowed = false; true }))
    }

    @Test fun qqRequiresTheSameOwnerMidAndUnambiguousWritableId() {
        val a = Track("1", "qqmusic:test", "aaa", "", "Same title", metadataKey = "123|[]")
        val b = a.copy(id = "2", remoteId = "bbb", metadataKey = "321")
        assertSame(b, exactQqFavorite(listOf(a, b), a.sourceId, b.remoteId))
        assertNull(exactQqFavorite(listOf(a), a.sourceId, b.remoteId))
        for (rows in listOf(listOf(a, b.copy(sourceId = "other")), listOf(a, a),
            listOf(a.copy(metadataKey = "")), listOf(a, b.copy(metadataKey = "123")))) {
            assertTrue(runCatching { exactQqFavorite(rows, a.sourceId, a.remoteId) }.isFailure)
        }
    }

    @Test fun kugouRestrictsRemovalToOneNonemptyHash() {
        val id = "ab".repeat(16)
        for (invalid in listOf("0".repeat(32), "", "missing-123", "null", "X".repeat(32))) {
            assertFalse(exactKgId(invalid))
        }
        val song = requireNotNull(KgItem("item", "Example", "Artist", hash = id).details("one"))
        val many = song.copy(track = song.track.copy(opaqueData =
            mapOf("qualityIds" to """{"STANDARD":"","OTHER":"second-file"}""")))
        val exact = requireNotNull(many.exactKgFavorite())
        assertEquals("""{"STANDARD":"$id"}""", exact.track.opaqueData["qualityIds"])
        assertTrue(exact.qualities.isEmpty())
        assertNull(song.copy(stableId = "kugou-" + "cd".repeat(16)).exactKgFavorite())
        val identity = song.track.identity
        for (wrong in listOf(identity.copy(accountId = null), identity.copy(sourceId = "other"))) {
            assertNull(song.copy(track = song.track.copy(identity = wrong)).exactKgFavorite())
        }
    }

    @Test fun onlySpotifyTrackUrisQualify() {
        val id = "a".repeat(22)
        assertEquals("track", "spotify:track:$id".kind())
        assertNotEquals("track", "spotify:album:$id".kind())
        assertNull("spotify:track:$id?extra=1".kind())
    }
}
