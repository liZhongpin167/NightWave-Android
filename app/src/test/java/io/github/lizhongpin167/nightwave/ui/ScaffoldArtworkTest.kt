package io.github.lizhongpin167.nightwave.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.*
import org.junit.Test

class ScaffoldArtworkTest {
    @Test fun compactTitleWinsOverLingeringHeroButAnAmbiguousShelfNeverFlies() {
        val trip = TabArtTrip(true)
        val time = mutableStateOf(0f)
        val key = "list:8"
        fun slot(outgoing: Boolean, heading: Boolean, side: Float): TabArtSlot {
            val slot = TabArtSlot(key, TabArtPage(trip, outgoing, time, heading), null)
            slot.bounds = Rect(20f, 40f, 20f + side, 40f + side)
            slot.recorded = true
            trip.slots.add(slot)
            return slot
        }
        val hero = slot(true, false, 224f)
        val title = slot(true, true, 32f)
        val shelf = slot(false, false, 336f)
        assertNull(trip.pair(key))
        time.value = .31f
        assertEquals(title to shelf, trip.pair(key))
        title.recorded = false
        assertNull(trip.pair(key))
        title.recorded = true
        val duplicate = slot(false, false, 336f)
        assertNull(trip.pair(key))
        duplicate.bounds = null
        assertEquals(title to shelf, trip.pair(key))
        title.bounds = null
        assertEquals(hero to shelf, trip.pair(key))
        time.value = 1f
        assertNull(trip.pair(key))
    }
}
