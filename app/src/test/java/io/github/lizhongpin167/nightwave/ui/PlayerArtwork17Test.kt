package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.*
import org.junit.Test

class PlayerArtwork17Test {
    private val photo = "https://imge.kugou.com/stdmusic/500/20261231/sample.jpg"
    private fun at(edge: Int) = photo.replace("/500/", "/$edge/")

    @Test fun bestFirstWithAnIntermediateFallbackAndNoPlaceholder() {
        val result = requireNotNull(playerArtworkUpgrade(photo, 2048))
        assertEquals(listOf(at(2000), at(1080)), result.alternatives)
        assertFalse(result.improves(480, 480))
        assertFalse(result.improves(1000, 300))
        assertTrue(result.improves(1080, 1080))
        assertFalse(requireNotNull(playerArtworkUpgrade(at(150), 1080)).improves(480, 480))
        assertNull(playerArtworkUpgrade(at(2000), 2048))
        assertNull(artworkUpgrade(photo))
    }

    @Test fun lowRamAndDifferentPhotoPaths() {
        assertEquals(listOf(at(1080), at(800)), playerArtworkUpgrade(photo, 1080)?.alternatives)
        assertEquals(at(1500), playerArtworkUpgrade(photo, 1440)?.alternatives?.first())
        for (url in listOf("https://imgessl.kugou.com/500/a.jpg", "https://singerimg.kugou.com/uploadpic/softhead/500/a.jpg"))
            assertEquals(url.replace("/500/", "/2000/"), playerArtworkUpgrade(url, 2048)?.alternatives?.first())
    }

    @Test fun neverModifySignedForeignLocalOrAudioPaths() {
        for (url in listOf("$photo?token=test", "$photo#x", photo.replace("com/", "com.evil/"),
            photo.replace("imge", "user@imge"), photo.replace("/stdmusic/", "/private/"),
            photo.replace("https:", "http:"), photo.replace("jpg", "mp3"), "content://album/500/image.jpg",
            "https://i.scdn.co/image/sample", photo.replace("/500/", "/0/")))
            assertNull(url, playerArtworkUpgrade(url, 2048))
        val qq = "https://y.qq.com/music/photo_new/T002R300x300M000TRACK.jpg"
        assertEquals(artworkUpgrade(qq), playerArtworkUpgrade(qq, 2048))
    }

    @Test fun glassUsesActualSliderPixels() {
        for (value in listOf(0f, .5f, 2f, 16f, 24f)) assertEquals(value, playerBlurPixels(value), 0f)
        assertEquals(24f, playerBlurPixels(500f), 0f)
        assertEquals(0f, playerBlurPixels(Float.NaN), 0f)
        assertEquals(0f, playerBlurPixels(-3f), 0f)
        assertEquals(0, softwarePlayerRadius(0f, 2048, 1080f))
        assertEquals(2, softwarePlayerRadius(2f, 2048, 2400f))
        assertEquals(1, softwarePlayerRadius(2f, 1080, 2160f))
        assertEquals(52, softwarePlayerRadius(24f, 2048, 600f))
    }
}
