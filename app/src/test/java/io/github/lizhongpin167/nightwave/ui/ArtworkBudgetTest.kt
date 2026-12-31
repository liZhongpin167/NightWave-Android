package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException

class ArtworkBudgetTest {
    @Test fun phoneTabletAndLowMemory() {
        assertEquals(2048, masterEdge(2600, false, false))
        assertEquals(2048, masterEdge(3200, true, false))
        assertEquals(1080, masterEdge(3200, true, true))
        assertEquals(1080, masterEdge(1920, false, true))
    }
    @Test fun onlyLibraryReducesResolutionForStrongBlur() {
        val sizes = (0..8).map { libraryBackdropEdge(it) }
        assertTrue(sizes.zipWithNext().all { (a, b) -> a >= b })
        assertEquals(1024, sizes.first())
        assertEquals(800, sizes[3])
        assertEquals(640, sizes.last())
        assertTrue(sizes.all { it < masterEdge(2560, true, false) })
        assertTrue(sizes.all { it < masterEdge(1920, false, true) })
    }
    @Test fun localAndRemoteAspectRatioNeverUpscaled() {
        assertEquals(300 to 300, artworkSize(300, 300, 1440))
        assertEquals(1024 to 512, artworkSize(3000, 1500, 1024))
        assertEquals(1 to 640, artworkSize(1, 5000, 640))
        assertNull(artworkUpgrade("content://media/external/audio/albumart/1"))
        assertNull(artworkUpgrade("/cache/art/123.cover"))
    }
    @Test fun scaledWindowOnTinyImage() {
        assertEquals(0, effectiveRadius(0, 1440))
        assertEquals(8, effectiveRadius(8, 320))
        assertEquals(27, effectiveRadius(8, 1080))
        val input = IntArray(6) { 0xff1223ef.toInt() }
        val before = input.clone()
        blurPixels(input, 2, 3, 52)
        assertArrayEquals(before, input)
    }
    @Test(expected = CancellationException::class)
    fun cancelledTrackStopsBeforeNextPass() {
        blurPixels(IntArray(128), 2, 64, 12) { throw CancellationException() }
    }
}
