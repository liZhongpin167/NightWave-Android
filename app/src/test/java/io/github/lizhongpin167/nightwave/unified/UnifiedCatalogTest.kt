package io.github.lizhongpin167.nightwave.unified

import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.model.MusicTrack
import com.lladlam.melox.core.provider.qqmusic.QQMusicSession
import com.lladlam.melox.core.provider.qqmusic.QQPlaylistPage
import com.musicone.source.sdk.SourcePage
import io.github.lizhongpin167.nightwave.orbit.Incomplete
import io.github.lizhongpin167.nightwave.orbit.Page
import io.github.lizhongpin167.nightwave.orbit.Row
import io.github.lizhongpin167.nightwave.provider.kugou.KgItem
import io.github.lizhongpin167.nightwave.provider.kugou.details
import io.github.lizhongpin167.nightwave.provider.qq.QqGateway
import io.github.lizhongpin167.nightwave.provider.qq.QqShelf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class UnifiedCatalogTest {
    private val owner = "qqmusic:fixture"
    private fun resource(id: String) = MusicResourceId(MusicSource.QQMusic, id)
    private val list = MusicPlaylistSummary(resource("12"), "Mine", dirId = 4)
    private fun qqPage(raw: Int, total: Long?, more: Boolean?, vararg mids: String) =
        QQPlaylistPage(list, mids.map { MusicTrack(resource(it), it, emptyList()) }, raw, total, more, emptyList())
    private fun kgSong(key: Char, account: String = owner) =
        requireNotNull(KgItem("item", "Example", "Singer", hash = key.toString().repeat(32)).details(account))

    @Test fun directoryUsesSystemIdNotTitleAndDoesNotDuplicateSavedCopies() {
        val likes = list.copy(id = resource("24"), title = "custom", dirId = 201, trackCount = 6)
        val saved = list.copy(id = resource("36"), title = "我喜欢", dirId = 0)
        val entries = QqShelf(lists = listOf(list, likes), saved = listOf(saved, list)).importLists(owner)
        assertEquals(listOf("24", "12", "36"), entries.map { it.id })
        assertEquals(listOf(true, false, false), entries.map { it.liked })
        assertEquals(listOf(false, true, false), entries.map { it.created })
        assertEquals(6, entries.first().count)
        assertEquals(-1, entries.last().count)
        assertTrue(entries.all { it.owner == owner })
    }

    @Test fun qqImportUsesRawOffsetsRetainsOrderedRepeatsAndCountsUnplayableSlots() = runBlocking {
        val offsets = mutableListOf<Int>()
        val result = readQqPlaylist(owner, 90) { offset ->
            offsets.add(offset)
            when (offset) {
                0 -> qqPage(3, 5, true, "a", "a")
                3 -> qqPage(2, 5, false, "b", "a")
                else -> error("unexpected offset")
            }
        }
        assertEquals(listOf(0, 3), offsets)
        assertEquals(listOf("a", "a", "b", "a"), result.songs.map { it.key })
        assertTrue(result.songs.all { it.qq?.sourceId == owner && it.owner == owner })
        assertEquals(1, result.unavailable)
    }

    @Test fun qqGatewayPaginatesByRemoteSlotAndDoesNotReadLikesAsAPublicList() = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            val params = JSONObject(body).getJSONObject("req_0").getJSONObject("param")
            assertEquals(0, params.getInt("dirid"))
            assertEquals(12L, params.getLong("disstid"))
            val songs = when (params.getInt("song_begin")) {
                0 -> """[{"mid":"one"},{}]"""
                2 -> """[{"mid":"two"}]"""
                else -> error("wrong offset")
            }
            val response = """{"req_0":{"code":0,"data":{"total_song_num":3,"songlist":$songs}}}"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(response.toResponseBody()).build()
        }.build()
        val gateway = QqGateway(owner, http) { QQMusicSession("", "", "") }
        val result = readQqPlaylist(owner, 100) { gateway.playlistPage(list, it) }
        assertEquals(listOf("one", "two"), result.songs.map { it.key })
        assertEquals(1, result.unavailable)
        assertTrue(runCatching { gateway.playlistPage(list.copy(dirId = 201), 0) }
            .exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun qqImportNeverPublishesChangedStalledOrLoopingSnapshot() = runBlocking {
        val cases = listOf(
            qqPage(1, 4, true, "c"),
            qqPage(0, 3, true),
            qqPage(1, 3, true, "a"),
            qqPage(1, 3, false, "b")
        )
        for (bad in cases) {
            val failure = runCatching {
                readQqPlaylist(owner, 3) { offset ->
                    when (offset) {
                        0 -> qqPage(1, 3, true, "a")
                        1 -> bad
                        else -> error("continued after invalid page")
                    }
                }
            }.exceptionOrNull()
            assertTrue(failure is Incomplete)
        }
        assertTrue(readQqPlaylist(owner, 7) { qqPage(0, 0, false) }.songs.isEmpty())
    }

    @Test fun spotifyValidatesTotalBeforeDroppingUnavailableUris() = runBlocking {
        val a = Row("First", "Example", "spotify:track:" + "a".repeat(22))
        val b = a.copy(uri = "spotify:track:" + "b".repeat(22))
        val result = readSpotifyLikes(owner) { offset ->
            when (offset) {
                0 -> Page(listOf(a, a.copy(uri = null)), 0, 3, 2)
                2 -> Page(listOf(b), 2, 3, null)
                else -> error("unexpected offset")
            }
        }
        assertEquals(listOf(a, b), result.songs.map { it.spotify })
        assertEquals(1, result.unavailable)
        assertTrue(runCatching { readSpotifyLikes(owner) { Page(listOf(a), 0, 2, null) } }
            .exceptionOrNull() is Incomplete)
        assertTrue(runCatching { readSpotifyLikes(owner) { Page(listOf(a, a), 0, 2, null) } }
            .exceptionOrNull() is Incomplete)
    }

    @Test fun kgReadsFreshCursorAndRefusesCrossAccountOrTruncatedLists() = runBlocking {
        val a = kgSong('a')
        val b = kgSong('b')
        val result = readKgLikes(owner, 3) { cursor ->
            when (cursor) {
                null -> SourcePage(listOf(a, kgSong('0')), "second")
                "second" -> SourcePage(listOf(b), null)
                else -> error("unexpected cursor")
            }
        }
        assertEquals(listOf(a, b), result.songs.map { it.kg })
        assertEquals(1, result.unavailable)
        assertTrue(runCatching { readKgLikes(owner, 2) { SourcePage(listOf(a), null) } }
            .exceptionOrNull() is Incomplete)
        assertTrue(runCatching {
            readKgLikes(owner, null) { SourcePage(listOf(if (it == null) a else b), "loop") }
        }.exceptionOrNull() is Incomplete)
        assertTrue(runCatching {
            readKgLikes(owner, 1) { SourcePage(listOf(kgSong('a', "another")), null) }
        }.isFailure)
    }

    @Test fun cancellationCannotBecomeAnEmptyOrPartialLibrary() = runBlocking {
        val cause = CancellationException("cancel")
        val failure = runCatching {
            readKgLikes(owner, 2) { cursor ->
                if (cursor != null) throw cause
                SourcePage(listOf(kgSong('a')), "next")
            }
        }.exceptionOrNull()
        assertSame(cause, failure)
    }
}
