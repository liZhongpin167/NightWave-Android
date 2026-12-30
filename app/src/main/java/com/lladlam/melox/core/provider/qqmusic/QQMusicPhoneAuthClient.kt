// MiMo/MeloX, adapted to Melodia #414 by NightWave, 2026-12-26. See THIRD_PARTY_NOTICES.md.
package com.lladlam.melox.core.provider.qqmusic

import io.github.lizhongpin167.nightwave.BuildConfig
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

private const val QQ_MUSIC_PHONE_AUTH_URL = "https://u.y.qq.com/cgi-bin/musicu.fcg"
internal const val QQ_MUSIC_LOGIN_MODULE = "music.login.LoginServer"

internal enum class PhoneFault { HTTP, SERVICE, FORMAT, ACCOUNT, SESSION, RECHECK }
internal enum class PhoneCodeField { RESPONSE, LOGIN_SERVER }
internal enum class PhoneTipSource { DETAIL, SERVICE, RESPONSE }
// Only the adapter may inspect message text. Never expose it via a data-class dump.
internal class PhoneTip(val source: PhoneTipSource, val text: String)
internal class PhoneFailure(
    val kind: PhoneFault,
    val status: Int? = null,
    detail: String = kind.name,
    val field: PhoneCodeField? = null,
    val tips: List<PhoneTip> = emptyList(),
) : IOException(detail) {
    override fun toString() = "PhoneFailure($kind)"
}

class QQMusicSecurityChallengeException(
    val securityUrl: String,
) : IOException("QQ音乐要求完成安全验证，验证后请返回并重试")

internal class QQMusicPhoneAuthClient(
    httpClient: OkHttpClient,
    profileProvider: () -> PhoneProfile,
) {
    private val profile by lazy(profileProvider)
    private val client = httpClient.newBuilder()
        .cookieJar(okhttp3.CookieJar.NO_COOKIES)
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .build()
    private var requestCookie = ""
    private var activeNumber: String? = null
    private var sent = false
    private var pausedLogin: Boolean? = null

    // This object belongs to a single phone flow. Only a successful send
    // authorizes a subsequent sign-in; a challenge alone never does.
    suspend fun sendCode(countryCode: String, phone: String) = withContext(Dispatchers.IO) {
        require(countryCode == "86" && phone.matches(Regex("1[3-9][0-9]{9}")))
        require(activeNumber == null || activeNumber == phone)
        activeNumber = phone
        sent = false
        exchange(profile.send(phone), login = false)
        sent = true
    }

    suspend fun login(countryCode: String, phone: String, code: String): String = withContext(Dispatchers.IO) {
        require(countryCode == "86" && sent && phone == activeNumber && code.matches(Regex("[0-9]{4,8}")))
        exchange(profile.login(phone, code), login = true).also {
            sent = false
            requestCookie = ""
        }
    }

    // Exactly one POST per explicit user action. No timers or WebView events
    // can submit a code. A second challenge for the same step ends continuation.
    private fun exchange(payload: JSONObject, login: Boolean): String {
        val resuming = pausedLogin == login
        pausedLogin = null
        val response = post(payload)
        if (!login) requestCookie = mergeQQMusicResponseCookies(requestCookie, response.setCookieHeaders)
        return try {
            // Only a successful Login response may supply the actual grant.
            // In particular a cookie from a prior challenge is not a login.
            parseQQMusicPhoneAuthResponse(
                response = response.body,
                setCookieHeaders = if (login) response.setCookieHeaders else emptyList(),
                requireSession = login,
            )
        } catch (challenge: QQMusicSecurityChallengeException) {
            if (resuming) {
                sent = false
                throw PhoneFailure(PhoneFault.RECHECK)
            }
            if (login) requestCookie = mergeQQMusicResponseCookies(requestCookie, response.setCookieHeaders)
            pausedLogin = login
            throw challenge
        }
    }

    private fun post(payload: JSONObject): QQMusicPhoneHttpResponse {
        val request = Request.Builder()
            .url(QQ_MUSIC_PHONE_AUTH_URL)
            .header("Accept", "application/json")
            .header("User-Agent", "NightWave/${BuildConfig.VERSION_NAME} (Android ${profile.androidRelease})")
            .apply { if (requestCookie.isNotBlank()) header("Cookie", requestCookie) }
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw PhoneFailure(PhoneFault.HTTP, response.code)
            val bodyText = response.body?.string() ?: throw PhoneFailure(PhoneFault.FORMAT)
            val body = runCatching { JSONObject(bodyText) }
                .getOrElse { throw PhoneFailure(PhoneFault.FORMAT) }
            QQMusicPhoneHttpResponse(body, response.headers.values("Set-Cookie"))
        }
    }
}

