package io.github.lizhongpin167.nightwave.provider

import com.lladlam.melox.core.provider.qqmusic.*
import io.github.lizhongpin167.nightwave.provider.qq.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class Qq102Test {
    private val module = "music.login.LoginServer"
    private fun response(data: JSONObject) = JSONObject().put("code", 0)
        .put(module, JSONObject().put("code", 20351).put("data", data))
    private fun reject(payload: JSONObject) = assertThrows(PhoneFailure::class.java) {
        parseQQMusicPhoneAuthResponse(payload, requireSession = true)
    }

    @Test fun genericErrorMustNotHideSpecificTip() {
        val body = response(JSONObject().put("errMsg", "请求失败").put("errTip", "验证码已过期"))
        val issue = smsIssue(reject(body), "000000")
        assertEquals(20351, issue.status)
        assertEquals(SmsHint.EXPIRED, issue.hint)
    }

    @Test fun nestedLoginVerificationResumesLoginNotSms() {
        val data = JSONObject().put("result", JSONObject().put("securityURL", "https://example.qq.com/check"))
        val challenge = assertThrows(QQMusicSecurityChallengeException::class.java) {
            parseQQMusicPhoneAuthResponse(response(data), requireSession = true)
        }
        val page = requireNotNull(QqVerification.from(challenge.securityUrl, sending = false))
        assertEquals(SmsStatus.RETRY_SIGN_IN, page.afterOpen)
    }

    @Test fun codeAloneDoesNotImplyIncorrectOtpOrNewChallenge() {
        val issue = smsIssue(reject(response(JSONObject())), "000000")
        assertEquals(SmsProblem.SERVICE, issue.problem)
        assertEquals(PhoneCodeField.LOGIN_SERVER, issue.field)
        assertEquals(20351, issue.status)
        assertNull(issue.hint)
    }

    @Test fun nestedHintOverridesUnknownTextWithoutLeakingAnyOfIt() {
        val body = response(JSONObject().put("errMsg", "private-data")
            .put("data", JSONObject().put("err_tip", "请在QQ音乐客户端完成验证")))
        val issue = smsIssue(reject(body), "000000")
        assertEquals(SmsHint.OFFICIAL, issue.hint)
        assertEquals(PhoneTipSource.DETAIL, issue.tipSource)
        assertFalse(issue.toString().contains("private-data"))
    }

    @Test fun unrelatedUrlsDoNotLaunchWebView() {
        val body = response(JSONObject().put("url", "https://example.qq.com/other"))
            .put("securityURL", "https://example.qq.com/unrelated")
        assertEquals(20351, reject(body).status)
    }

    @Test fun unsafeNestedVerificationIsNotLoadable() {
        val body = response(JSONObject().put("result", JSONObject().put("security_url", "https://qq.com.evil.invalid/check")))
        val e = assertThrows(QQMusicSecurityChallengeException::class.java) {
            parseQQMusicPhoneAuthResponse(body, requireSession = true)
        }
        assertNull(QqVerification.from(e.securityUrl, false))
    }

    @Test fun hiddenTextIsDistinguishableFromMissingText() {
        val empty = smsIssue(reject(response(JSONObject())), "000000")
        val secret = "验证码错误：PRIVATE_SENTINEL 000000"
        val body = response(JSONObject()).apply { getJSONObject(module).put("msg", secret) }
        val e = reject(body)
        val unknown = smsIssue(e, "000000")
        assertNull(empty.tipSource)
        assertEquals(PhoneTipSource.SERVICE, unknown.tipSource)
        assertNull(unknown.hint)
        assertFalse(unknown.toString().contains("PRIVATE_SENTINEL"))
        assertFalse(e.toString().contains("PRIVATE_SENTINEL"))
    }
}
