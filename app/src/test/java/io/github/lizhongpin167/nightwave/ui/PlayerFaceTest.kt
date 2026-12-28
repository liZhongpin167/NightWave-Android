package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerFaceTest {
    @Test fun onlineWithoutLyricsRespectsCoverPreferenceEvenAfterStateRestore() {
        for (restored in listOf(true, false)) {
            assertEquals(PlayerFace.Hidden, playerFace(true, false, restored))
            assertEquals(PlayerFace.Cover, playerFace(false, false, restored))
        }
    }

    @Test fun hidingLocalArtworkDoesNotDisableLyrics() {
        assertEquals(PlayerFace.Hidden, playerFace(true, true, false))
        assertEquals(PlayerFace.Cover, playerFace(false, true, false))
        for (hidden in listOf(true, false)) {
            assertEquals(PlayerFace.Lyrics, playerFace(hidden, true, true))
        }
    }
}
