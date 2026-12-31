package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerHeart19Test {
    private fun gate(owner: String?, loading: Boolean, hasLikes: Boolean, restoring: Boolean = false) =
        playerLikeGate("qqmusic:q", 12L, owner, restoring, loading, hasLikes)

    @Test fun restoredTrackWaitsForAccountWithoutAssumingItIsUnliked() {
        assertEquals(PlayerLikeGate.WAIT, gate(null, false, false, true))
        assertEquals(PlayerLikeGate.WAIT, gate("qqmusic:q", true, false))
        assertEquals(PlayerLikeGate.READY, gate("qqmusic:q", true, true))
        assertEquals(PlayerLikeGate.READY, gate("qqmusic:q", false, true))
    }
    @Test fun neverDirectToLocalOrAnotherAccountWhenLibraryChanges() {
        assertEquals(PlayerLikeGate.ACCOUNT, gate(null, false, true))
        assertEquals(PlayerLikeGate.ACCOUNT, gate("qqmusic:other", false, true))
        assertEquals(PlayerLikeGate.ACCOUNT, playerLikeGate("kugou:q",12L,"kugou:q",false,false,true))
        assertEquals(PlayerLikeGate.ACCOUNT, playerLikeGate("local",12L,"local",false,false,true))
    }
    @Test fun noUnsafeWriteWhenMetadataOrLikedDirectoryIsMissing() {
        assertEquals(PlayerLikeGate.DIRECTORY, gate("qqmusic:q", false, false))
        for (id in listOf(null, 0L, -1L))
            assertEquals(PlayerLikeGate.SONG, playerLikeGate("qqmusic:q",id,"qqmusic:q",false,false,true))
    }
}
