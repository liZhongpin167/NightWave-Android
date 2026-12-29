package io.github.lizhongpin167.nightwave.orbit

import org.junit.Assert.*
import org.junit.Test

class OrbitBack131Test {
    private val artist = Row("Artist", "Artist", "spotify:artist:a")
    private val album = Row("Album", "Artist", "spotify:album:b")
    private val playlist = Row("List", "Owner", "spotify:playlist:p")

    @Test fun returningToPlayerKeepsArtistOnScreenUntilBrowserIsCovered() {
        for (fromSong in listOf(true, false)) {
            var restores = 0
            val trail = OrbitTrail { restores++ }
            val target = if (fromSong) artist.copy(uri = "spotify:track:t") else artist
            trail.push(target, fromSong = fromSong, fromPlayer = true)
            val visit = trail.current!!
            val rendered = trail.revision
            assertTrue(trail.consumeBack(rendered, holdExit = true))
            assertNull(trail.current)
            assertSame(visit, trail.entries.single())
            assertTrue(trail.consumeBack(rendered))
            assertTrue(trail.consumeBack(trail.revision))
            assertEquals(1, restores)
            trail.finishPlayerReturn()
            assertTrue(trail.entries.isEmpty())
            assertTrue(visit.released)
            assertFalse(trail.consumeBack(trail.revision))
        }
    }

    @Test fun playerArtistSelectionReplacesOnlyThePickerAndPreservesNestedAlbums() {
        val other = artist.copy(uri = "spotify:artist:b")
        for (fromPlayer in listOf(true, false)) {
            var restores = 0
            val trail = OrbitTrail { restores++ }
            trail.push(playlist)
            val underneath = trail.current
            trail.push(Row("A / B", "歌手", "spotify:track:t"), fromSong = true, fromPlayer = fromPlayer)
            val picker = trail.current!!
            picker.rememberArtists(listOf(artist, other))
            trail.push(other)
            assertEquals(fromPlayer, picker.released)
            assertEquals(fromPlayer, trail.current!!.fromPlayer)
            trail.push(album)
            trail.consumeBack(trail.revision)
            assertEquals(other, trail.current!!.item)
            assertEquals(0, restores)
            trail.consumeBack(trail.revision)
            assertSame(if (fromPlayer) underneath else picker, trail.current)
            assertEquals(if (fromPlayer) 1 else 0, restores)
        }
    }

    @Test fun newVisitDuringPlayerReturnSupersedesTheOutgoingPreview() {
        val trail = OrbitTrail()
        trail.push(artist)
        val underneath = trail.current!!
        trail.push(artist, fromPlayer = true)
        trail.consumeBack(trail.revision, holdExit = true)
        trail.push(album)
        trail.finishPlayerReturn()
        assertEquals(listOf(artist, album), trail.entries.map { it.item })
        trail.consumeBack(trail.revision)
        assertSame(underneath, trail.current)
    }

    @Test fun playlistPreviewSurvivesAlbumReturnButNotReleaseOrLateResults() {
        val trail = OrbitTrail()
        trail.push(playlist)
        val visit = trail.current!!
        val preview = playlist to Shelf(listOf(Row("Song", "Artist", "spotify:track:t")), 1, 1)
        visit.playlistPreview = preview
        trail.push(album, "playlist-thumbnail")
        trail.consumeBack(trail.revision)
        assertSame(preview, trail.current!!.playlistPreview)
        trail.consumeBack(trail.revision)
        assertNull(visit.playlistPreview)
        visit.playlistPreview = preview
        assertNull(visit.playlistPreview)
    }

    @Test fun revisitingAnOlderUriKeepsTheArtistAsParent() {
        for (item in listOf(album, playlist)) {
            val trail = OrbitTrail()
            trail.push(item)
            val first = trail.current!!
            trail.push(artist)
            val parent = trail.current!!
            trail.push(item)
            assertEquals(listOf(item, artist, item), trail.entries.map { it.item })
            assertNotEquals(first.saveKey, trail.current!!.saveKey)
            assertTrue(trail.consumeBack(trail.revision))
            assertSame(parent, trail.current)
            assertTrue(trail.consumeBack(trail.revision))
            assertSame(first, trail.current)
        }
    }

