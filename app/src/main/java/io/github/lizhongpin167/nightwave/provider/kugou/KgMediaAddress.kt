package io.github.lizhongpin167.nightwave.provider.kugou

import com.musicone.source.sdk.PlaybackAddress
import com.musicone.source.sdk.SourcePlaybackResource
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// MusicOne's pickKugouPlaybackUrl can preserve a nested HTTP file server when
// there is no HTTPS alternative. Only allow that CDN family, never all HTTP.
private val legacyFileHost = Regex("""fs\.[a-z0-9]{1,32}\.kugou\.com""")
private val privateFields = setOf("cookie", "authorization", "access_token", "refresh_token",
    "token", "password", "userid", "user_id", "kugooid", "sessionid", "auth_token")

internal fun kgAddressProblem(raw: String): KgProblem? {
    if (raw.any { it <= ' ' || it == '\\' } || raw.length > 16384) return KgProblem.URL
    val url = raw.toHttpUrlOrNull() ?: return KgProblem.URL
    val authority = raw.substringAfter("://", "").substringBefore('/').substringBefore('?')
    if (authority.isBlank() || '@' in authority || '%' in authority || url.fragment != null ||
        url.username.isNotEmpty() || url.password.isNotEmpty()) return KgProblem.URL
    if (!url.host.endsWith(".kugou.com")) return KgProblem.HOST
    if (url.isHttps) return if (url.port == 443) null else KgProblem.PORT
    if (url.port != 80) return KgProblem.PORT
    if (!legacyFileHost.matches(url.host) ||
        url.queryParameterNames.any { it.lowercase() in privateFields }) return KgProblem.PLAIN
    return KgProblem.LEGACY
}

internal fun kgMediaAddress(result: SourcePlaybackResource, owner: String, allowLegacy: Boolean = true): PlaybackAddress {
    val original = result.address
    val problem = kgResourceProblem(result, owner)
    if (problem == null) return original.copy(alternatives = emptyList())
    if (problem != KgProblem.LEGACY) throw KgLoadFailure(problem.tag())

    // No credential forwarding across hosts. Never manufacture an HTTP URL from HTTPS.
    val secure = original.alternatives.firstOrNull { kgAddressProblem(it) == null }
    if (secure == null && !allowLegacy) throw KgLoadFailure(KgProblem.LEGACY.tag())
    val safeHeaders = buildMap {
        put("Referer", "https://www.kugou.com/")
        original.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
            ?.takeIf { it.length in 1..512 && it.all { c -> c in ' '..'~' } }
            ?.let { put("User-Agent", it) }
    }
    return original.copy(url = secure ?: original.url, headers = safeHeaders, alternatives = emptyList())
}
