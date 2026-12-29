package io.github.lizhongpin167.nightwave.playback

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

class TodayListeningTest {
    @get:Rule val folder = TemporaryFolder()
    private val zone = ZoneId.of("Asia/Shanghai")
    private val date = LocalDate.of(2026, 12, 25)
    private val noon = date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    private val player = Any()
    private val song = ListeningTrack("local", "42", "夜航", "演唱者")
    private val clock = ListeningLedger(ListeningDay(date))

    private fun sample(ms: Long, owner: Any? = null, track: ListeningTrack? = null) =
        clock.accept(ms, noon + ms, zone, owner, track)

    @Test fun onlyPlayingIntervalsCountThroughDuplicateSignalsSeeksAndBuffering() {
        sample(0, player) // restored queue, not playing
        sample(1_000, player, song)
        assertEquals(0, clock.day.songCount)
        sample(2_000, player, song)
        sample(2_000, player, song) // seek at the same instant
        sample(3_000, player) // buffering
        sample(8_000, player)
        sample(10_000, player, song)
        sample(11_500)
        sample(12_000, player)
        sample(25_000)
        assertEquals(4_000L, clock.day.totalMs)
        assertEquals(noon + 12_000, clock.day.songs.single().lastPlayedAtMs)
        assertFalse(clock.playing)
    }

    @Test fun switchUsesSourceAndIdAndIgnoresTheOldPlayersLateStop() {
        val other = Any()
        val remote = song.copy(sourceId = "spotify")
        sample(0, player, song)
        sample(1_000, other, remote)
        sample(2_000, player)
        sample(4_000, player, song.copy(title = "夜航（完整版）"))
        sample(5_000, player)
        assertEquals(2, clock.day.songCount)
        assertEquals(5_000L, clock.day.totalMs)
        assertEquals(listOf("local", "spotify"), clock.day.songs.map { it.sourceId })
        assertEquals(listOf(2_000L, 3_000L), clock.day.songs.map { it.listenedMs })
        assertEquals("夜航（完整版）", clock.day.songs.first().title)
        assertNotEquals(clock.day.songs[0].key, clock.day.songs[1].key)
    }

    @Test fun wallClockChangesCannotAddOrSubtractListeningTime() {
        sample(500, player, song)
        clock.accept(1_500, noon + 3_600_000, zone)
        clock.accept(2_000, noon - 3_600_000, zone, player)
        assertEquals(1_500L, clock.day.totalMs)
        assertEquals(noon - 3_600_000, clock.day.songs.single().lastPlayedAtMs)
    }

    @Test fun crossingLocalMidnightKeepsOnlyTheNewDayPortionEvenAcrossDst() {
        val ny = ZoneId.of("America/New_York")
        val spring = LocalDate.of(2025, 3, 9)
        val midnight = spring.atStartOfDay(ny).toInstant().toEpochMilli()
        val fourAm = spring.atTime(4, 0).atZone(ny).toInstant().toEpochMilli()
        val log = ListeningLedger(ListeningDay(spring.minusDays(1)))
        log.accept(0, midnight - 2_000, ny, player, song)
        log.accept(1_000, midnight - 1_000, ny, player, song.copy(id = "43"))
        log.accept(fourAm - midnight + 2_000, fourAm, ny)
        assertEquals(spring, log.day.date)
        assertEquals(3 * 3_600_000L, log.day.totalMs)
        assertEquals(1, log.day.songCount)
        assertTrue(log.playing)
    }

    @Test fun idleMidnightClearsTheDayAndDoesNotCountInstantSkips() {
        sample(0, player, song)
        sample(0, player, song.copy(id = "43"))
        sample(100, player)
        assertEquals(1, clock.day.songCount)
        sample(12 * 3_600_000L)
        assertEquals(ListeningDay(date.plusDays(1)), clock.day)
    }

    @Test fun pauseExactlyAtMidnightDoesNotReopenYesterdayOnResume() {
        val midnight = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val qq = song.copy(sourceId = "qqmusic:account")
        clock.accept(0, midnight - 2_000, zone, player, qq)
        clock.accept(1_000, midnight - 1_000, zone)
        assertEquals(1_000L, clock.day.totalMs)
        assertTrue(clock.accept(2_000, midnight, zone, player))
        assertEquals(ListeningDay(date.plusDays(1)), clock.day)
        clock.accept(8_000, midnight + 6_000, zone, player, qq)
        clock.accept(8_500, midnight + 6_500, zone, player)
        assertEquals(500L, clock.day.songs.single().listenedMs)
    }

