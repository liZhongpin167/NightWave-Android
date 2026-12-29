package io.github.lizhongpin167.nightwave.provider.qq

import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.provider.qqmusic.QQMusicPlaylistClient
import com.lladlam.melox.core.provider.qqmusic.QQMusicSession
import io.github.lizhongpin167.nightwave.data.Track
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Synthetic pages and temporary snapshots only. The interceptor never opens a connection. */
class QqLikedPages131Test {
    @get:Rule val folder = TemporaryFolder()
    private val owner = "qqmusic:fixture"
    private val liked = MusicPlaylistSummary(MusicResourceId(MusicSource.QQMusic, "42"),
        "Fixture", dirId = 201, trackCount = 2)
    private fun track(mid: String) = Track(mid, owner, mid, "", mid)
    private fun client(reply: (Int) -> JSONObject): QQMusicPlaylistClient {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val json = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            val args = JSONObject(json).getJSONObject("req_0").getJSONObject("param")
            assertEquals(SONG_PAGE, args.getInt("song_num"))
            val data = reply(args.getInt("song_begin"))
            val body = JSONObject().put("code", 0).put("req_0", JSONObject().put("code", 0).put("data", data))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("fixture").body(body.toString().toResponseBody()).build()
        }.build()
        return QQMusicPlaylistClient({ QQMusicSession("", "", "") }, http)
    }

    @Test fun oldSnapshotsCannotAnswerMembershipEvenWithTheSameEstimate() = runBlocking {
        val cache = QqPlaylistCache(folder.root)
        cache.load(owner, liked.id.value, liked.trackCount, false, {}) { it(listOf(track("a"))) }
        val visible = mutableListOf<List<String>>()
        val show: (List<Track>) -> Unit = { rows -> visible.add(rows.map { it.remoteId }) }
        try {
            cache.load(owner, liked, false, show) { throw IOException("offline") }
            fail("The old in-memory snapshot was accepted")
        } catch (_: IOException) { }
        QqPlaylistCache(folder.root).load(owner, liked, false, show) { it(listOf(track("a"), track("b"))) }
        QqPlaylistCache(folder.root).load(owner, liked, false, show) { error("Fresh checked snapshot missed") }
        assertEquals(listOf(listOf("a", "b"), listOf("a", "b")), visible)
    }

    @Test fun aFullPageIsNotTheEndJustBecauseTheDirectoryIsStale() = runBlocking {
        val offsets = mutableListOf<Int>()
        val api = client { offset ->
            offsets += offset
            val songs = JSONArray()
            val count = when (offset) { 0 -> SONG_PAGE; SONG_PAGE -> 1; else -> error("Unexpected page") }
            repeat(count) { songs.put(JSONObject().put("mid", "s" + (offset + it))) }
            JSONObject().put("songlist", songs)
        }
        var rows = emptyList<Track>()
        api.readPlaylistSongs(owner, liked) { rows = it }
        assertEquals(listOf(0, SONG_PAGE), offsets)
        assertEquals(SONG_PAGE + 1, rows.size)
        assertEquals("s" + SONG_PAGE, rows.last().remoteId)
    }

    @Test fun aConfirmedEmptyCollectionSupersedesAnOldPositiveCount() = runBlocking {
        val api = client { JSONObject().put("total_song_num", 0).put("songlist", JSONArray()) }
        val cache = QqPlaylistCache(folder.root)
        var rows = listOf(track("old"))
        cache.load(owner, liked, false, { rows = it }) { api.readPlaylistSongs(owner, liked, it) }
        assertTrue(rows.isEmpty())
        QqPlaylistCache(folder.root).load(owner, liked, false, { assertTrue(it.isEmpty()) }) { error("Disk miss") }
    }

    @Test fun anExplicitEndAfterAFullPageDoesNotProbeBeyondIt() = runBlocking {
        val api = client { offset ->
            assertEquals(0, offset)
            val songs = JSONArray()
            repeat(SONG_PAGE) { songs.put(JSONObject().put("mid", "song$it")) }
            JSONObject().put("songlist", songs).put("hasmore", 0)
        }
        var count = 0
        api.readPlaylistSongs(owner, liked.copy(trackCount = SONG_PAGE + 20)) { count = it.size }
        assertEquals(SONG_PAGE, count)
    }

    @Test fun anOverlapOrMissingTailCannotConfirmAnUnlike() = runBlocking {
        for (tail in listOf(Slice(listOf("b", "c"), 4L), Slice(listOf("c"), null))) {
            val result = submitQqChange({ throw IOException("unknown receipt") }) {
                var membership = emptySet<String>()
                collectPages(2, { if (it == 1) Slice(listOf("a", "b"), 4L) else tail },
                    { it }, keepRepeats = true, strict = true) { membership = it.toSet() }
                QqLikeChange("missing", false).matches(membership)
            }
            assertEquals(QqWriteResult.UNKNOWN, result)
        }
    }

    @Test fun anUnreadableRowOrAnUnconfirmedEmptyResponseCannotClearLikes() {
        for (songs in listOf(JSONArray(), JSONArray().put(JSONObject().put("mid", "a")).put(JSONObject()))) {
            val api = client { JSONObject().put("songlist", songs) }
            assertThrows(IOException::class.java) {
                runBlocking { api.readPlaylistSongs(owner, liked.copy(trackCount = null)) {} }
            }
        }
    }

    @Test fun aReadStartedBeforeInvalidationCannotRepopulateTheCache() = runBlocking {
        var now = 1L
        val cache = QqPlaylistCache(folder.root) { now }
        try {
            cache.load(owner, liked, false, {}) { publish ->
                publish(listOf(track("a"), track("b")))
                cache.invalidate()
                now++
            }
            fail("The pre-change read returned as fresh")
        } catch (_: IOException) { }
        var rows = emptyList<Track>()
        cache.load(owner, liked, false, { rows = it }) { it(listOf(track("a"))) }
        assertEquals(listOf("a"), rows.map { it.remoteId })
    }
}
