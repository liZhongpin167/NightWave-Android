package io.github.lizhongpin167.nightwave.provider

import com.lladlam.melox.core.provider.qqmusic.*
import io.github.lizhongpin167.nightwave.provider.qq.*
import java.io.IOException
import java.net.SocketTimeoutException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class Qq99Test {
    private val number = "13000000000"
    private fun response(code: Int, data: JSONObject = JSONObject()) = JSONObject().put("code", 0)
        .put("music.login.LoginServer", JSONObject().put("code", code).put("data", data))

    @Test fun challengeHasNoSmsCountdownOrAutomaticRetry() {
        var now = 0L
        val attempt = SmsAttempt { now }
        assertTrue(attempt.start(number))
        assertFalse(attempt.start(number))
        val result = assertThrows(QQMusicSecurityChallengeException::class.java) {
            parseQQMusicPhoneAuthResponse(response(20276, JSONObject().put("securityURL", "https://example.qq.com/check")),
                requireSession = false)
        }
        now += 2000
        attempt.challenged()
        assertEquals(0, attempt.secondsLeft())
        assertFalse(attempt.canVerify(number, "000000"))
        val page = requireNotNull(QqVerification.from(result.securityUrl, sending = true))
        assertEquals(SmsStatus.RETRY_SEND, page.afterOpen)
        assertTrue(page.open { assertEquals("https://example.qq.com/check", it) })
        assertFalse(attempt.canVerify(number, "000000"))
        assertEquals(0, attempt.secondsLeft())
        // User explicitly resumes and the mocked provider accepts the request.
        assertTrue(attempt.start(number))
        now += 31_000
        attempt.sent(number)
        assertEquals(60, attempt.secondsLeft())
        assertFalse(attempt.start(number))
        assertTrue(attempt.canVerify(number, "000000"))
        now += 59_999
        assertEquals(1, attempt.secondsLeft())
        now++
        assertTrue(attempt.start(number))
    }

    @Test fun verificationDuringSignInDoesNotResetExistingSms() {
        var now = 0L
        val attempt = SmsAttempt { now }
        assertTrue(attempt.start(number))
        attempt.sent(number)
        now += 11_000
        val page = requireNotNull(QqVerification.from("https://example.qq.com/check", sending = false))
        assertEquals(SmsStatus.RETRY_SIGN_IN, page.afterOpen)
        assertEquals(49, attempt.secondsLeft())
        assertTrue(attempt.canVerify(number,"123456"))
        assertFalse(attempt.start(number))
    }

    @Test fun cancelChallengeWithoutSending() {
        val attempt = SmsAttempt { 50L }
        assertTrue(attempt.start(number))
        attempt.challenged()
        attempt.clear()
        assertEquals(0, attempt.secondsLeft())
        assertFalse(attempt.canVerify(number, "000000"))
    }

    @Test fun uncertainNetworkResultKeepsDuplicateGuard() {
        val attempt = SmsAttempt { 100L }
        assertTrue(attempt.start(number))
        attempt.unresolved()
        assertFalse(attempt.start(number))
        attempt.clear()
        assertFalse(attempt.start(number))
        assertEquals(60, attempt.secondsLeft())
        assertFalse(attempt.canVerify(number, "000000"))
    }

    @Test fun neverNavigateToExternalAppsOrInstallers() {
        for (url in listOf("https://example.qq.com/qqmusic.APK?download=1", "intent://example/",
            "qqmusic://open", "file:///storage/emulated/0/", "https://notqq.com/", "https://qq.com.evil.invalid/")) {
            assertNull(QqVerification.from(url, true))
        }
    }

    @Test fun rejectMessageDoesNotReachUi() {
        val data = response(127).apply { getJSONObject("music.login.LoginServer").put("errMsg", "not-for-display") }
        val thrown = assertThrows(IOException::class.java) {
            parseQQMusicPhoneAuthResponse(data, requireSession = true)
        }
        val issue = smsIssue(thrown)
        assertEquals(SmsIssue(SmsProblem.SERVICE, 127, PhoneCodeField.LOGIN_SERVER, tipSource = PhoneTipSource.SERVICE), issue)
        assertFalse(issue.toString().contains("not-for-display"))
        assertNull(smsIssue(PhoneFailure(PhoneFault.SERVICE, 123456789)).status)
    }

    @Test fun incompleteReplyIsNotBadCode() {
        val thrown = assertThrows(IOException::class.java) {
            parseQQMusicPhoneAuthResponse(response(0), requireSession = true)
        }
        assertEquals(SmsProblem.ACCOUNT, smsIssue(thrown).problem)
        assertEquals(SmsProblem.SESSION, smsIssue(PhoneFailure(PhoneFault.SESSION)).problem)
    }

    @Test fun timeoutNetworkHttpAndFormatAreDistinct() {
        assertEquals(SmsProblem.NETWORK, smsIssue(IOException("private")).problem)
        assertEquals(SmsProblem.TIMEOUT, smsIssue(SocketTimeoutException()).problem)
        assertEquals(SmsIssue(SmsProblem.HTTP, 503), smsIssue(PhoneFailure(PhoneFault.HTTP, 503)))
        val missing = assertThrows(IOException::class.java) {
            parseQQMusicPhoneAuthResponse(JSONObject(), requireSession = true)
        }
        assertEquals(SmsProblem.FORMAT, smsIssue(missing).problem)
    }
}
