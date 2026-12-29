package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.*
import org.junit.Test

class ArtworkStepTest {
    private val playing = Playing("a")

    @Test fun locksCommandAndChecksReleaseDirectionAndDistance() {
        assertNull(ArtworkStep.begin(playing, -20f, 24f))
        val next = requireNotNull(ArtworkStep.begin(playing, -20f, 2f))
        assertEquals(PlaybackStep.NEXT, next.command)
        assertTrue(next.canCommit(playing, -61f, 0f, 60f))
        assertFalse(next.canCommit(playing, -59f, 0f, 60f))
        assertFalse(next.canCommit(playing, -80f, 70f, 60f))
        assertFalse(next.canCommit(playing, 80f, 0f, 60f))
        assertEquals(PlaybackStep.PREVIOUS, ArtworkStep.begin(playing, 20f, 0f)?.command)
    }

    @Test fun noStaleSkipAcrossSongDeviceOrCapabilityChanges() {
        val next = requireNotNull(ArtworkStep.begin(playing, -20f, 1f))
        for (changed in listOf(playing.copy(id = "b"), playing.copy(device = PlaybackDevice("ext", "ext", true)),
            playing.copy(queueOwner = QueueOwner.PROVIDER), playing.copy(canNext = false))) {
            assertFalse(next.canCommit(changed, -80f, 0f, 60f))
        }
        assertNull(ArtworkStep.begin(playing.copy(standbyLabel = "preview"), -90f, 1f))
        assertNull(ArtworkStep.begin(playing.copy(canPrevious = false), 90f, 1f))
    }

    @Test fun remoteRestartAndSkipAreDifferentCommands() {
        val remote = playing.copy(canPrevious = false, canSeek = true, previewDevice = "TV")
        val restart = requireNotNull(ArtworkStep.begin(remote, 20f, 0f))
        assertEquals(PlaybackStep.RESTART, restart.command)
        assertTrue(restart.canCommit(remote, 90f, 2f, 60f))
        assertFalse(restart.canCommit(remote.copy(canPrevious = true), 90f, 2f, 60f))
        assertNull(ArtworkStep.begin(remote.copy(canSeek = false), 20f, 0f))
    }
}
