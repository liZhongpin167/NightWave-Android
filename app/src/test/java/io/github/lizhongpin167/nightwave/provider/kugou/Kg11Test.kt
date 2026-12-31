package io.github.lizhongpin167.nightwave.provider.kugou

import com.musicone.source.sdk.*
import org.junit.Assert.*
import org.junit.Test

class Kg11Test {
    private val old = "http://fs.youthandroid2.kugou.com/song.mp3?key=transient"
    private val backup = "https://sharefs.kugou.com/song.mp3"
    private fun resource(url: String, alt: List<String> = emptyList()) =
        SourcePlaybackResource(PlaybackAddress(url, mapOf("Cookie" to "test", "Authorization" to "test",
            "User-Agent" to "NightWave", "X-Account" to "test"), alt, cacheIdentity = "test"),
            "STANDARD", "mp3", accountId = "account")

    @Test fun noConfirmationForKnownFileServers() {
        val actual = kgMediaAddress(resource(old), "account")
        assertEquals(old, actual.url)
        assertEquals(mapOf("User-Agent" to "NightWave", "Referer" to "https://www.kugou.com/"), actual.headers)
    }

    @Test fun preferSecureWhenBothAreOffered() {
        val actual = kgMediaAddress(resource(old, listOf(backup)), "account")
        assertEquals(backup, actual.url)
        assertFalse(actual.headers.containsKey("Cookie"))
        assertTrue(actual.alternatives.isEmpty())
    }

    @Test fun fallbackStillRejectsForeignHostsSecretsAndOtherOwners() {
        listOf(old + "&token=a", old + "&USERID=1", old.replace("kugou.com", "example.org"),
            old.replace("fs.", "auth."), old.replace(".com/", ".com:88/")).forEach { url ->
            assertThrows(KgLoadFailure::class.java) { kgMediaAddress(resource(url), "account") }
        }
        assertThrows(KgLoadFailure::class.java) { kgMediaAddress(resource(old), "other") }
    }

    @Test fun preserveWordTimesAndUtf16Ranges() {
        val input = SourceLyricLine(2000, "A 🟢 A", listOf(SourceLyricWord(2000, 100, "A"),
            SourceLyricWord(2110, 120, "🟢"), SourceLyricWord(2400, 100, "A")), "test", "reading")
        val line = kgLyrics(SourceLyrics(listOf(input))).lines.single()
        assertEquals(listOf(0, 2, 5), line.words.map { it.from })
        assertEquals(listOf(1, 4, 6), line.words.map { it.until })
        assertEquals(2110L, line.highlightedWord(2111)!!.start)
        assertNull(line.highlightedWord(2230))
        assertEquals("test", line.translation)
        assertEquals("reading", line.romanization)
    }

    @Test fun badWordsOnlyDisableWordHighlight() {
        for (word in listOf(SourceLyricWord(1, 20, "B"), SourceLyricWord(1, -1, "A"),
            SourceLyricWord(Long.MAX_VALUE, 2, "A"))) {
            val result = kgLyrics(SourceLyrics(listOf(SourceLyricLine(0, "A", listOf(word)))))
            assertTrue(result.lines.single().words.isEmpty())
            assertEquals("A", result.lines.single().text)
        }
    }

    @Test fun emptyAndUntimedResponsesStayDistinct() {
        assertEquals(KgText(emptyList(), ""), kgLyrics(null))
        assertEquals("sample", kgLyrics(SourceLyrics(emptyList(), "sample")).plain)
    }

    @Test fun lineOrderDoesNotDependOnResponseOrder() {
        val lines = listOf(SourceLyricLine(400, "B"), SourceLyricLine(-5, "x"), SourceLyricLine(100, "A"),
            SourceLyricLine(200, " "))
        assertEquals(listOf("A", "B"), kgLyrics(SourceLyrics(lines)).lines.map { it.text })
    }

    @Test fun chartDirectoryUsesRankIdAndReportedSchedule() {
        val rows = parseKgCharts("""{"status":1,"data":{"info":[
            {"id":999,"rankid":1,"rankname":"One","update_frequency":"每天"},
            {"rankid":1,"rankname":"Repeat"},
            {"rankid":2,"rankname":"Two","update_frequency":"每日更新"},
            {"rankid":3,"rankname":"Three","update_frequency":"每周四更新"},
            {"rankid":4,"rankname":"Four","update_frequency":"工作日"},
            {"rankid":0,"rankname":"Bad"}]}}""")
        assertEquals(listOf(1L, 2L, 3L, 4L), rows.map { it.id })
        assertEquals(listOf(1L, 2L), rows.filter { it.daily }.map { it.id })
    }

    @Test fun directoryRejectsMissingOrUntrustedResponses() {
        for (bad in listOf("{}", "not json", """{"status":1,"data":[]}""",
            """{"status":0,"data":[{"rankid":4,"rankname":"Four"}]}"""))
            assertThrows(KgUnavailable::class.java) { parseKgCharts(bad) }
    }

    @Test fun chartArtworkUsesTrustedHostAndSize() {
        val item = parseKgPage(KgQuery(KgKind.CHART, collection = 3), 1,
            """{"status":1,"data":{"info":[{"filename":"A - B","album_audio_id":9,
                "album_sizable_cover":"http://imge.kugou.com/{size}/test.jpg"}]}}""").rows.single()
        assertEquals("https://imge.kugou.com/500/test.jpg", item.artwork)
    }

    private val song = SourceTrackDetails(SourceTrack(TrackIdentity("com.musicone.source.kugou", "one", "abc"),
        "demo", listOf("A、B")), "demo")

    @Test fun exactReferencesWinOverNames() {
        val artist = SourceEntityRef("kugou-artist:21", "Example", "artist")
        val album = SourceEntityRef("album:11", "Release", "album")
        val row = song.copy(artists = listOf(artist, artist.copy(id = "21")), albumRef = album)
        assertEquals(KgTarget.Detail(artist), kgArtists(row))
        assertEquals(KgTarget.Detail(album), kgAlbum(row))
    }

    @Test fun collaborationWithoutIdsOffersAChoice() {
        assertEquals(listOf("A", "B"), (kgArtists(song) as KgTarget.Artists).choices.map { it.name })
        assertTrue(kgAlbum(song) is KgTarget.Find)
        assertNull(SourceEntityRef("artist:0", "", "artist").kgId())
        assertNull(SourceEntityRef("album:11/4", "", "album").kgId())
    }
}
