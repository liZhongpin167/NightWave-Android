// NightWave, 2026-12-26. Adapted from Melodia #414 (GPL-3.0);
// see THIRD_PARTY_NOTICES.md for the upstream revision and changes.
package com.lladlam.melox.core.provider.qqmusic

import org.json.JSONObject

/** Phone CGI only. No account cookies, hardware IDs or values from the QR client. */
internal class PhoneProfile(val installation: String, val androidRelease: String) {
    init {
        require(installation.matches(Regex("[a-f0-9]{32}")))
        require(androidRelease.matches(Regex("[0-9]{1,3}(\\.[0-9]{1,3}){0,2}")))
    }

    private fun common(login: Boolean) = JSONObject()
        .put("ct", 11)
        .put("cv", 20090008)
        .put("v", 20090008)
        .put("chid", "10003505")
        .put("tmeAppID", "qqmusic")
        .put("OpenUDID", installation)
        .put("udid", installation)
        .put("os_ver", androidRelease)
        .put("phonetype", "Android")
        .put("tmeLoginMethod", 3)
        .apply { if (login) put("tmeLoginType", 0) }

    fun send(phone: String) = envelope("SendPhoneAuthCode", JSONObject()
        .put("tmeAppid", "qqmusic")
        .put("areaCode", "86")
        .put("phoneNo", phone))

    fun login(phone: String, code: String) = envelope("Login", JSONObject()
        .put("code", code)
        .put("loginMode", 1)
        .put("phoneNo", phone))

    private fun envelope(method: String, param: JSONObject) = JSONObject()
        .put("comm", common(login = method == "Login"))
        .put("req_0", JSONObject()
            .put("module", QQ_MUSIC_LOGIN_MODULE)
            .put("method", method)
            .put("param", param))
}
