package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.data.Playlist
import io.github.lizhongpin167.nightwave.data.Source
import io.github.lizhongpin167.nightwave.data.Track
import org.junit.Assert.*
import org.junit.Test

class LocalCollection131Test {
    private val song = Track("one", "nas", path = "", title = "First", album = "Light",
        artist = "Guest", albumArtist = "Group")

    @Test fun sharedAlbumUsesOwnerAndSourceAndPopsToTheDirectory() {
        val detail = song.albumDetail()
        assertFalse(detail.directory)
        assertEquals("album:" + song.albumIdentity, detail.artworkKey)
        assertEquals(detail, song.copy(id = "two", artist = "Other").albumDetail())
        assertNotEquals(detail.artworkKey, song.copy(sourceId = "local").albumDetail().artworkKey)
        assertNotEquals(detail.artworkKey, song.copy(albumArtist = "").albumDetail().artworkKey)
        assertTrue(detail.parent(null).directory)
        val list = LibraryDetail(playlist = "favorites")
        assertEquals("playlist:favorites", list.artworkKey)
        assertNull(list.copy(artist = "Guest").artworkKey)
    }

    @Test fun playlistArtworkFollowsHomeOrderNotLibraryOrDetailSort() {
        val playlist = Playlist("favorites", "nas", "Mix", """["gone","one","two","three"]""")
        val blank = song.copy(cover = "  ")
        val first = song.copy(id = "two", cover = "first")
        val last = song.copy(id = "three", cover = "last")
        val order = playlist.localSongOrder()
        val shuffled = listOf(last, blank, first)
        assertEquals("first", localPlaylistCover(order, shuffled.associateBy(Track::id)))
        assertEquals("first", localPlaylistCover(order, shuffled.reversed().associateBy(Track::id)))
        val scoped = scopedSongs(shuffled + song.copy(id = "gone", sourceId = "local", cover = "outside"), "nas")
        assertEquals("first", localPlaylistCover(order, scoped.associateBy(Track::id)))
        assertEquals("", localPlaylistCover(order, mapOf(blank.id to blank)))
        assertTrue(playlist.copy(trackIds = "[").localSongOrder().isEmpty())
    }

    @Test fun downloadOnlyKnownRemoteSongsInQueueOrder() {
        val sources = listOf(Source("nas", "A", "SMB"), Source("web", "B", "WEBDAV"),
            Source("local", "C", "LOCAL"), Source("plugin", "D", "PLUGIN"))
        val phone = song.copy(id = "phone", sourceId = "local")
        val web = song.copy(id = "two", sourceId = "web")
        val unknown = song.copy(id = "unknown", sourceId = "removed")
        val plugin = song.copy(id = "plugin", sourceId = "plugin")
        assertTrue(localCollectionDownloads(listOf(phone), sources).isEmpty())
        assertEquals(listOf(web, song), localCollectionDownloads(listOf(phone, web, unknown, plugin, song), sources))
    }
}
