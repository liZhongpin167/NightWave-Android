package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.data.Track
import org.junit.Assert.*
import org.junit.Test

class LocalPlaylist22Test {
    private val one = Track("one", "local", path = "", title = "East", artist = "A", album = "Winter", cover = "first")
    private val two = one.copy(id = "two", title = "West", artist = "River", album = "归航", cover = "second")
    private val three = one.copy(id = "three", title = "航线", artist = "B", album = "River")
    private val ordered = listOf(three, one, two)

    @Test fun matchesExistingRowsInTheirOriginalOrder() {
        assertEquals(listOf(three, two), localPlaylistMatches(ordered, "  rIVer "))
        assertEquals(listOf(three, two), localPlaylistMatches(ordered, "航"))
        assertEquals(listOf(two), localPlaylistMatches(ordered, "WEST"))
        assertTrue(localPlaylistMatches(ordered, "absent").isEmpty())
        assertSame(ordered, localPlaylistMatches(ordered, "  "))
    }

    @Test fun closingFilterRestoresOriginalQueueAndOrdering() {
        val filter = PlaylistFilter()
        filter.toggle()
        filter.change("归航")
        val selection = localPlaylistMatches(ordered, filter.query)
        assertEquals(listOf(two), selection)
        filter.close()
        assertSame(ordered, localPlaylistMatches(ordered, filter.query))
        assertEquals(listOf(two), selection)
        assertEquals(listOf(three, one, two), ordered)
    }
}
