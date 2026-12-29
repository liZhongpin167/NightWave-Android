package io.github.lizhongpin167.nightwave.provider.qq

import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.model.ProviderTrackMetadata
import com.lladlam.melox.core.provider.qqmusic.QQMusicPlaylistClient
import com.lladlam.melox.core.provider.qqmusic.QQMusicSession
import com.lladlam.melox.core.provider.qqmusic.QQServiceError
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Terminal interceptor only: synthetic rows and session, never a network connection. */
class QqPlaylistCursor131Test {
    private val liked = MusicPlaylistSummary(MusicResourceId(MusicSource.QQMusic, "42"),
        "Fixture", trackCount = 400, dirId = 201)

    private fun client(reply: (JSONObject, JSONObject) -> JSONObject): QQMusicPlaylistClient {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
            val req = body.getJSONObject("req_0")
            assertEquals("music.srfDissInfo.DissInfo", req.getString("module"))
            assertEquals("CgiGetDiss", req.getString("method"))
            assertNull(request.url.query)
            val result = reply(body.getJSONObject("comm"), req.getJSONObject("param"))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("fixture").body(result.toString().toResponseBody()).build()
        }.build()
        return QQMusicPlaylistClient({ QQMusicSession("login_type=1", "123", "fixture") }, http)
    }

    private fun ok(data: JSONObject) = JSONObject().put("code", 0)
        .put("req_0", JSONObject().put("code", 0).put("data", data))

    @Test fun everyLikedPageUsesThePrivateDirectoryIncludingTheTailBeyond400() = runBlocking {
        val api = client { comm, param ->
            assertEquals(19, comm.getInt("ct"))
            assertEquals(0, comm.getInt("cv"))
            assertFalse(comm.has("v"))
            assertEquals("123", comm.getString("qq"))
            assertEquals("fixture", comm.getString("authst"))
            assertEquals(1, comm.getInt("tmeLoginType"))
            assertEquals(0L, param.getLong("disstid"))
            assertEquals(201, param.getInt("dirid"))
            assertEquals(100, param.getInt("song_num"))
            val offset = param.getInt("song_begin")
            val end = minOf(1896, offset + 100)
            val songs = JSONArray()
            for (i in offset until end) songs.put(JSONObject().put("mid", "s$i")
                .put("id", i + 1).put("type", 0).put("songtype", 13))
            ok(JSONObject().put("songlist", songs).put("total_song_num", 1896)
                .put("hasmore", if (end < 1896) 1 else 0)
                .put("dirinfo", JSONObject().put("id", 201)))
        }
        val ids = mutableListOf<String>()
        for (offset in 0..1800 step 100) {
            val page = api.pageAt(liked, offset)
            assertEquals(liked.id, page.summary.id)
            assertEquals(201, page.summary.dirId)
            assertEquals(if (offset == 1800) 96 else 100, page.rawCount)
            assertEquals(1896L, page.total)
            assertEquals(offset < 1800, page.hasMore)
            val metadata = page.tracks.first().providerMetadata as ProviderTrackMetadata.QQMusic
            assertEquals(0, metadata.songType)
            assertEquals(offset + 1L, metadata.numericSongId)
            ids += page.tracks.map { it.id.value }
        }
        assertEquals((0 until 1896).map { "s$it" }, ids)
    }

    @Test fun rawCountIncludesMissingSlotsAndRepeatedMidsButStrictDetailStillFails() {
        val offsets = mutableListOf<Int>()
        val api = client { _, param ->
            val offset = param.getInt("song_begin")
            offsets += offset
            if (offset == 400) {
                val rows = JSONArray().put(JSONObject().put("mid", "first")).put(JSONObject.NULL)
                    .put(JSONObject()).put(JSONObject().put("mid", "first"))
                    .put(JSONObject().put("mid", "null").put("songmid", "last"))
                ok(JSONObject().put("songlist", rows).put("hasmore", "1"))
            } else ok(JSONObject().put("songlist", JSONArray().put(JSONObject()
                .put("mid", JSONObject().put("song", "tail")))).put("hasmore", false))
        }
        runBlocking {
            val page = api.pageAt(liked, 400)
            assertEquals(5, page.rawCount)
            assertEquals(listOf("first", "first", "last"), page.tracks.map { it.id.value })
            assertNull(page.total)
            assertEquals(true, page.hasMore)
            val next = api.pageAt(liked, 400 + page.rawCount)
            assertEquals("tail", next.tracks.single().id.value)
            assertEquals(false, next.hasMore)
        }
        assertThrows(IOException::class.java) { runBlocking { api.detail(liked, 3, 200) } }
        assertEquals(listOf(400, 405, 400), offsets)
    }

    @Test fun ordinaryDissKeepsItsPublicIdAndLegacyPageSizeBound() = runBlocking {
        val api = client { comm, param ->
            assertFalse(comm.has("authst"))
            assertEquals(42L, param.getLong("disstid"))
            assertEquals(0, param.getInt("dirid"))
            assertEquals(200, param.getInt("song_num"))
            assertEquals(400, param.getInt("song_begin"))
            ok(JSONObject().put("songlist", JSONArray().put(JSONObject().put("mid", "public"))))
        }
        assertEquals("public", api.detail(liked.copy(dirId = 9), 3, 500).tracks.single().id.value)
    }

    @Test fun aRejectedPageMayBeRetriedAtItsOriginalOffsetWithoutEchoingServiceText() {
        val offsets = mutableListOf<Int>()
        val api = client { _, param ->
            offsets += param.getInt("song_begin")
            val data = JSONObject().put("songlist", JSONArray().put(JSONObject().put("mid", "retry")))
            if (offsets.size == 1) data.put("subcode", 87).put("message", "private-response")
            ok(data)
        }
        val failure = assertThrows(QQServiceError::class.java) { runBlocking { api.pageAt(liked, 400) } }
        assertEquals(87, failure.business)
        assertFalse(failure.message.orEmpty().contains("private-response"))
        assertEquals("retry", runBlocking { api.pageAt(liked, 400) }.tracks.single().id.value)
        assertEquals(listOf(400, 400), offsets)
    }

    @Test fun onlyAnExplicitlyEmptyFirstPageMayOmitSonglist() {
        val empty = JSONObject().put("total_song_num", 0)
        val api = client { _, _ -> ok(empty) }
        assertEquals(0, runBlocking { api.pageAt(liked, 0) }.rawCount)
        assertThrows(IOException::class.java) { runBlocking { api.pageAt(liked, 100) } }
        for (bad in listOf(ok(JSONObject()), ok(JSONObject().put("total_song_num", 0).put("songlist", "broken")),
            ok(empty).put("code", 1), ok(empty).put("req_0", JSONObject().put("data", empty)),
            ok(JSONObject().put("code", 7).put("total_song_num", 0)))) {
            val broken = client { _, _ -> bad }
            assertThrows(IOException::class.java) { runBlocking { broken.pageAt(liked, 0) } }
        }
    }
}
