package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchRows22Test {
    private data class Song(val key: String, val title: String)

    @Test fun overlappingPagesAppendOnlyTheFirstOccurrenceOfEachNewKey() {
        val current = listOf(Song("a", "Original"), Song("b", "Second"))
        val added = freshCloudRows(current, listOf(
            Song("b", "Repeated"), Song("c", "Third"), Song("c", "Duplicate"),
            Song("a", "Repeated"), Song("d", "Fourth")
        ), Song::key)
        assertEquals(listOf(Song("c", "Third"), Song("d", "Fourth")), added)
        assertEquals("Original", current.first().title)
    }

    @Test fun distinctIdsWithTheSameTitleSurviveAndReplayingAPageIsInert() {
        val page = listOf(Song("a", "Same title"), Song("b", "Same title"))
        assertEquals(page, freshCloudRows(emptyList(), page, Song::key))
        assertEquals(emptyList<Song>(), freshCloudRows(page, page, Song::key))
    }
}
