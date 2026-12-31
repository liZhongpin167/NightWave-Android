package io.github.lizhongpin167.nightwave.lyrics

import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.orbit.Row
import io.github.lizhongpin167.nightwave.orbit.standby
import io.github.lizhongpin167.nightwave.sync.Platform
import io.github.lizhongpin167.nightwave.sync.Recording
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Real Spotify row conversion and lyric resolver, synthetic text and zero network access. */
class SpotifyCoverLyrics22Test {
    private val row = Row("Fixture 07", "Unit Artist", "spotify:track:ABCDEFGHIJKLMNOPQRSTUV",
        duration = 175000, album = "Test Album")
    private val track = requireNotNull(standby(listOf(row), row.uri).metadata)
    private val fixture = lyricContent("[00:01]sample 01")
    private val queried = mutableListOf<Platform>()
    private val accounts = mutableMapOf(Platform.QQ to "test-account")
    private var local: LyricResult = LyricResult.None
    private var match: LyricResult = LyricResult.None
    private val resolver = LyricResolver(object : LyricSources {
        override fun owner(platform: Platform) = accounts[platform]
        override fun songId(track: Track, origin: Platform) = track.id
        override suspend fun direct(track: Track, origin: Platform, owner: String): LyricResult =
            throw AssertionError("Spotify must never be queried as a lyrics provider")
        override suspend fun local(song: Recording) = this@SpotifyCoverLyrics22Test.local
        override suspend fun alternate(platform: Platform, owner: String, song: Recording): LyricResult {
            assertEquals(accounts[platform], owner)
            assertEquals(row.title, song.title)
            assertEquals(row.subtitle, song.artists)
            assertEquals(row.duration.toLong(), song.ms)
            queried += platform
            return match
        }
    }, { 0L })

    @Test fun localLyricsWinWithoutContactingAnyProvider() = runBlocking {
        assertEquals(Platform.SPOTIFY, track.lyricOrigin())
        local = fixture
        assertEquals(fixture, resolver.lookup(track, false, true))
        assertTrue(queried.isEmpty())
    }

    @Test fun crossPlatformOffNeverUsesAnotherAccountOrItsCachedResult() = runBlocking {
        match = fixture
        assertEquals(fixture, resolver.lookup(track, false, true))
        assertEquals(listOf(Platform.QQ), queried)
        queried.clear()
        assertEquals(LyricResult.None, resolver.lookup(track, false, false))
        assertTrue(queried.isEmpty())
    }

    @Test fun missingLyricsReturnNoneAndSkipSignedOutReaders() = runBlocking {
        accounts.clear()
        accounts[Platform.KUGOU] = "another-account"
        assertEquals(LyricResult.None, resolver.lookup(track, false, true))
        assertEquals(listOf(Platform.KUGOU), queried)
    }

    @Test fun changingProviderAccountDoesNotReusePreviousLyrics() = runBlocking {
        match = fixture
        assertEquals(fixture, resolver.lookup(track, false, true))
        accounts[Platform.QQ] = "new-account"
        match = LyricResult.None
        assertEquals(LyricResult.None, resolver.lookup(track, false, true))
        assertEquals(listOf(Platform.QQ, Platform.QQ), queried)
    }
}
