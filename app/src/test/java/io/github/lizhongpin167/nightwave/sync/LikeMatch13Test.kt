package io.github.lizhongpin167.nightwave.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LikeMatch13Test {
    private val source = Recording("木桥", "林北、江南", "小岛", 193_000)
    private val exact = Pick("a", source)

    @Test fun fullCreditsCanMoveBetweenTitleAndArtistField() {
        val guest = Pick("b", source.copy(title = " 木桥 （Feat. 江南） ", artists = "林北"))
        val reversed = Pick("c", source.copy(artists = "江南 / 林北"))
        for (item in listOf(guest, reversed)) {
            assertEquals(item, selectRecording(source, listOf(item)).automatic)
        }
        assertNull(selectRecording(source, listOf(guest, reversed)).automatic)
    }

    @Test fun guestCannotStandInForMissingPrimaryArtist() {
        val guestOnly = source.copy(title = "木桥 (feat. 江南)", artists = "")
        val solo = Pick("b", source.copy(artists = "江南"))
        assertTrue(selectRecording(guestOnly, listOf(solo)).choices.isEmpty())
        assertTrue(selectRecording(solo.song, listOf(Pick("b", guestOnly))).choices.isEmpty())
    }

    @Test fun partialOrAdditionalCreditsRequireReview() {
        for (artists in listOf("林北", "江南、林北、白河", "林北、白河")) {
            val item = Pick("b", source.copy(artists = artists))
            assertEquals(Selection(null, listOf(item)), selectRecording(source, listOf(item)))
        }
        val different = Pick("c", source.copy(artists = "林北乐队"))
        assertTrue(selectRecording(source, listOf(different)).choices.isEmpty())
    }

    @Test fun embeddedSlashInAnArtistNameIsNotTwoIndependentCredits() {
        val band = source.copy(artists = "NB/SE")
        assertNull(selectRecording(band, listOf(Pick("b", source.copy(artists = "SE / NB")))).automatic)
        assertEquals(exact, selectRecording(source.copy(artists = "林北/江南"), listOf(exact)).automatic)
    }

    @Test fun blankAndFallbackLabelsAreNotRecordingIdentities() {
        for (bad in listOf("", "  ", "\u200B", "<unknown>", "null", "未知歌曲", "未命名歌曲", "Unknown title", "不可用曲目")) {
            val song = source.copy(title = bad)
            assertTrue(bad, selectRecording(song, listOf(Pick("b", song))).choices.isEmpty())
        }
        for (bad in listOf("", "、", "\uFEFF", "未知歌手", "Unknown Artist", "林北、未知艺人", "林北 / ", "N/A", "林北 / N/A", "群星")) {
            val song = source.copy(artists = bad)
            assertTrue(bad, selectRecording(song, listOf(Pick("b", song))).choices.isEmpty())
        }
    }

    @Test fun missingAlbumIsNotEvidenceForAnAutomaticMatch() {
        for (album in listOf("", "未知专辑", "Unknown Album", "<unknown>")) {
            val incomplete = source.copy(album = album)
            val other = Pick("b", incomplete)
            assertEquals(Selection(null, listOf(other)), selectRecording(source, listOf(other)))
            assertNull(selectRecording(incomplete, listOf(exact)).automatic)
            assertNull(selectRecording(incomplete, listOf(other)).automatic)
        }
    }

    @Test fun albumEditionConflictsAreCheckedInBothDirections() {
        for (album in listOf("小岛Live", "小岛演唱会", "小岛 (重录版)", "小岛 (Unplugged)", "小岛 (Sped-Up)", "小岛 DJ 版")) {
            val edition = source.copy(album = album)
            val other = Pick("b", edition)
            assertNull(album, selectRecording(source, listOf(other)).automatic)
            assertNull(album, selectRecording(edition, listOf(exact)).automatic)
            assertEquals(other, selectRecording(edition, listOf(other)).automatic)
        }
        for (title in listOf("木桥 (Live)", "木桥 (DJ版)", "木桥 - Remastered", "木桥 (伴奏)")) {
            val other = Pick("b", source.copy(title = title))
            assertTrue(selectRecording(source, listOf(other)).choices.isEmpty())
        }
    }

    @Test fun checkBothEdgesOfTheTimingWindow() {
        for (direction in listOf(-1L, 1L)) {
            fun offset(ms: Long) = Pick("b", source.copy(ms = source.ms + direction * ms))
            assertEquals(offset(2_000), selectRecording(source, listOf(offset(2_000))).automatic)
            for (ms in listOf(2_001L, 8_000L)) {
                assertEquals(Selection(null, listOf(offset(ms))), selectRecording(source, listOf(offset(ms))))
            }
            assertTrue(selectRecording(source, listOf(offset(8_001))).choices.isEmpty())
        }
        for (unknown in listOf(0L, -1L, Long.MIN_VALUE)) {
            val item = Pick("b", source.copy(ms = unknown))
            assertNull(selectRecording(source, listOf(item)).automatic)
            assertNull(selectRecording(item.song, listOf(exact)).automatic)
        }
    }

    @Test fun contradictoryDuplicateIdsAreNotResolvedBySearchOrder() {
        assertEquals(Selection(exact, listOf(exact)), selectRecording(source, listOf(exact, exact)))
        val conflict = exact.copy(song = source.copy(title = "木桥 (现场版)"))
        for (rows in listOf(listOf(exact, conflict), listOf(conflict, exact))) {
            assertEquals(Selection(null, emptyList()), selectRecording(source, rows))
        }
        val invalid = listOf(" ", " a ", "\u200B", "null", "<unknown>").map { exact.copy(key = it) }
        assertTrue(selectRecording(source, invalid).choices.isEmpty())
    }

    @Test fun competingFullCreditsDoNotLoseAmbiguityWhenTimeIsMissing() {
        val unknown = Pick("b", source.copy(ms = 0))
        assertNull(selectRecording(source, listOf(exact, unknown)).automatic)
        assertNull(selectRecording(source, listOf(unknown, exact)).automatic)
    }

    @Test fun evaluateTheEntireListBeforeApplyingTheChoiceLimit() {
        val partials = (1..10).map { Pick("p$it", source.copy(artists = "林北")) }
        val unique = selectRecording(source, partials + exact)
        assertEquals(exact, unique.automatic)
        assertEquals(8, unique.choices.size)
        assertTrue(exact in unique.choices)
        val tied = selectRecording(source, listOf(exact) + partials + exact.copy(key = "also"))
        assertNull(tied.automatic)
        assertEquals(8, tied.choices.size)
        assertTrue(tied.choices.containsAll(listOf(exact, exact.copy(key = "also"))))
    }
}
