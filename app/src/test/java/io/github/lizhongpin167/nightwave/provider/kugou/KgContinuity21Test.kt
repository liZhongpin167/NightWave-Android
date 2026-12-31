package io.github.lizhongpin167.nightwave.provider.kugou

import com.musicone.source.kugou.Kg21Gate
import com.musicone.source.kugou.Kg20Session
import com.musicone.source.sdk.SourceOperationException
import com.musicone.source.sdk.SourceLibrarySection.FAVORITE_TRACKS
import org.junit.Assert.*
import org.junit.Test

class KgContinuity21Test {
    @Test fun firstRefusalStopsAllTenRequestsUntilManualCheck() {
        val gate = Kg21Gate()
        val old = gate.enter()
        assertTrue(gate.refuse(old))
        repeat(10) {
            val failure = runCatching { gate.enter() }.exceptionOrNull()
            assertEquals(Kg20Session.PENDING, (failure as SourceOperationException).code)
            assertFalse(gate.refuse(old))
        }
        gate.confirmed()
        val fresh = gate.enter()
        assertNotEquals(old, fresh)
        assertFalse(gate.refuse(old))
        assertFalse(gate.paused())
    }

    @Test fun differentSourcesCannotBlockEachOther() {
        val a = Kg21Gate()
        val b = Kg21Gate()
        a.refuse(a.enter())
        assertTrue(a.paused())
        assertFalse(b.paused())
    }

    @Test fun oneDirectoryRefreshFor1103Notifications() {
        val model = KgDisplayWindow()
        val changes = KgShelfChanges()
        model.begin("a")
        repeat(1103) {
            changes.offer(listOf(FAVORITE_TRACKS))
            assertNull(changes.take(model.busy("a")))
        }
        model.end("b")
        assertTrue(model.busy("a"))
        model.end("a")
        assertEquals(setOf(FAVORITE_TRACKS), changes.take(model.busy("a")))
        assertNull(changes.take(false))
    }

    @Test fun receiptsDoNotDuplicateOrLeakAcrossAccounts() {
        val model = KgDisplayWindow()
        val song = requireNotNull(KgItem("id", "title", "artist", hash = "a".repeat(32)).details("owner"))
        model.remember("other", song, true)
        assertTrue(model.rows.value.isEmpty())
        repeat(3) { model.remember("owner", song, true) }
        assertEquals(listOf(song), model.forOwner("owner"))
        assertTrue(model.forOwner("other").isEmpty())
        model.remember("owner", song, false)
        assertTrue(model.rows.value.isEmpty())
        model.remember("owner", song, true)
        model.forget()
        assertTrue(model.rows.value.isEmpty())
    }

    @Test fun savedPageKeepsRowsEvenIfNewLikesOverlap() {
        fun item(key: String) = requireNotNull(KgItem(key, "title", "artist", hash = key.repeat(32)).details("owner"))
        val a = item("a")
        val b = item("b")
        val c = item("c")
        assertEquals(listOf(c,b,a), kgRecent("owner", listOf(c,b), listOf(b,a)))
        assertTrue(kgRecent("other", listOf(c), listOf(b,a)).isEmpty())
    }
}
