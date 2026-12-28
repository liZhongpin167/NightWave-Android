package io.github.lizhongpin167.nightwave

import io.github.lizhongpin167.nightwave.playback.manualWrapIndex
import io.github.lizhongpin167.nightwave.playback.restoredQueueIndex
import io.github.lizhongpin167.nightwave.ui.*
import org.junit.Assert.*
import org.junit.Test

class PlayerPortTest {
    @Test fun noCommandsForAnEmptyPlayerAndOnlyStartForStandby() {
        assertEquals(PlaybackCapabilities(false, false, false, false, false), Playing().capabilities)
        val standby = Playing(id = "a", standbyLabel = "上次播放")
        assertEquals(QueueOwner.NONE, standby.queueOwner)
        assertEquals(PlaybackCapabilities(true, false, false, false, false), standby.capabilities)
    }

    @Test fun capabilitiesFollowSnapshotChangesRatherThanOldDeviceName() {
        val route = PlaybackDevice("device-1", "Studio", remote = true)
        val live = Playing(id = "a", device = route, previewDevice = "old")
        assertEquals("Studio", live.remoteLabel)
        assertEquals(QueueOwner.REMOTE_DEVICE, live.queueOwner)
        assertEquals(PlaybackCapabilities(true, true, true, true, false), live.capabilities)
        val restricted = live.copy(canPrevious = false, canToggle = false, canSeek = false)
        assertEquals(PlaybackCapabilities(false, false, true, false, false), restricted.capabilities)
        val local = live.copy(device = route.copy(remote = false), queueOwner = QueueOwner.NIGHTWAVE)
        assertNull(local.remoteLabel)
        assertTrue(local.capabilities.canChangeMode)
        assertFalse(local.copy(canChangeMode = false).capabilities.canChangeMode)
    }

    @Test fun remoteFirstTrackCanRewindButNeverSendsForbiddenPrevious() {
        val live=Playing(id="a",device=PlaybackDevice("desk","Desk",true))
        assertEquals(PreviousAction.SKIP,live.previousAction)
        val first=live.copy(canPrevious=false)
        assertEquals(PreviousAction.RESTART,first.previousAction)
        assertEquals(PreviousAction.DISABLED,first.copy(canSeek=false).previousAction)
        assertEquals(PreviousAction.DISABLED,first.copy(standbyLabel="idle").previousAction)
    }

    @Test fun wrapOnlyOnManualNextAtTheEndOfAPlayableQueue() {
        assertEquals(0, manualWrapIndex(249, 0, false, true, false))
        assertEquals(0, manualWrapIndex(1, 0, false, true, false))
        assertEquals(19, manualWrapIndex(746, 19, false, true, false))
        assertNull(manualWrapIndex(0, -1, false, true, false))
        assertNull(manualWrapIndex(5, 0, true, true, false))
        assertNull(manualWrapIndex(5, 0, false, false, false))
        assertNull(manualWrapIndex(5, 0, false, true, true))
    }

    @Test fun resumeDuplicateAtItsStoredOccurrenceAfterUnavailableTracksAreRemoved() {
        val order = listOf("gone", "a", "b", "a", "c")
        val available = setOf("a", "b", "c")
        assertEquals(2, restoredQueueIndex(order, 3, "a", available))
        assertEquals(1, restoredQueueIndex(order, -1, "b", available))
        assertEquals(2, restoredQueueIndex(order, 3, null, available))
        assertEquals(0, restoredQueueIndex(order, 99, "gone", available))
        assertEquals(0, restoredQueueIndex(emptyList(), -1, null, emptySet()))
    }
}
