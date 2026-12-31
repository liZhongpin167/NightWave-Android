package io.github.lizhongpin167.nightwave.provider.kugou

import androidx.compose.ui.unit.dp
import com.musicone.source.kugou.kgPlaybackRequest
import com.musicone.source.sdk.*
import io.github.lizhongpin167.nightwave.ui.*
import org.junit.Assert.*
import org.junit.Test

class Kg09Test {
    private val song = requireNotNull(KgItem("item", "Example", "Artist", hash = "a".repeat(32)).details("one"))
    private val address = PlaybackAddress("https://example.kugou.com/file?test=1",
        cacheIdentity = "private", expiresAtEpochMs = 100000)
    private val stream = SourcePlaybackResource(address, "EXHIGH", "mp3", accountId = "one", bitRate = 320000)
    @Test fun explicitRequestsDoNotDowngradeSilently() {
        for (tier in kgTiers) {
            val request = kgPlaybackRequest(song, tier)
            assertFalse(request.automatic)
            assertEquals(tier, request.qualityId)
            assertNotNull(kgBadge(tier))
        }
        assertTrue(kgPlaybackRequest(song).automatic)
        assertTrue(runCatching { kgPlaybackRequest(song, "DOLBY") }.isFailure)
    }
    @Test fun reportUsesResponseRatherThanButton() {
        assertEquals("HQ", kgBadge(kgTicket(song, stream, address).report.tier))
        assertEquals("Hi-Res", kgBadge(kgTicket(song, stream.copy(qualityId = "HI_RES"), address).report.tier))
        assertNull(kgBadge("OTHER"))
    }
    @Test fun fullPartialUnknownLength() {
        assertEquals(KgHit.FULL, kgHit(100, 100))
        assertEquals(KgHit.PARTIAL, kgHit(100, 45))
        assertEquals(KgHit.PARTIAL, kgHit(-1, 45))
        assertEquals(KgHit.NONE, kgHit(100, 0))
    }
    @Test fun noTrialPendingOrUnownedCache() {
        for (item in listOf(stream.copy(trial = true), stream.copy(verificationPending = true),
            stream.copy(accountId = "wrong"), stream.copy(accountId = null)))
            assertNull(kgTicket(song, item, address).key)
        assertNull(kgTicket(song, stream, address.copy(expiresAtEpochMs = null)).key)
    }
    @Test fun expiryMarginRequiresRenewal() {
        val ticket = kgTicket(song, stream, address)
        assertTrue(ticket.reusable(94000))
        assertFalse(ticket.reusable(95000))
        assertFalse(ticket.reusable(100001))
    }
    @Test fun stableAcrossQueuesAndAddressRefresh() {
        val first = kgQueue("one", listOf(song), 0)!!
        val next = kgQueue("one", listOf(song), 0)!!
        assertNotEquals(first.rows.single().id, next.rows.single().id)
        val key = kgTicket(first.items.values.single(), stream, address).key!!
        assertTrue(key.matches(Regex("kg9:[a-f0-9]{64}")))
        assertEquals(key, kgTicket(next.items.values.single(), stream, address.copy(url = "new")).key)
    }
    @Test fun separateOwnerVersionAndFormat() {
        val other = song.copy(track = song.track.copy(identity = song.track.identity.copy(accountId = "two")))
        val keys = listOf(kgTicket(song, stream, address),
            kgTicket(other, stream.copy(accountId = "two"), address),
            kgTicket(song, stream.copy(qualityId = "LOSSLESS"), address),
            kgTicket(song, stream.copy(actualFormat = "flac"), address),
            kgTicket(song.copy(track = song.track.copy(opaqueData = mapOf("mediaId" to "21"))), stream, address))
        assertEquals(5, keys.mapNotNull { it.key }.distinct().size)
    }
    @Test fun bidirectionalTravelOnlyForTappedShelf() {
        val item = SourceCollection(song.track.identity, "123", "Example")
        val visit = KgVisit("kg:list:4", "kg:mine", item, "key")
        assertTrue(visit.covers("kg:list:4", "kg:mine"))
        assertTrue(visit.covers("kg:mine", "kg:list:4"))
        assertFalse(visit.covers("", "kg:list:4"))
        assertFalse(visit.covers("kg:mine", "kg:list:5"))
    }
    @Test fun portraitPhoneAndNarrowSplit() {
        assertEquals(2, kgColumns(328f, 1f))
        assertEquals(1, kgColumns(280f, 1.35f))
        assertFalse(splitDetail(328f, 1f))
        assertTrue(galleryWidth(328f, 8, false) in 270f..300f)
        assertEquals(1, homeTrackColumns(328.dp, 1f))
    }
    @Test fun tabletAfterSideRail() {
        assertEquals(4, kgColumns(864f, 1f))
        assertEquals(2, kgColumns(864f, 1.35f))
        assertTrue(splitDetail(768f, 1.35f))
        assertEquals(2, homeTrackColumns(864.dp, 1f))
        assertEquals(3, homeTrackColumns(1050.dp, 1f))
        assertEquals(224f, galleryWidth(864f, 9, true), .01f)
        assertEquals(264f, galleryWidth(864f, 9, false), .01f)
    }
}
