package io.github.lizhongpin167.nightwave

import io.github.lizhongpin167.nightwave.data.*
import io.github.lizhongpin167.nightwave.source.FnMusic
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.ByteString.Companion.encodeUtf8
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class FnMusicTest {
    private fun source(server: MockWebServer) =
        Source("test", "飞牛音乐", "FNMUSIC", server.url("/").toString().trimEnd('/'), "listener", serviceSource="fn-music:keep")
    private fun json(data: String) = MockResponse().setBody("""{"code":0,"data":$data}""")
    private fun login() = json("""{"userToken":"test+/="}""")
    private fun page(guid: String, total: Int = 2) = json("""{"total":$total,"list":[{
        "guid":"$guid","title":"星光","duration":186300,"artists":[{"name":"A"},{"name":"B"}],
        "album":{"name":"夜航","coverId":"album_7"},
        "audioSpec":{"size":8,"path":"/private/track.flac","format":"flac","sampleRate":44100}}]}""")

    @Test fun bareAddressUsesTlsAndPlaintextRequiresPrivateAddress() {
        fun input(host: String) = RemoteSourceInput("飞牛音乐", SourceKind.FNMUSIC, host, "listener")
        assertEquals("https://192.168.1.2:5667", input("192.168.1.2:5667/music/").connection().endpoint)
        assertEquals("https://nas.example:8443", input("nas.example").copy(port=8443).connection().endpoint)
        assertEquals("http://10.1.1.1:5666", input("http://10.1.1.1:5666").connection().endpoint)
        listOf("https://user:pass@nas", "http://example.org", "http://172.32.1.1",
            "nas:65536", "nas/music?id=1", "nas/other", "ftp://nas").forEach {
            assertThrows(IllegalArgumentException::class.java) { input(it).connection() }
        }
        assertThrows(IllegalArgumentException::class.java) { input("nas").copy(username="").connection() }
    }

    @Test fun sharedHttpRequiresConfirmationAndPreservesTheRelay() {
        fun input(ip: String) = RemoteSourceInput("听屿", SourceKind.FNMUSIC, "http://$ip:52100", "listener")
        for (ip in listOf("100.64.0.0", "100.96.0.42", "100.127.255.255")) {
            val pending = input(ip)
            assertThrows(IllegalArgumentException::class.java) { pending.connection() }
            val trusted = pending.copy(trustedVpnHttp = true)
            assertEquals(pending.address, trusted.connection().endpoint)
            assertThrows(IllegalArgumentException::class.java) { trusted.copy(nasCode = "test").connection() }
        }
        for (ip in listOf("100.63.255.255", "100.128.0.0", "100.064.2.1", "100.64.1.256", "example.org")) {
            assertThrows(IllegalArgumentException::class.java) { input(ip).copy(trustedVpnHttp = true).connection() }
        }
    }

    @Test fun missingVpnStopsLoginAndRestoredSessionsBeforeNetworkIO() {
        val source = Source("vpn", "听屿", "FNMUSIC", "http://100.64.0.1:52100", "listener", serviceSource="fn-music:keep")
        val api = FnMusic { "test" }
        assertTrue(assertThrows(IOException::class.java) { api.verify(source,"dummy") }.message!!.contains("VPN"))
        assertThrows(IllegalArgumentException::class.java) { api.signInUrl(source.endpoint) }
        assertThrows(IOException::class.java) { api.cover(source,"cover") }
    }

    @Test fun hearIsleNullCoverRescansOldRowsAndReadsFlacOverOneRange() = runBlocking {
        MockWebServer().use { server ->
            val api = FnMusic { "fixture" }
            val source = source(server)
            server.enqueue(json("""{"total":1,"list":[{"guid":"song","title":"Test","coverId":null,
                "album":{"name":"未知专辑","coverId":null},"hasLyric":false,
                "audioSpec":{"format":"flac","size":0}}]}"""))
            var rows = emptyList<Track>()
            api.scan(source, 5) { rows = it }
            val track = rows.single()
            val old = track.copy(metadataKey=MetadataCache.key(track), favorite=true, lyrics="saved")
            val merged = MetadataCache.merge(track,old)
            assertTrue(MetadataCache.needsRead(merged))
            assertTrue(merged.favorite)
            assertEquals("saved",merged.lyrics)
            val items = listOf("ALBUM=Island","ARTIST=Night","LYRICS=[00:01]Wave")
            val tags = java.nio.ByteBuffer.allocate(8+items.sumOf { it.length+4 })
                .order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(0).putInt(items.size)
            items.forEach { tags.putInt(it.length).put(it.encodeToByteArray()) }
            val pic = byteArrayOf(1,2,3,4)
            val payload = "fLaC".encodeToByteArray() + byteArrayOf(0,0,0,34) +
                java.nio.ByteBuffer.allocate(34).putLong(10,(44100L shl 44) or 88200L).array() +
                byteArrayOf(4,0,0,tags.capacity().toByte()) + tags.array() +
                byteArrayOf(0x86.toByte(),0,0,36) + ByteArray(28) + byteArrayOf(0,0,0,4) + pic
            server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Type","audio/flac")
                .setHeader("Content-Range","bytes 0-999/1000").setBody(okio.Buffer().write(payload)))
            val flac = api.reader(source,track.remoteId,-1).use { requireNotNull(FlacTags.read(it) {}) }
            assertEquals("Island",flac.fields["ALBUM"])
            assertEquals("Night",flac.fields["ARTIST"])
            assertEquals("[00:01]Wave",flac.fields["LYRICS"])
            assertArrayEquals(pic,flac.art)
            server.takeRequest()
            assertEquals("bytes=0-",server.takeRequest().getHeader("Range"))
            val done = merged.copy(metadataKey=MetadataCache.revision(merged))
            assertFalse(MetadataCache.needsRead(MetadataCache.merge(track,done)))
        }
    }

    @Test fun chartOnlyPagesDoNotHideRealSongsOrImportChartPlaylists() = runBlocking {
        MockWebServer().use { server ->
            val api = FnMusic { "fixture" }
            val src = source(server)
            val filename = "virtual".encodeUtf8().sha256().hex().take(32) + ".flac"
            val fake = """{"guid":"virtual","audioSpec":{"path":"$filename"}}"""
            server.enqueue(json("""{"total":2,"list":[$fake]}"""))
            server.enqueue(json("""{"total":2,"list":[{"guid":"real","audioSpec":{"path":"$filename"}}]}"""))
            val found = mutableListOf<String>()
            api.scan(src,1L) { found.addAll(it.map(Track::remoteId)) }
            assertEquals(listOf("real"),found)
            server.enqueue(json("""{"total":2,"list":[$fake,{"guid":"real"}]}"""))
            server.enqueue(json("""{"total":1,"list":[{"guid":"fnchart-test-1","name":"chart"}]}"""))
            val lists = api.playlists(src)
            assertEquals(1,lists.size)
            assertEquals(trackId(src.id,"real"),JSONObject("""{"ids":${lists.single().trackIds}}""").getJSONArray("ids").getString(0))
        }
    }

    private fun signed(req: RecordedRequest, data: String) {
        val parts = req.getHeader("authx")!!.split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
        val canonical = listOf("NDzZTVxnRKP8Z0jXg1VAMonaG8akvh", req.path!!.substringBefore('?'),
            parts.getValue("nonce"), parts.getValue("timestamp"), data.encodeUtf8().md5().hex(),
            "6D5602D4-A342-4799-A0F0-BB795E7167D0").joinToString("_")
        assertEquals(canonical.encodeUtf8().md5().hex(), parts.getValue("sign"))
        assertNull(req.getHeader("Authorization"))
    }

    @Test fun loginProbePagingAndMetadata() {
        MockWebServer().use { server ->
            val source = source(server)
            val api = FnMusic { error("must reuse session") }
            server.enqueue(login())
            server.enqueue(page("one"))
            server.enqueue(page("one"))
            server.enqueue(page("two"))
            api.activate(source, api.verify(source, "dummy secret"))
            val tracks = mutableListOf<Track>()
            runBlocking { api.scan(source, 42) { tracks.addAll(it) } }
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/music/api/v1/user/password-login", request.path)
            assertNull(request.getHeader("Cookie"))
            val body = request.body.readUtf8()
            signed(request, body)
            val fields = JSONObject(body)
            assertEquals("listener", fields.getString("username"))
            assertEquals("dummy secret".encodeUtf8().sha256().hex(), fields.getString("password"))
            assertTrue(fields.getString("deviceId").matches(Regex("[0-9a-f]{32}")))
            signed(server.takeRequest(), "page=1&size=1")
            for (page in 1..2) {
                val req = server.takeRequest()
                assertEquals("music-token=test%2B%2F%3D", req.getHeader("Cookie"))
                assertEquals("/music/api/v1/track/list", req.requestUrl!!.encodedPath)
                signed(req, "page=$page&size=100&sort=createdAt,desc")
            }
            assertEquals(listOf("one","two"), tracks.map { it.remoteId })
            val first = tracks.first()
            assertEquals("A / B", first.artist)
            assertEquals("夜航", first.album)
            assertEquals("album_7", first.coverOrigin)
            assertEquals(186300L, first.duration)
            assertEquals("track.flac", first.fileName)
            assertEquals("one", first.path)
            assertEquals("FLAC", first.format)
            val saved = first.copy(favorite=true, position=153, downloadPath="saved",
                cover="/art/test",metadataKey=MetadataCache.revision(first))
            assertEquals(saved, MetadataCache.merge(first, saved) { true })
            assertTrue(MetadataCache.needsRead(MetadataCache.merge(first.copy(coverOrigin="new"), saved) { true }))
        }
    }

    @Test fun playsAndSeeksWithTokenWithoutPassword() {
        MockWebServer().use { server ->
            val api = FnMusic { "local-test" }
            val source = source(server)
            server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range","bytes 0-7/8").setBody("abcdefgh"))
            server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range","bytes 5-7/8").setBody("fgh"))
            api.reader(source,"t1",0).use { reader ->
                val buf = ByteArray(3)
                assertEquals(3, reader.readAt(0,buf,0,3))
                assertEquals("abc",String(buf))
                assertEquals(8L,reader.length)
                assertEquals(3,reader.readAt(5,buf,0,3))
                assertEquals("fgh",String(buf))
                assertEquals(-1,reader.readAt(8,buf,0,3))
            }
            assertEquals(2,server.requestCount)
            val initial = server.takeRequest()
            assertEquals("bytes=0-", initial.getHeader("Range"))
            assertEquals("/music/api/v1/track/stream?guid=t1", initial.path)
            signed(initial,"guid=t1")
            assertEquals("bytes=5-",server.takeRequest().getHeader("Range"))
            assertEquals("music-token=local-test",initial.getHeader("Cookie"))
        }
    }

    @Test fun loginFailureAndRedirectNeverBecomeValidSessions() {
        MockWebServer().use { server ->
            val api = FnMusic { "dummy" }
            val source = source(server)
            server.enqueue(MockResponse().setBody("""{"code":1001,"msg":"sensitive"}"""))
            val error = assertThrows(IOException::class.java) { api.verify(source,"dummy") }
            assertFalse(error.message!!.contains("sensitive"))
            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location",server.url("/secret")))
            assertThrows(IOException::class.java) { api.verify(source,"dummy") }
            server.enqueue(login())
            server.enqueue(MockResponse().setResponseCode(403))
            assertThrows(IOException::class.java) { api.verify(source,"dummy") }
            assertEquals(4,server.requestCount)
        }
    }

    @Test fun incompleteAndRepeatedPagesCannotFinishScan() {
        MockWebServer().use { server ->
            val api = FnMusic { "dummy" }
            val source = source(server)
            for (invalid in listOf(page("one"), json("""{"list":[],"total":2}"""), page("two",3))) {
                server.enqueue(page("one"))
                server.enqueue(invalid)
                assertThrows(IOException::class.java) { runBlocking { api.scan(source,0) {} } }
            }
        }
    }

    @Test fun signedArtAndPreferredLyrics() {
        MockWebServer().use { server ->
            val api = FnMusic { "dummy" }
            val source = source(server)
            server.enqueue(MockResponse().setHeader("Content-Type","image/jpeg").setBody("pic"))
            server.enqueue(json("""{"preferred":"b","list":[{"guid":"a","content":"first"},{"guid":"b","content":"second"}]}"""))
            assertEquals("pic", String(api.cover(source,"album_7")))
            assertEquals("second",api.lyrics(source,"two"))
            signed(server.takeRequest(),"coverId=album_7&size=512")
            signed(server.takeRequest(),"trackGUID=two")
        }
    }
    @Test fun nasAuthorizationExchangesCodeThenRestoresOnlyTheMusicToken() {
        MockWebServer().use { server ->
            val source = source(server).copy(username="fnOS")
            val api = FnMusic { error("never request a NAS password") }
            server.enqueue(json("""{"nasOAuth":{"clientId":"music-client","url":""}}"""))
            val start = api.signInUrl(source.endpoint)
            assertEquals("/signin", start.encodedPath)
            assertEquals("music-client", start.queryParameter("client_id"))
            assertEquals(source.endpoint + "/music/oauth/result",start.queryParameter("redirect_uri"))
            assertFalse(api.sameServer(start, start.newBuilder().port(start.port+1).build()))
            assertFalse(api.sameServer(start, start.newBuilder().host("other.example").build()))
            server.enqueue(json("""{"userToken":"nas-test","user":{"guid":"user1"}}"""))
            server.enqueue(page("one"))
            val (identity,token) = api.exchange(source, "mock-grant")
            assertEquals("nas-test",token)
            val saved = source.copy(serviceSource = identity + ":keep")
            assertTrue(saved.fnNas)
            assertEquals("/music/api/v1/sys/config",server.takeRequest().path)
            val exchange = server.takeRequest()
            assertEquals("/music/api/v1/user/auth-login",exchange.path)
            val payload = exchange.body.readUtf8()
            assertEquals("mock-grant",JSONObject(payload).getString("code"))
            assertFalse(JSONObject(payload).has("password"))
            signed(exchange,payload)
            assertEquals("music-token=nas-test",server.takeRequest().getHeader("Cookie"))
            val restarted = FnMusic { token }
            server.enqueue(page("one",1))
            runBlocking { restarted.scan(saved,12) { assertEquals(1,it.size) } }
            assertEquals("music-token=nas-test",server.takeRequest().getHeader("Cookie"))
            server.enqueue(MockResponse().setHeader("Content-Type","application/json").setBody("""{"code":99999}"""))
            assertThrows(IOException::class.java) { runBlocking { restarted.scan(saved, 13) {} } }
            server.enqueue(json("""{"userToken":"changed","user":{"guid":"user2"}}"""))
            assertThrows(IllegalArgumentException::class.java) { api.exchange(saved,"another-account") }
        }
    }

    @Test fun rejectsDifferentNasLoginHost() {
        MockWebServer().use { server ->
            val source = source(server)
            val api = FnMusic { "dummy" }
            server.enqueue(json("""{"nasOAuth":{"clientId":"a","url":"https://other.example"}}"""))
            assertThrows(IllegalArgumentException::class.java) { api.signInUrl(source.endpoint) }
            assertEquals(1,server.requestCount)
        }
    }

    @Test fun likesAndLargePlaylistsKeepServerOrderAndUseSeparateIds() {
        MockWebServer().use { server ->
            val source = source(server)
            val api = FnMusic { "dummy" }
            server.enqueue(json("""{"total":2,"list":[{"guid":"z"},{"guid":"a"}]}"""))
            server.enqueue(json("""{"total":1,"list":[{"guid":"fav","name":"车载"}]}"""))
            for (start in 0..500 step 100) {
                val rows = (start..minOf(500,start+99)).joinToString(",") { """{"guid":"song$it"}""" }
                server.enqueue(json("""{"total":501,"list":[$rows]}"""))
            }
            val lists = runBlocking { api.playlists(source) }
            assertEquals(listOf("喜欢的歌曲","车载"),lists.map { it.name })
            assertTrue(lists.all { it.fromFnMusic })
            assertFalse(Playlist("manual", source.id, "车载").fromFnMusic)
            assertNotEquals(lists[0].id,lists[1].id)
            val likes = org.json.JSONArray(lists[0].trackIds)
            assertEquals(trackId(source.id,"z"),likes.getString(0))
            assertEquals(trackId(source.id,"a"),likes.getString(1))
            val songs = org.json.JSONArray(lists[1].trackIds)
            assertEquals(501,songs.length())
            assertEquals(trackId(source.id,"song500"),songs.getString(500))
            val first = server.takeRequest()
            assertEquals("/music/api/v1/favorite-track/list",first.requestUrl!!.encodedPath)
            signed(first,"page=1&size=100&sort=favoriteAt,desc")
            assertEquals("/music/api/v1/playlist/list",server.takeRequest().requestUrl!!.encodedPath)
            for (i in 1..6) {
                val req = server.takeRequest()
                assertEquals("/music/api/v1/track/playlist-detail/list",req.requestUrl!!.encodedPath)
                signed(req,"page=$i&playlistGUID=fav&size=100")
            }
        }
    }

    @Test fun failedDetailPageDoesNotProducePartialPlaylistSnapshot() {
        MockWebServer().use { server ->
            val api = FnMusic { "dummy" }
            val source = source(server)
            server.enqueue(json("""{"list":[],"total":0}"""))
            server.enqueue(json("""{"total":1,"list":[{"guid":"id","name":"mix"}]}"""))
            server.enqueue(MockResponse().setResponseCode(503))
            assertThrows(IOException::class.java) { runBlocking { api.playlists(source) } }
        }
    }

    @Test fun uncheckedLoginNeverReadsDiskOrReplaysPasswords() {
        MockWebServer().use { server ->
            val temp = source(server).copy(serviceSource="fn-nas:temp")
            val api = FnMusic { error("no stored credential lookup") }
            api.activate(temp, "temporary")
            server.enqueue(json("""{"list":[],"total":0}"""))
            runBlocking { api.scan(temp, 1) {} }
            assertEquals("music-token=temporary",server.takeRequest().getHeader("Cookie"))
            api.forget(temp.id)
            assertThrows(IOException::class.java) { runBlocking { api.scan(temp,2) {} } }
            assertEquals(1,server.requestCount)
        }
    }

    @Test fun expiredMusicTokenDoesNotTriggerAutomaticLogin() {
        MockWebServer().use { server ->
            val saved = source(server)
            val api = FnMusic { "expired" }
            server.enqueue(MockResponse().setResponseCode(401))
            repeat(2) { assertThrows(IOException::class.java) { runBlocking { api.scan(saved,1) {} } } }
            assertEquals(1,server.requestCount)
            assertEquals("GET",server.takeRequest().method)
        }
    }
}
