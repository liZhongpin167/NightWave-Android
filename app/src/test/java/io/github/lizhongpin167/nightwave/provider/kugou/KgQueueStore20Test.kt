package io.github.lizhongpin167.nightwave.provider.kugou

import com.musicone.source.sdk.SourcePayload
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.playback.canRestoreLibrary
import io.github.lizhongpin167.nightwave.playback.queueResumePosition
import io.github.lizhongpin167.nightwave.playback.QueueRead
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KgQueueStore20Test {
    @get:Rule val dir = TemporaryFolder()
    private val owner = "account-private"
    private val item = KgItem("id", "Test", "Artist", artist = "Artist", hash = "a".repeat(32),
        duration = 172, albumId = "27", catalogId = "11", vip = true,
        artwork = "https://img.kugou.com/a.jpg?token=private-credential")
    private val a = requireNotNull(item.details(owner)).copy(previewUrl = "https://media.kugou.com/private-stream",
        payload = SourcePayload("kugou.track", 1, "private-payload"))
    private val b = requireNotNull(item.copy(title = "Another", catalogId = "22").details(owner))
    private val queue = requireNotNull(kgQueue(owner, listOf(a, b, a), 2))
    private val ids = queue.rows.map { it.id }

    @Test fun restoredOrderIsTheTimelineNotTheMetadataTable() {
        val file = dir.newFile()
        val store = KgQueueStore(file)
        assertTrue(store.save("first", queue, listOf(ids[0], ids[2], ids[1])) { true })
        val restored = requireNotNull(store.load("first", owner, 1, a.queueKey()))
        assertEquals(listOf("Test", "Test", "Another"), restored.rows.map { it.title })
        assertEquals(1, restored.start)
        assertEquals(3, restored.rows.distinctBy { it.id }.size)
        assertTrue(restored.rows.none { it.id in ids })
        val first = restored.items.getValue(restored.rows.first().id)
        assertEquals(a.track.identity, first.track.identity)
        assertEquals(a.access.badge, first.access.badge)
        assertEquals(172_000L, first.durationMs)
        assertEquals("27", first.albumId)
        assertTrue(first.coverUrl.isBlank())
        assertEquals(a.track.opaqueData["qualityIds"], first.track.opaqueData["qualityIds"])
        val text = file.readText()
        assertFalse(text.contains("private"))
        assertFalse(text.contains("https:"))
        assertFalse(ids.any { it in text })
    }

    @Test fun missingOwnerMismatchWrongReleaseBadIndexAndCorruptionNeverSubstitute() {
        val file = dir.newFile()
        val store = KgQueueStore(file)
        assertNull(store.load("first", owner, 0, a.queueKey()))
        assertTrue(store.save("first", queue, ids) { true })
        assertNull(store.load("first", "other", 0, a.queueKey()))
        assertNull(store.load("first", owner, 0, b.queueKey()))
        assertNull(store.load("first", owner, 9, a.queueKey()))
        assertNull(store.load("first", owner, 0, null))
        assertNull(store.load("replacement", owner, 0, a.queueKey()))
        file.writeText("{")
        assertNull(store.load("first", owner, 0, a.queueKey()))
    }

    @Test fun invalidatedWriterCannotReplaceOrEraseNewSelection() {
        val store = KgQueueStore(dir.newFile())
        assertTrue(store.save("fresh", queue, ids) { true })
        var calls = 0
        assertFalse(store.save("old", queue, ids.reversed()) { ++calls < 4 })
        assertFalse(store.save("old", queue, ids + "absent") { true })
        store.forget { false }
        assertNotNull(store.load("fresh", owner, 2, a.queueKey()))
        assertNull(store.load("old", owner, 2, a.queueKey()))
        store.forget { true }
        assertNull(store.load("fresh", owner, 2, a.queueKey()))
    }

    @Test fun preserveLegacyQqOnlyForTheSameSignedInAccount() {
        val qq = Track("qqmusic:song", "qqmusic:owner", path = "", title = "QQ")
        val local = Track("local-id", "local", path = "", title = "Local")
        assertTrue(canRestoreLibrary(listOf(qq), qq.id, qq.sourceId))
        assertTrue(canRestoreLibrary(listOf(local), null, null))
        assertFalse(canRestoreLibrary(listOf(qq), qq.id, null))
        assertFalse(canRestoreLibrary(listOf(qq), qq.id, "qqmusic:another"))
        assertFalse(canRestoreLibrary(listOf(local), qq.id, qq.sourceId))
        assertFalse(canRestoreLibrary(listOf(qq), ids.first(), qq.sourceId))
    }

    @Test fun savedPositionCannotSeekOutsideTheRestoredTrack() {
        assertEquals(1600L, queueResumePosition(1600L, 10_000L))
        assertEquals(0L, queueResumePosition(10_000L, 10_000L))
        assertEquals(0L, queueResumePosition(-1L, 10_000L))
        assertEquals(0L, queueResumePosition(500L, 0L))
    }

    @Test fun selectThenClearDuringRestoreStillInvalidatesAnEmptyTimeline() {
        val token = QueueRead(1, 7, "saved")
        assertTrue(token.stillCurrent(token, 0))
        assertFalse(token.stillCurrent(token, 1))
        assertFalse(token.stillCurrent(token.copy(playlist = 3), 0))
        assertFalse(token.stillCurrent(token.copy(selection = 9), 0))
        assertFalse(token.stillCurrent(token.copy(token = "new"), 0))
    }
}
