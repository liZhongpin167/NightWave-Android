package io.github.lizhongpin167.nightwave.lyrics

import io.github.lizhongpin167.nightwave.data.*
import io.github.lizhongpin167.nightwave.sync.*
import io.github.lizhongpin167.nightwave.sync.Platform.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class LyricResolverTest {
    private val kg = Track("queue:3", "kugou:queue", "", "", "Fixture 07", "Unit Artist", "Test Album", 175000L)
    private val qq = kg.copy(id = "qq:1", sourceId = "qqmusic:user", remoteId = "qqsong")
    private val spotify = kg.copy(id = "spotify:track:test", sourceId = "spotify")
    private val local = kg.copy(id = "file", sourceId = "local", path = "/private/not-sent.flac")
    private val hit = lyricContent("[00:01]fixture-one")
    private val second = lyricContent("fixture-two")
    private val log = mutableListOf<String>()
    private val owners = mutableMapOf(QQ to "qqmusic:user", KUGOU to "kg")
    private var direct: suspend () -> LyricResult = { LyricResult.None }
    private var disk: suspend () -> LyricResult = { LyricResult.None }
    private var lookup: suspend (Platform) -> LyricResult = { LyricResult.None }
    private var now = 0L
    private val fake = object : LyricSources {
        override fun owner(platform: Platform) = owners[platform]
        override fun songId(track: Track, origin: Platform) = track.id
        override suspend fun direct(track: Track, origin: Platform, owner: String): LyricResult {
            log += "own:$origin"
            return direct.invoke()
        }
        override suspend fun local(song: Recording): LyricResult {
            log += "indexed"
            return disk()
        }
        override suspend fun alternate(platform: Platform, owner: String, song: Recording): LyricResult {
            log += "other:$platform"
            return lookup(platform)
        }
    }
    private val resolver = LyricResolver(fake, { now })

    @Test fun nativeHitStopsBeforeLocalIndexAndOtherServices() = runBlocking {
        direct = { hit }
        assertEquals(hit, resolver.lookup(kg, false))
        assertEquals(listOf("own:KUGOU"), log)
    }

    @Test fun embeddedLyricsAlwaysWinEvenAfterACachedMiss() = runBlocking {
        assertEquals(LyricResult.None, resolver.lookup(qq, false))
        log.clear()
        assertEquals(second, resolver.lookup(qq.copy(lyrics = "fixture-two"), false))
        assertTrue(log.isEmpty())
    }

    @Test fun emptyKugouResponseFallsBackToQQ() = runBlocking {
        lookup = { hit }
        assertEquals(hit, resolver.lookup(kg, false))
        assertEquals(listOf("own:KUGOU", "indexed", "other:QQ"), log)
    }

    @Test fun qqExceptionDoesNotPreventKugouLookup() = runBlocking {
        direct = { throw IOException("test") }
        lookup = { second }
        assertEquals(second, resolver.lookup(qq, false))
        assertEquals(listOf("own:QQ", "indexed", "other:KUGOU"), log)
    }

    @Test fun spotifyUsesTheExistingLyricReadersAndNeverRequestsSpotifyLyrics() = runBlocking {
        lookup = { if (it == KUGOU) hit else LyricResult.None }
        assertEquals(hit, resolver.lookup(spotify, false))
        assertEquals(listOf("indexed", "other:QQ", "other:KUGOU"), log)
        owners.clear()
        log.clear()
        assertEquals(LyricResult.None, resolver.lookup(spotify, false))
        assertTrue(log.isEmpty())
    }

    @Test fun spotifyAloneDoesNotFallThroughToLocalOrCachedLyrics() = runBlocking {
        owners.clear()
        disk = { hit }
        assertEquals(LyricResult.None, resolver.lookup(spotify.copy(lyrics = "old"), false))
        assertTrue(log.isEmpty())
    }

    @Test fun spotifyObeysCrossPlatformSwitch() = runBlocking {
        lookup = { hit }
        assertEquals(LyricResult.None, resolver.lookup(spotify, false, false))
        assertTrue(log.isEmpty())
    }

    @Test fun matchingLocalLyricsAvoidAnOnlineSearch() = runBlocking {
        disk = { second }
        assertEquals(second, resolver.lookup(kg, false))
        assertEquals(listOf("own:KUGOU", "indexed"), log)
    }

    @Test fun instrumentalIsNotAnErrorAndNegativeEntriesExpire() = runBlocking {
        repeat(2) { assertEquals(LyricResult.None, resolver.lookup(kg, false)) }
        assertEquals(3, log.size)
        now = 300000L
        direct = { hit }
        assertEquals(hit, resolver.lookup(kg, false))
        assertEquals(4, log.size)
    }

    @Test fun aRealOutageRemainsRetryableAndIsNotCached() = runBlocking {
        direct = { throw IOException("offline") }
        lookup = { throw IOException("offline") }
        assertEquals(LyricResult.Unavailable, resolver.lookup(kg, false))
        direct = { hit }
        assertEquals(hit, resolver.lookup(kg, false))
    }

    @Test fun partialOutageDoesNotPoisonMissCache() = runBlocking {
        lookup = { throw IOException("down") }
        assertEquals(LyricResult.None, resolver.lookup(kg, false))
        lookup = { hit }
        assertEquals(hit, resolver.lookup(kg, false))
    }

    @Test fun privateLibrariesNeedExplicitConsentAndNeverSendAPath() = runBlocking {
        lookup = { hit }
        assertEquals(LyricResult.None, resolver.lookup(local, false))
        assertEquals(LyricResult.None, resolver.lookup(local.copy(sourceId = "nas"), false))
        assertEquals(LyricResult.None, resolver.lookup(local.copy(title = "C:\\secret\\a"), true))
        assertEquals(LyricResult.None, resolver.lookup(local.copy(title = "https://invalid/item"), true))
        assertFalse(log.any { it.startsWith("other:") })
        assertEquals(hit, resolver.lookup(local, true))
        assertEquals("other:QQ", log.last())
    }

    @Test fun turningOffFallbackKeepsTheOriginalReaderAndSkipsOtherServices() = runBlocking {
        lookup = { hit }
        assertEquals(LyricResult.None, resolver.lookup(kg, true, false))
        assertEquals(listOf("own:KUGOU", "indexed"), log)
        assertEquals(hit, resolver.lookup(kg, false, true))
        assertEquals("other:QQ", log.last())
    }

    @Test fun noGuestRequestsAndNoCrossAccountCache() = runBlocking {
        owners.remove(QQ)
        assertEquals(LyricResult.None, resolver.lookup(kg, false))
        assertFalse(log.contains("other:QQ"))
        owners[QQ] = "qqmusic:second"
        lookup = { hit }
        assertEquals(hit, resolver.lookup(kg, false))
        owners[QQ] = "qqmusic:third"
        lookup = { second }
        assertEquals(second, resolver.lookup(kg, false))
    }

    @Test fun responseIsDiscardedWhenTheAccountChanges() = runBlocking {
        lookup = { owners.remove(QQ); hit }
        assertEquals(LyricResult.Unavailable, resolver.lookup(kg, false))
    }

    @Test fun cancellationFromSongChangeNeverStartsAnotherProvider() = runBlocking {
        val reading = CompletableDeferred<Unit>()
        direct = { reading.complete(Unit); awaitCancellation() }
        val waiting = launch { resolver.lookup(kg, false) }
        withTimeout(2500) { reading.await() }
        waiting.cancelAndJoin()
        assertEquals(listOf("own:KUGOU"), log)
    }

    @Test fun perSourceTimeoutStillAllowsFallback() = runBlocking {
        direct = { awaitCancellation() }
        lookup = { hit }
        assertEquals(hit, LyricResolver(fake, { now }, 120).lookup(kg, false))
    }

    @Test fun repeatedViewsShareOneCompletedLookup() = runBlocking {
        lookup = { delay(35); hit }
        val results = List(4) { async { resolver.lookup(kg, false) } }.awaitAll()
        assertTrue(results.all { it == hit })
        assertEquals(1, log.count { it == "other:QQ" })
    }

    @Test fun noPlaceholdersOrEmptyTimingRowsArePresentedAsLyrics() {
        for (raw in listOf("", " ", "[00:00.00] //", "[ti:fixture]\n[ar:sample]\n[offset:0]",
            "[00:00]纯音乐，请欣赏", "[00:02]作曲：测试\n[00:04]此歌曲为没有填词的纯音乐，请您欣赏",
            "无歌词", "No lyrics available", "[Instrumental]")) {
            assertEquals(raw, LyricResult.None, lyricContent(raw))
        }
        assertEquals(LyricResult.None, lyricContent(timed = listOf(LyricLine(10, "纯音乐"))))
    }

    @Test fun rejectRemixDifferentArtistsDurationMismatchesAndAmbiguity() {
        val ref = kg.recording()
        val a = Pick("a", ref)
        assertEquals(a, lyricMatch(ref, listOf(a)))
        assertNull(lyricMatch(ref, listOf(a, Pick("b", ref))))
        assertNull(lyricMatch(ref, listOf(Pick("b", ref.copy(artists = "Another Artist")))))
        assertNull(lyricMatch(ref, listOf(Pick("b", ref.copy(album = "Live 2020")))))
        assertNull(lyricMatch(ref, listOf(Pick("b", ref.copy(title = ref.title + " (Remix)")))))
        assertNull(lyricMatch(ref, listOf(Pick("b", ref.copy(ms = ref.ms + 2001)))))
    }

    @Test fun successfulAlternatePreservesWordsAndLanguageLayers() {
        val line = LyricLine(800, "test", listOf(LyricWord(0, 4, 800, 1240)), "测试", "test")
        assertEquals(line, (lyricContent(timed = listOf(line)) as LyricResult.Found).lines.single())
        val text = Lyrics.withLayers("[00:01]fixture", "[00:01]译文测试", "[00:01]romanized")
        val parsed = (lyricContent(text) as LyricResult.Found).lines.single()
        assertEquals("译文测试", parsed.translation)
        assertEquals("romanized", parsed.romanization)
        assertEquals("fixture-two", (second as LyricResult.Found).plain)
    }
}
