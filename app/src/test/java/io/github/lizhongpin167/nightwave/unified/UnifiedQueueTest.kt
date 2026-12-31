package io.github.lizhongpin167.nightwave.unified

import androidx.media3.common.Player
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.orbit.Row
import io.github.lizhongpin167.nightwave.provider.kugou.KgItem
import io.github.lizhongpin167.nightwave.provider.kugou.details
import io.github.lizhongpin167.nightwave.sync.Platform
import org.junit.Assert.*
import org.junit.Test

class UnifiedQueueTest {
    private val qq = Track("qqmusic:1", "qqmusic:owner", "one", "", "A").unified("qqmusic:owner")
    private val spotify = Row("A", "Artist", "spotify:track:" + "a".repeat(22)).unified("spotify")
    private val same = UnifiedGroup(listOf(qq, spotify))
    private fun row(id: Long) = UnifiedQueueSlot(id, same)

    @Test fun nativeSwipeCanJoinANewServiceButNeverASecondOwnerOfTheSameService() {
        val owners = setOf(qq.platform to qq.owner)
        assertTrue(owners.canInsertNative(spotify))
        assertTrue(owners.canInsertNative(qq))
        assertFalse(owners.canInsertNative(qq.copy(owner = "another")))
        assertFalse(owners.canInsertNative(null))
        assertFalse(owners.canInsertNative(spotify.copy(key = "wrong-id")))
    }

    @Test fun pinnedNextFromNativeListKeepsOccurrenceAndVersion() {
        val now = row(1)
        val native = UnifiedQueueSlot(2, UnifiedGroup(listOf(spotify)), spotify)
        val order = UnifiedOrder(listOf(now), 0).add(native, next = true)
        val again = order.add(UnifiedQueueSlot(3, native.group, spotify), next = true)
        assertSame(now, again.selected)
        assertEquals(listOf(spotify), again.rows.last().choices(Platform.QQ))
        assertEquals(listOf(now, native), again.rows)
    }

    @Test fun addingToEmptyQueueNeverStartsTheRenderer() {
        val first = row(1)
        val second = UnifiedQueueSlot(2, same, spotify)
        val order = UnifiedOrder().add(first, false).add(second, true)
        assertEquals(-1, order.index)
        assertNull(order.selected)
        assertEquals(listOf(second, first), order.rows)
        assertEquals(0, order.successor(manual = true))
        assertTrue(order.edit(second, remove = true).edit(first, remove = true).rows.isEmpty())
    }

    @Test fun playNextMovesAnUpcomingMatchButAppendAllowsRepeats() {
        val first = row(1)
        val second = UnifiedQueueSlot(2, same, spotify)
        val third = row(3)
        val order = UnifiedOrder(listOf(first, second, third), index = 0)
        val moved = order.add(row(4), next = true)
        assertEquals(listOf(first, third, second), moved.rows)
        assertSame(moved, moved.add(row(5), next = true))
        assertEquals(4, moved.add(row(6), next = false).rows.size)
    }

    @Test fun dragMovesOnlyTheRequestedOccurrenceWithoutChangingPlayback() {
        val rows = listOf(row(1), row(2), row(3), row(4))
        val playing = UnifiedOrder(rows, 1)
        val moved = playing.edit(rows[3], remove = false)
        assertEquals(listOf(1L, 2L, 4L, 3L), moved.rows.map { it.id })
        assertSame(playing.selected, moved.selected)
        val removed = moved.edit(rows[3], remove = true)
        assertEquals(listOf(1L, 2L, 3L), removed.rows.map { it.id })
        assertSame(removed, removed.edit(rows[3], remove = true))
        assertSame(removed, removed.edit(row(3), remove = false))
        assertSame(removed, removed.edit(rows[1], remove = true))
        assertSame(removed, removed.edit(rows[0], remove = false))
        assertSame(rows[2], removed.rows[removed.successor(false)!!])
    }

