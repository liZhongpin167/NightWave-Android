package io.github.lizhongpin167.nightwave.provider

import com.lladlam.melox.core.provider.qqmusic.*
import io.github.lizhongpin167.nightwave.provider.qq.*
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

// The application interceptor returns synthetic responses and never calls proceed().
class Qq101Test {
    private val number = "13000000000"
    private val otp = "000012"
    private val module = "req_0"
    private val profile = PhoneProfile("a".repeat(32), "14")

    @Test fun phoneAuthMetadataIsScopedToTheCorrectRequest() {
        val send = profile.send(number)
        val login = profile.login(number, otp)
        assertEquals(3, send.getJSONObject("comm").get("tmeLoginMethod"))
        assertFalse(send.getJSONObject("comm").has("tmeLoginType"))
        assertEquals(3, login.getJSONObject("comm").get("tmeLoginMethod"))
        assertEquals(0, login.getJSONObject("comm").get("tmeLoginType"))
        assertEquals(otp, login.getJSONObject(module).getJSONObject("param").get("code"))
        assertFalse(send.getJSONObject(module).getJSONObject("param").has("code"))
    }

    @Test fun loginRejectionIsNotAssumedToBeAnIncorrectSms() {
        val rejected = PhoneFailure(PhoneFault.SERVICE, 104400, field = PhoneCodeField.LOGIN_SERVER)
        assertEquals(SmsHint.AUTH, smsIssue(rejected, otp).hint)
        assertEquals(104400, smsIssue(rejected, otp).status)
        assertNull(smsIssue(rejected).hint)
        assertNull(smsIssue(PhoneFailure(PhoneFault.SERVICE, 104400, field = PhoneCodeField.RESPONSE), otp).hint)
        assertNull(smsIssue(rejected, "104400").status)
    }

    @Test fun offlineSendChallengeAndLoginDoNotAutomaticallyRetry() = runBlocking {
        var calls = 0
        val client = QQMusicPhoneAuthClient(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val buffer = Buffer()
            requireNotNull(request.body).writeTo(buffer)
            val payload = JSONObject(buffer.readUtf8())
            val comm = payload.getJSONObject("comm")
            assertEquals(3, comm.getInt("tmeLoginMethod"))
            val rpc = payload.getJSONObject(module)
            val reply = JSONObject()
            when (++calls) {
                1 -> {
                    assertEquals("SendPhoneAuthCode", rpc.getString("method"))
                    reply.put("code", 20276)
                    reply.put("data", JSONObject().put("securityURL", "https://example.qq.com/mock"))
                }
                2 -> {
                    assertEquals("SendPhoneAuthCode", rpc.getString("method"))
                    assertFalse(comm.has("tmeLoginType"))
                    reply.put("code", 0)
                }
                3 -> {
                    assertEquals("Login", rpc.getString("method"))
                    assertEquals("fixture=mock", request.header("Cookie"))
                    assertEquals(0, comm.getInt("tmeLoginType"))
                    assertEquals(otp, rpc.getJSONObject("param").getString("code"))
                    reply.put("code", 104400)
                }
                else -> error("unexpected request")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .apply { if (calls == 2) header("Set-Cookie", "fixture=mock; Path=/; Secure") }
                .body(JSONObject().put("code", 0).put(module, reply).toString().toResponseBody())
                .build()
        }.build()) { profile }
        try {
            client.sendCode("86", number)
            fail("expected challenge")
        } catch (e: QQMusicSecurityChallengeException) {
            assertEquals(1, calls)
        }
        client.sendCode("86", number)
        assertEquals(2, calls)
        try {
            client.login("86", number, otp)
            fail("expected rejection")
        } catch (e: PhoneFailure) {
            assertEquals(104400, e.status)
            assertEquals(SmsHint.AUTH, smsIssue(e, otp).hint)
        }
        assertEquals(3, calls)
    }
}
