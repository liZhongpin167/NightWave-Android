package io.github.lizhongpin167.nightwave.provider

import com.lladlam.melox.core.provider.qqmusic.*
import io.github.lizhongpin167.nightwave.provider.qq.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class Qq100Test {
    private fun failure(value: Any, outer: Boolean = false, detail: String = "private-data"): PhoneFailure {
        val rejected = JSONObject().put("code", value).put("errTip", detail)
        val response = if (outer) rejected else JSONObject().put("code", 0)
            .put("music.login.LoginServer", rejected)
        return assertThrows(PhoneFailure::class.java) {
            parseQQMusicPhoneAuthResponse(response, requireSession = true)
        }
    }

    @Test fun largeLoginStatusSurvivesToUi() {
        val failure = failure(1200042)
        assertEquals(1200042, failure.status)
        assertEquals(1200042, smsIssue(failure).status)
        assertEquals(PhoneCodeField.LOGIN_SERVER, smsIssue(failure).field)
    }

    @Test fun negativeOuterStatusSurvivesToUi() {
        val failure = failure("-1200042", outer = true)
        assertEquals(-1200042, failure.status)
        assertEquals(-1200042, smsIssue(failure).status)
        assertEquals(PhoneCodeField.RESPONSE, smsIssue(failure).field)
    }

    @Test fun typedStatusKeepsSignAndFullIntegerRange() {
        for (status in listOf(Int.MIN_VALUE, -100000, 99999, 100000, 123456789, Int.MAX_VALUE)) {
            assertEquals(status, smsIssue(failure(status)).status)
        }
    }

    @Test fun noNumberFromUntrustedTextOrEchoedSms() {
        assertNull(smsIssue(PhoneFailure(PhoneFault.SERVICE, 123456, "private")).status)
        assertNull(smsIssue(failure(123456), "123456").status)
        assertNull(smsIssue(failure(1234), "001234").status)
        assertNull(smsIssue(failure(-1234), "001234").status)
        assertEquals(123456, smsIssue(failure(123456), "654321").status)
        val bad = smsIssue(failure("invalid status 765432"))
        assertEquals(SmsProblem.FORMAT, bad.problem)
        assertNull(bad.status)
    }

    @Test fun privateTextIsNeverRelayedToUi() {
        val issue = smsIssue(failure(800100, detail = "验证码错误: secret 654321"))
        assertNull(issue.hint)
        assertFalse(issue.toString().contains("secret"))
        assertFalse(issue.toString().contains("654321"))
        assertEquals(800100, issue.status)
    }

    @Test fun onlyExplicitServiceErrorsReceiveSpecificAdvice() {
        assertEquals(SmsHint.EXPIRED, smsIssue(failure(71, detail = "验证码已过期。")).hint)
        assertEquals(SmsHint.FREQUENT, smsIssue(failure(71, detail = "请求过于频繁")).hint)
        assertEquals(SmsHint.INVALID, smsIssue(failure(71, detail = "短信验证码不正确")).hint)
        assertNull(smsIssue(failure(71, detail = "unknown")).hint)
    }
}
