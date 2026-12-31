package io.github.lizhongpin167.nightwave.sync

import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class KgHeart13Test {
    @Test fun requiresConfirmedLikeAndOnlyOneConfirmation() {
        val hearts = MutableStateFlow<Map<String, LikeResult>>(emptyMap())
        assertNull(hearts.claimKgRemoval("one"))
        for (status in LikeResult.entries) {
            hearts.value = mapOf("one" to status)
            if (status == LikeResult.ADDED || status == LikeResult.PRESENT) {
                assertEquals(status, hearts.claimKgRemoval("one"))
                assertEquals(LikeResult.RUNNING, hearts.value["one"])
                assertNull(hearts.claimKgRemoval("one"))
            } else {
                assertNull(hearts.claimKgRemoval("one"))
                assertEquals(status, hearts.value["one"])
            }
        }
    }

    @Test fun readbackControlsTheHeartAndOnlyTheSelectedSong() {
        val hearts = MutableStateFlow(mapOf("one" to LikeResult.PRESENT, "other" to LikeResult.ADDED))
        for (result in listOf(LikeResult.UNKNOWN, LikeResult.FAILED, LikeResult.MISSING, LikeResult.REMOVED)) {
            val prior = requireNotNull(hearts.claimKgRemoval("one"))
            assertTrue(hearts.finishKgRemoval("one", prior, result))
            assertEquals(result != LikeResult.REMOVED, kgIsLiked(hearts.value["one"]))
            assertEquals(LikeResult.ADDED, hearts.value["other"])
        }
        assertNull(hearts.claimKgRemoval("one"))
    }

    @Test fun staleResultCannotRecreateThePreviousAccountsLikes() {
        val hearts = MutableStateFlow(mapOf("one" to LikeResult.ADDED))
        val prior = requireNotNull(hearts.claimKgRemoval("one"))
        hearts.value = mapOf("other" to LikeResult.PRESENT)
        assertFalse(hearts.finishKgRemoval("one", prior, LikeResult.REMOVED))
        assertEquals(mapOf("other" to LikeResult.PRESENT), hearts.value)
        hearts.claimKgRemoval("other")
        assertTrue(hearts.finishKgRemoval("other", LikeResult.PRESENT, LikeResult.CHANGED))
        assertTrue(hearts.value.isEmpty())
    }
}
