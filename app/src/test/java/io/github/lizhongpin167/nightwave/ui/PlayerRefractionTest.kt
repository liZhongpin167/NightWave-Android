package io.github.lizhongpin167.nightwave.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.*
import org.junit.Test

class PlayerRefractionTest {
    @Test fun matchesCenterCropAndIdleDrift() {
        val bounds = Rect(90f, 33f, 490f, 833f)
        val image = Size(200f, 200f)
        val zoom = lensScale(bounds.size, image)
        assertEquals(4.16f, zoom, .0001f)
        assertEquals(Offset(100f, 100f), lensSample(bounds.center, bounds, zoom, image, .5f))
        assertTrue(lensSample(bounds.center, bounds, zoom, image, 1f).x < 100f)
    }

    @Test fun cornersAreInsideImageOnWideAndTallScreens() {
        for (frame in listOf(Size(320f,720f),Size(1240f,720f),Size(1000f,1200f))) {
            val bounds = Rect(Offset(22f,71f), frame)
            val image = Size(440f,300f)
            for (drift in listOf(0f, .5f, 1f)) {
                for (point in listOf(bounds.topLeft,bounds.bottomRight)) {
                    val sample = lensSample(point, bounds, lensScale(frame,image), image, drift)
                    assertTrue(sample.x in 0f..image.width)
                    assertTrue(sample.y in 0f..image.height)
                }
            }
        }
    }

    @Test fun noImageNoLens() {
        assertEquals(0f, lensScale(Size(640f,360f), Size.Zero), 0f)
        assertEquals(0f, lensScale(Size.Zero, Size(128f,128f)), 0f)
    }
}
