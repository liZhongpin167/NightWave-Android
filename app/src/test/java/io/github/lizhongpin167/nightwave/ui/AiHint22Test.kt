package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.*
import org.junit.Test

class AiHint22Test {
    @Test fun onlyActiveForegroundLyricsWithBothSettingsAndAKeyMayStart() {
        fun allowed(active: Boolean = true, resumed: Boolean = true, display: Boolean = true,
                    optIn: Boolean = true, key: Boolean = true, found: Boolean = true,
                    translated: Boolean = false) =
            canStartAutomaticLyrics(active, resumed, display, optIn, key, found, translated)
        assertTrue(allowed())
        assertFalse(allowed(active = false))
        assertFalse(allowed(resumed = false))
        assertFalse(allowed(display = false))
        assertFalse(allowed(optIn = false))
        assertFalse(allowed(key = false))
        assertFalse(allowed(found = false))
        assertFalse(allowed(translated = true))
    }
}
