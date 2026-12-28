package io.github.lizhongpin167.nightwave.provider

import com.lladlam.melox.core.provider.qqmusic.QQMusicSecurityChallengeException
import com.lladlam.melox.core.provider.qqmusic.parseQQMusicPhoneAuthResponse
import io.github.lizhongpin167.nightwave.provider.qq.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class Qq98Test {
    private fun challenge(url: String, sending: Boolean): QqVerification? {
        val response = JSONObject().put("code", 0).put("music.login.LoginServer",
            JSONObject().put("code", 20276).put("data", JSONObject().put("securityURL", url)))
        val result = assertThrows(QQMusicSecurityChallengeException::class.java) {
            parseQQMusicPhoneAuthResponse(response, requireSession = !sending)
        }
        assertFalse(result.message.orEmpty().contains("example-value"))
        return QqVerification.from(result.securityUrl, sending)
    }

    @Test fun sendingReturnsToResendOnlyOnUserAction() {
        val url = "https://example.qq.com/check?case=example-value"
        val page = requireNotNull(challenge(url, true))
        val opened = mutableListOf<String>()
        assertTrue(page.open { opened += it })
        assertEquals(listOf(url), opened)
        assertEquals(SmsStatus.RETRY_SEND, page.afterOpen)
        assertFalse(page.toString().contains("example-value"))
        assertFalse(page.afterOpen.busy)
    }

    @Test fun signingInReturnsToSignInNotSendCode() {
        val page = requireNotNull(challenge("https://example.tencent.com/check", false))
        assertTrue(page.open { })
        assertEquals(SmsStatus.RETRY_SIGN_IN, page.afterOpen)
        assertFalse(page.afterOpen.blocked)
    }

    @Test fun failedLaunchDoesNotPretendVerificationSucceeded() {
        val page = requireNotNull(challenge("https://example.qq.com/", true))
        assertFalse(page.open { error("Browser missing") })
        assertTrue(SmsStatus.CHALLENGE.blocked)
        assertTrue(page.open { })
    }

    @Test fun rejectMissingOrUntrustedVerificationLinks() {
        for (url in listOf("", "https://example.invalid/", "http://example.qq.com/",
            "https://example.qq.com.invalid/", "https://example.qq.com:8443/", "https://user@example.qq.com/")) {
            assertNull(challenge(url, true))
        }
        assertTrue(SmsStatus.NO_LINK.blocked)
    }
}
