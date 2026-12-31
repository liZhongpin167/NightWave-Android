package io.github.lizhongpin167.nightwave.lyrics

import io.github.lizhongpin167.nightwave.data.LyricLine
import io.github.lizhongpin167.nightwave.data.LyricWord
import io.github.lizhongpin167.nightwave.data.Lyrics
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.sync.Pick
import io.github.lizhongpin167.nightwave.sync.Platform
import io.github.lizhongpin167.nightwave.sync.Platform.KUGOU
import io.github.lizhongpin167.nightwave.sync.Platform.QQ
import io.github.lizhongpin167.nightwave.sync.Recording
import io.github.lizhongpin167.nightwave.sync.recording
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

/** Synthetic cues only. The fake reader applies the same recording gate as LibraryLyricSources. */
class LyricPreference22Test {
    private val track = Track("queue:7", "kugou:queue", "", "", "Fixture 07", "Unit Artist", "Test Album", 175000L)
    private val local = track.copy(id = "file", sourceId = "nas", lyrics = "[00:01]row A\n[00:02]row B")
    private val first = LyricLine(1000, "row A", listOf(LyricWord(0, 3, 1000, 1300)), romanization = "original")
    private val second = LyricLine(2000, "row B")
    private val blank = LyricLine(1500, "")
    private val native = LyricResult.Found(listOf(first, blank, second))
    private val a = LyricLine(1000, "row A", translation = "译甲", romanization = "other")
    private val b = LyricLine(2000, "row B", translation = "译乙")
    private val alternate = LyricResult.Found(listOf(a, b))
    private val merged = LyricResult.Found(listOf(first.copy(translation = "译甲"), blank, b))
    private val owners = mutableMapOf(KUGOU to "kg", QQ to "qqmusic:fixture")
    private val calls = mutableListOf<String>()
    private var direct: LyricResult = native
    private var indexed: LyricResult = LyricResult.None
    private var candidates = listOf(Pick("a", track.recording()))
    private var read: suspend (Platform) -> LyricResult = { alternate }
    private val fake = object : LyricSources {
        override fun owner(platform: Platform) = owners[platform]
        override fun songId(track: Track, origin: Platform) = track.id
        override suspend fun direct(track: Track, origin: Platform, owner: String): LyricResult {
            calls += "own:$origin"
            return this@LyricPreference22Test.direct
        }
        override suspend fun local(song: Recording): LyricResult {
            calls += "local"
            return indexed
        }
        override suspend fun alternate(platform: Platform, owner: String, song: Recording): LyricResult {
            assertEquals(owners[platform], owner)
            calls += "other:$platform"
            lyricMatch(song, candidates) ?: return LyricResult.None
            return read(platform)
        }
    }
    private val resolver = LyricResolver(fake, { 0L })

    @Test fun preferenceIsOptInAndNeverReplacesTimingWordsOrRomanization() = runBlocking {
        assertEquals(native, resolver.lookup(track, false))
        assertEquals(listOf("own:KUGOU"), calls)
        repeat(2) { assertEquals(merged, resolver.lookup(track, false, preferTranslated = true)) }
        assertEquals(native, resolver.lookup(track, false))
        assertEquals(listOf("own:KUGOU", "own:KUGOU", "other:QQ"), calls)
        assertEquals(native, resolver.lookup(track, false, crossPlatform = false, preferTranslated = true))
        assertEquals(1, calls.count { it.startsWith("other:") })
    }

    @Test fun localImportIsPreservedAndReadersOnlySupplyTranslationsWithOptInAndExactTiming() = runBlocking {
        val file = local.copy(lyrics = "")
        assertEquals(native, resolver.lookup(file, false, preferTranslated = true, localImport = native))
        assertTrue(calls.isEmpty())
        assertEquals(merged, resolver.lookup(file, true, preferTranslated = true, localImport = native))
        assertEquals(listOf("other:QQ"), calls)
        val changed = native.copy(lines = listOf(first.copy(time = 1040), blank, second))
        assertEquals(changed, resolver.lookup(file, true, preferTranslated = true, localImport = changed))
        assertEquals(lyricContent(local.lyrics), resolver.lookup(local, false, localImport = changed))
    }

    @Test fun evenOneExistingTranslationStopsTheSearch() = runBlocking {
        direct = native.copy(lines = listOf(first, blank, b))
        assertEquals(direct, resolver.lookup(track, false, preferTranslated = true))
        val layered = Lyrics.withLayers(local.lyrics, "[00:02]译乙", "")
        assertEquals(lyricContent(layered), resolver.lookup(local.copy(lyrics = layered), true, preferTranslated = true))
        assertEquals(listOf("own:KUGOU"), calls)
    }

