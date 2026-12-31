package io.github.lizhongpin167.nightwave.provider.kugou

import com.musicone.source.kugou.Kg20Session
import com.musicone.source.kugou.Kg20Session.Renewal.*
import com.musicone.source.sdk.SourceOperationException
import io.github.lizhongpin167.nightwave.sync.checkLikeService
import org.junit.Assert.*
import org.junit.Test

class KgSession20Test {
    @Test fun missingCredentialIsNotLogout() {
        for (code in listOf(0, 30227, 429, 500, 401))
            assertEquals(INCONCLUSIVE, Kg20Session.renewal(false, code, false, true))
    }

    @Test fun onlyExplicitRenewalRefusalCanExpire() {
        for (code in listOf(301, 401, 20017, 20018))
            assertEquals(REJECT, Kg20Session.renewal(true, code, false, false))
        assertEquals(INCONCLUSIVE, Kg20Session.renewal(true, 35005, false, false))
        assertEquals(INCONCLUSIVE, Kg20Session.renewal(true, 401, true, true))
    }

    @Test fun onlySameOwnerMayRenew() {
        assertEquals(ACCEPT, Kg20Session.renewal(false, 0, true, true))
        assertEquals(INCONCLUSIVE, Kg20Session.renewal(false, 0, true, false))
    }

    @Test fun mutationRefusedIsNotAReplayableLoginFailure() {
        for (path in listOf("/cloudlist.service/v6/add_song", "/v4/delete_songs")) {
            for (code in listOf(301, 401, 20017, 20018, 35005)) {
                val error = runCatching { Kg20Session.checkChange(path, code) }.exceptionOrNull()
                assertTrue(error is SourceOperationException)
                assertEquals(Kg20Session.CHANGE, (error as SourceOperationException).code)
                assertSame(error, runCatching { checkLikeService(error) }.exceptionOrNull())
            }
            Kg20Session.checkChange(path, 0)
        }
        Kg20Session.checkChange("/v7/get_all_list", 401)
    }

    @Test fun pendingStopsBatchButKeepsLogin() {
        val error = SourceOperationException(Kg20Session.PENDING, "no credentials", true)
        assertEquals(KgLibraryIssue.SESSION, libraryIssue(error))
        assertSame(error, runCatching { checkLikeService(error) }.exceptionOrNull())
    }
}
