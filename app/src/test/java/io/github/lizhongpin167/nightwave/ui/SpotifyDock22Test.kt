package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.playback.PlaybackHandoff
import org.junit.Assert.*
import org.junit.Test

class SpotifyDock22Test {
    private val handoff = PlaybackHandoff { 12L }
    private val row = Track("spotify:track:one", "spotify", path = "", title = "One")
    private val live = Playing(row.id, playing = true, metadata = row, device = PlaybackDevice("sdk","Here",false))
    private val stale = Playing("kugou:old")
    private fun carried(now: Playing? = live, native: Playing = stale) =
        useSpotifyDock22(handoff.dockDevice.value, now, native)

    @Test fun changingWindowSizeDoesNotChangeTheTransport() {
        handoff.carrySpotify("sdk", true)
        val layouts = listOf(railFor(false, 375, 812), railFor(false, 812, 375),
            railFor(true, 1200, 768), railFor(true, 760, 640), railFor(true, 600, 840))
        assertEquals(listOf(Rail.Bottom, Rail.Compact, Rail.Expanded, Rail.Tablet, Rail.Bottom), layouts)
        for (rail in layouts) {
            assertTrue(rail.name, carried())
            assertTrue(rail.name, carried(live.copy(playing = false)))
        }
    }

    @Test fun activeAndPausedSurviveLibraryChangesAndAutomaticNext() {
        handoff.requestSpotify("sdk", row.id)
        assertFalse(carried())
        handoff.spotifyPlaying("sdk", row.id, null)
        assertTrue(carried())
        handoff.supersedeSpotify() // pause stops accounting, not the UI
        assertTrue(carried(live.copy(playing = false)))
        val next = row.copy(id = "spotify:track:two")
        assertTrue(carried(live.copy(id = next.id, metadata = next)))
        assertTrue(carried(native = Playing()))
    }

    @Test fun staleLibraryAndFocusCallbacksCannotStealOwnership() {
        handoff.carrySpotify("sdk", true)
        handoff.libraryStarted()
        assertTrue(carried())
        handoff.requestLibrary()
        handoff.cancelLibrary()
        assertTrue(carried())
        handoff.requestLibrary()
        handoff.libraryStarted()
        assertFalse(carried())
    }

    @Test fun activeLibraryAndNewBufferingRequestTakePriority() {
        handoff.carrySpotify("sdk", true)
        assertFalse(carried(native = stale.copy(playing = true)))
        assertFalse(carried(native = stale.copy(buffering = true, playRequested = true)))
        assertTrue(carried(native = stale.copy(buffering = true)))
    }

    @Test fun connectIsCarriedOnlyFromAnExplicitVisitWithoutAcquiringAudio() {
        val remote = live.copy(device = PlaybackDevice("remote","There",true))
        var pauses = 0
        handoff.bindLibrary { pauses++ }
        assertFalse(carried(remote))
        handoff.carrySpotify("remote", false)
        assertFalse(carried(remote))
        handoff.carrySpotify("remote", true)
        assertTrue(carried(remote))
        assertFalse(carried())
        assertEquals(0, pauses)
        assertEquals(0L, handoff.spotifyRevision)
    }

    @Test fun missingOrInconsistentSnapshotsAreIgnored() {
        handoff.carrySpotify("sdk", true)
        assertFalse(carried(null))
        assertFalse(carried(live.copy(metadata = null)))
        assertFalse(carried(live.copy(standbyLabel = "Recent")))
        assertFalse(carried(live.copy(metadata = row.copy(id = "elsewhere"))))
        assertFalse(carried(live.copy(metadata = row.copy(sourceId = "local"))))
    }

    @Test fun logoutAndLateCallbacksDoNotResurrectOldTransport() {
        val leave = handoff.bindSpotify {}
        handoff.carrySpotify("sdk", true)
        assertTrue(carried())
        leave()
        assertFalse(carried())
        handoff.requestSpotify("sdk", row.id)
        handoff.requestLibrary()
        handoff.libraryStarted()
        handoff.spotifyPlaying("sdk", row.id, null)
        assertFalse(carried())
    }
}
