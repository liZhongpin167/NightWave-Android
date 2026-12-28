package io.github.lizhongpin167.nightwave.orbit

import io.github.lizhongpin167.nightwave.ui.PlaybackDevice
import io.github.lizhongpin167.nightwave.ui.Playing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaControlsTest {
    private val current = Playing(id = "track", playing = true)

    @Test fun compactButtonsReflectPlaybackAndAvailableCommands() {
        assertEquals(listOf("previous", "pause", "next"), current.localMediaButtons())
        assertEquals(listOf("play", "next"), current.copy(playing = false, canPrevious = false).localMediaButtons())
        assertEquals(listOf("previous"), current.copy(canToggle = false, canNext = false).localMediaButtons())
    }

    @Test fun connectAndStandbyDoNotPublishLocalActions() {
        assertTrue(current.copy(device = PlaybackDevice("remote", "Speaker", true)).localMediaButtons().isEmpty())
        assertTrue(current.copy(standbyLabel = "Recent").localMediaButtons().isEmpty())
        assertTrue(Playing().localMediaButtons().isEmpty())
        assertTrue(null.localMediaButtons().isEmpty())
    }
}
