package io.github.lizhongpin167.nightwave.provider.qq

import com.lladlam.melox.core.provider.qqmusic.*
import io.github.lizhongpin167.nightwave.data.Track
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class Qq105Test {
    private val day = LocalDate.of(2091, 2, 3)
    private val seconds = day.atTime(0, 12).toEpochSecond(ZoneOffset.ofHours(8))
    private fun member(vip: Any, expiry: Any, svip: Any = 0) =
        JSONObject().put("identity", JSONObject().put("vip", vip).put("overdate", expiry).put("svip", svip))

    @Test fun parseServiceDateInChinaPreservingGreen() {
        val profile = MusicBenefits(MusicMembership.VIP, green = true)
        for (stamp in listOf(seconds, seconds.toString(), seconds * 1000)) {
            val merged = mergeVip(profile, member(true, stamp))!!
            assertEquals(day, merged.expires)
            assertEquals("00:12", merged.expiryClock.toString())
            assertTrue(merged.green)
        }
        assertEquals(day, mergeVip(null, member(1, "20910203"))?.expires)
        assertNull(mergeVip(null, member(1, "20910203"))?.expiryClock)
    }
    @Test fun rawWallClockDatesAndTimeZone() {
        val member = mergeVip(null, member(1, "2091-02-03 23:59:59"))!!
        assertEquals(day, member.expires)
        assertEquals("23:59:59", member.expiryClock.toString())
        assertEquals(day, musicExpiry("2091-02-02T16:12:00Z")?.day)
        assertNull(musicExpiry("2091-02-30 10:00:00"))
        assertNull(musicExpiry("2091-02-03 25:00:00"))
        assertNull(musicExpiry("2091-02-03")?.clock)
    }
    @Test fun onlyTypedVipResponseCanProvideTheFallback() {
        val response = member(1, "").put("userinfo", JSONObject().put("expire", seconds))
        assertEquals(day, mergeVip(null, response)?.expires)
        assertNull(mergeVip(null, response.put("identity", JSONObject())))
    }
    @Test fun noGuessBasedOnLoginOrInvalidDate() {
        for (value in listOf(-1, 0, "invalid", "2001-01-01")) {
            val result = mergeVip(null, member(1, value).put("expire", seconds))!!
            assertEquals(MusicMembership.VIP, result.tier)
            assertNull(result.expires)
        }
        assertNull(mergeVip(null, member(0, seconds))?.expires)
    }
    @Test fun superVipAndMissingFields() {
        val result = mergeVip(null, member(0, seconds, 1))!!
        assertEquals(MusicMembership.SUPER_VIP, result.tier)
        assertEquals(day, result.expires)
        assertEquals(result, mergeVip(result, null))
        assertEquals(result, mergeVip(result, member(1, "2092-01-02")))
    }
    private fun station(next: (List<Long>) -> List<Int>) = QqCatalog(
        read = { _, method, args ->
            assertEquals("get_radio_track", method)
            val ids = args.getJSONArray("song_ids")
            val batch = next((0 until ids.length()).map { ids.getLong(it) })
            JSONObject().put("tracks", JSONArray().apply {
                batch.forEach { put(JSONObject().put("songInfo", JSONObject().put("id", it))) }
            })
        },
        asTrack = { val n = it.getInt("id")
            Track("key$n", "qqmusic:test", "mid$n", path = "", title = "Row $n", metadataKey = "$n|[]")
        }, asPlaylist = { null })

    @Test fun fivePerReplyPublishesFourSnapshotsThenContinues() = runBlocking {
        val seen = mutableListOf<List<Long>>()
        val catalog = station { ids ->
            assertTrue(ids.isEmpty())
            val n = seen.size * 5
            seen.add(ids)
            (n+1..n+5).toList()
        }
        val pages = mutableListOf<List<Track>>()
        assertTrue(catalog.extendRadio(emptyList()) { pages.add(it) })
        assertEquals(listOf(5, 10, 15, 20), pages.map { it.size })
        val previous = pages.last()
        assertTrue(catalog.extendRadio(previous) { pages.add(it) })
        assertEquals(40, pages.last().size)
        assertEquals(previous, pages.last().take(20))
        assertEquals(8, seen.size)
    }

    @Test fun duplicateOrEmptyBatchStops() = runBlocking {
        var calls = 0
        var rows = emptyList<Track>()
        val catalog = station { calls++; listOf(1, 1, 2) }
        assertFalse(catalog.extendRadio(rows) { rows = it })
        assertEquals(2, calls)
        assertEquals(2, rows.size)
        assertFalse(station { emptyList() }.extendRadio(rows) { fail() })
    }
    @Test fun overlappingResultsAreMergedByIdentity() = runBlocking {
        var index = 0
        val batches = listOf(listOf(1,2,3), listOf(2,3,4), emptyList())
        val delivered = mutableListOf<List<Track>>()
        val grew = station { batches[index++] }.extendRadio(emptyList()) { delivered.add(it) }
        assertFalse(grew)
        assertEquals(listOf(3,4), delivered.map { it.size })
        assertEquals(listOf("mid1","mid2","mid3","mid4"), delivered.last().map { it.remoteId })
    }
    @Test fun partialFailureDoesNotClearTheList() = runBlocking {
        var rows = emptyList<Track>()
        try {
            var first = true
            station { if (first) { first = false; listOf(1) } else throw IOException() }.extendRadio(rows) { rows = it }
            fail()
        } catch (_: IOException) { assertEquals(1, rows.size) }
        try {
            station { throw CancellationException() }.extendRadio(rows) { fail() }
            fail()
        } catch (_: CancellationException) { assertEquals(1, rows.size) }
    }
}