    @Test fun embeddedCuesRespectConsentSafetyAndEditsEvenAfterACacheHit() = runBlocking {
        val original = lyricContent(local.lyrics)
        val expected = alternate.copy(lines = listOf(a.copy(romanization = ""), b))
        assertEquals(expected, resolver.lookup(local, true, preferTranslated = true))
        assertEquals(original, resolver.lookup(local, false, preferTranslated = true))
        assertEquals(original, resolver.lookup(local, true, false, true))
        assertEquals(original, resolver.lookup(local.copy(title = "/private/file"), true, preferTranslated = true))
        assertEquals(listOf("other:QQ"), calls)
        val edit = local.copy(lyrics = "[00:01]edited\n[00:02]row B")
        assertEquals(lyricContent(edit.lyrics), resolver.lookup(edit, true, preferTranslated = true))
        assertEquals(expected, resolver.lookup(local, true, preferTranslated = true))
        assertEquals(1, calls.count { it == "other:KUGOU" })
    }

    @Test fun plainTextAndSignedOutSourcesNeverTriggerTranslationRequests() = runBlocking {
        direct = lyricContent("plain fixture")
        assertEquals(direct, resolver.lookup(track, false, preferTranslated = true))
        owners.clear()
        assertEquals(lyricContent(local.lyrics), resolver.lookup(local, true, preferTranslated = true))
        assertEquals(listOf("own:KUGOU"), calls)
    }

    @Test fun exactTextTimeAndUniqueCuesAreRequiredAcrossTheWholeRecording() = runBlocking {
        for (rows in listOf(
            listOf(a, b.copy(time = 2001)), listOf(a.copy(text = "row X"), b),
            listOf(a, a, b), listOf(b), listOf(a.copy(translation = "//"), b.copy(translation = "row B"))
        )) {
            read = { LyricResult.Found(rows) }
            assertEquals(native, LyricResolver(fake, { 0L }).lookup(track, false, preferTranslated = true))
        }
        direct = native.copy(lines = listOf(first, first, second))
        read = { alternate }
        assertEquals(direct, resolver.lookup(track, false, preferTranslated = true))
    }

    @Test fun matchingRowsDoNotOverrideEditionDurationOrAmbiguityChecks() = runBlocking {
        val song = track.recording()
        read = { throw AssertionError("no lyric reader for uncertain recordings") }
        for (rows in listOf(
            listOf(Pick("a", song.copy(album = "Live 2020"))),
            listOf(Pick("a", song.copy(ms = song.ms + 2001))),
            listOf(Pick("a", song), Pick("b", song))
        )) {
            candidates = rows
            assertEquals(native, LyricResolver(fake, { 0L }).lookup(track, false, preferTranslated = true))
        }
        assertEquals(3, calls.count { it == "other:QQ" })
    }

    @Test fun spotifyCanEnrichAnIndexedOrFirstAlternateHitWithoutContactingSpotify() = runBlocking {
        val spotify = track.copy(id = "spotify:track:fixture", sourceId = "spotify")
        indexed = native
        assertEquals(merged, resolver.lookup(spotify, false, preferTranslated = true))
        assertEquals(listOf("local", "other:QQ"), calls)
        calls.clear()
        indexed = LyricResult.None
        read = { if (it == QQ) native else alternate }
        assertEquals(merged, LyricResolver(fake, { 0L }).lookup(spotify, false, preferTranslated = true))
        assertEquals(listOf("local", "other:QQ", "other:KUGOU"), calls)
    }

    @Test fun changedAccountCannotLeakAStoredOrInFlightTranslation() = runBlocking {
        assertEquals(merged, resolver.lookup(track, false, preferTranslated = true))
        owners[QQ] = "qqmusic:second"
        read = { owners[QQ] = "qqmusic:third"; alternate }
        assertEquals(native, resolver.lookup(track, false, preferTranslated = true))
        read = { owners.remove(KUGOU); alternate }
        assertEquals(LyricResult.Unavailable, resolver.lookup(track, false, preferTranslated = true))
        assertEquals(3, calls.count { it == "other:QQ" })
    }

    @Test fun outagesAndTimeoutsPreserveTheOriginalAndAllowARetry() = runBlocking {
        val short = LyricResolver(fake, { 0L }, timeoutMs = 120)
        read = { throw IOException("offline") }
        assertEquals(native, short.lookup(track, false, preferTranslated = true))
        read = { awaitCancellation() }
        assertEquals(native, short.lookup(track, false, preferTranslated = true))
        read = { alternate }
        assertEquals(merged, short.lookup(track, false, preferTranslated = true))
    }

    @Test fun songChangesStillCancelTheLookup() = runBlocking {
        read = { throw CancellationException("changed") }
        try {
            resolver.lookup(local, true, preferTranslated = true)
            fail("song change must not be swallowed as an outage")
        } catch (_: CancellationException) {
            assertEquals(listOf("other:QQ"), calls)
        }
    }
}
