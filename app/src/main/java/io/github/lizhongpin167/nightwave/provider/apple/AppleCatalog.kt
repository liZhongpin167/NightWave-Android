package io.github.lizhongpin167.nightwave.provider.apple

import io.github.lizhongpin167.nightwave.data.Track
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class MusicFailure(val status: Int) : IOException()
internal class Credentials(val developer: String, val user: String) {
    init { require(developer.isNotBlank() && user.isNotBlank()) }
}

internal data class LibraryPage(val tracks: List<Track>, val next: Int?)

internal class AppleCatalog(
    private val endpoint: String,
    transport: OkHttpClient = OkHttpClient()
) {
    private val client = transport.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(15, TimeUnit.SECONDS).build()

    private fun read(request: Request): JSONObject = client.newCall(request).execute().use {
        if (!it.isSuccessful) throw MusicFailure(it.code)
        JSONObject(it.body?.string() ?: throw IOException())
    }

    fun developer(): String {
        val url = endpoint.toHttpUrl()
        require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.query == null)
        val token = read(Request.Builder().url(url).build()).getString("token")
        require(token.matches(Regex("[A-Za-z0-9_-]+[.][A-Za-z0-9_-]+[.][A-Za-z0-9_-]+")))
        return token
    }

    fun page(tokens: Credentials, offset: Int): LibraryPage {
        require(offset >= 0)
        val request = Request.Builder()
            .url("https://api.music.apple.com/v1/me/library/songs?limit=25&offset=$offset")
            .header("Authorization", "Bearer " + tokens.developer)
            .header("Music-User-Token", tokens.user)
            .build()
        val body = read(request)
        val data = body.getJSONArray("data")
        val rows = buildList {
            for (i in 0 until data.length()) {
                val song = data.getJSONObject(i)
                val a = song.optJSONObject("attributes") ?: continue
                val catalogId = a.optJSONObject("playParams")?.optString("catalogId")
                    ?.takeIf { id -> id.isNotEmpty() && id.all { it in '0'..'9' } }.orEmpty()
                val cover = a.optJSONObject("artwork")?.optString("url")
                    ?.takeIf { it.startsWith("https://") }?.replace("{w}", "640")?.replace("{h}", "640").orEmpty()
                add(Track(id = "apple:" + song.getString("id"), sourceId = "apple",
                    remoteId = catalogId, path = "", title = a.optString("name"),
                    artist = a.optString("artistName"), album = a.optString("albumName"),
                    duration = a.optLong("durationInMillis").coerceAtLeast(0), cover = cover))
            }
        }
        // Never forward either token to a server-provided URL.
        val next = if (data.length() > 0 && body.optString("next").startsWith("/v1/me/library/songs?"))
            offset + data.length() else null
        return LibraryPage(rows, next)
    }
}
