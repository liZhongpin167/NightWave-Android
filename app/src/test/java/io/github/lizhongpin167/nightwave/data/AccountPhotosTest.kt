package io.github.lizhongpin167.nightwave.data

import org.junit.Assert.*
import org.junit.Test

class AccountPhotosTest {
    @Test fun sameProviderAndAccountRestoreTheSamePortraitOnly() {
        val ids = listOf("spotify:123", "qqmusic:123", "qqmusic:456")
        val keys = ids.map { requireNotNull(portraitKey(it)) }
        assertEquals(ids.size, keys.toSet().size)
        assertEquals(keys.first(), portraitKey(ids.first()))
        assertTrue(keys.all { it.matches(Regex("[a-f0-9]{64}")) })
    }
    @Test fun guestsAndArbitraryPathsHaveNoDiskSlot() {
        listOf("", "qqmusic:guest", "spotify:", "spotify:null", "qqmusic:../", "local:name").forEach {
            assertNull(portraitKey(it))
        }
    }
}
