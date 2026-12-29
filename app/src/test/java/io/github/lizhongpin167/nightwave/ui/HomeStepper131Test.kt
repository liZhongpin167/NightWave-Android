package io.github.lizhongpin167.nightwave.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test

class HomeStepper131Test {
    @Test fun shelvesUseTheRemainingWidthAndLeaveRoomForLargeType() {
        val phone = 390.dp - 36.dp
        val portrait = 768.dp - 36.dp
        val landscape = 1280.dp - 236.dp - 36.dp
        assertEquals(1, homeTrackColumns(phone, 1f))
        assertEquals(2, homeTrackColumns(portrait, 1f))
        assertEquals(3, homeTrackColumns(landscape, 1f))
        assertEquals(2, homeTrackColumns(landscape, 1.6f))
        assertEquals(1, homeTrackColumns(portrait, 1.6f))
        assertEquals(1, homeTrackColumns(510.dp, 1f))
        assertEquals(390.dp * .405f, homeListSide(phone, 1f))
        assertEquals(portrait, homeListSide(portrait, 1f) * 4 + 12.dp * 3)
        assertEquals(landscape, homeListSide(landscape, 1f) * 6 + 12.dp * 5)
    }

    @Test fun shortcutsFillWhenTheyFitAndSwipeInsteadOfSquashingTheText() {
        assertEquals(354.dp, homeHighlightWidth(354.dp, 1, 2f))
        assertEquals(354.dp * .76f, homeHighlightWidth(354.dp, 3, 1f))
        assertEquals(299.dp, homeHighlightWidth(610.dp, 2, 1f))
        assertTrue(homeHighlightWidth(610.dp, 3, 1f) > 230.dp)
        assertEquals(236.dp, homeHighlightWidth(732.dp, 3, 1f))
        assertEquals(328.dp, homeHighlightWidth(1008.dp, 3, 1.4f))
        assertTrue(homeHighlightWidth(732.dp, 3, 1.6f) > 300.dp)
    }

    @Test fun everySectionRespectsItsOwnBoundsAndRemembersItsDisabledCount() {
        for (block in Block.entries) {
            val first = Slot(block, count = 1)
            val last = Slot(block, count = block.limit)
            assertSame(first, first.stepped(-1))
            assertSame(last, last.stepped(1))
            assertEquals(first, first.stepped(1).stepped(-1))
            assertEquals(last, last.stepped(-1).stepped(1))
            val disabled = last.copy(enabled = false)
            assertSame(disabled, disabled.stepped(-1))
            assertSame(disabled, disabled.stepped(1))
            assertEquals(last, disabled.copy(enabled = true))
        }
    }

    @Test fun movingAndSteppingRoundTripThroughBothExistingLayouts() {
        for (online in listOf(false, true)) {
            val defaults = defaultHome(online)
            val draft = defaults.moved(1, 0).mapIndexed { i, slot ->
                when (i) {
                    0 -> slot.stepped(1).stepped(1)
                    1 -> slot.copy(enabled = false)
                    else -> slot
                }
            }
            assertEquals(defaults[1].copy(count = defaults[1].count + 2), draft.first())
            assertEquals(draft, decodeHome(online, draft.encodeHome()))
            assertEquals(defaults, defaultHome(online))
        }
    }
}
