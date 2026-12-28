package io.github.lizhongpin167.nightwave.provider

import com.lladlam.melox.core.provider.qqmusic.*
import io.github.lizhongpin167.nightwave.provider.qq.*
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** No network. Each script step returns its reply from an application interceptor. */
class Qq103Test {
    private val profile = PhoneProfile("a".repeat(32), "14")
    private val phone = "13000000000"
    private val otp = "001234"
    private val module = "music.login.LoginServer"
    private fun rpc(status: Int, data: JSONObject = JSONObject()) =
        JSONObject().put("code", 0).put("req_0", JSONObject().put("code", status).put("data", data))
    private fun accepted() = rpc(0, JSONObject().put("str_musicid", "21001").put("musickey", "fixture"))
    private fun failed(reply: JSONObject) = assertThrows(PhoneFailure::class.java) {
        parseQQMusicPhoneAuthResponse(reply, requireSession = true)
    }

    @Test fun androidEnvelopeIsUsedOnTheWire() = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val raw = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            val body = JSONObject(raw)
            assertTrue("Expected a single req_0 operation", body.has("req_0") && !body.has(module))
            assertEquals(2, body.length())
            assertEquals(module, body.getJSONObject("req_0").getString("module"))
            assertEquals(11, body.getJSONObject("comm").getInt("ct"))
            Response.Builder().protocol(Protocol.HTTP_1_1).request(request).code(200).message("OK")
                .body(rpc(0).toString().toResponseBody()).build()
        }.build()
        QQMusicPhoneAuthClient(http) { profile }.sendCode("86", phone)
    }

    @Test fun acceptsNumberedReplyAndPreservesLegacy() {
        val reply = accepted()
        val old = JSONObject().put("code",0).put(module,reply.getJSONObject("req_0"))
        val parsed = parseQQMusicPhoneAuthResponse(reply, requireSession = true)
        assertTrue(QQMusicSessionStore.parse(parsed).isLoggedIn)
        assertEquals(parseQQMusicPhoneAuthResponse(old, requireSession = true), parsed)
    }

    @Test fun rejectionCannotFallThroughToSuccess() {
        val conflicting = rpc(20351).put(module, accepted().getJSONObject("req_0"))
        val issue = smsIssue(failed(conflicting), otp)
        assertEquals(20351, issue.status)
        assertNull(issue.hint)
        assertEquals(PhoneCodeField.LOGIN_SERVER, issue.field)
    }

    @Test fun knownCodesHaveDistinctLocalizedHints() {
        for ((status, expected) in mapOf(20271 to SmsHint.INVALID, 20274 to SmsHint.BIND,
            20279 to SmsHint.DEVICE, 104604 to SmsHint.FREQUENT, 100001 to SmsHint.FREQUENT)) {
            assertEquals(expected, smsIssue(failed(rpc(status)), otp).hint)
        }
        assertNull(smsIssue(failed(rpc(20271)),"020271").hint)
    }
    private fun challenge() = rpc(20276, JSONObject().put("securityURL", "https://example.qq.com/verify"))

    private inner class Script(vararg replies: JSONObject) {
        val requests = mutableListOf<JSONObject>()
        val cookies = mutableListOf<String?>()
        var cookie: String? = null
        var profileLoads = 0
        val auth = QQMusicPhoneAuthClient(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("https://u.y.qq.com/cgi-bin/musicu.fcg", request.url.toString())
            assertEquals("POST", request.method)
            assertTrue(request.header("User-Agent")!!.startsWith("NightWave/"))
            assertNull(request.header("Referer"))
            val raw = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            val reply = replies[requests.size]
            requests += JSONObject(raw)
            cookies += request.header("Cookie")
            Response.Builder().protocol(Protocol.HTTP_1_1).request(request).code(200).message("OK")
                .apply { cookie?.let { header("Set-Cookie", it) }; cookie = null }
                .body(reply.toString().toResponseBody()).build()
        }.build()) { profileLoads++; profile }
    }

    @Test fun sameProfileAndOperationAcrossHumanConfirmationThenLogin() {
        val script = Script(challenge(), rpc(0), accepted())
        val api = script.auth
        script.cookie = "flow=fixture; Path=/; Secure"
        assertThrows(QQMusicSecurityChallengeException::class.java) { runBlocking { api.sendCode("86", phone) } }
        assertEquals(1, script.requests.size)
        assertThrows(IllegalArgumentException::class.java) { runBlocking { api.login("86", phone, otp) } }
        assertEquals(1, script.requests.size)
        runBlocking { api.sendCode("86", phone) }
        val result = runBlocking { api.login("86", phone, otp) }
        assertTrue(QQMusicSessionStore.parse(result).isLoggedIn)
        assertFalse(result.contains("flow="))
        assertEquals(1, script.profileLoads)
        assertEquals(listOf(null, "flow=fixture", "flow=fixture"), script.cookies)
        val methods = script.requests.map { it.getJSONObject("req_0").getString("method") }
        assertEquals(listOf("SendPhoneAuthCode", "SendPhoneAuthCode", "Login"), methods)
        val expected = setOf("ct","cv","v","chid","tmeAppID","OpenUDID","udid","os_ver","phonetype","tmeLoginMethod")
        for ((index, body) in script.requests.withIndex()) {
            val meta = body.getJSONObject("comm")
            assertEquals(if (index < 2) expected else expected + "tmeLoginType", meta.keys().asSequence().toSet())
            assertEquals(profile.installation, meta.getString("OpenUDID"))
            assertEquals(profile.installation, meta.getString("udid"))
            assertEquals("14", meta.getString("os_ver"))
            assertEquals("Android", meta.getString("phonetype"))
            assertEquals("10003505", meta.getString("chid"))
            assertEquals(20090008, meta.getInt("cv"))
            assertEquals(meta.getInt("cv"), meta.getInt("v"))
            val params = body.getJSONObject("req_0").getJSONObject("param")
            assertEquals(phone, params.getString("phoneNo"))
            if (index == 2) assertEquals(otp, params.get("code")) else assertFalse(params.has("code"))
        }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { api.login("86", phone, otp) } }
        assertEquals(3, script.requests.size)
    }

    @Test fun loginChallengeOnlyResumesLogin() {
        val script = Script(rpc(0), challenge(), accepted())
        runBlocking { script.auth.sendCode("86", phone) }
        script.cookie = "next=fixture; Path=/; Secure"
        val e = assertThrows(QQMusicSecurityChallengeException::class.java) {
            runBlocking { script.auth.login("86", phone, otp) }
        }
        assertEquals(2, script.requests.size)
        assertEquals(SmsStatus.RETRY_SIGN_IN, QqVerification.from(e.securityUrl, false)?.afterOpen)
        val result = runBlocking { script.auth.login("86", phone, otp) }
        assertEquals("next=fixture", script.cookies.last())
        assertTrue(QQMusicSessionStore.parse(result).isLoggedIn)
        assertEquals(listOf("SendPhoneAuthCode","Login","Login"),
            script.requests.map { it.getJSONObject("req_0").getString("method") })
    }

    @Test fun repeatedCheckStopsWithoutThirdSend() {
        val script = Script(challenge(), challenge())
        assertThrows(QQMusicSecurityChallengeException::class.java) { runBlocking { script.auth.sendCode("86", phone) } }
        val err = assertThrows(PhoneFailure::class.java) { runBlocking { script.auth.sendCode("86", phone) } }
        assertEquals(SmsProblem.RECHECK, smsIssue(err).problem)
        assertThrows(IllegalArgumentException::class.java) { runBlocking { script.auth.login("86", phone, otp) } }
        assertEquals(2, script.requests.size)
    }

    @Test fun priorCookieDoesNotTurnEmptyLoginIntoSession() {
        val script = Script(rpc(0), rpc(0, JSONObject().put("musicid",1234)))
        script.cookie = "qm_keyst=stale; Path=/; Secure"
        runBlocking { script.auth.sendCode("86", phone) }
        val err = assertThrows(PhoneFailure::class.java) { runBlocking { script.auth.login("86", phone, otp) } }
        assertEquals(PhoneFault.SESSION, err.kind)
        assertEquals(2, script.requests.size)
    }

    @Test fun wrongNumberOrInvalidCodeNeverLeavesApp() {
        val script = Script(rpc(0))
        runBlocking { script.auth.sendCode("86", phone) }
        for (pair in listOf("13000000001" to otp, phone to "abc123", phone to "123")) {
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { script.auth.login("86", pair.first, pair.second) }
            }
        }
        assertEquals(1, script.requests.size)
    }

    @Test fun rejectedLoginStaysRejectedWithoutRetryOrMessageLeak() {
        val script = Script(rpc(0), rpc(20351, JSONObject().put("errMsg", "private $otp")))
        runBlocking { script.auth.sendCode("86", phone) }
        val err = assertThrows(PhoneFailure::class.java) { runBlocking { script.auth.login("86", phone, otp) } }
        val issue = smsIssue(err, otp)
        assertEquals(20351, issue.status)
        assertNull(issue.hint)
        assertFalse(issue.toString().contains(otp))
        assertEquals(2, script.requests.size)
    }

    @Test fun malformedOperationAndOuterRejectionFailClosed() {
        val legacy = accepted().getJSONObject("req_0")
        assertEquals(PhoneFault.FORMAT, failed(accepted().put("req_0", "invalid").put(module, legacy)).kind)
        assertEquals(PhoneFault.FORMAT, failed(rpc(0).put("req_0", JSONObject())).kind)
        val outer = smsIssue(failed(accepted().put("code", 20279)))
        assertEquals(PhoneCodeField.RESPONSE, outer.field)
        assertNull(outer.hint)
    }
}