private class QQMusicPhoneHttpResponse(
    val body: JSONObject,
    val setCookieHeaders: List<String>,
)

internal fun parseQQMusicPhoneAuthResponse(
    response: JSONObject,
    existingCookie: String = "",
    setCookieHeaders: List<String> = emptyList(),
    requireSession: Boolean,
): String {
    val mergedCookies = mergeQQMusicResponseCookies(existingCookie, setCookieHeaders)
    val outerCode = response.intValue("code")
        ?: throw PhoneFailure(PhoneFault.FORMAT)
    if (outerCode != 0) throw serviceFailure(outerCode, PhoneCodeField.RESPONSE,
        response.phoneTips(PhoneTipSource.RESPONSE))

    val business = response.findBusinessObject()
        ?: throw PhoneFailure(PhoneFault.FORMAT)
    val businessCode = business.intValue("code")
        ?: throw PhoneFailure(PhoneFault.FORMAT)
    val data = business.objectValue("data") ?: JSONObject()
    if (businessCode != 0) {
        // Only inspect the failed LoginServer operation. Never use generic URLs,
        // redirects or text as a challenge, and keep the existing WebView origin checks.
        val details = listOfNotNull(data, data.objectValue("result"), data.objectValue("data"),
            data.objectValue("response"), business.objectValue("result"))
        val securityUrl = (details + business).firstValue("securityURL", "security_url")
        if (businessCode == 20276 || securityUrl.isNotBlank()) {
            val safeUrl = securityUrl.toHttpUrlOrNull()?.takeIf { it.isHttps }?.toString()
            throw QQMusicSecurityChallengeException(safeUrl.orEmpty())
        }
        val tips = details.flatMap { it.phoneTips(PhoneTipSource.DETAIL) } +
            business.phoneTips(PhoneTipSource.SERVICE) + response.phoneTips(PhoneTipSource.RESPONSE)
        throw serviceFailure(businessCode, PhoneCodeField.LOGIN_SERVER, tips)
    }
    if (!requireSession) return mergedCookies

    val credentialObjects = buildList {
        add(data)
        listOf("data", "result").forEach { name -> data.objectValue(name)?.let(::add) }
    }
    val cookies = parseCookieHeader(mergedCookies).toMutableMap()
    val uin = cookies.firstMatchingValue(::isUsableUin, "qqmusic_uin", "uin")
        ?: credentialObjects.firstMatchingValue(::isUsableUin, "musicid", "str_musicid", "encryptUin")
        ?: throw PhoneFailure(PhoneFault.ACCOUNT, detail = "登录响应缺少有效 QQ音乐账号标识，请使用网页登录")
    val musicKey = cookies.valueFor("qm_keyst", "qqmusic_key", "musickey")
        ?.takeIf(String::isNotBlank)
        ?: credentialObjects.firstValue("musickey", "qm_keyst", "qqmusic_key").takeIf(String::isNotBlank)
        ?: throw PhoneFailure(PhoneFault.SESSION, detail = "登录响应缺少 QQ音乐音乐密钥，请使用网页登录")

    cookies.putCanonical("qqmusic_uin", uin)
    cookies.putCanonical("qm_keyst", musicKey)
    if (cookies.valueFor("login_type", "loginType").isNullOrBlank()) {
        credentialObjects.firstValue("loginType", "login_type").toIntOrNull()?.takeIf { it > 0 }
            ?.let { cookies.putCanonical("login_type", it.toString()) }
    }
    // Optional public profile identifier returned by this login, never a credential fallback.
    credentialObjects.firstNotNullOfOrNull { collectionIdOf(it) }?.takeIf { it.matches(Regex("[A-Za-z0-9_=-]{1,256}")) }
        ?.let { cookies.putCanonical("euin", it) }
    listOf("token", "refresh_key").forEach { name ->
        credentialObjects.firstValue(name).takeIf(String::isNotBlank)?.let { cookies.putCanonical(name, it) }
    }
    return normalizeCookieHeader(cookies)
}

internal fun mergeQQMusicResponseCookies(
    cookieHeader: String,
    setCookieHeaders: List<String>,
    nowMillis: Long = System.currentTimeMillis(),
): String {
    val values = parseCookieHeader(cookieHeader).toMutableMap()
    val url = QQ_MUSIC_PHONE_AUTH_URL.toHttpUrl()
    setCookieHeaders.forEach { header ->
        val firstPair = header.substringBefore(';').split('=', limit = 2)
        if (firstPair.size != 2 || firstPair[0].isBlank()) return@forEach
        val name = firstPair[0].trim()
        val parsed = Cookie.parse(url, header)
        if (parsed == null || parsed.value.isEmpty() || parsed.expiresAt <= nowMillis) {
            values.removeCaseInsensitive(name)
        } else {
            values.putCanonical(parsed.name, parsed.value)
        }
    }
    return normalizeCookieHeader(values)
}

