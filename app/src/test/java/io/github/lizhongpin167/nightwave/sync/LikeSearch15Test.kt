package io.github.lizhongpin167.nightwave.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LikeSearch15Test {
    private val plain = Recording("Star Unkind", "2Someone", "Stars", 193_000)
    private val remix = plain.copy(title = "Star Unkind (Lanfranchi & Farina Remix)")
    private val original = Pick("a", plain)

    @Test fun searchUsesOnlyTwoAdditionalTermsAndKeepsTheLeadCredit() {
        val expected = listOf("Star Unkind 2Someone", "Star Unkind")
        assertEquals(expected, remix.fallbackTerms())
        for (suffix in listOf(" [Explicit]", "（Feat. Guest）", " - Radio Edit", "【国语版】",
            " - Lanfranchi & Farina Remix (Explicit)", "（现场版） (ft. North)")) {
            val source = plain.copy(title = plain.title + suffix, artists = "2Someone / North")
            assertEquals(suffix, expected, source.fallbackTerms())
        }
        assertEquals(listOf("Star Unkind"), plain.fallbackTerms())
        assertEquals(listOf("木桥 AC/DC", "木桥"), plain.copy(title = "木桥（混音版）", artists = "AC/DC").fallbackTerms())
    }

    @Test fun realSubtitlesStayIntactAndRepeatedTruncatedTermsAreNotSent() {
        for (name in listOf("Keep (This Part)", "One - Two", "Yes (I Live Here)", "混音的夏天", "A - Part II (You)")) {
            assertEquals(name, listOf(name), plain.copy(title = name).fallbackTerms())
        }
        val long = "a".repeat(119) + "🌙 (Explicit)"
        assertTrue(plain.copy(title = long).fallbackTerms().isEmpty())
        val narrow = plain.copy(title = "a".repeat(118) + " (Explicit)", artists = "🌙")
        assertEquals(listOf("a".repeat(118)), narrow.fallbackTerms())
        assertTrue(plain.copy(title = "未知歌曲 (Explicit)").fallbackTerms().isEmpty())
        assertTrue(plain.copy(artists = "Unknown Artist").fallbackTerms().isEmpty())
    }

    @Test fun aMissingMixLabelYieldsTheOriginalRowForManualReviewOnly() {
        assertEquals(Selection(null, emptyList()), selectRecording(remix, listOf(original)))
        assertEquals(listOf(original), relatedLikeChoices(remix, listOf(original, original)))
        val tagged = Pick("b", remix)
        assertEquals(listOf(tagged), relatedLikeChoices(plain, listOf(tagged)))
        assertEquals(original, selectRecording(plain, listOf(original)).automatic)
        assertTrue(relatedLikeChoices(plain, listOf(original)).isEmpty())
    }

    @Test fun matchingRequiresTheSameMainTitleAndLeadArtistAndKnownCloseTimes() {
        val source = remix.copy(artists = "2Someone、North")
        for (ms in listOf(0L, -1L, plain.ms - 8_001, plain.ms + 8_001)) {
            val other = original.copy(song = plain.copy(ms = ms))
            assertTrue(relatedLikeChoices(source, listOf(other)).isEmpty())
            assertTrue(relatedLikeChoices(source.copy(ms = ms), listOf(original)).isEmpty())
        }
        for (ms in listOf(plain.ms - 8_000, plain.ms + 8_000)) {
            val other = original.copy(song = plain.copy(title = "ＳＴＡＲ  Unkind", artists = "2someone", ms = ms))
            assertEquals(listOf(other), relatedLikeChoices(source, listOf(other)))
        }
        for (song in listOf(plain.copy(artists = "North"), plain.copy(artists = "2Someone else"),
            plain.copy(artists = "未知歌手"), plain.copy(title = "Star Unkind II"), plain.copy(title = "Star"))) {
            assertTrue(relatedLikeChoices(source, listOf(Pick("b", song))).isEmpty())
        }
    }

    @Test fun conflictingMixesAndObviousPerformanceChangesAreNotAlternatives() {
        for (suffix in listOf(" (Live)", " - Acoustic", "（伴奏版）", " (Instrumental)", " - Other Remix")) {
            val changed = Pick("c", plain.copy(title = plain.title + suffix))
            assertTrue(suffix, relatedLikeChoices(remix, listOf(changed)).isEmpty())
            if (!suffix.endsWith("Remix")) assertTrue(suffix, relatedLikeChoices(plain, listOf(changed)).isEmpty())
        }
        val live = original.copy(song = plain.copy(album = "Stars Live 2024"))
        assertTrue(relatedLikeChoices(remix, listOf(live)).isEmpty())
        val clean = Pick("c", plain.copy(title = "Star Unkind [Clean]"))
        assertTrue(relatedLikeChoices(plain.copy(title = "Star Unkind - Explicit"), listOf(clean)).isEmpty())
    }

    @Test fun badIdsAndContradictionsAreRemovedBeforeNormalizationAndTruncation() {
        val conflict = original.copy(song = plain.copy(title = "Star Unkind (Explicit)"))
        val invalid = listOf(" ", " a ", "\u200B", "null", "<unknown>").map { original.copy(key = it) }
        val valid = (1..10).map { original.copy(key = "id$it") }
        for (rows in listOf(listOf(original) + valid + conflict, listOf(conflict) + valid + original)) {
            assertEquals(valid.take(8), relatedLikeChoices(remix, invalid + rows))
        }
    }
}
