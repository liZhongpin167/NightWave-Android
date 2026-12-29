package io.github.lizhongpin167.nightwave.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackHandoffTest {
    private var time = 0L
    private val handoff = PlaybackHandoff { time }
    private val pauses = mutableListOf<String>()
    private val song = "spotify:track:chosen"
    private val device = "this-device"

    init {
        handoff.bindLibrary { pauses += "library" }
        handoff.bindSpotify { pauses += "spotify" }
    }

    @Test fun browsingLoginAndConnectRefreshAreNotPlayCommands() {
        assertFalse(handoff.spotifyPlaying("other-device", song, null))
        assertFalse(handoff.spotifyPlaying(device, song, null))
        val leave = handoff.bindSpotify { pauses += "reconnected" }
        assertFalse(handoff.spotifyPlaying(device, song, null))
        leave()
        assertTrue(pauses.isEmpty())
        assertEquals(0L, handoff.spotifyRequestRevision)
        assertEquals(0L, handoff.spotifyRevision)
    }

    @Test fun asyncQueueOrderingUsesTapsRatherThanAcknowledgements() {
        val oldQueue = handoff.spotifyRequestRevision
        handoff.requestSpotify(device, song)
        val newerQueue = handoff.spotifyRequestRevision
        assertTrue(newerQueue > oldQueue)
        assertEquals(0L, handoff.spotifyRevision)
        assertTrue(handoff.spotifyPlaying(device, song, null))
        assertEquals(newerQueue, handoff.spotifyRequestRevision)
        assertEquals(1L, handoff.spotifyRevision)
        assertTrue(handoff.spotifyPlaying(device, "auto", null))
        assertEquals(newerQueue, handoff.spotifyRequestRevision)
    }

    @Test fun manualPauseStopsAccountingUntilARealResume() {
        handoff.requestSpotify(device, song)
        assertTrue(handoff.spotifyPlaying(device, song, null))
        handoff.supersedeSpotify()
        assertFalse(handoff.spotifyPlaying(device, song, null))
        handoff.requestSpotify(device, song)
        assertTrue(handoff.spotifyPlaying(device, song, null))
        handoff.cancelSpotify()
        assertFalse(handoff.spotifyPlaying(device, "next", null))
    }

    @Test fun waitForMatchingLocalAudioAndConsumeOnlyOnce() {
        handoff.requestSpotify(device, song)
        assertFalse(handoff.spotifyPlaying("other-device", song, null))
        assertFalse(handoff.spotifyPlaying(device, "previous", null))
        assertTrue(pauses.isEmpty())
        assertTrue(handoff.spotifyPlaying(device, "relinked", song))
        assertTrue(handoff.spotifyPlaying(device, "relinked", song))
        time += 240_000
        assertTrue(handoff.spotifyPlaying(device, "next", null))
        assertFalse(handoff.spotifyPlaying("other-device", "next", null))
        assertEquals(listOf("library"), pauses)
        assertEquals(1L, handoff.spotifyRevision)
    }

    @Test fun cancellationOrExpiredRequestCannotStealPlaybackLater() {
        handoff.requestSpotify(device, song)
        handoff.cancelSpotify()
        assertFalse(handoff.spotifyPlaying(device, song, null))
        handoff.requestSpotify(device, song)
        time += 31_000
        assertFalse(handoff.spotifyPlaying(device, song, null))
        assertTrue(pauses.isEmpty())
    }

    @Test fun bufferingAndFocusRecoveryDoNotSupersedeSpotify() {
        handoff.requestLibrary()
        handoff.libraryStarted()
        pauses.clear()
        handoff.requestSpotify(device, song)
        handoff.libraryStarted() // buffer completed without a new play action
        assertTrue(pauses.isEmpty())
        assertTrue(handoff.spotifyPlaying(device, song, null))
        handoff.libraryStarted() // another incidental recovery
        assertEquals(listOf("library"), pauses)
        assertTrue(handoff.spotifyPlaying(device, "next", null))
    }

    @Test fun onlyConfirmedLibraryPlaybackTakesOver() {
        handoff.requestSpotify(device, song)
        assertTrue(handoff.spotifyPlaying(device, song, null))
        handoff.requestLibrary()
        handoff.cancelLibrary()
        handoff.libraryStarted()
        assertTrue(handoff.spotifyPlaying(device, "next", null))
        handoff.requestLibrary()
        assertEquals(listOf("library"), pauses)
        handoff.libraryStarted()
        handoff.libraryStarted()
        assertFalse(handoff.spotifyPlaying(device, "next", null))
        assertEquals(listOf("library", "spotify"), pauses)
    }

    @Test fun failedClaimCannotTransferTimeOrDiscardANewerRequest() {
        val failed = requireNotNull(handoff.requestSpotify(device, song))
        handoff.rejectSpotify(failed)
        assertFalse(handoff.spotifyPlaying(device, song, null))
        handoff.requestSpotify(device, "new")
        handoff.rejectSpotify(failed)
        assertTrue(handoff.spotifyPlaying(device, "new", null))
        assertEquals(listOf("library"), pauses)
    }

    @Test fun pausingPreviousSongDoesNotForgetTheLateStartOrStealTheClock() {
        handoff.bindSpotify {
            pauses += "spotify"
            handoff.supersedeSpotify() // the real control("pause") callback
        }
        handoff.requestSpotify(device, song)
        assertTrue(handoff.spotifyPlaying(device, song, null))
        handoff.requestSpotify(device, "slow")
        handoff.requestLibrary()
        handoff.libraryStarted()
        assertFalse(handoff.spotifyPlaying(device, song, null))
        assertFalse(handoff.spotifyPlaying(device, "slow", null))
        assertFalse(handoff.spotifyPlaying(device, "slow", null))
        assertEquals(listOf("library", "spotify", "spotify"), pauses)
        assertEquals(1L, handoff.spotifyRevision)
    }

    @Test fun newerLibraryPlayIsNotCancelledWhileItBuffers() {
        handoff.requestSpotify(device, song)
        handoff.requestLibrary()
        assertTrue(handoff.spotifyPlaying(device, song, null))
        assertTrue(pauses.isEmpty())
        assertEquals(0L, handoff.spotifyRevision)
        handoff.libraryStarted()
        assertFalse(handoff.spotifyPlaying(device, song, null))
        assertEquals(listOf("spotify"), pauses)
    }

    @Test fun libraryResumeWinsOverLateSpotifyStart() {
        var spotifyPlaying = false
        handoff.bindSpotify { if (spotifyPlaying) pauses += "spotify" }
        handoff.requestSpotify(device, song)
        handoff.requestLibrary()
        handoff.libraryStarted()
        spotifyPlaying = true
        assertFalse(handoff.spotifyPlaying(device, song, null))
        assertEquals(listOf("spotify"), pauses)
        assertEquals(0L, handoff.spotifyRevision)
    }

    @Test fun eachExplicitHandoffPausesOnlyTheOtherRenderer() {
        handoff.requestSpotify(device, song)
        handoff.spotifyPlaying(device, song, null)
        handoff.requestLibrary()
        handoff.libraryStarted()
        handoff.requestSpotify(device, null)
        handoff.spotifyPlaying("other-device", "next", null)
        handoff.spotifyPlaying(device, "next", null)
        assertEquals(listOf("library", "spotify", "library"), pauses)
        assertEquals(2L, handoff.spotifyRevision)
    }

    @Test fun releasingOldOwnersDoesNotBreakReplacementOrLeakAClaim() {
        val oldLibrary = handoff.bindLibrary { pauses += "old library" }
        val oldSpotify = handoff.bindSpotify { pauses += "old spotify" }
        handoff.requestSpotify(device, song)
        val library = handoff.bindLibrary { pauses += "new library" }
        val spotify = handoff.bindSpotify { pauses += "new spotify" }
        oldLibrary()
        oldSpotify()
        handoff.spotifyPlaying(device, song, null)
        assertTrue(pauses.isEmpty())
        handoff.requestSpotify(device, song)
        handoff.spotifyPlaying(device, song, null)
        handoff.requestLibrary()
        handoff.libraryStarted()
        library()
        spotify()
        handoff.libraryStarted()
        assertEquals(listOf("new library", "new spotify"), pauses)
    }
}
