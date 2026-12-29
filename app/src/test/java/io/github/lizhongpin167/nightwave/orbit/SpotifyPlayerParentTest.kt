package io.github.lizhongpin167.nightwave.orbit

import org.junit.Assert.*
import org.junit.Test

class SpotifyPlayerParentTest {
    @Test fun onlyTheActivePlayerVisitCanReturnToThePlayer() {
        var restored = 0
        val trail = OrbitTrail { restored++ }
        val album = Row("Album", "Artist", "spotify:album:a")
        trail.push(album)
        val libraryAlbum = trail.current
        assertFalse(trail.previewsPlayer(libraryAlbum, false, true))
        trail.push(album, fromPlayer = true)
        val playerAlbum = trail.current
        assertTrue(trail.previewsPlayer(playerAlbum, false, true))
        assertFalse(trail.previewsPlayer(playerAlbum, true, true))
        assertFalse(trail.previewsPlayer(playerAlbum, false, false))
        trail.push(Row("Artist", "Artist", "spotify:artist:b"))
        assertFalse(trail.previewsPlayer(playerAlbum, false, true))
        assertFalse(trail.previewsPlayer(trail.current, false, true))
        trail.consumeBack(trail.revision)
        assertTrue(trail.previewsPlayer(playerAlbum, false, true))
        assertEquals(0, restored)
        trail.consumeBack(trail.revision, holdExit = true)
        assertSame(playerAlbum, trail.entries.last())
        assertFalse(trail.previewsPlayer(playerAlbum, false, true))
        assertSame(libraryAlbum, trail.current)
        assertEquals(1, restored)
    }
}
