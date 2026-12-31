package io.github.lizhongpin167.nightwave.sync

import com.musicone.source.sdk.SourcePage
import io.github.lizhongpin167.nightwave.provider.kugou.KgItem
import io.github.lizhongpin167.nightwave.provider.kugou.details
import io.github.lizhongpin167.nightwave.provider.qq.QqSongKey
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class MigrationInventory15Test {
    @Test fun warmBatchUsesOneScanForSixteenAddsAndNeverReplaysOldReceipts() = runBlocking {
        val batch = MigrationInventory(now = { 1L })
        var reads = 0
        var writes = 0
        suspend fun add(i: Int) = batch.add("list", writes, setOf("n:$i"), { true },
            read = { reads++; emptySet() }, live = { error("unexpected fallback") }, write = { writes++ })
        repeat(16) { assertEquals(LikeResult.ADDED, add(it)) }
        assertEquals(1, reads)
        assertEquals(LikeResult.ADDED, add(16))
        assertEquals(2, reads)
        assertEquals(LikeResult.PRESENT, add(0))
        assertEquals(17, writes)
    }

    @Test fun accountDirectoryCountRevisionAndAgeGuardNegativeMembership() = runBlocking {
        var revision = 1L
        var time = 0L
        var reads = 0
        val batch = MigrationInventory({ revision }, { time })
        suspend fun lookup(dir: String, count: Int) = batch.add(dir, count,
            QqSongKey("other-mid", 52, "local").membershipIds(), { true },
            read = { reads++; setOf("n:52") }, live = { error("unexpected") }, write = { error("duplicate") })
        assertEquals(LikeResult.PRESENT, lookup("one", 1))
        assertEquals(LikeResult.PRESENT, lookup("one", 1))
        assertEquals(1, reads)
        time = 30000L
        lookup("one", 1)
        revision++
        lookup("one", 1)
        lookup("one", 2)
        assertEquals(4, reads)
        assertEquals(LikeResult.CHANGED, lookup("two", 2))
    }

    @Test fun incompleteResultsUseLiveCheckAndLostAcknowledgementNeverRetries() = runBlocking {
        val batch = MigrationInventory()
        var writes = 0
        var checked = 0
        suspend fun attempt(id: String, already: Boolean) = batch.add("kg", 3, setOf(id), { true },
            read = { null }, live = { checked++; already }, write = { writes++; throw IOException() })
        assertEquals(LikeResult.PRESENT, attempt("a", true))
        assertEquals(LikeResult.UNKNOWN, attempt("b", false))
        assertEquals(1, writes)
        assertEquals(3, checked)
    }

    @Test fun aDifferentNumericWriteKeyInvalidatesEvenAnIdenticalDisplayPick() = runBlocking {
        var key = "52:0"
        val src = Pick("one", Recording("Title", "A", "B", 130000))
        var finalized = false
        var outcome: MigrationStatus? = null
        val session = MigrationSession({ true }, { listOf(src) }, { emptyList() }, { _, _ ->
            listOf(MatchRow(src.copy(key = "mid"), key) { error("wrong ID") })
        }, Mutex(), 0, finish = { finalized = true })
        val plan = session.preview()
        assertEquals(1, plan.ready)
        key = "261:0"
        session.commitConfirmed(plan) { _, row -> outcome = row.status }
        assertEquals(MigrationStatus.CHANGED, outcome)
        assertTrue(finalized)
    }

    @Test fun kugouIdentityAndRawPageChecks() = runBlocking {
        val hash = "A".repeat(32)
        val other = "B".repeat(32)
        val item = requireNotNull(KgItem("id", "Song", "Artist", hash = hash).details("kg"))
        assertEquals(hash.lowercase(), item.kgWriteIdentity()!!.standard)
        val changed = item.copy(track = item.track.copy(opaqueData = mapOf(
            "qualityIds" to """{"STANDARD":"$other"}""")))
        assertNull(changed.kgWriteIdentity())
        val page = SourcePage(listOf(item), null)
        assertEquals(setOf(hash.lowercase()), kgInventory("kg", 1, { true }) { page })
        assertNull(kgInventory("kg", 2, { true }) { page })
        assertTrue(runCatching { kgInventory("not-kg", 1, { true }) { page } }.exceptionOrNull() is MigrationChanged)
    }
}
