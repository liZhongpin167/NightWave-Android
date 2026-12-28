package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.*
import org.junit.Test

class ArtworkSourceTest {
    private val album = "https://y.qq.com/music/photo_new/T002R300x300M000TEST123.jpg?max_age=2592000"
    private val artist = "https://y.gtimg.cn/music/photo_new/T001R300x300M000TEST_456.jpg"

    @Test fun existingPlaylistAndCatalogKeepTheOriginalAsPreview() {
        for (original in listOf(album, artist)) {
            val policy = requireNotNull(artworkUpgrade(original))
            assertEquals(300, policy.originalSide)
            assertEquals(listOf(original.replace("300x300", "800x800"),
                original.replace("300x300", "500x500")), policy.alternatives)
            assertFalse(policy.improves(300, 300))
            assertFalse(policy.improves(800, 1))
            assertTrue(policy.improves(500, 500))
        }
    }

    @Test fun neverDowngradeAHealthyLargeImage() {
        assertEquals(listOf(album.replace("300x300", "800x800")),
            artworkUpgrade(album.replace("300x300", "500x500"))?.alternatives)
        assertNull(artworkUpgrade(album.replace("300x300", "800x800")))
        assertNull(artworkUpgrade(artist.replace("300x300", "1200x1200")))
    }

    @Test fun neverRewriteLocalOrUnrelatedAddresses() {
        for (original in listOf("", "content://media/albumart/12", "/sdcard/T002R300x300M000TEST.jpg",
            album.replace("https:", "http:"), album.replace("y.qq.com", "y.qq.com.example.org"),
            album.replace("300x300", "300x256"), album.replace("T002", "T099"),
            artist + "?signed=example", album + "&other=x", album.replace("TEST", "../TEST"))) {
            assertNull(original, artworkUpgrade(original))
        }
    }
}
