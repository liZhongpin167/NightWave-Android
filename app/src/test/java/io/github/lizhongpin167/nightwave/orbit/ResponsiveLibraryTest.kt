package io.github.lizhongpin167.nightwave.orbit

import io.github.lizhongpin167.nightwave.ui.Block
import io.github.lizhongpin167.nightwave.ui.Slot
import org.junit.Assert.*
import org.junit.Test

class ResponsiveLibraryTest {
    @Test fun libraryNeedsNoVisitToPersonalHome() {
        assertEquals(setOf(Block.ARTISTS, Block.TOP, Block.HISTORY), onlineFeeds(emptyList()))
    }

    @Test fun sharedFeedsAreRequestedOnce() {
        val slots = listOf(Slot(Block.ARTISTS), Slot(Block.YEAR), Slot(Block.HALF, enabled=false))
        assertEquals(listOf(Block.ARTISTS, Block.YEAR, Block.TOP, Block.HISTORY), onlineFeeds(slots).toList())
    }

    @Test fun feedsRespectScopesEvenWhenHomeIsHidden() {
        for (section in onlineFeeds(emptyList())) assertNull(section.feed(emptySet()))
    }
}
