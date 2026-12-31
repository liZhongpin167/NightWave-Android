package io.github.lizhongpin167.nightwave.unified

import androidx.media3.common.Player
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.playback.mixedStep
import org.junit.Assert.*
import org.junit.Test

class MixedSession20Test {
    private val song = Track("qqmusic:song", "qqmusic:owner", "mid", "", "Test").unified("qqmusic:owner")
    private val rows = (1L..6L).map { UnifiedQueueSlot(it, UnifiedGroup(listOf(song))) }

    @Test fun repeatAllMovesAcrossSlotsInsteadOfLoopingOneRenderer() {
        val first = UnifiedOrder(rows, 0)
        assertEquals(1, first.afterEnd(Player.REPEAT_MODE_ALL))
        assertEquals(0, first.afterEnd(Player.REPEAT_MODE_ONE))
        val last = first.copy(index = rows.lastIndex)
        assertEquals(0, last.afterEnd(Player.REPEAT_MODE_ALL))
        assertNull(last.afterEnd(Player.REPEAT_MODE_OFF))
        assertEquals(0, last.successor(manual = true))
        assertNull(UnifiedOrder().afterEnd(Player.REPEAT_MODE_ALL))
    }

    @Test fun shuffledListKeepsHistoryAndUsesTheSameOccurrenceForSwipeAndStep() {
        val shuffle = MixedShuffle()
        val order = UnifiedOrder(rows, 1)
        val mixed = shuffle.apply(order, true)
        assertEquals(rows.take(2), mixed.rows.take(2))
        assertEquals(rows.toSet(), mixed.rows.toSet())
        assertSame(mixed, shuffle.apply(mixed, true))
        val next = mixed.rows.last()
        val moved = mixed.edit(next, remove = false)
        assertSame(next, moved.rows[requireNotNull(moved.afterEnd(Player.REPEAT_MODE_OFF))])
        assertEquals(order, shuffle.apply(mixed, false))
    }

    @Test fun pauseAtTheEndWinsOverAutomaticNext() {
        assertEquals(UnifiedStatus.PAUSED, queueLibraryState(Player.STATE_ENDED, false, false, false))
        assertEquals(UnifiedStatus.ENDED, queueLibraryState(Player.STATE_ENDED, true, false, false))
    }

    @Test fun mediaButtonsAndControllerStepsAgreeAndScrubbingStaysNative() {
        assertEquals(true, mixedStep(Player.COMMAND_SEEK_TO_NEXT))
        assertEquals(true, mixedStep(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))
        assertEquals(false, mixedStep(Player.COMMAND_SEEK_TO_PREVIOUS))
        assertEquals(false, mixedStep(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM))
        assertNull(mixedStep(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
        assertNull(mixedStep(Player.COMMAND_SEEK_TO_MEDIA_ITEM))
    }
}
