package io.github.lizhongpin167.nightwave.provider.kugou

import com.musicone.source.sdk.PlaybackAddress
import com.musicone.source.sdk.SourcePlaybackResource
import com.musicone.source.kugou.KgSourceFailure
import com.musicone.source.kugou.KgSourceFault
import org.junit.Assert.*
import org.junit.Test

class Kg08Test {
    private val old = "http://fs.youthandroid2.kugou.com/song.mp3?key=media-ticket"
    private val backup = "https://sharefs.kugou.com/song.mp3"
    private val headers = mapOf("cOokIe" to "dummy", "Authorization" to "secret", "X-User" to "private",
        "User-Agent" to "Player", "Host" to "untrusted.example", "Referer" to "https://example.org/account")
    private fun source(url: String, alts: List<String> = emptyList()) =
        SourcePlaybackResource(PlaybackAddress(url, headers, alts, cacheIdentity = "test"),
            "STANDARD", "mp3", accountId = "user")
    private fun failure(res: SourcePlaybackResource, allow: Boolean = true): String =
        assertThrows(KgLoadFailure::class.java) { kgMediaAddress(res, "user", allow) }.tag

    @Test fun oldFileServerNeedsExplicitPermission() {
        assertEquals("KG-LEGACY", failure(source(old), false))
        assertEquals(old, kgMediaAddress(source(old), "user", true).url)
    }
    @Test fun noAccountHeadersOnLegacyStream() {
        val safe = kgMediaAddress(source(old), "user", true)
        assertEquals(mapOf("User-Agent" to "Player", "Referer" to "https://www.kugou.com/"), safe.headers)
        assertTrue(safe.alternatives.isEmpty())
    }
    @Test fun secureBackupWinsWithoutLegacyPermission() {
        val chosen = kgMediaAddress(source(old, listOf("https://cdn.example.org/a", backup)), "user", false)
        assertEquals(backup, chosen.url)
        assertFalse(chosen.headers.keys.any { it.equals("cookie", true) })
    }
    @Test fun neverDowngradeHttps() {
        val best = kgMediaAddress(source(backup, listOf(old)), "user", true)
        assertEquals(backup, best.url)
        assertTrue(best.alternatives.isEmpty())
    }
    @Test fun rejectLookalikesAndUnexpectedHosts() {
        for (url in listOf("http://fs.youthandroid2.kugou.com.example.org/a",
            "https://fakekugou.com/a", "https://127.0.0.1/a", "http://cdn.example.org/a"))
            assertEquals("KG-HOST", failure(source(url)))
        assertEquals("KG-PLAIN", failure(source("http://example.kugou.com/test")))
    }
    @Test fun hostilePortAndCredentialsBlocked() {
        assertEquals("KG-PORT", failure(source(old.replace(".com/", ".com:8080/"))))
        assertEquals("KG-URL", failure(source(old.replace("://", "://secret@"))))
        assertEquals("KG-PLAIN", failure(source(old + "&Access_Token=private")))
        assertEquals("KG-URL", failure(source("file:///sdcard/test.mp3")))
    }
    @Test fun rightsChecksBeforeAddressSelection() {
        val r = source(old, listOf(backup))
        assertEquals("KG-OWNER", failure(r.copy(accountId = "other")))
        assertEquals("KG-PENDING", failure(r.copy(verificationPending = true)))
        assertEquals("KG-FORMAT", failure(r.copy(inlineManifest = "private")))
    }
    @Test fun sourceAndNightWaveFailuresAreDifferent() {
        val code = kgIssue(KgSourceFailure(KgSourceFault.ADDRESS), KgProblem.OPEN)
        assertEquals("KG-ADDRESS", code)
        assertNotEquals(code, failure(source("https://example.org/audio")))
        assertNotEquals(code, failure(source(old), false))
    }
    @Test fun noRawDataInFailureText() {
        val ex = assertThrows(KgLoadFailure::class.java) { kgMediaAddress(source(old), "user", false) }
        assertEquals("KG-LEGACY", ex.message)
        assertNull(ex.cause)
    }
}
