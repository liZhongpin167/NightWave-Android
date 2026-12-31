package io.github.lizhongpin167.nightwave.provider.kugou

import com.musicone.source.kugou.*
import com.musicone.source.sdk.*
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.*
import org.junit.Test

class Kg07Test {
    private val song = requireNotNull(KgItem("key", "Demo", "A", hash = "f".repeat(32)).details("owner"))

    @Test fun favouriteHeadingDoesNotRepeatTheOnlyRow() {
        val likes = SourceLibrarySection.FAVORITE_TRACKS
        assertFalse(kgShowHeading(likes, 1, false))
        assertTrue(kgShowHeading(likes, 0, false))
        assertTrue(kgShowHeading(likes, 1, true))
        assertTrue(kgShowHeading(SourceLibrarySection.CREATED_COLLECTIONS, 1, false))
    }
    @Test fun qualityUsesAvailableMetadata() {
        val high = SourceAudioQuality("EXHIGH", "High")
        val enabled = kgPlaybackRequest(song.copy(qualities = listOf(high)))
        assertTrue(enabled.automatic)
        assertEquals("EXHIGH", enabled.qualityId)
        assertEquals("STANDARD", kgPlaybackRequest(song.copy(qualities = listOf(high.copy(available = false)))).qualityId)
    }
    @Test fun sourceFaultsHaveStableLabels() {
        for (fault in KgSourceFault.entries) {
            val tag = kgIssue(KgSourceFailure(fault), KgProblem.OPEN)
            assertEquals(fault.name, KgProblem.parse(tag)?.name)
        }
    }
    @Test fun declinedRequestDoesNotInvalidateLogin() {
        fun issue(code: String) = kgIssue(SourceOperationException(code, "private"), KgProblem.RESPONSE)
        assertEquals("KG-AUTH", issue("AUTH_REQUIRED"))
        assertEquals("KG-BLOCKED", issue("PLAYBACK_RETRY_REQUIRED"))
        assertEquals("KG-MISSING", issue("TRACK_UNAVAILABLE"))
    }
    @Test fun safeNestedNetworkErrors() {
        assertEquals("KG-DNS", kgIssue(IOException(UnknownHostException("private")), KgProblem.RESPONSE))
        assertEquals("KG-TIMEOUT", kgIssue(SocketTimeoutException("private"), KgProblem.READ))
        assertEquals("KG-READ", kgIssue(IOException("private"), KgProblem.READ))
        assertEquals("KG-OPEN", kgIssue(IOException("private"), KgProblem.OPEN))
        assertNull(KgLoadFailure("KG-TLS").cause)
    }
    @Test fun resourceValidationDistinguishesReasons() {
        val r = SourcePlaybackResource(PlaybackAddress("https://example.kugou.com/audio",
            cacheIdentity = "test"), "STANDARD", "mp3", accountId = "owner")
        assertNull(kgResourceProblem(r, "owner"))
        assertEquals(KgProblem.OWNER, kgResourceProblem(r, "other"))
        assertEquals(KgProblem.PENDING, kgResourceProblem(r.copy(verificationPending = true), "owner"))
        assertEquals(KgProblem.FORMAT, kgResourceProblem(r.copy(inlineManifest = "test"), "owner"))
    }
    @Test fun statusCodesStayShort() {
        assertEquals("KG-HTTP-403", KgProblem.HTTP.tag(403))
        assertEquals("KG-HTTP", KgProblem.HTTP.tag(12345678))
        assertEquals(KgProblem.MEDIA, KgProblem.parse("KG-MEDIA-4003"))
        assertNull(KgProblem.parse("QQ"))
    }
}
