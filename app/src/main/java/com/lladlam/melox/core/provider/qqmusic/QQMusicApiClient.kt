// MiMo Music 1.3.1 / MeloX-Android, GPL-3.0. NightWave 2026-12-25: see THIRD_PARTY_NOTICES.md.
package com.lladlam.melox.core.provider.qqmusic

import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import java.io.IOException
import io.github.lizhongpin167.nightwave.BuildConfig
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class QQMusicAccountProfile(
    val uin: String,
    val nickname: String,
    val avatarUrl: String?,
    val benefits: MusicBenefits = MusicBenefits(),
    internal val collectionId: String? = null,
)

// Keep transport codes, never a response body or account data, across the library boundary.
internal class QQServiceError(val http: Int? = null, val business: Int? = null) :
    IOException("QQ Music service error")

internal fun String.asCollectionId(): String? = trim().takeIf { id ->
    id.length in 1..256 && !id.equals("null", true) && id != "0" &&
        id.none { it == ';' || it.isWhitespace() || it.isISOControl() }
}

// Only explicit public identifiers from the signed-in profile. Never infer one from a nickname or phone.
internal fun collectionIdOf(vararg objects: JSONObject?): String? =
    objects.filterNotNull().firstNotNullOfOrNull { value ->
        listOf("encryptUin", "encrypt_uin", "euin").firstNotNullOfOrNull { key ->
            (value.opt(key) as? String)?.asCollectionId()
        }
    }

/**
 * Direct Android implementation of QQ Music request shapes. The phone talks to
 * QQ Music directly; MeloX never proxies or uploads the user's login state.
 */