    @Test fun autoAdvanceUsesTheEditedListAndStopsWithoutManualWrap() {
        val rows = listOf(row(1), row(2), row(3))
        val order = UnifiedOrder(rows, 0).edit(rows.last(), remove = false)
        assertSame(rows.last(), order.rows[order.successor(false)!!])
        val finished = order.copy(index = order.rows.lastIndex)
        assertNull(finished.successor(false))
        assertEquals(0, finished.successor(true))
        assertNull(UnifiedOrder().successor(true))
        val appended = finished.add(row(4), next = true)
        assertEquals(3, appended.successor(false))
    }

    @Test fun anExplicitSourceCannotFallBackToAnotherAccountOrPlatform() {
        val dynamic = row(1)
        assertEquals(listOf(spotify, qq), dynamic.choices(Platform.SPOTIFY))
        assertEquals(listOf(qq, spotify), dynamic.choices(Platform.QQ))
        val manual = UnifiedQueueSlot(2, same, spotify)
        assertEquals(listOf(spotify), manual.choices(Platform.QQ))
        val changed = mapOf(Platform.QQ to qq.owner, Platform.SPOTIFY to "other")
        assertTrue(manual.choices(null).none { it.belongsTo(changed) })
        assertEquals(listOf(qq), dynamic.choices(Platform.SPOTIFY).filter { it.belongsTo(changed) })
        assertTrue(UnifiedQueueSlot(3, same, qq.copy(owner = "stale")).choices(null).isEmpty())
    }

    @Test fun previewFallbackSkipsAlreadyTriedSourcesAndHonorsManualSelection() {
        val kg = requireNotNull(KgItem("one", "A", "Artist", artist = "Artist",
            hash = "a".repeat(32), album = "Album", duration = 180).details("kg")).unified("kg")
        val mixed = UnifiedGroup(listOf(qq, kg, spotify))
        val automatic = UnifiedQueueSlot(1, mixed)
        val ranked = automatic.choices(null)
        assertEquals(listOf(qq, kg, spotify), ranked)
        assertEquals(listOf(spotify), automatic.previewAlternatives(ranked, 1))
        assertTrue(automatic.previewAlternatives(listOf(qq, kg), 1).isEmpty())
        assertTrue(automatic.previewAlternatives(ranked, 0).isEmpty())
        assertTrue(UnifiedQueueSlot(2, mixed, kg).previewAlternatives(ranked, 1).isEmpty())
    }

    @Test fun queueSnapshotsIncludeUnplayedRowsAndHiddenAlternatives() {
        val first = UnifiedQueueSlot(1, UnifiedGroup(listOf(qq)))
        val keys = listOf(first, UnifiedQueueSlot(2, same, qq)).queueOwners()
        val owners = mapOf(Platform.QQ to qq.owner, Platform.SPOTIFY to spotify.owner)
        assertTrue(keys.matchesQueueOwners(owners))
        assertFalse(keys.matchesQueueOwners(owners - Platform.SPOTIFY))
        assertFalse(keys.matchesQueueOwners(owners + (Platform.QQ to "qqmusic:new")))
        assertTrue(listOf(first).queueOwners().matchesQueueOwners(owners - Platform.SPOTIFY))
        val foreign = UnifiedQueueSlot(3, UnifiedGroup(listOf(qq.copy(owner = "qqmusic:new"))))
        assertFalse(listOf(first, foreign).queueOwners().matchesQueueOwners(owners))
    }

    @Test fun pausesBufferingAndProviderRetriesAreNotNaturalEnds() {
        fun state(code: Int, requested: Boolean = true, playing: Boolean = false, error: Boolean = false) =
            queueLibraryState(code, requested, playing, error)
        assertEquals(UnifiedStatus.PAUSED, state(Player.STATE_READY, requested = false))
        assertEquals(UnifiedStatus.STARTING, state(Player.STATE_BUFFERING))
        assertEquals(UnifiedStatus.STARTING, state(Player.STATE_IDLE, error = true))
        assertEquals(UnifiedStatus.FAILED, state(Player.STATE_IDLE, requested = false, error = true))
        assertEquals(UnifiedStatus.PLAYING, state(Player.STATE_READY, playing = true))
        assertEquals(UnifiedStatus.ENDED, state(Player.STATE_ENDED))
    }
}
