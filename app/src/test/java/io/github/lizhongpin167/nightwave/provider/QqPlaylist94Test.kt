package io.github.lizhongpin167.nightwave.provider.qq

import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.provider.qqmusic.QQMusicPlaylistClient
import com.lladlam.melox.core.provider.qqmusic.QQMusicSession
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class QqPlaylist94Test {
    private fun playlist(size: Int) = MusicPlaylistSummary(
        MusicResourceId(MusicSource.QQMusic, "100"), "Sample", trackCount = size
    )

    // Terminal application interceptor: no network, files, users or device state.
    private fun fake(reply: () -> String): QQMusicPlaylistClient {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .message("OK").code(200).body(reply().toResponseBody()).build()
        }.build()
        return QQMusicPlaylistClient({ QQMusicSession("", "", "") }, http)
    }

    @Test fun blockingReadNeverRunsOnCallingThread() = runBlocking {
        val caller = Thread.currentThread()
        val client = fake {
            assertNotSame(caller, Thread.currentThread())
            """{"req_0":{"code":0,"data":{"songlist":[{"mid":"s1","name":"Test"}]}}}"""
        }
        val data = client.detail(playlist(1))
        assertSame(caller, Thread.currentThread())
        assertEquals("Test", data.tracks.single().title)
    }

    @Test fun missingPageIsNotAPlaylistWithZeroTracks() {
        for (reply in listOf("""{"req_0":{"code":0}}""", """{"req_0":{"code":0,"data":{}}}""",
            """{"req_0":{"code":0,"data":{"songlist":[]}}}""")) {
            assertThrows(IOException::class.java) { runBlocking { fake { reply }.detail(playlist(3)) } }
        }
    }

    @Test fun emptyPlaylistRemainsValid() = runBlocking {
        val reply = """{"req_0":{"code":0,"data":{"total_song_num":0,"songlist":[]}}}"""
        assertTrue(fake { reply }.detail(playlist(0)).tracks.isEmpty())
    }

    @Test fun playlistPreservesOccurrencesButRejectsLoopingPages() = runBlocking {
        var rows = emptyList<String>()
        collectPages(3, { page ->
            check(page <= 3)
            Slice(if (page == 1) listOf("a", "b", "b") else listOf("b", "c", "a"), null)
        }, { it }, keepRepeats = true) { rows = it }
        assertEquals(listOf("a", "b", "b", "b", "c", "a"), rows)
    }

    @Test fun countsMatchEvenWhenDetailsOmitTotals() = runBlocking {
        for (count in listOf(3, 20, 1888, 6660)) {
            var start = 0
            val client = fake {
                val end = minOf(start + SONG_PAGE, count)
                val rows = (start until end).joinToString(",") { """{"mid":"s$it","name":"Track $it"}""" }
                start = end
                """{"req_0":{"code":0,"data":{"songlist":[$rows]}}}"""
            }
            var actual = emptyList<String>()
            collectPages(SONG_PAGE, { page ->
                val data = client.detail(playlist(count), page, SONG_PAGE)
                Slice(data.tracks.map { it.id.value }, data.total, data.hasMore)
            }, { it }, keepRepeats = true) { actual = it }
            assertEquals((0 until count).map { "s$it" }, actual)
        }
    }
}
