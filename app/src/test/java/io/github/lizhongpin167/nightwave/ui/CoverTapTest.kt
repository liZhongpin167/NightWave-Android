package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.*
import org.junit.Test

class CoverTapTest {
    @Test fun spotifyConnectWithoutExplicitLyricFlagStillCannotRouteCoverToQueue() {
        val actions = PlayerActions(source = "Spotify", remoteQueue = { fail("must not open") })
        assertTrue(actions.lyrics)
        assertEquals(CoverTap.LYRICS, actions.coverTap(true))
    }

    @Test fun spotifyCoverAlwaysOpensLyricsEvenWithConnectOrMixedQueue() {
        var remoteOpens = 0
        val spotify = PlayerActions(source = "Spotify", lyrics = true,
            devices = { fail("Cover must not open device picker") }, remoteQueue = { remoteOpens++ })
        assertEquals(CoverTap.LYRICS, spotify.coverTap(queueAvailable = true))
        assertEquals(CoverTap.LYRICS, spotify.coverTap(queueAvailable = false))
        assertEquals(0, remoteOpens)
        spotify.remoteQueue!!.invoke()
        assertEquals(1, remoteOpens)
    }

    @Test fun spotifyStandbyAndHiddenCoverRetainExplicitLyricButton() {
        val spotify = PlayerActions(source = "Spotify", lyrics = true)
        assertEquals(CoverTap.LYRICS, spotify.coverTap(queueAvailable = false))
        assertEquals(PlayerFace.Lyrics, playerFace(true, spotify.lyrics, true))
        assertEquals(PlayerFace.Hidden, playerFace(true, spotify.lyrics, false))
        assertEquals(PlayerFace.Cover, playerFace(false, spotify.lyrics, false))
    }

    @Test fun queueAndDeviceFallbackRemainAvailableWithoutLyrics() {
        val actions = PlayerActions(devices = {}, remoteQueue = {})
        assertEquals(CoverTap.QUEUE, actions.coverTap(queueAvailable = true))
        assertEquals(CoverTap.DEVICES, actions.coverTap(queueAvailable = false))
    }

    @Test fun nativePlayersKeepTheirOriginalCoverGesture() {
        val local = PlayerActions(lyrics = true)
        assertEquals(CoverTap.LYRICS, local.coverTap(queueAvailable = true))
        assertEquals(CoverTap.LYRICS, local.coverTap(queueAvailable = false))
        assertEquals(CoverTap.QUEUE, PlayerActions().coverTap(queueAvailable = true))
        assertEquals(CoverTap.CLOSE, PlayerActions().coverTap(queueAvailable = false))
    }
}
