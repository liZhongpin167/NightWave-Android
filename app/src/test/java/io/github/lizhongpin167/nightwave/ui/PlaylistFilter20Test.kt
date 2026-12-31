package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.orbit.OrbitTrail
import io.github.lizhongpin167.nightwave.orbit.Row
import org.junit.Assert.*
import org.junit.Test

class PlaylistFilter20Test {
    @Test fun closeDiscardsTheTermAndIgnoresLateKeyboardEdits() {
        val filter = PlaylistFilter()
        assertFalse(filter.expanded)
        filter.toggle()
        filter.change("夜")
        assertEquals("夜", filter.query)
        filter.change("")
        assertTrue(filter.expanded)
        filter.change("夜航")
        filter.close()
        filter.change("late edit")
        assertFalse(filter.expanded)
        assertEquals("", filter.query)
        filter.toggle()
        assertEquals("", filter.query)
        filter.toggle()
        assertFalse(filter.expanded)
    }

    @Test fun twoVisitsToTheSameSpotifyPlaylistRetainSeparateFiltersOnBack() {
        val list = Row("Fixture", "Owner", "spotify:playlist:" + "a".repeat(22), null)
        val trail = OrbitTrail()
        trail.push(list)
        val first = requireNotNull(trail.current?.playlistFilter)
        first.toggle()
        first.change("First")
        trail.push(list.copy(uri = "spotify:album:" + "b".repeat(22)))
        assertNull(trail.current?.playlistFilter)
        trail.push(list)
        val second = requireNotNull(trail.current?.playlistFilter)
        assertFalse(second.expanded)
        second.toggle()
        second.change("Second")
        repeat(2) { assertTrue(trail.consumeBack(trail.revision)) }
        assertSame(first, trail.current?.playlistFilter)
        assertTrue(first.expanded)
        assertEquals("First", first.query)
    }
}
