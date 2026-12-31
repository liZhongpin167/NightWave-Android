package io.github.lizhongpin167.nightwave.playback

import com.musicone.source.sdk.SourceArtwork
import io.github.lizhongpin167.nightwave.data.trackId
import io.github.lizhongpin167.nightwave.provider.kugou.KgItem
import io.github.lizhongpin167.nightwave.provider.kugou.details
import io.github.lizhongpin167.nightwave.provider.kugou.kgQueue
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

class KgListeningTest {
    @get:Rule val folder = TemporaryFolder()
    private val account = "private-user"
    private val zone = ZoneId.of("Asia/Shanghai")
    private val date = LocalDate.of(2026, 12, 31)
    private val now = date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    private val row = KgItem("cat", "Song", "Artist", artist = "Artist", hash = "a".repeat(32),
        albumId = "371", artwork = "//imge.kugou.com/{size}/art.jpg")
    private val sample = requireNotNull(row.details(account))
    private val engine = Any()

    private fun track(owner: String = account, item: KgItem = row): ListeningTrack {
        val song = requireNotNull(item.details(owner))
        val queued = requireNotNull(kgQueue(owner, listOf(song), 0)).rows.single()
        return requireNotNull(kgListeningTrack(queued.sourceId, queued.id, queued.title, queued.artist, song, owner))
    }

    @Test fun repeatedQueuesDeduplicateOnlyWithinTheSameAccountAndTrack() {
        val a = track()
        val replay = track(item = row.copy(hash = "A".repeat(32)))
        val other = track("second-account")
        val different = track(item = row.copy(hash = "b".repeat(32)))
        assertNotEquals(a.legacyKey, replay.legacyKey)
        assertEquals(a.entry().key, replay.entry().key)
        assertNotEquals(a.entry().key, other.entry().key)
        assertNotEquals(a.entry().key, different.entry().key)
        val ledger = ListeningLedger(ListeningDay(date))
        ledger.accept(0, now, zone, engine, a)
        ledger.accept(1000, now + 1000, zone, engine, replay)
        ledger.accept(2500, now + 2500, zone, engine)
        assertEquals("kugou", ledger.day.songs.single().sourceId)
        assertEquals(2500L, ledger.day.totalMs)
    }

    @Test fun providerArtIsPreferredAndHintsAreBoundToTheAccountAndSong() {
        val song = sample.copy(artwork = SourceArtwork(url = "http://imgessl.kugou.com/{size}/preferred.jpg"))
        val entry = requireNotNull(kgListeningTrack("kugou:q", "kugou:q:0", "Song", "Artist", song, account)).entry()
        val art = requireNotNull(entry.kugouArt)
        assertEquals("https://imgessl.kugou.com/500/preferred.jpg", art.image)
        assertEquals("371", art.album)
        assertTrue(art.belongsTo(entry.key, account))
        assertFalse(art.belongsTo("other-key", account))
        assertFalse(art.belongsTo(entry.key, "other-owner"))
        assertFalse(art.belongsTo(entry.key, null))
        assertEquals("https://imge.kugou.com/500/art.jpg", track().kugouArt?.image)
        val empty = track(item = row.copy(artwork = "https://imge.kugou.com.evil.invalid/bad.jpg"))
        assertEquals("", empty.kugouArt?.image)
        assertEquals("371", empty.kugouArt?.album)
    }

    @Test fun incompleteReplayKeepsSameAccountArtButNotAnotherAlbum() {
        val original = track()
        val replay = track(item = row.copy(artwork = "", albumId = ""))
        val ledger = ListeningLedger(ListeningDay(date))
        ledger.accept(0, now, zone, engine, original)
        ledger.accept(1000, now + 1000, zone, engine, replay)
        ledger.accept(2000, now + 2000, zone, engine)
        assertEquals(original.kugouArt, ledger.day.songs.single().kugouArt)
        val otherAlbum = requireNotNull(replay.kugouArt).copy(album = "23")
        assertEquals("", otherAlbum.withFallback(original.kugouArt).image)
        val otherOwner = otherAlbum.copy(scope = "b".repeat(64), album = "")
        assertEquals("", otherOwner.withFallback(original.kugouArt).image)
    }

