package io.github.lizhongpin167.nightwave.provider.qq

import com.lladlam.melox.core.provider.qqmusic.*
import io.github.lizhongpin167.nightwave.data.*
import io.github.lizhongpin167.nightwave.ui.useQueueRail
import java.io.IOException
import java.util.Base64
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class QqPreview95Test {
    @get:Rule val folder = TemporaryFolder()
    private val owner = "qqmusic:demo"
    private fun track(mid: String, account: String = owner) =
        Track(id = QQ_PREFIX + trackId(account, mid), sourceId = account, remoteId = mid,
            path = "media-$mid", title = "Title $mid", artist = "Artist", album = "Album",
            duration = 147000L, cover = "https://example.invalid/cover", metadataKey = "1234")
    private val songs = listOf(track("A"), track("B"), track("A"))

    @Test fun memorySwitchAndRestartUseZeroExtraCallsEvenWhenCatalogCountsUnavailableRows() = runBlocking {
        val cache = QqPlaylistCache(folder.root)
        var calls = 0
        var visible = emptyList<Track>()
        cache.load(owner, "likes", 1888, false, { visible = it }) { post ->
            calls++
            (1..1885).map { track("m$it") }.chunked(200).runningReduce { a,b -> a+b }.forEach(post)
        }
        val first = visible
        assertEquals(1885, first.size)
        cache.load(owner, "other", 3, false, { visible = it }) { post -> calls++; post(songs) }
        cache.load(owner, "likes", 1888, false, { visible = it }) { error("memory miss") }
        assertSame(first, visible)
        val restart = QqPlaylistCache(folder.root)
        restart.load(owner, "likes", 1888, false, { visible = it }) { error("disk miss") }
        assertEquals(first, visible)
        restart.load(owner, "other", 3, false, { visible = it }) { error("disk miss") }
        assertEquals(songs, visible)
        assertEquals(2, calls)
    }

    @Test fun failedRefreshNeverPublishesPartialReplacementAndRetryStillWorks() = runBlocking {
        val cache = QqPlaylistCache(folder.root)
        cache.load(owner, "a", 3, false, {}) { it(songs) }
        var visible = emptyList<Track>()
        try {
            cache.load(owner, "a", 4, false, { visible = it }) { post ->
                post(songs.take(1))
                throw IOException()
            }
            fail("expected failure")
        } catch (_: IOException) {}
        assertEquals(songs, visible)
        QqPlaylistCache(folder.root).load(owner, "a", 3, false, { assertEquals(songs, it) }) { error("lost backup") }
        cache.load(owner, "a", 3, true, { visible = it }) { it(songs.reversed().drop(1) + songs.first()) }
        assertEquals("B", visible.first().remoteId)
    }

    @Test fun expiryManualRefreshAndCountChangesServeStaleFirst() = runBlocking {
        var time = 5000L
        val cache = QqPlaylistCache(folder.root) { time }
        var calls = 0
        suspend fun show(n: Int) {
            var shown = false
            cache.load(owner, "a", n, false, { shown = true }) { post ->
                if (calls > 0) assertTrue(shown)
                calls++
                post(songs)
            }
        }
        show(3); time++; show(3)
        assertEquals(1, calls)
        time += 900_000; show(3)
        cache.invalidate(); time++; show(3)
        show(4)
        assertEquals(4, calls)
    }

    @Test fun separateOwnersAndLogoutOnlyRemoveThisAccount() = runBlocking {
        val cache = QqPlaylistCache(folder.root)
        val other = "qqmusic:other"
        cache.load(owner, "same", 3, false, {}) { it(songs) }
        val row = track("C", other)
        cache.load(other, "same", 3, false, { assertEquals(row, it.single()) }) { it(listOf(row)) }
        cache.forget(owner)
        val restart = QqPlaylistCache(folder.root)
        restart.load(other, "same", 3, false, { assertEquals(row, it.single()) }) { error("wrong deletion") }
        var called = false
        restart.load(owner, "same", 3, false, {}) { called = true; it(songs) }
        assertTrue(called)
    }

    @Test fun corruptDiskSnapshotIsIgnoredAndEmptyPlaylistsAreCached() = runBlocking {
        QqPlaylistCache(folder.root).load(owner, "x", 3, false, {}) { it(songs) }
        folder.root.walkTopDown().first { it.isFile }.writeBytes(byteArrayOf(1,2))
        val cache = QqPlaylistCache(folder.root)
        var called = false
        cache.load(owner, "x", 0, false, { assertTrue(it.isEmpty()) }) { called = true; it(emptyList()) }
        assertTrue(called)
        cache.load(owner, "x", 0, false, { assertTrue(it.isEmpty()) }) { error("empty miss") }
    }

    private fun mock(body: String): QQMusicApiClient {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            assertEquals("demo", chain.request().url.queryParameter("songmid"))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .message("OK").code(200).body(body.toResponseBody()).build()
        }.build()
        return QQMusicApiClient(httpClient = http)
    }

    @Test fun plainLrcUsesNativeClockAndSeekWithOffset() = runBlocking {
        val text = "[offset:100]\n[00:01.20]Test A &amp; B\n[00:04.300]Test C"
        val payload = Base64.getEncoder().encodeToString(text.toByteArray())
        val result = mock("callback({\"code\":0,\"lyric\":\"$payload\"})").lyricText("demo")
        val parsed = Lyrics.parse(result)
        assertEquals("Test A & B", parsed.first().text)
        assertEquals(1100L, parsed.first().time)
        assertEquals(1, Lyrics.active(parsed, 4200))
        assertEquals(0, Lyrics.active(parsed, 1300))
        assertEquals(-1, Lyrics.active(parsed, 0))
    }

    @Test fun noLyricsAndRequestErrorAreDistinct() {
        assertEquals("", runBlocking { mock("{\"code\":0}").lyricText("demo") })
        assertThrows(IOException::class.java) {
            runBlocking { mock("{\"code\":1}").lyricText("demo") }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { mock("{\"lyric\":\"!!\"}").lyricText("demo") }
        }
    }

    @Test fun membershipNeverGuessedFromIdentityBadgeOrPlayCount() {
        val data = JSONObject().put("level", 8).put("playCount", 6000)
        assertEquals(MusicMembership.UNKNOWN, benefitsOf(data, null).tier)
        val creator = JSONObject().put("isMusicVip", 1)
        assertEquals(MusicMembership.VIP, benefitsOf(data, creator).tier)
        assertEquals(MusicMembership.SUPER_VIP, benefitsOf(data, creator.put("isSuperVip", true)).tier)
        assertEquals(MusicMembership.STANDARD, benefitsOf(data.put("is_vip", 0), null).tier)
    }

    @Test fun avatarIsLimitedToProviderImages() {
        assertEquals("https://q.qlogo.cn/image", qqAvatar("//q.qlogo.cn/image"))
        assertEquals("https://y.qq.com/a", qqAvatar("https://y.qq.com/a"))
        assertNull(qqAvatar("https://qlogo.cn.example.invalid/a"))
        assertNull(qqAvatar("http://example.invalid/a"))
    }

    @Test fun queueOnlyInsetsThePlayerOnWideTablets() {
        assertTrue(useQueueRail(true, 1120f, 680f))
        assertFalse(useQueueRail(false, 1120f, 680f))
        assertFalse(useQueueRail(true, 780f, 1200f))
        assertFalse(useQueueRail(true, 720f, 500f))
        assertFalse(useQueueRail(false, 360f, 800f))
    }
}
