package io.github.lizhongpin167.nightwave.source

import io.github.lizhongpin167.nightwave.data.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom

internal class SonicError(message: String) : IOException(message)

// Subsonic REST 1.16.1. Store only stable song IDs, never signed URLs.
internal class SonicClient(
    private val vpn: (String) -> javax.net.SocketFactory? = { null },
    private val password: (String) -> String
) {
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build()
    private val random = SecureRandom()
    private fun ByteArray.hex() = joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

    private fun request(source: Source, method: String, params: Map<String, String>,
                        secret: String = password(source.id), position: Long? = null): Response {
        if (secret.isEmpty()) throw SonicError("请编辑来源，重新填写密码")
        val base = source.endpoint.toHttpUrl()
        val http = if (!base.isHttps && isSharedV4(base.host)) {
            val sockets = vpn(base.host) ?: throw SonicError("请先连接对应的 VPN")
            client.newBuilder().socketFactory(sockets).connectionPool(ConnectionPool()).build()
        } else client
        val salt = ByteArray(12).also(random::nextBytes).hex()
        val token = MessageDigest.getInstance("MD5").digest((secret + salt).toByteArray()).hex()
        val url = base.newBuilder().addPathSegment("rest").addPathSegment("$method.view")
            .addQueryParameter("u", source.username).addQueryParameter("s", salt).addQueryParameter("t", token)
            .addQueryParameter("c", "NightWave").addQueryParameter("f", "json").addQueryParameter("v", "1.16.1")
        params.forEach { (k, v) -> url.addQueryParameter(k, v) }
        val req = Request.Builder().url(url.build())
        if (position != null) req.header("Range", "bytes=$position-").header("Accept-Encoding", "identity")
        val response = http.newCall(req.build()).execute()
        if (!response.isSuccessful) {
            response.close()
            throw SonicError(when (response.code) {
                401, 403 -> "服务器拒绝访问，请核对账号和权限"
                404 -> "找不到 Subsonic 接口，请核对服务根地址"
                in 300..399 -> "请直接填写跳转后的服务地址"
                else -> "服务器请求失败（HTTP ${response.code}）"
            })
        }
        return response
    }

    private fun invalid(): Nothing = throw SonicError("服务器返回的数据不完整，请检查服务类型和地址")
    private fun json(source: Source, method: String, params: Map<String, String> = emptyMap(),
                     secret: String = password(source.id)): JSONObject =
        request(source, method, params, secret).use { response ->
            val data = response.body?.byteStream()?.readBytesLimited(12 * 1024 * 1024) ?: invalid()
            val root = try { JSONObject(String(data, Charsets.UTF_8)).optJSONObject("subsonic-response") }
                catch (_: org.json.JSONException) { null } ?: invalid()
            if (root.optString("status") != "ok") throw SonicError(when (root.optJSONObject("error")?.optInt("code")) {
                40 -> "用户名或密码错误，请重新输入"
                41 -> "服务器不支持令牌登录，请检查兼容模式"
                50 -> "当前用户没有访问权限"
                20, 30 -> "服务器与 Subsonic API 1.16.1 不兼容"
                else -> "Subsonic 接口请求失败，请检查服务配置"
            })
            root
        }

    fun ping(source: Source) { json(source, "ping") }

    fun verify(source: Source, secret: String) {
        try { json(source, "ping", secret = secret) }
        catch (e: SonicError) { throw IllegalArgumentException(e.message) }
        catch (_: javax.net.ssl.SSLException) { throw IllegalArgumentException("HTTPS 校验失败，请核对证书、域名和端口") }
        catch (_: IOException) { throw IllegalArgumentException("连接失败，请核对服务器地址、端口和网络") }
    }

    private fun JSONObject.text(key: String) = (opt(key) as? String).orEmpty().trim()
    private fun JSONObject.id() = opt("id")?.toString()?.takeUnless { it.isBlank() || it == "null" } ?: invalid()
    private fun JSONObject.rows(key: String): List<JSONObject> {
        if (!has(key)) return emptyList()
        val array = optJSONArray(key) ?: invalid()
        return List(array.length()) { array.optJSONObject(it) ?: invalid() }
    }

    suspend fun scan(source: Source, stamp: Long, consume: suspend (List<Track>) -> Unit) {
        val nav = source.kind == "NAVIDROME"
        val seen = hashSetOf<String>()
        var offset = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            // Navidrome indexes all tracks for an empty query. Classic Subsonic uses ID3 albums.
            val page = if (nav) json(source, "search3", mapOf("query" to "", "artistCount" to "0",
                "albumCount" to "0", "songCount" to "300", "songOffset" to offset.toString()))
                .optJSONObject("searchResult3")?.rows("song") ?: invalid()
            else json(source, "getAlbumList2", mapOf("type" to "alphabeticalByName", "size" to "100",
                "offset" to offset.toString())).optJSONObject("albumList2")?.rows("album") ?: invalid()
            if (page.isEmpty()) return
            if (page.any { !seen.add(it.id()) }) throw SonicError("曲库分页重复，请稍后重新扫描")
            if (nav) consume(page.map { track(source, it, stamp) })
            else for (album in page) {
                currentCoroutineContext().ensureActive()
                val rows = json(source, "getAlbum", mapOf("id" to album.id())).optJSONObject("album")
                    ?.rows("song") ?: invalid()
                if (rows.isEmpty() && album.optInt("songCount") > 0) invalid()
                if (rows.isNotEmpty()) consume(rows.map { track(source, it, stamp) })
            }
            offset += page.size
        }
    }

    private fun track(source: Source, row: JSONObject, stamp: Long): Track {
        val id = row.id()
        return Track(trackId(source.id, id), source.id, remoteId = id, path = id,
            title = row.text("title").ifBlank { "未命名歌曲" }, artist = row.text("artist").ifBlank { "未知歌手" },
            album = row.text("album").ifBlank { "未知专辑" }, albumArtist = row.text("albumArtist"),
            duration = (row.optDouble("duration", 0.0) * 1000).toLong().coerceAtLeast(0),
            size = row.optLong("size").coerceAtLeast(0), scan = stamp,
            fileName = row.text("path").substringAfterLast('/'), format = row.text("suffix").uppercase(),
            bitrate = row.optLong("bitRate") * 1000, sampleRate = row.optLong("samplingRate"),
            coverOrigin = if (row.isNull("coverArt")) "" else row.optString("coverArt"))
    }

    suspend fun playlists(source: Source): List<Playlist> {
        val lists = json(source, "getPlaylists").optJSONObject("playlists")?.rows("playlist") ?: invalid()
        return lists.map { list ->
            currentCoroutineContext().ensureActive()
            val key = list.id()
            val detail = json(source, "getPlaylist", mapOf("id" to key)).optJSONObject("playlist") ?: invalid()
            val ids = detail.rows("entry").map { trackId(source.id, it.id()) }
            if (detail.optInt("songCount", ids.size) != ids.size) invalid()
            Playlist("sonic:" + trackId(source.id, key), source.id, list.text("name").ifBlank { "未命名歌单" },
                JSONArray(ids).toString(), key)
        }
    }

    fun cover(source: Source, id: String): ByteArray =
        request(source, "getCoverArt", mapOf("id" to id, "size" to "512")).use {
            val body = it.body ?: invalid()
            if (body.contentType()?.type != "image") invalid()
            body.byteStream().readBytesLimited(8 * 1024 * 1024)
        }

    fun reader(source: Source, id: String, size: Long, limit:Int=0) = httpRangeReader(if (limit==0 && size > 0) size else -1) { position ->
        request(source, "stream", sonicStreamParams(id,limit), position = position).also {
            val type = it.body?.contentType()
            if (type?.type == "text" || type?.subtype in setOf("json", "xml", "html")) {
                it.close()
                throw SonicError("未收到音频，请检查播放权限")
            }
        }
    }
}

internal fun sonicStreamParams(id:String,limit:Int):Map<String,String> =
    if(limit>0) mapOf("id" to id,"maxBitRate" to limit.toString(),"format" to "mp3")
    else mapOf("id" to id,"format" to "raw")
