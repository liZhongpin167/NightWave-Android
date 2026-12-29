package io.github.lizhongpin167.nightwave.ui

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.*
import org.junit.Test
import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource

class PlaylistMotion131Test {
    @Test fun staticAndFlyingCornersMatchAtEverySizeInBothDirections() {
        val density = Density(2.625f)
        for (edge in listOf(46f, 48f, 134f, 230f, 264.5f, 310f, 336f)) {
            val px = edge * density.density
            val size = Size(px, px)
            val flight = artworkRadius(size, density)
            assertEquals(size.minDimension * .1f, flight, .001f)
            for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                val outline = artworkShape().createOutline(size, direction, density) as Outline.Rounded
                val rect = outline.roundRect
                for (corner in listOf(rect.topLeftCornerRadius, rect.topRightCornerRadius,
                    rect.bottomLeftCornerRadius, rect.bottomRightCornerRadius)) {
                    assertEquals(flight, corner.x, .001f)
                    assertEquals(flight, corner.y, .001f)
                }
            }
        }
    }

    @Test fun shadeAndTitleReturnBeforeTheCoverLands() {
        var previous = 0f
        for (step in 0..100) {
            val time = step / 100f
            val back = playlistCoverProgress(time, true)
            val enter = 1f - playlistCoverProgress(1f - time, false)
            val shade = galleryShadeAlpha(back)
            val title = galleryLabelAlpha(back)
            assertTrue(shade >= previous && title <= shade && title >= 0f && shade <= 1f)
            assertEquals(shade, galleryShadeAlpha(enter), .0001f)
            assertEquals(title, galleryLabelAlpha(enter), .0001f)
            previous = shade
        }
        assertEquals(0f, galleryShadeAlpha(0f), 0f)
        assertEquals(1f, galleryShadeAlpha(.99f), 0f)
        assertEquals(1f, galleryLabelAlpha(.99f), 0f)
    }
    @Test fun theTappedCoverWinsOverAnEmptyOrStaleShelfButLikesAlwaysUseTheHeart() {
        val tapped = MusicPlaylistSummary(MusicResourceId(MusicSource.QQMusic, "54"),
            "Ocean", artworkUrl = "cover:sea")
        val saved = tapped.copy(title = "Ocean II", artworkUrl = "cover:old", trackCount = 36)
        val shown = tapped.forVisit(listOf(saved))
        assertEquals("cover:sea", shown.realCover)
        assertEquals(36, shown.trackCount)
        assertEquals("cover:sea", tapped.forVisit(listOf(saved.copy(artworkUrl = null))).realCover)
        assertEquals("cover:old", tapped.copy(artworkUrl = " ").forVisit(listOf(saved)).realCover)
        assertEquals("", tapped.forVisit(listOf(saved.copy(dirId = 201))).realCover)
        assertEquals("", tapped.copy(dirId = 201).forVisit(listOf(saved)).realCover)
        assertEquals("", tapped.copy(artworkUrl = null).forVisit(emptyList()).realCover)
    }

    @Test fun directAndDirectoryVisitsPopExactlyOneLevel() {
        val list = LibraryDetail(playlist = "A")
        val artist = list.copy(artist = "B")
        assertEquals(list, artist.parent(null))
        assertEquals(list, artist.parent("A"))
        assertEquals(LibraryDetail(), list.parent(null))
        // For a direct card, matching the root hands Back to the outer Home handler.
        assertEquals(list, list.parent("A"))
        assertEquals(LibraryDetail(), list.parent("another"))
        assertNotEquals(artist, artist.copy(playlist = "C"))
    }

    @Test fun playlistCoverLeadsAndRetracesBeforeCardsReturn() {
        assertTrue(playlistCoverProgress(.4f, false) > .5f)
        assertEquals(0f, playlistArrivalProgress(.4f, 0), 0f)
        assertTrue(playlistCoverProgress(.05f, true) > 0f)
        assertTrue(playlistCoverProgress(.95f, false) < 1f)
        for (frame in 0..100) {
            val t = frame / 100f
            assertEquals(playlistCoverProgress(t, false), 1f - playlistCoverProgress(1f - t, true), .00001f)
            assertTrue(playlistArrivalProgress(t, 0) >= playlistArrivalProgress(t, 1))
            assertTrue(playlistArrivalProgress(t, 1) >= playlistArrivalProgress(t, 2))
        }
        assertEquals(1f, playlistArrivalProgress(1f, 500), 0f)
    }

    @Test fun sameIdentifierOnDifferentPagesNeverBorrowsAnotherCover() {
        assertNotEquals(qqPlaylistKey("qq:1", "42"), qqPlaylistKey("qq:2", "42"))
        assertNotEquals(qqPlaylistKey("qq:1", "42"), qqArtKey("qq:1", false, "42"))
        assertNull(qqPlaylistKey("qq:1", ""))
    }
}
