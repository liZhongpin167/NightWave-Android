package io.github.lizhongpin167.nightwave.provider.apple

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class AppleCatalogTest {
    private val seen = mutableListOf<Request>()
    private val credentials = Credentials("dev.example.test", "test-user")
    private fun catalog(body: String, status: Int = 200, url: String = "https://nas.example.test/token") =
        AppleCatalog(url, OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            seen.add(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("test")
                .body(body.toResponseBody()).build()
        }.build())

    @Test fun userTokenOnlyGoesToApple() {
        val api = catalog("""{"token":"dev.example.test","data":[]}""")
        assertEquals(credentials.developer, api.developer())
        assertTrue(api.page(credentials, 0).tracks.isEmpty())
        assertEquals(2, seen.size)
        assertEquals("nas.example.test", seen[0].url.host)
        assertNull(seen[0].header("Music-User-Token"))
        assertNull(seen[0].header("Authorization"))
        assertEquals("https://api.music.apple.com/v1/me/library/songs?limit=25&offset=0", seen[1].url.toString())
        assertEquals("Bearer dev.example.test", seen[1].header("Authorization"))
        assertEquals("test-user", seen[1].header("Music-User-Token"))
    }

    @Test fun stripsUnplayableIdsAndPagesByRowsRead() {
        val page = catalog("""{"next":"/v1/me/library/songs?offset=27","data":[
            {"id":"i.a","attributes":{"name":"A","playParams":{"catalogId":"123"},
              "durationInMillis":3500,"artwork":{"url":"https://images.example.test/{w}x{h}"}}},
            {"id":"i.b","attributes":{"playParams":{"id":"i.b","catalogId":"i.b"}}}
        ]}""").page(credentials, 25)
        assertEquals(27, page.next)
        assertEquals(listOf("123", ""), page.tracks.map { it.remoteId })
        assertEquals(3500L, page.tracks.first().duration)
        assertEquals("https://images.example.test/640x640", page.tracks.first().cover)
        assertTrue(page.tracks.all { it.path.isEmpty() })
    }

    @Test fun ignoresForeignNextAndRejectsFailedLogin() {
        val json = """{"data":[{"id":"i.a","attributes":{}}],"next":"https://example.test/other"}"""
        assertNull(catalog(json).page(credentials, 0).next)
        for (status in listOf(302, 401, 403, 429)) {
            val failure = assertThrows(MusicFailure::class.java) { catalog(json, status).page(credentials, 0) }
            assertEquals(status, failure.status)
        }
    }

    @Test fun neverUsesInsecureTokenEndpointOrInvalidDeveloperResponse() {
        assertThrows(IllegalArgumentException::class.java) {
            catalog("{}", url = "http://nas.example.test/token").developer()
        }
        assertTrue(seen.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { catalog("""{"token":"invalid"}""").developer() }
    }
}
