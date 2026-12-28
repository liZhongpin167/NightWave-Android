package io.github.lizhongpin167.nightwave.orbit

import java.io.File
import java.net.URI
import java.net.URLDecoder
import org.junit.Assert.*
import org.junit.Test

class SpotifySetupTest {
    @Test fun acceptsOnlyIdsThatLoginCanUse() {
        val id = "0123456789abcdef".repeat(2)
        assertTrue(validClientId(id))
        assertEquals(id, Login(id).id)
        for (invalid in listOf("", id.drop(1), id + "a", id.uppercase(), "z".repeat(32), REDIRECT)) {
            assertFalse(validClientId(invalid))
            assertTrue(runCatching { Login(invalid) }.exceptionOrNull() is IllegalArgumentException)
        }
    }

    @Test fun displayedRedirectMatchesManifestAndAuthorization() {
        val redirect = URI(REDIRECT)
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("""android:scheme="${redirect.scheme}" android:host="${redirect.host}"""".trim()))
        val params = URI(Login("a".repeat(32), streamRequested = true).authorize()).rawQuery.split("&")
        assertEquals(REDIRECT, URLDecoder.decode(params.single { it.startsWith("redirect_uri=") }.substringAfter("="), "UTF-8"))
        assertTrue(params.contains("code_challenge_method=S256"))
        assertFalse(params.any { it.startsWith("client_secret=") })
    }
}