    @Test fun stalePlaybackSignalsCannotAttachAnAccountOrPicture() {
        assertNull(kgListeningTrack("kugou:q", "kugou:q:1", "Song", "Artist", sample, "other"))
        assertNull(kgListeningTrack("kugou:q", "kugou:q:1", "Song", "Artist", sample, null))
        assertNull(kgListeningTrack("kugou:q", "kugou:expired:1", "Song", "Artist", sample, account))
        assertNull(kgListeningTrack("qqmusic:q", "qqmusic:q:1", "Song", "Artist", sample, account))
    }

    @Test fun dayFileNeverStoresAccountQueueAddressOrRawMediaIdentity() {
        val file = File(folder.root, "today.json")
        val store = ListeningDayFile(file)
        val saved = track().entry().copy(listenedMs = 1500L, lastPlayedAtMs = now)
        store.write(ListeningDay(date, listOf(saved)))
        val json = file.readText()
        for (raw in listOf(account, "a".repeat(32), "kugou:", "art.jpg", "https", "imge.kugou.com"))
            assertFalse(json.contains(raw))
        val restored = store.read(date).songs.single()
        assertEquals(saved.key, restored.key)
        assertEquals("kugou", restored.sourceId)
        assertEquals(1500L, restored.listenedMs)
        assertEquals("371", restored.kugouArt?.album)
        assertEquals("", restored.kugouArt?.image)
        assertTrue(requireNotNull(restored.kugouArt).belongsTo(restored.key, account))
        assertFalse(requireNotNull(restored.kugouArt).belongsTo(restored.key, "other"))
    }

    @Test fun missingOrUnsafeOptionalHintsDoNotInvalidateTheWholeDay() {
        val file = File(folder.root, "today.json")
        val store = ListeningDayFile(file)
        val first = track().entry().copy(listenedMs = 1500L, lastPlayedAtMs = now)
        val second = ListeningTrack("qqmusic:one", "id", "Song", "Artist").entry()
            .copy(listenedMs = 2000L, lastPlayedAtMs = now - 3000L)
        store.write(ListeningDay(date, listOf(first, second)))
        val json = JSONObject(file.readText())
        val row = json.getJSONArray("songs").getJSONObject(0)
        for (bad in listOf("https://example.org/audio", "-1", "0", "0007", "private-account")) {
            row.put("kgAlbum", bad)
            file.writeText(json.toString())
            val read = store.read(date)
            assertEquals(3500L, read.totalMs)
            assertNull(read.songs.first().kugouArt)
            assertEquals(second, read.songs.last())
        }
        row.remove("kgAlbum")
        row.remove("kgScope")
        file.writeText(json.toString())
        assertEquals("kugou", store.read(date).songs.first().sourceId)
        assertNull(store.read(date).songs.first().kugouArt)
    }

    @Test fun legacyServerRowsRequireExactQueueIdentityNotTitle() {
        val active = track()
        val legacy = ListeningSong(requireNotNull(active.legacyKey), "server", "Song", "Artist", 1250L, now - 1)
        val server = legacy.copy(key = trackId("real-server", "id"))
        val current = active.entry().copy(listenedMs = 500L, lastPlayedAtMs = now - 3000L)
        val ledger = ListeningLedger(ListeningDay(date, listOf(legacy, server, current)))
        ledger.accept(0, now, zone, engine, active)
        ledger.accept(250L, now + 250L, zone, engine)
        assertEquals(listOf("kugou", "server"), ledger.day.songs.map { it.sourceId })
        assertEquals(2000L, ledger.day.songs.first().listenedMs)
        assertEquals(server, ledger.day.songs.last())
        assertEquals(3250L, ledger.day.totalMs)
    }
}
