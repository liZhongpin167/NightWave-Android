package io.github.lizhongpin167.nightwave.provider.apple

import java.net.URI

internal const val APPLE_ORIGIN = "https://nightwave-apple.invalid"
internal const val APPLE_PAGE = "$APPLE_ORIGIN/player"
internal fun trustedAppleUrl(value: String): Boolean = runCatching {
    val url = URI(value)
    val host = url.host?.lowercase() ?: return false
    url.scheme == "https" && url.rawUserInfo == null && url.port in listOf(-1, 443) &&
        listOf("apple.com", "apple.com.cn").any { host == it || host.endsWith(".$it") }
}.getOrDefault(false)

internal fun allowedMediaRequest(origin: String, resources: List<String>) =
    origin.removeSuffix("/") == APPLE_ORIGIN &&
        resources.singleOrNull() == "android.webkit.resource.PROTECTED_MEDIA_ID"
