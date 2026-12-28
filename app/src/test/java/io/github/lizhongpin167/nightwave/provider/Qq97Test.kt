package io.github.lizhongpin167.nightwave.provider

import com.lladlam.melox.core.provider.qqmusic.*
import io.github.lizhongpin167.nightwave.provider.qq.*
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class Qq97Test {
    private val day = LocalDate.of(2026, 1, 1)
    private fun badge(entry: JSONObject) = benefitsOf(JSONObject().put("vipList", JSONArray().put(entry)), null, day)

    @Test fun greenRequiresEvidence() {
        val b = JSONObject().put("vipName", "豪华绿钻").put("vipType", 1)
        assertEquals(MusicMembership.UNKNOWN, badge(b).tier)
        b.put("isActive", true).put("expireDate", "2026-01-01")
        val active = badge(b)
        assertTrue(active.green)
        assertEquals(day, active.expires)
        assertEquals(MusicMembership.VIP, active.tier)
        assertEquals(MusicMembership.UNKNOWN, badge(b.put("expireDate", "2025-12-31")).tier)
    }
    @Test fun explicitFlagsSupportSnakeCase() {
        val who = JSONObject().put("is_green_vip", 1)
        val p = benefitsOf(JSONObject(), who, day)
        assertTrue(p.green)
        assertNull(p.expires)
        assertEquals(MusicMembership.SUPER_VIP, benefitsOf(JSONObject(), who.put("is_super_vip", 1), day).tier)
    }
    @Test fun genericVipDoesNotMeanGreen() {
        val p = benefitsOf(JSONObject().put("isVip", true).put("endTime", "20260101"), null, day)
        assertFalse(p.green)
        assertNull(p.expires)
        assertEquals(MusicMembership.VIP, p.tier)
    }
    @Test fun secondAndMillisecondDatesUseServiceDay() {
        val info = JSONObject().put("isActive", 1)
        val d = JSONObject().put("musicVipInfo", info)
        for (ts in listOf(1767196800L, 1767196800000L)) {
            info.put("expire_time", ts)
            assertEquals(day, benefitsOf(d, null, day).expires)
        }
        assertEquals(MusicMembership.UNKNOWN, benefitsOf(d, null, day.plusDays(1)).tier)
    }
    @Test fun noEntitlementsFromNumericBadgesOrUnrelatedItems() {
        val p = JSONObject().put("vipType", 4).put("isVip", 1).put("name", "unrelated")
        assertEquals(MusicMembership.UNKNOWN, badge(p).tier)
        val q = JSONObject().put("musicVip", JSONObject().put("isActive", false).put("isVip", true))
        assertEquals(MusicMembership.UNKNOWN, benefitsOf(q, null).tier)
    }
    @Test fun diagnosticsContainOnlyPredefinedFieldKinds() {
        val d = JSONObject().put("nickname", "fake").put("vip_private_field", "secret")
            .put("vipList", JSONArray().put(JSONObject().put("vipName", "private").put("vipType", 1234)))
        val text = benefitsOf(d, null).signals
        assertTrue(text.contains("data.viplist:list"))
        assertTrue(text.contains("viplist.viptype:num"))
        assertFalse(Regex("fake|private|secret|1234|nickname").containsMatchIn(text))
    }
    @Test fun noSmsOnMalformedInput() {
        val attempt = SmsAttempt { 0L }
        for (n in listOf("", "12", "12300000000", "+8613000000000", "1300000000x")) {
            assertFalse(attempt.start(n))
        }
        assertEquals(0, attempt.secondsLeft())
        assertFalse(isSmsCode("123"))
        assertFalse(isSmsCode("1xx5"))
    }
    @Test fun sendGateSurvivesReturningToPicker() {
        var now = 1000L
        val attempt = SmsAttempt { now }
        val n = "13000000000"
        assertTrue(attempt.start(n))
        assertFalse(attempt.canVerify(n, "000000"))
        assertFalse(attempt.start(n))
        attempt.sent(n)
        assertTrue(attempt.canVerify(n, "000000"))
        assertFalse(attempt.canVerify("13000000001", "000000"))
        attempt.clear()
        assertFalse(attempt.canVerify(n, "000000"))
        now += 59_999L
        assertEquals(1, attempt.secondsLeft())
        assertFalse(attempt.start(n))
        now++
        assertTrue(attempt.start(n))
    }
}