private fun JSONObject.findBusinessObject(): JSONObject? {
    // The numbered operation is authoritative, even when it is malformed.
    // Never substitute the success of another operation for a failed Login.
    if (has("req_0")) return optJSONObject("req_0")
    val firstLevel = listOf(this) + listOf("data", "response", "result").mapNotNull(::objectValue)
    firstLevel.forEach { root -> root.objectValue(QQ_MUSIC_LOGIN_MODULE)?.let { return it } }
    firstLevel.drop(1).forEach { wrapper ->
        listOf("data", "response", "result").forEach { name ->
            wrapper.objectValue(name)?.objectValue(QQ_MUSIC_LOGIN_MODULE)?.let { return it }
        }
    }
    return null
}

private fun JSONObject.phoneTips(source: PhoneTipSource): List<PhoneTip> =
    listOf("errTip", "errMsg", "message", "err_tip", "err_msg", "msg", "errorMsg").mapNotNull { key ->
        val actual = keys().asSequence().firstOrNull { it.equals(key, ignoreCase = true) } ?: return@mapNotNull null
        val value = (opt(actual) as? String)?.trim() ?: return@mapNotNull null
        if (value.length !in 1..180 || value.equals("ok", true) || value.equals("success", true)) null
        else PhoneTip(source, value)
    }

private fun serviceFailure(code: Int, field: PhoneCodeField, tips: List<PhoneTip>) =
    PhoneFailure(PhoneFault.SERVICE, code, tips.firstOrNull()?.text ?: "QQ音乐请求失败（$code）", field, tips)

private fun List<JSONObject>.firstValue(vararg names: String): String {
    for (value in this) {
        for (name in names) value.stringValue(name).takeIf(String::isNotBlank)?.let { return it }
    }
    return ""
}

private fun List<JSONObject>.firstMatchingValue(
    predicate: (String) -> Boolean,
    vararg names: String,
): String? {
    for (value in this) {
        for (name in names) value.stringValue(name).takeIf(predicate)?.let { return it }
    }
    return null
}

private fun JSONObject.stringValue(name: String): String {
    val key = keys().asSequence().firstOrNull { it.equals(name, ignoreCase = true) } ?: return ""
    val value = opt(key)
    return if (value == null || value == JSONObject.NULL || value is JSONObject) "" else value.toString().trim()
}

private fun JSONObject.intValue(name: String): Int? = stringValue(name).toIntOrNull()

private fun JSONObject.objectValue(name: String): JSONObject? {
    val key = keys().asSequence().firstOrNull { it.equals(name, ignoreCase = true) } ?: return null
    return optJSONObject(key)
}

private fun parseCookieHeader(cookie: String): Map<String, String> = buildMap {
    cookie.split(';').forEach { item ->
        val pair = item.trim().split('=', limit = 2)
        if (pair.size == 2 && pair[0].isNotBlank() && pair[1].isNotBlank()) put(pair[0].trim(), pair[1].trim())
    }
}

private fun MutableMap<String, String>.putCanonical(name: String, value: String) {
    removeCaseInsensitive(name)
    put(name, value)
}

private fun MutableMap<String, String>.removeCaseInsensitive(name: String) {
    keys.firstOrNull { it.equals(name, ignoreCase = true) }?.let(::remove)
}

private fun Map<String, String>.valueFor(vararg names: String): String? {
    for (name in names) entries.firstOrNull { it.key.equals(name, ignoreCase = true) }
        ?.value?.let { return it }
    return null
}

private fun Map<String, String>.firstMatchingValue(
    predicate: (String) -> Boolean,
    vararg names: String,
): String? {
    for (name in names) entries.firstOrNull {
        it.key.equals(name, ignoreCase = true) && predicate(it.value)
    }?.value?.let { return it }
    return null
}

private fun normalizeCookieHeader(values: Map<String, String>): String = values
    .filterValues(String::isNotBlank)
    .toSortedMap(String.CASE_INSENSITIVE_ORDER)
    .entries
    .joinToString("; ") { (key, value) -> "$key=$value" }

private fun isUsableUin(value: String): Boolean = value.isNotBlank() && value.all(Char::isDigit) && value.any { it != '0' }
