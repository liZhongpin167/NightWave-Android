package io.github.lizhongpin167.nightwave.sync

import org.junit.Assert.*
import org.junit.Test

class LikeChoices15Test {
    private val source = Recording("Star Unkind (Lanfranchi & Farina Remix)", "2Someone", "Star Unkind", 222000)
    private val short = Pick("short", source.copy(title = "Star Unkind"))
    private val exact = Pick("exact", source)
    private val task = SyncTask(1, Platform.QQ, "q", source, Platform.SPOTIFY, "s", 4, sourceId = "mid")

    @Test fun evenOneShortTitleRequiresAnExplicitChoice() {
        val preview = task.resolve(listOf(short, short))
        assertEquals(LikeResult.CHOOSE, preview.result)
        assertTrue(preview.reviewVersion)
        assertEquals(listOf(short), preview.options)
        assertNull(preview.picked)
        assertNull(preview.pendingRetry(null))
        assertNull(preview.pendingRetry(short.copy(key = "other")))
        assertNull(preview.pendingRetry(short.copy(song = source)))
        val confirmed = requireNotNull(preview.pendingRetry(short))
        assertEquals(task.origin, confirmed.origin)
        assertEquals(short, confirmed.resolve(listOf(short)).picked)
        assertEquals(LikeResult.RUNNING, confirmed.resolve(listOf(short)).result)
    }

    @Test fun changedTargetNeverInheritsConfirmationEvenIfNowExact() {
        val confirmed = requireNotNull(task.resolve(listOf(short)).pendingRetry(short))
        for (replacement in listOf(short.copy(key = "other"), short.copy(song = short.song.copy(ms = 222001)),
            short.copy(song = short.song.copy(album = "Changed")), exact)) {
            val refreshed = confirmed.resolve(listOf(replacement))
            assertEquals(LikeResult.CHOOSE, refreshed.result)
            assertNull(refreshed.picked)
            assertEquals(listOf(replacement), refreshed.options)
        }
        val gone = confirmed.resolve(emptyList())
        assertEquals(LikeResult.MISSING, gone.result)
        val retry = requireNotNull(gone.pendingRetry(null))
        assertEquals(LikeResult.CHOOSE, retry.resolve(listOf(exact)).result)
        assertEquals(short, retry.resolve(listOf(short)).picked)
    }

    @Test fun competingIdsAndMetadataConflictsDoNotChooseByRank() {
        val second = short.copy(key = "another")
        val confirmed = requireNotNull(task.resolve(listOf(short, second)).pendingRetry(second))
        assertEquals(second, confirmed.resolve(listOf(short, second)).picked)
        assertEquals(LikeResult.MISSING, confirmed.resolve(listOf(second, second.copy(song = source))).result)
        assertEquals(LikeResult.MISSING, task.resolve(listOf(short.copy(song = short.song.copy(artists = "Other")))).result)
    }

    @Test fun strictMatchesKeepPriorityAndTheirOriginalBehavior() {
        val matched = task.resolve(listOf(short, exact))
        assertEquals(exact, matched.picked)
        assertFalse(matched.reviewVersion)
        val tied = task.resolve(listOf(short, exact, exact.copy(key = "also", song = source.copy(ms = source.ms + 1800))))
        assertEquals(LikeResult.CHOOSE, tied.result)
        assertFalse(tied.reviewVersion)
        assertFalse(short in tied.options)
        val chosen = requireNotNull(tied.pendingRetry(exact))
        assertEquals(exact, chosen.resolve(listOf(exact)).picked)
        assertEquals(LikeResult.CHOOSE, chosen.resolve(listOf(short)).result)
    }

    @Test fun localLookupIdStaysOutOfTheUndoJournal() {
        val local = task.copy(source = Platform.LOCAL, sourceAccount = "local", sourceId = "local-row")
        val confirmed = requireNotNull(local.resolve(listOf(short)).pendingRetry(short))
        assertEquals("local-row", confirmed.sourceId)
        assertNull(confirmed.origin.key)
        assertNull(confirmed.origin.pick)
    }
}