    @Test fun restartRestoresTotalsButNeverReopensAnIntervalOrRetainsYesterday() {
        val file = File(folder.root, "today.json")
        val store = ListeningDayFile(file)
        sample(0, player, song)
        sample(12_000)
        store.write(clock.day)
        sample(15_000)
        store.write(clock.day)
        val restarted = ListeningLedger(store.read(date))
        restarted.accept(0, noon + 3_600_000, zone)
        assertEquals(clock.day, restarted.day)
        assertFalse(restarted.playing)
        restarted.accept(500, noon + 3_600_500, zone, player, song)
        restarted.accept(1_500, noon + 3_601_500, zone, player)
        assertEquals(16_000L, restarted.day.songs.single().listenedMs)
        assertEquals(ListeningDay(date.plusDays(1)), store.read(date.plusDays(1)))
        assertFalse(file.exists())
    }

    @Test fun spotifyArtworkIsSessionScopedAndNeverWrittenToTheDayFile() {
        val art = SpotifyListeningArt("spotify:private-owner", "https://private-art")
        val first = song.copy(sourceId = art.owner, spotifyArt = art)
        sample(0, player, first)
        sample(500, player, first.copy(sourceId = "spotify:next-owner", spotifyArt = null))
        sample(1000, player)
        assertEquals(2, clock.day.songCount)
        assertEquals(art, clock.day.songs.last().spotifyArt)
        assertNull(clock.day.songs.first().spotifyArt)
        val file = File(folder.root, "today.json")
        val store = ListeningDayFile(file)
        store.write(clock.day)
        assertFalse(file.readText().contains("private-owner"))
        assertFalse(file.readText().contains("private-art"))
        assertTrue(store.read(date).songs.all { it.spotifyArt == null })
    }

    @Test fun privateIdentifiersUrlsAndCredentialsStayOutOfTheFile() {
        val file = File(folder.root, "today.json")
        val store = ListeningDayFile(file)
        sample(0, player, ListeningTrack("https://host", "private-raw-id", "https://host/song", "access_token=secret"))
        sample(500, player)
        store.write(clock.day)
        val saved = file.readText()
        listOf("host", "private-raw-id", "https", "secret").forEach { assertFalse(saved.contains(it)) }
        assertEquals(clock.day, store.read(date))
    }

    @Test fun sourceLabelsHideAccountAndServerIdsWithoutMergingDifferentSources() {
        val file = File(folder.root, "today.json")
        val store = ListeningDayFile(file)
        sample(0, player, song.copy(sourceId = "qqmusic:account-one"))
        sample(500, player, song.copy(sourceId = "qqmusic:account-two"))
        sample(1_000, player, song.copy(sourceId = "private-server-uuid"))
        sample(1_500, player)
        store.write(clock.day)
        val saved = file.readText()
        assertFalse(saved.contains("account-"))
        assertFalse(saved.contains("private-server-uuid"))
        val restored = store.read(date).songs
        assertEquals(listOf("server", "qqmusic", "qqmusic"), restored.map { it.sourceId })
        assertEquals(3, restored.map { it.key }.distinct().size)
    }

    @Test fun partialOrMalformedWritesAreNotCounted() {
        val file = File(folder.root, "today.json").apply { writeText("{") }
        val pending = File(folder.root, "today.json.tmp").apply { writeText("incomplete") }
        assertEquals(ListeningDay(date), ListeningDayFile(file).read(date))
        assertFalse(file.exists())
        assertFalse(pending.exists())
    }

    @Test fun invalidDurationsDuplicateSongsAndRawKeysAreNotRestored() {
        val file = File(folder.root, "today.json")
        val store = ListeningDayFile(file)
        val good = song.entry().copy(listenedMs = 500L, lastPlayedAtMs = noon)
        for (rows in listOf(listOf(good.copy(listenedMs = -1L)), listOf(good, good),
            listOf(good.copy(listenedMs = Long.MAX_VALUE)), listOf(good.copy(key = "private-id")))) {
            store.write(ListeningDay(date, rows))
            assertEquals(ListeningDay(date), store.read(date))
            assertFalse(file.exists())
        }
    }

    @Test fun filePathsAndSensitiveLabelsAreFilteredOnEntryAndRestore() {
        val unsafe = song.copy(title = "/storage/emulated/0/Music/private.flac", artist = "C:\\Music\\private")
        val clean = unsafe.entry()
        assertEquals("未命名歌曲", clean.title)
        assertEquals("未知歌手", clean.artist)
        val store = ListeningDayFile(File(folder.root, "today.json"))
        val saved = clean.copy(listenedMs = 500L, lastPlayedAtMs = noon)
        store.write(ListeningDay(date, listOf(saved.copy(title = "https://private", artist = "cookie=private"))))
        assertEquals(saved, store.read(date).songs.single())
    }
}
