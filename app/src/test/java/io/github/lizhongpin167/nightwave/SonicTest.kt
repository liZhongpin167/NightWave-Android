package io.github.lizhongpin167.nightwave

import io.github.lizhongpin167.nightwave.data.*
import io.github.lizhongpin167.nightwave.source.*
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.security.MessageDigest

class SonicTest {
    private val client = SonicClient { "测试 +&" }
    private fun MockWebServer.source(kind: String = "NAVIDROME") =
        Source("qa","QA",kind,url("/music").toString(),"user +&")
    private fun MockWebServer.ok(fields: String) =
        enqueue(MockResponse().setBody("""{"subsonic-response":{"status":"ok",$fields}}"""))
    private fun input(address: String) = RemoteSourceInput("QA",SourceKind.NAVIDROME,address,"user")

    @Test fun normalizedRootAndTransport() {
        assertEquals("https://music.example.org/nd",input("music.example.org/nd/rest/").connection().endpoint)
        assertEquals("http://192.168.0.2:4533",input("http://192.168.0.2:4533/").connection().endpoint)
        for (bad in listOf("http://public.example.org","http://100.88.0.2","https://name:pass@nas","nas?a=b","nas#x"))
            assertThrows(IllegalArgumentException::class.java) { input(bad).connection() }
    }
    @Test fun authenticationAndFailure() {
        MockWebServer().use { server ->
            server.start()
            val source = server.source()
            server.ok(""""version":"1.16.1"""")
            client.verify(source,"测试 +&")
            val req = server.takeRequest().requestUrl!!
            assertEquals("/music/rest/ping.view",req.encodedPath)
            assertNull(req.queryParameter("p"))
            assertEquals(source.username,req.queryParameter("u"))
            val salt = req.queryParameter("s")!!
            val hash = MessageDigest.getInstance("MD5").digest(("测试 +&"+salt).toByteArray()).joinToString(""){"%02x".format(it)}
            assertEquals(hash,req.queryParameter("t"))
            server.enqueue(MockResponse().setBody("""{"subsonic-response":{"status":"failed","error":{"code":40}}}"""))
            assertThrows(IllegalArgumentException::class.java) { client.verify(source,"bad") }
            assertNotEquals(salt,server.takeRequest().requestUrl!!.queryParameter("s"))
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location","/outside"))
            assertThrows(IllegalArgumentException::class.java) { client.verify(source,"bad") }
            assertEquals(3,server.requestCount)
        }
    }
    @Test fun scanAndReadOnlyPlaylist() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val source = server.source()
            server.ok(""""searchResult3":{"song":[{"id":"01","title":"QA","bitRate":320,"duration":23,"coverArt":"a"}]}""")
            server.ok(""""searchResult3":{}""")
            val tracks = mutableListOf<Track>()
            client.scan(source,123) { tracks.addAll(it) }
            val song = tracks.single()
            assertEquals("01",song.path)
            assertEquals(23000L,song.duration)
            assertEquals(320000L,song.bitrate)
            assertEquals("a",song.coverOrigin)
            assertEquals("0",server.takeRequest().requestUrl!!.queryParameter("songOffset"))
            assertEquals("1",server.takeRequest().requestUrl!!.queryParameter("songOffset"))
            server.ok(""""playlists":{"playlist":[{"id":5,"name":"Test"}]}""")
            server.ok(""""playlist":{"songCount":1,"entry":[{"id":"01"}]}""")
            val list = client.playlists(source).single()
            assertTrue(list.syncedList && !list.fromFnMusic)
            assertTrue(list.trackIds.contains(song.id))
        }
    }
    @Test fun classicAlbums() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.ok(""""albumList2":{"album":[{"id":7}]}""")
            server.ok(""""album":{"song":[{"id":99}]}""")
            server.ok(""""albumList2":{}""")
            val tracks = mutableListOf<Track>()
            client.scan(server.source("SUBSONIC"),12) { tracks.addAll(it) }
            assertEquals("99",tracks.single().remoteId)
        }
    }
    @Test fun repeatedOrInvalidPageStopsBeforePrune() {
        MockWebServer().use { server ->
            server.start()
            repeat(2) { server.ok(""""searchResult3":{"song":[{"id":"a"}]}""") }
            server.ok(""""searchResult3":{"song":"invalid"}""")
            repeat(2) {
                assertThrows(IOException::class.java) { runBlocking { client.scan(server.source(),1) {} } }
            }
        }
    }
    @Test fun seekAndRejectNonAudio() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range","bytes 3-5/6").setBody("xyz"))
            server.enqueue(MockResponse().setHeader("Content-Type","application/json").setBody("{}"))
            client.reader(server.source(),"a&b",6).use { reader ->
                val buf = ByteArray(3)
                assertEquals(3,reader.readAt(3,buf,0,3))
                assertEquals("xyz",String(buf))
                val req=server.takeRequest()
                assertEquals("bytes=3-",req.getHeader("Range"))
                assertEquals("a&b",req.requestUrl!!.queryParameter("id"))
                assertThrows(IOException::class.java) { reader.readAt(0,buf,0,3) }
            }
        }
    }
}