class QQMusicApiClient(
    private val sessionProvider: () -> QQMusicSession = { QQMusicSession("", "", "") },
    private val httpClient: OkHttpClient = com.lladlam.melox.core.network.MeloXHttpClient.shared,
) {
    // MiMo's time-stamped plain text path. No audio, QRC or translation service.
    suspend fun lyricText(mid: String): String = withContext(Dispatchers.IO) {
        require(mid.isNotBlank())
        val response = getJson(
            baseUrl = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg",
            params = mapOf(
                "songmid" to mid,
                "pcachetime" to System.currentTimeMillis().toString(),
                "g_tk" to "5381",
                "loginUin" to "0",
                "hostUin" to "0",
                "inCharset" to "utf8",
                "outCharset" to "utf-8",
                "notice" to "0",
                "platform" to "yqq",
                "needNewCode" to "0",
            ),
            referer = "https://y.qq.com",
            cookie = sessionProvider().cookie,
        )
        if (response.optInt("code", 0) != 0 || response.optInt("retcode", 0) != 0)
            throw IOException("Lyrics unavailable")
        // Only use text already included in this response. An absent or malformed companion
        // must never hide the original song or generate a second network request.
        fun text(field: String): String {
            val payload = (response.opt(field) as? String)?.trim()?.removePrefix("\uFEFF").orEmpty()
            if (payload.isEmpty() || payload == "null") return ""
            if (payload.length > 524288) throw IOException("Lyrics too large")
            val plain = if (payload.startsWith('[')) payload else
                String(Base64.getDecoder().decode(payload.filterNot { it.isWhitespace() }), Charsets.UTF_8)
            return plain.removePrefix("\uFEFF").replace("&#39;", "'").replace("&apos;", "'")
                .replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&amp;", "&").trim()
        }
        fun companionText(field: String): String = try {
            text(field).takeIf { it.startsWith('[') }.orEmpty()
        } catch (_: IllegalArgumentException) { "" }
          catch (_: IOException) { "" }
        val original = text("lyric")
        if (original.isBlank()) return@withContext ""
        io.github.lizhongpin167.nightwave.data.Lyrics.withLayers(
            original, companionText("trans"), companionText("roma")
        )
    }

    suspend fun accountProfile(
        session: QQMusicSession = sessionProvider(),
    ): QQMusicAccountProfile = withContext(Dispatchers.IO) {
        if (!session.isLoggedIn) throw IOException("QQ音乐登录态不完整")
        val gtk = hash33(session.musicKey).toString()
        val response = getJson(
            baseUrl = "https://c6.y.qq.com/rsc/fcgi-bin/fcg_get_profile_homepage.fcg",
            params = mapOf(
                "g_tk" to gtk,
                "format" to "json",
                "inCharset" to "utf-8",
                "outCharset" to "utf-8",
                "notice" to "0",
                "cid" to "205360838",
                "needNewCode" to "0",
                "loginUin" to session.uin,
                "hostUin" to "0",
                "userid" to session.uin,
                "reqfrom" to "1",
            ),
            referer = "https://y.qq.com/",
            cookie = session.cookie,
        )
        val code = response.optInt("code", -1)
        if (code != 0) {
            throw IOException(
                response.optString("message")
                    .ifBlank { response.optString("msg") }
                    .ifBlank { "QQ音乐登录状态无效（$code）" },
            )
        }
        val data = response.optJSONObject("data") ?: response
        val creator = data.optJSONObject("creator")
            ?: data.optJSONObject("user")
            ?: data.optJSONObject("profile")
        val nickname = sequenceOf(
            creator?.optString("nick"),
            creator?.optString("nickname"),
            creator?.optString("name"),
            data.optString("nick"),
            data.optString("nickname"),
            data.optString("name"),
        ).filterNotNull().firstOrNull(String::isNotBlank)
            ?: ""
        val avatar = sequenceOf(
            creator?.optString("headpic"),
            creator?.optString("avatar"),
            creator?.optString("avatarUrl"),
            data.optString("headpic"),
            data.optString("avatar"),
            data.optString("avatarUrl"),
        ).filterNotNull().firstOrNull(String::isNotBlank)?.let(::secureUrl)
            ?: session.uin.takeIf(String::isNotBlank)?.let {
                "https://q.qlogo.cn/headimg_dl?dst_uin=$it&spec=640"
            }
        QQMusicAccountProfile(
            uin = session.uin,
            nickname = nickname,
            avatarUrl = avatar,
            benefits = benefitsOf(data, creator),
            collectionId = collectionIdOf(creator, data),
        )
    }

    // GetPlaylistByUin returns a full directory. Only song detail has network paging.
    internal suspend fun directory(): List<MusicPlaylistSummary> = withContext(Dispatchers.IO) {
        val session = sessionProvider()
        check(session.isLoggedIn)
        val data = postMusicu("music.musicasset.PlaylistBaseRead", "GetPlaylistByUin",
            JSONObject().put("uin", session.uin))
        val all = data.optJSONArray("v_playlist") ?: if (data.optInt("total", -1) == 0) JSONArray()
            else throw IOException("Missing QQ directory")
        if (data.optInt("total", 0) > all.length()) throw IOException("Incomplete QQ directory")
        buildList {
            for (index in 0 until all.length()) {
                val item = all.optJSONObject(index) ?: continue
                if (item.optBoolean("invalid") || item.optInt("invalid") == 1) continue
                val list = parsePlaylist(item) ?: continue
                val dir = item.optInt("dirId", item.optInt("dirid", 0))
                add(list.copy(dirId = dir, isEditable = dir > 0 && dir != 201))
            }
        }.distinctBy { it.id.value }
    }

    internal fun postMusicu(
        module: String,
        method: String,
        param: JSONObject,
        write: Boolean = false,
        androidRead: Boolean = false,
    ): JSONObject {
        val session = sessionProvider()
        val gtk = hash33(session.musicKey)
        // Keep public browsing and editable playlists on their original request format.
        val personal = when (module) {
            "music.UserInfo.userInfoServer" -> method == "GetLoginUserInfo"
            "music.musicasset.PlaylistFavRead" -> method == "CgiGetPlaylistFavInfo"
            "music.musicasset.AlbumFavRead" -> method == "CgiGetAlbumFavInfo"
            "music.concern.RelationList" -> method == "GetFollowSingerList"
            "music.musicasset.PlaylistDetailWrite" -> write && param.optInt("dirId") == 201
            else -> false
        }
        require(!androidRead || (personal && !write))
        val likeWrite = personal && write
        val androidClient = likeWrite || androidRead
        val comm = if (personal) session.collectionComm().apply {
            // Library reads use the web profile. Mutations use the Android protocol
            // version already used for sign-in (PhoneProfile), never a second submission.
            if (androidClient) put("ct", 11).put("cv", 20090008).put("v", 20090008)
        } else JSONObject()
            .put("ct", 24)
            .put("cv", 4_747_474)
            .put("platform", "yqq.json")
            .put("chid", "0")
            .put("uin", session.uin.toLongOrNull() ?: 0L)
            .put("g_tk", gtk)
            .put("g_tk_new_20200303", gtk)
            .put("format", "json")
            .put("inCharset", "utf-8")
            .put("outCharset", "utf-8")
            .put("notice", 0)
            .put("need_new_code", 1)
        val payload = JSONObject()
            .put("comm", comm)
            .put(
                "req_0",
                JSONObject()
                    .put("module", module)
                    .put("method", method)
                    .put("param", param),
            )
        val request = Request.Builder()
            .url("https://u.y.qq.com/cgi-bin/musicu.fcg")
            .header("User-Agent", if (androidClient) "NightWave/${BuildConfig.VERSION_NAME} (Android)" else DesktopUserAgent)
            .header("Accept", "application/json, text/plain, */*")
            .header("Referer", "https://y.qq.com/")
            .apply { if (session.cookie.isNotBlank()) header("Cookie", session.cookie) }
            .post(payload.toString().toRequestBody(JsonMediaType))
            .build()
        // No automatic retry or redirect for an operation that can change the account.
        val transport = if (write || personal) httpClient.newBuilder()
            .apply { if (write) retryOnConnectionFailure(false) }
            .followRedirects(false).followSslRedirects(false).build() else httpClient
        transport.newCall(request).execute().use { response ->
            val body = requireNotNull(response.body).string()
            if (likeWrite) android.util.Log.i("NightWaveQQ", "Like action=$method http=" + response.code +
                " kind=" + param.optJSONArray("v_songInfo")?.optJSONObject(0)?.optInt("songType", -1))
            if (!response.isSuccessful) throw QQServiceError(http = response.code)
            if (body.isBlank()) throw IOException("QQ音乐返回了空响应")
            val root = JSONObject(body)
            if (likeWrite) {
                val part = root.optJSONObject("req_0")
                val receipt = part?.optJSONObject("data")
                fun JSONObject?.status(key: String) = this?.opt(key)?.toString()?.toIntOrNull()
                android.util.Log.i("NightWaveQQ", "Like reply top=" + root.status("code") +
                    " op=" + part.status("code") + " data=" + receipt.status("code") +
                    " ret=" + receipt.status("retCode") + " sub=" + receipt.status("subcode") +
                    " failed=" + receipt?.keys()?.asSequence()?.filter { it.startsWith("v_failed") }
                        ?.sumOf { receipt.optJSONArray(it)?.length() ?: 0 })
            }
            val top = root.optInt("code", 0)
            if (top != 0) throw QQServiceError(business = top)
            val req = root.optJSONObject("req_0") ?: throw IOException("QQ音乐返回缺少 req_0")
            val code = req.optInt("code", -1)
            if (code != 0) throw QQServiceError(business = code)
            return req.optJSONObject("data") ?: throw IOException("Missing QQ result")
        }
    }

    // Fallback for verified sessions only. These two profile collections use a
    // numeric account, not the public collection ID used by musicu.
    internal fun profileAssets(albums: Boolean, offset: Int, size: Int): JSONObject {
        val user = sessionProvider()
        require(user.isLoggedIn && user.cookie.isNotBlank() && (user.uin.toLongOrNull() ?: 0) > 0)
        require(offset in 0 until 20_000 && size in 1..50)
        val url = "https://c.y.qq.com/fav/fcgi-bin/fcg_get_profile_order_asset.fcg".toHttpUrl().newBuilder()
            .addQueryParameter("format", "json").addQueryParameter("platform", "yqq.json")
            .addQueryParameter("cid", "205360956").addQueryParameter("ct", "20")
            .addQueryParameter("loginUin", user.uin).addQueryParameter("userid", user.uin)
            .addQueryParameter("hostUin", "0").addQueryParameter("g_tk", "5381")
            .addQueryParameter("reqtype", if (albums) "2" else "3")
            .addQueryParameter("sin", offset.toString()).addQueryParameter("ein", (offset + size - 1).toString())
            .build()
        val request = Request.Builder().url(url).header("Cookie", user.cookie)
            .header("Origin", "https://y.qq.com").header("Referer", "https://y.qq.com/")
            .header("User-Agent", DesktopUserAgent).build()
        val client = httpClient.newBuilder().followRedirects(false).followSslRedirects(false).build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw QQServiceError(http = response.code)
            val root = JSONObject(stripJsonp(response.body?.string().orEmpty()))
            val code = root.optInt("code", -1)
            if (code != 0) throw QQServiceError(business = code)
            val data = root.getJSONObject("data")
            val items = data.optJSONArray(if (albums) "albumlist" else "cdlist") ?: data.optJSONArray("v_list")
            val total = (if (albums) "totalalbum" else "totaldiss")
            if (!data.has("total") && !data.has("Total")) {
                when {
                    data.has(total) -> data.put("total", data.get(total))
                    data.has("number") -> data.put("total", data.get("number"))
                    items != null && items.length() >= size -> data.put("hasMore", true)
                }
            }
            data
        }
    }

    internal fun parsePlaylist(item: JSONObject): MusicPlaylistSummary? {
        val id = firstString(item, "tid", "id", "dissid", "disstid", "playlistId")
            .ifBlank { firstLong(item, "id", "tid", "dissid", "disstid", "playlistId").takeIf { it > 0 }?.toString().orEmpty() }
        if ((id.toLongOrNull() ?: 0L) <= 0) return null
        val coverObject = item.optJSONObject("cover")
        val artwork = firstString(item, "picurl", "picUrl", "logo", "coverUrl", "bigpicUrl", "albumPicUrl")
            .ifBlank { coverObject?.optString("default_url").orEmpty() }
            .takeIf(String::isNotBlank)
            ?.let(::secureUrl)
        return MusicPlaylistSummary(
            id = MusicResourceId(MusicSource.QQMusic, id),
            title = firstString(item, "title", "dissname", "name", "dirName").ifBlank { "QQ音乐歌单" },
            artworkUrl = artwork,
            creatorName = item.optJSONObject("creator")?.let { firstString(it, "nick", "nickname", "name") }
                ?.takeIf(String::isNotBlank)
                ?: firstString(item, "nick", "nickname", "creatorNick").takeIf(String::isNotBlank),
            description = firstString(item, "desc", "description").takeIf(String::isNotBlank),
            trackCount = firstLong(item, "songnum", "songNum", "song_cnt").takeIf { it >= 0 }?.toInt(),
            playCount = firstLong(item, "listennum", "playCnt", "play_cnt").takeIf { it >= 0 },
        )
    }

    private fun getJson(
        baseUrl: String,
        params: Map<String, String>,
        referer: String? = null,
        cookie: String = "",
    ): JSONObject {
        val url = baseUrl.toHttpUrl().newBuilder().apply {
            params.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Mobile Safari/537.36")
            .header("Accept", "application/json, text/plain, */*")
            .apply {
                referer?.let { header("Referer", it) }
                if (cookie.isNotBlank()) header("Cookie", cookie)
            }
            .get()
            .build()
        httpClient.newCall(request).execute().use { response ->
            val body = requireNotNull(response.body).string()
            if (!response.isSuccessful) throw IOException("QQ音乐请求失败：HTTP ${response.code}")
            if (body.isBlank()) throw IOException("QQ音乐返回了空响应")
            return JSONObject(stripJsonp(body))
        }
    }

    private fun stripJsonp(value: String): String {
        val trimmed = value.trim()
        if (trimmed.startsWith('{')) return trimmed
        val first = trimmed.indexOf('{')
        val last = trimmed.lastIndexOf('}')
        if (first >= 0 && last > first) return trimmed.substring(first, last + 1)
        throw IOException("QQ音乐返回了无法解析的数据")
    }

    private fun firstString(value: JSONObject, vararg keys: String): String =
        keys.asSequence().mapNotNull { key -> value.opt(key)?.takeIf { it is String || it is Number }?.toString() }
            .firstOrNull { it.isNotBlank() && it != "null" }.orEmpty()

    private fun firstLong(value: JSONObject, vararg keys: String): Long =
        keys.asSequence().mapNotNull { key ->
            when (val raw = value.opt(key)) {
                is Number -> raw.toLong()
                is String -> raw.toLongOrNull()
                else -> null
            }
        }.firstOrNull() ?: -1L

    private fun secureUrl(value: String): String =
        if (value.startsWith("http://", ignoreCase = true)) "https://${value.substringAfter("://")}" else value

    private fun hash33(value: String, seed: Long = 5381L): Long {
        var hash = seed
        value.forEach { char ->
            hash += (hash shl 5) + char.code
            hash = hash and 0xFFFF_FFFFL
        }
        return hash and 0x7FFF_FFFFL
    }

    private companion object {
        val JsonMediaType = "application/json; charset=utf-8".toMediaType()
        const val DesktopUserAgent =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }
}

enum class MusicMembership { UNKNOWN, STANDARD, VIP, SUPER_VIP }
