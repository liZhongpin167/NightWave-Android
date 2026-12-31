package io.github.lizhongpin167.nightwave.lyrics.ai

import io.github.lizhongpin167.nightwave.data.LyricLine
import io.github.lizhongpin167.nightwave.data.Lyrics
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.lyrics.LyricResolver
import io.github.lizhongpin167.nightwave.lyrics.LyricResult
import io.github.lizhongpin167.nightwave.lyrics.LyricResult.Found
import io.github.lizhongpin167.nightwave.lyrics.LyricSources
import io.github.lizhongpin167.nightwave.lyrics.lyricContent
import io.github.lizhongpin167.nightwave.sync.Platform
import io.github.lizhongpin167.nightwave.sync.Recording
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

// Entirely synthetic LRC, client, key store and account.
class AiCredits133Test {
    @get:Rule val temp = TemporaryFolder()
    private val track = Track("fixture", "local", path = "sample", title = "Book", artist = "Example", duration = 10000L)
    private val protection = object : KeyProtection {
        override fun seal(site: String, key: String) = "sealed"
        override fun open(site: String, sealedKey: String) = "fixture"
    }
    private val settings = AiSettings(enabled = true, hasKey = true, endpoint = "https://example.invalid/")
    private val sentence = LyricLine(1000, "The book is blue.")
    private val credit = LyricLine(0, "Lyrics by: Example")
    private val savedCredit = credit.copy(translation = "作词：示例")
    private val translated = sentence.copy(translation = "这本书是蓝色的。")

    @Test fun onlyBodyCanTriggerOrBlockTranslation() {
        val names = listOf("Lyrics by: Example", "PRODUCED BY ：Example", "Written By: Example", "Music by: Example",
            "Lyrics & Music by: Example", "Mixed by: Example", "作词：示例", "制作人：示例", "填词 : 示例")
        for (name in names) {
            assertEquals(name, LyricResult.None, lyricContent("[00:00]$name"))
            val input = Found(listOf(credit.copy(text = name), sentence))
            assertEquals(name, listOf(AiRow(1, sentence.text)), input.missingRows())
            assertTrue(eligibleForAi22(settings, true, input))
            val plain = Found(emptyList(), name + "\n" + sentence.text)
            assertEquals(name + "\n" + sentence.text + "\n" + translated.translation,
                plain.overlay(listOf(AiAnswer(1, translated.translation))).plain)
        }
        for (body in listOf("Written by hand", "Music by the window", "I checked the lyrics by: example")) {
            assertEquals(listOf(AiRow(0, body)), Found(emptyList(), body).missingRows())
        }
        assertFalse(eligibleForAi22(settings, true, Found(listOf(savedCredit, sentence, translated))))
    }

    @Test fun translatedCreditSurvivesParsingAutomaticTranslationTagWriteAndReopen() = runBlocking {
        val lrc = Lyrics.withLayers("[00:00]Lyrics by: Example\n[00:01]The book is blue.\n[00:02]Produced by: Unit",
            "[00:00]作词：示例", "")
        val base = lyricContent(lrc) as Found
        assertEquals(savedCredit, base.lines.first())
        val calls = mutableListOf<List<AiRow>>()
        val ai = AiLyrics(AiStore(temp.root, protection), AiChat { _, _, _, _, rows ->
            calls += rows
            restoreWireIds(rows, wireRows(rows).map { AiAnswer(it.id, translated.translation) })
        }) { it.id }
        ai.save(settings, "fixture")
        val result = checkNotNull(ai.automatic(track, base, true, ai.settings.value, ai.revision.value))
        assertEquals(listOf(listOf(AiRow(1, sentence.text))), calls)
        assertEquals(listOf(savedCredit, translated, base.lines.last()), result.lines)
        assertEquals(result, lyricContent(AiTagText.encode(base, result)))
        assertFalse(eligibleForAi22(ai.settings.value, true, result))
    }

    @Test fun preferPlatformTranslationEvenWhenOnlyCreditWasTranslated() = runBlocking {
        val seed = Found(listOf(savedCredit, sentence))
        val reader = object : LyricSources {
            override fun owner(platform: Platform) = if (platform == Platform.QQ) "demo" else null
            override fun songId(track: Track, origin: Platform) = track.id
            override suspend fun direct(track: Track, origin: Platform, owner: String) = error("unexpected")
            override suspend fun local(song: Recording) = error("unexpected")
            override suspend fun alternate(platform: Platform, owner: String, song: Recording) =
                Found(listOf(LyricLine(0, "制作人：测试"), translated))
        }
        val found = LyricResolver(reader, { 0L }).lookup(track, true, preferTranslated = true, localImport = seed)
        assertEquals(Found(listOf(savedCredit, translated)), found)
        assertFalse(eligibleForAi22(settings, true, found))
    }

    @Test fun oldPaidCacheDoesNotRequireASecondRequestAndCannotRelaxWireRules() = runBlocking {
        val base = Found(listOf(credit, sentence))
        val old = listOf(AiAnswer(1, translated.translation), AiAnswer(0, "示例署名"))
        val store = AiStore(temp.root, protection)
        val ai = AiLyrics(store, AiChat { _, _, _, _, _ -> error("cache miss") }) { it.id }
        ai.save(settings, "fixture")
        store.write(base.layerId(track.id, ai.settings.value), old)
        assertEquals(Found(listOf(credit, translated)),
            ai.automatic(track, base, true, ai.settings.value, ai.revision.value))
        assertThrows(AiException::class.java) { base.overlay(old) }
        for (bad in listOf(old + old.last(), old.drop(1), old + AiAnswer(2, "extra"),
            listOf(AiAnswer(1, "作词：不应成为正文")), listOf(AiAnswer(1, "bad\nrow")))) {
            assertThrows(AiException::class.java) { base.overlayCached(bad) }
        }
    }
}
