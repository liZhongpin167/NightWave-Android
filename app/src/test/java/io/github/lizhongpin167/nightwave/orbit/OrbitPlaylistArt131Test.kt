package io.github.lizhongpin167.nightwave.orbit

import org.junit.Assert.*
import org.junit.Test

class OrbitPlaylistArt131Test {
    private val list = Row("Fixture", "Example", "spotify:playlist:" + "a".repeat(22), "art")

    @Test fun eachSurfaceHasItsOwnKeyEvenWhenShowingTheSameList() {
        val keys = PlaylistEntry.entries.map { requireNotNull(list.playlistKey(it)) }
        assertEquals(keys.size, keys.distinct().size)
        val other = list.copy(uri = "spotify:playlist:" + "b".repeat(22))
        assertNotEquals(list.playlistKey(PlaylistEntry.HOME), other.playlistKey(PlaylistEntry.HOME))
        assertEquals(list.playlistKey(PlaylistEntry.HOME),
            list.copy(title = "Updated", image = "higher-resolution").playlistKey(PlaylistEntry.HOME))
    }

    @Test fun missingImageUsesOnlyTheMatchingEntryAndNeverAnUnrelatedAlbum() {
        val origin = list.playlistKey(PlaylistEntry.BEST)
        val sparse = list.copy(image = " ")
        assertNull(sparse.playlistKey(PlaylistEntry.HOME))
        assertNull(sparse.playlistArt(origin))
        assertEquals(OrbitPlaylistArt(origin, "art"), sparse.playlistArt(origin, list))
        assertEquals("new", list.copy(image = "new").playlistArt(origin, list)?.image)
        assertNull(sparse.playlistArt(origin, list.copy(uri = "spotify:playlist:" + "b".repeat(22))))
        val album = list.copy(uri = "spotify:album:" + "a".repeat(22))
        assertNull(album.playlistKey(PlaylistEntry.GRID))
        assertNull(album.playlistArt(null))
    }

    @Test fun aLinkedVisitAndItsReturnKeepTheClickedOrigin() {
        val trail = OrbitTrail()
        val origin = list.playlistKey(PlaylistEntry.RESULT)
        trail.push(list, origin)
        val visit = requireNotNull(trail.current)
        trail.push(list.copy(uri = "spotify:artist:" + "a".repeat(22)))
        assertTrue(trail.consumeBack(trail.revision))
        assertSame(visit, trail.current)
        assertEquals(origin, visit.item.playlistArt(visit.origin)?.key)
    }
}