    @Test fun duplicateTapsAndStaleBackCallbacksCannotSkipTheArtist() {
        val trail = OrbitTrail()
        trail.push(artist)
        trail.push(album, "studio")
        val rendered = trail.revision
        trail.push(album.copy(title = "Updated"), "another-rail")
        assertEquals(rendered, trail.revision)
        assertTrue(trail.consumeBack(rendered))
        assertTrue(trail.consumeBack(rendered)) // same frame: consume without popping twice
        assertEquals(artist, trail.current!!.item)
        trail.push(album, "studio")
        assertTrue(trail.consumeBack(rendered))
        assertEquals(album, trail.current!!.item)
        trail.clear()
        assertTrue(trail.consumeBack(rendered))
        assertFalse(trail.consumeBack(trail.revision)) // only the live hub may handle Back
    }

    @Test fun artistLookupIsNotTheTrackEvenWhenTheyShareAnUri() {
        val trail = OrbitTrail()
        val track = Row("Song", "Artist", "spotify:track:t")
        trail.push(track)
        val lookup = Row("Artist", "Artist", track.uri)
        repeat(2) { trail.push(lookup, fromSong = true) }
        val entry = trail.current!!
        entry.rememberArtists(listOf(artist))
        entry.appendWorks(0, Works(listOf(album), emptyList(), null))
        trail.push(playlist)
        assertTrue(trail.consumeBack(trail.revision))
        assertSame(entry, trail.current)
        assertTrue(entry.fromSong)
        assertEquals(artist, entry.artists!!.single())
        assertEquals(album, entry.works!!.albums.single())
        assertNull(entry.initialWorksOffset)
        assertTrue(trail.consumeBack(trail.revision))
        assertNull(entry.artists)
        assertNull(entry.works)
        assertEquals(track, trail.current!!.item)
    }

    @Test fun secondPageSurvivesAnAlbumVisitAndResumesAtTheNextOffset() {
        val trail = OrbitTrail()
        trail.push(artist)
        val entry = trail.current!!
        val second = album.copy(uri = "spotify:album:second", image = "second-cover")
        assertEquals(0, entry.initialWorksOffset)
        entry.appendWorks(0, Works(listOf(album), emptyList(), 10))
        entry.appendWorks(10, Works(listOf(second), emptyList(), 20))
        trail.push(second)
        trail.push(artist)
        assertNull(trail.current!!.works) // same URI, new visit
        trail.consumeBack(trail.revision)
        trail.consumeBack(trail.revision)
        assertSame(entry, trail.current)
        assertNull(entry.initialWorksOffset)
        assertEquals(listOf(album, second), entry.works!!.albums)
        assertEquals(20, entry.works!!.next)
        val last = Works(emptyList(), listOf(album), null)
        assertNull(entry.appendWorks(10, last)) // a delayed repeat cannot move the cursor
        assertEquals(listOf(album), entry.appendWorks(20, last)!!.singles)
        assertNull(entry.works!!.next)
    }

    @Test fun evictionReleasesOnlyTheOldestVisitAndClearDiscardsLateResults() {
        val trail = OrbitTrail()
        val first = Works(listOf(album), emptyList(), 10)
        repeat(18) { i ->
            trail.push(artist.copy(uri = "spotify:artist:$i"))
            trail.current!!.appendWorks(0, first)
        }
        val before = trail.entries
        trail.push(playlist)
        assertEquals(18, trail.entries.size)
        assertTrue(before.first().released)
        assertNull(before.first().works)
        assertEquals(before.drop(1), trail.entries.dropLast(1))
        assertTrue(before.drop(1).all { !it.released && it.works == first })
        trail.clear()
        assertTrue(before.all { it.released && it.works == null })
        assertNull(before.last().appendWorks(0, first))
    }
}
