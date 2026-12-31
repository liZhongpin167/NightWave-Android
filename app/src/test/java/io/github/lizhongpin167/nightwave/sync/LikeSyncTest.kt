package io.github.lizhongpin167.nightwave.sync

import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.runBlocking

class LikeSyncTest {
    private val source = Recording("Paper boat", "North、South", "Map", 202000)
    private val song = Pick("id", source)

    @Test fun sameRecording() {
        val guest = Pick("guest", source.copy(title = "Paper Boat (feat. south)", artists = "Ｎorth", ms = 204000))
        assertEquals(guest, selectRecording(source, listOf(guest)).automatic)
        assertEquals(song, selectRecording(source, listOf(song, song)).automatic)
    }
    @Test fun versionsDoNotMix() {
        for (name in listOf("Paper Boat (Live)", "Paper Boat - Remix", "Paper Boat (伴奏)"))
            assertTrue(selectRecording(source, listOf(Pick(name, source.copy(title = name)))).choices.isEmpty())
        assertNull(selectRecording(source, listOf(Pick("demo", source.copy(album = "Demo")))).automatic)
    }
    @Test fun ambiguousRequiresUser() {
        val candidates = listOf(song, song.copy(key = "id2"))
        assertNull(selectRecording(source, candidates).automatic)
        assertEquals(2, selectRecording(source, candidates).choices.size)
        val different = Pick("other", source.copy(album = "Bonus"))
        assertEquals(song, selectRecording(source, listOf(different, song)).automatic)
    }
    @Test fun wrongArtistNeverSaved() {
        assertTrue(selectRecording(source, listOf(Pick("x", source.copy(artists = "Other")))).choices.isEmpty())
        assertNull(selectRecording(source, listOf(Pick("x", source.copy(artists = "North")))).automatic)
    }
    @Test fun durationLimits() {
        for (time in listOf(0L, 204001L, 194000L)) {
            val result = selectRecording(source, listOf(Pick("x", source.copy(ms = time))))
            assertNull(result.automatic)
            assertEquals(1, result.choices.size)
        }
        assertTrue(selectRecording(source, listOf(Pick("x", source.copy(ms = 190000)))).choices.isEmpty())
    }
    @Test fun noLoop() {
        val all = Platform.entries.toSet()
        assertEquals(setOf(Platform.SPOTIFY, Platform.QQ), targetsFor(Platform.KUGOU, all, all))
        assertEquals(setOf(Platform.KUGOU), targetsFor(Platform.QQ, all, all - Platform.SPOTIFY))
        assertTrue(targetsFor(Platform.LOCAL, emptySet(), all).isEmpty())
        assertEquals(all - Platform.LOCAL, targetsFor(Platform.LOCAL, all, all))
    }
    @Test fun neverRepeatExisting() = runBlocking {
        assertEquals(LikeResult.PRESENT, addOnce({true}, {true}, {fail("unexpected write")}))
    }
    @Test fun timeoutConfirmsWithoutResubmit() = runBlocking {
        var writes = 0
        val result = addOnce({true}, {writes > 0}, {writes++; throw java.io.IOException()})
        assertEquals(LikeResult.ADDED, result)
        assertEquals(1, writes)
    }
    @Test fun staleOwner() = runBlocking {
        var ok = true
        val result = addOnce({ok}, {ok = false; false}, {fail("stale session")})
        assertEquals(LikeResult.CHANGED, result)
    }
    @Test fun disabledBeforeRead() = runBlocking {
        assertEquals(LikeResult.CHANGED, addOnce({false}, {error("unexpected read")}, {error("unexpected write")}))
    }
    @Test fun negativeReceiptIsNotSuccess() = runBlocking {
        assertEquals(LikeResult.UNKNOWN, addOnce({true}, {false}, {}))
    }
}
