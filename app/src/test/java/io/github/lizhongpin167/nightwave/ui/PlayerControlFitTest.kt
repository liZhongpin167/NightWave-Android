package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.*
import org.junit.Test

class PlayerControlFitTest {
    @Test fun controlsFitAtTheOldWideBreakpointAndWithAnInlineQueue() {
        for (width in listOf(428f, 536f, 582f, 720f, 1000f)) {
            val fit = playerControlFit(width, 390f, wide = true, hidden = false)
            assertTrue(width - fit.width - 12f >= 152f)
            assertTrue(fit.width - 2f * fit.inset >= 48f * 4 + fit.playSize)
            assertFalse(fit.separateActions)
        }
        assertEquals(560f, playerControlFit(1000f, 640f, true, true).width, 0f)
    }

    @Test fun shortAndNarrowWindowsKeepTheTransportAndALyricSlot() {
        val landscape = playerControlFit(536f, 188f, wide = true, hidden = false)
        assertTrue(landscape.short)
        // One-line title/favourite, timeline, quality chip and the transport.
        assertTrue(48f + 44f + 48f + landscape.playSize <= landscape.height)
        val stacked = playerControlFit(224f, 300f, wide = false, hidden = false)
        assertTrue(stacked.separateActions)
        assertTrue(stacked.width >= 48f * 2 + stacked.playSize)
        assertTrue(300f - stacked.height >= 96f)
        assertEquals(0, lyricSideRows(128f))
        assertEquals(1, lyricSideRows(240f))
        assertEquals(2, lyricSideRows(440f))
    }

    @Test fun normalPhoneRetainsFullSizeAndPadding() {
        val phone = playerControlFit(328f, 580f, wide = false, hidden = false)
        assertFalse(phone.short)
        assertFalse(phone.separateActions)
        assertEquals(14f, phone.inset, 0f)
        assertEquals(60f, phone.playSize, 0f)
    }
}
