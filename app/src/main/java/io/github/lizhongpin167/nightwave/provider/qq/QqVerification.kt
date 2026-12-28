package io.github.lizhongpin167.nightwave.provider.qq

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// Load only a provider-supplied verification page. Never inspect its contents or cookies.
internal class QqVerification private constructor(private val url: String, private val sending: Boolean) {
    val afterOpen get() = if (sending) SmsStatus.RETRY_SEND else SmsStatus.RETRY_SIGN_IN

    fun open(launch: (String) -> Unit): Boolean = try {
        launch(url)
        true
    } catch (_: Exception) { false }

    override fun toString() = "QQ Music verification"

    companion object {
        fun from(raw: String, sending: Boolean): QqVerification? {
            if (raw.length !in 1..8192 || raw.any { it <= ' ' || it == '\\' }) return null
            val uri = raw.toHttpUrlOrNull() ?: return null
            if (uri.encodedPath.endsWith(".apk", ignoreCase = true)) return null
            if (!uri.isHttps || uri.port != 443 || uri.username.isNotEmpty() || uri.password.isNotEmpty()) return null
            if (uri.host != "qq.com" && !uri.host.endsWith(".qq.com") &&
                uri.host != "tencent.com" && !uri.host.endsWith(".tencent.com")) return null
            return QqVerification(uri.toString(), sending)
        }
    }
}

// Rendering only. No state here indicates an authorized account or a passed slider.
internal enum class CheckView {
    LOADING, SHOWN, REDIRECT_STOPPED, TIMEOUT, NETWORK, HTTP, BLOCKED, ENGINE;
    val shown get() = this == SHOWN || this == REDIRECT_STOPPED
    val failed get() = this != LOADING && !shown

    fun stopped() = if (shown) REDIRECT_STOPPED else BLOCKED
    fun committed() = if (this == LOADING) SHOWN else this
}
