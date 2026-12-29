package io.github.lizhongpin167.nightwave.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GallerySizingTest {
    @Test fun phoneLeavesRoomForNextSleeveOnlyWhenNeeded() {
        assertEquals(0f, galleryWidth(328f, 0, false), .01f)
        assertEquals(328f, galleryWidth(328f, 1, false), .01f)
        val width = galleryWidth(328f, 6, false)
        assertTrue(width in 270f..300f)
        assertTrue(328f - width - 12f >= 24f)
    }

    @Test fun tabletShowsWholeNeighboursAndLandscapeConservesHeight() {
        val wide = galleryWidth(900f, 10, false)
        assertTrue(3 * wide + 24f <= 900f)
        assertTrue(wide >= 260f)
        assertTrue(galleryWidth(720f, 3, true) <= 224f)
        for (available in 200..1400 step 4) {
            for (count in 1..6) {
                val w = galleryWidth(available.toFloat(), count, false)
                assertTrue(w in 170f..minOf(available.toFloat(), 336f))
            }
        }
    }

    @Test fun phoneLibraryDoesNotBorrowServerOrUnlikedArtwork() {
        val missing = Track("a", "local", path = "", title = "A", favorite = true)
        val local = missing.copy(id = "b", title = "B", cover = "local-cover")
        val server = missing.copy(id = "c", sourceId = "nas", cover = "remote-cover")
        val other = missing.copy(id = "d", favorite = false, cover = "random")
        val mixed = listOf(server, other, local, missing)
        assertEquals(local, localFavoriteArt(scopedSongs(mixed, "local")))
        assertEquals(server, localFavoriteArt(scopedSongs(mixed, "nas")))
        assertEquals(null, localFavoriteArt(listOf(missing, other)))
    }

    @Test fun onlyDefaultLocalLayoutPromotesPlaylistsAheadOfNewMusic() {
        val original = defaultHome(false)
        assertEquals(listOf(Block.HERO, Block.LISTS, Block.DISCOVER, Block.NEW), original.take(4).map { it.block })
        val customized = original.moved(1, 3).map { if (it.block == Block.LISTS) it.copy(enabled = false) else it }
        assertEquals(customized, decodeHome(false, customized.encodeHome()))
    }

    @Test fun mistKeepsReadableInkAndDarkModeStaysDark() {
        for (style in listOf("miuix", "glass")) {
            val light = Appearance(theme = "mono_light", uiStyle = style)
            val palette = nightColors(light)
            assertTrue(palette.background.luminance() in 0.72f..0.86f)
            assertTrue(palette.surface.luminance() > palette.background.luminance())
            assertTrue(palette.surface != Color.White)
            assertTrue((palette.background.luminance() + .05f) /
                (palette.onBackground.luminance() + .05f) > 7f)
            assertTrue((palette.surface.luminance() + .05f) /
                (palette.onSurfaceVariant.luminance() + .05f) > 4.5f)
            assertTrue(nightColors(light.copy(theme = "mono_dark")).background.luminance() < .05f)
        }
    }
}
