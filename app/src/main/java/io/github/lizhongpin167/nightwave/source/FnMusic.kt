package io.github.lizhongpin167.nightwave.source

import io.github.lizhongpin167.nightwave.data.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.json.JSONArray
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

// Direct fnOS Music v1 protocol: https://github.com/seasonyuu/FnMusic/blob/main/api.md
// Only same-origin calls; no Basic auth or NAS library mutations.
internal class FnMusic(
    private val vpnSockets: (String) -> javax.net.SocketFactory? = { null },
    private val savedToken: (String) -> String
) {
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).build()
    private val random = SecureRandom()
    private val sessions = ConcurrentHashMap<String, String>()

    private val pinned = ConcurrentHashMap<String, Pair<String, OkHttpClient>>()
    fun forget(id: String) { sessions.remove(id); pinned.remove(id) }

    private fun digest(text: String, algorithm: String = "MD5"): String =
        MessageDigest.getInstance(algorithm).digest(text.toByteArray()).joinToString("") {
            (it.toInt() and 255).toString(16).padStart(2, '0')
        }

    private fun call(source: Source, route: String, query: Map<String, String> = emptyMap(),
                     token: String? = null, body: String? = null, position: Long? = null): Response {
        require(source.kind == SourceKind.FNMUSIC.name)
        val url = source.endpoint.toHttpUrl().newBuilder().addPathSegments("music/api/v1/$route")
        val sorted = query.toSortedMap()
        sorted.forEach { (key, value) -> url.addQueryParameter(key, value) }
        val target = url.build()
        val nonce = 100000 + random.nextInt(900000)
        val time = System.currentTimeMillis()
        val data = body ?: sorted.entries.joinToString("&") { "${it.key}=${it.value}" }
        val sign = digest("NDzZTVxnRKP8Z0jXg1VAMonaG8akvh_${target.encodedPath}_${nonce}_${time}_" +
            "${digest(data)}_6D5602D4-A342-4799-A0F0-BB795E7167D0")
        val request = Request.Builder().url(target).header("authx", "nonce=$nonce&timestamp=$time&sign=$sign")
        if (body != null) request.post(body.toRequestBody("application/json".toMediaType()))
        if (token != null) request.header("Cookie", "music-token=" + URLEncoder.encode(token, "UTF-8").replace("+", "%20"))
        if (position != null) request.header("Range", "bytes=$position-").header("Accept-Encoding", "identity")
        val connection = if (!target.isHttps && isSharedV4(target.host)) {
            require(!source.fnNas && route != "sys/config" && route != "user/auth-login") {
                "VPN 内网 HTTP 仅支持音乐独立账号"
            }
            val sockets = vpnSockets(target.host)
                ?: throw IOException("飞牛 / 听屿未找到 VPN 路由，请连接 Tailscale 并允许NightWave使用 VPN")
            client.newBuilder().proxy(java.net.Proxy.NO_PROXY).socketFactory(sockets).build()
        } else if (source.hostKey.isBlank()) client else {
            require(!source.fnNas && source.hostKey.startsWith("${source.endpoint}|"))
            pinned[source.id]?.takeIf { it.first == source.hostKey }?.second
                ?: FnCertificate.client(client, source.endpoint, source.hostKey).also {
                    pinned[source.id] = source.hostKey to it
                }
        }
        return connection.newCall(request.build()).execute()
    }

    private fun Response.limitedBytes(): ByteArray {
        val input = body?.source() ?: throw IOException("飞牛音乐没有返回数据")
        if (input.request(4L * 1024 * 1024 + 1)) throw IOException("飞牛音乐响应过大")
        return input.readByteArray()
    }

    private fun Response.data(login: Boolean = false): JSONObject = use {
        if (!isSuccessful) throw IOException("飞牛音乐 HTTP $code")
        val json = try { JSONObject(limitedBytes().toString(Charsets.UTF_8)) }
            catch (_: org.json.JSONException) { throw IOException("未收到飞牛音乐数据，请检查端口和服务") }
        if (json.optInt("code", -1) != 0) throw IOException(
            if (login) "飞牛音乐登录失败，请检查账号、密码和音乐权限" else "飞牛音乐拒绝了请求，请检查权限或服务版本")
        json.optJSONObject("data") ?: throw IOException("飞牛音乐数据格式不匹配")
    }

    private fun login(source: Source, secret: String): String {
        require(secret.isNotEmpty()) { "请输入飞牛密码" }
        val payload = JSONObject().put("username", source.username).put("password", digest(secret, "SHA-256"))
            .put("deviceId", trackId(source.id, "fnmusic").take(32)).toString()
        val result = call(source, "user/password-login", body = payload).data(login = true)
        return result.text("userToken").ifBlank { throw IOException("飞牛音乐未返回会话") }
    }

    fun signInUrl(endpoint: String): HttpUrl {
        val origin = endpoint.toHttpUrl()
        val server = Source("", "", SourceKind.FNMUSIC.name, endpoint)
        val cfg = call(server, "sys/config").data().optJSONObject("nasOAuth")
        val client = cfg?.text("clientId").orEmpty()
        require(client.isNotEmpty()) { "未启用 NAS 授权，请检查飞牛音乐或选择独立账号" }
        val login = cfg?.text("url").orEmpty().ifBlank { endpoint }.toHttpUrl()
        require(sameServer(origin, login)) { "授权页与填写地址不同，请使用飞牛的实际登录地址" }
        return login.newBuilder().addPathSegment("signin").addQueryParameter("client_id", client)
            .addQueryParameter("redirect_uri", origin.resolve("/music/oauth/result").toString())
            .addQueryParameter("app_name", "飞牛音乐").build()
    }

    fun sameServer(origin: HttpUrl, url: HttpUrl) = origin.scheme == url.scheme && origin.host == url.host &&
        origin.port == url.port && url.username.isEmpty() && url.password.isEmpty()

    fun exchange(source: Source, code: String): Pair<String, String> {
        require(code.isNotBlank()) { "没有收到飞牛授权码" }
        val payload = JSONObject().put("code", code).put("deviceId", trackId(source.id, "fnmusic").take(32))
        val data = call(source, "user/auth-login", body = payload.toString()).data()
        val token = data.text("userToken").ifBlank { throw IOException("飞牛授权没有返回会话") }
        val user = data.optJSONObject("user") ?: throw IOException("飞牛未返回账号信息")
        val account = user.text("guid").ifBlank { user.text("username") }
        require(account.isNotBlank()) { "无法区分飞牛账号，请检查飞牛音乐版本" }
        val identity = "fn-nas:" + trackId(source.id, account)
        require(!source.fnNas || source.serviceSource.removeSuffix(":keep") == identity) { "这是另一个飞牛账号，请单独添加来源" }
        probe(source, token)
        return identity to token
    }

    // Check both authentication and read permission before replacing an existing connection.
    fun verify(source: Source, secret: String): String =
        login(source, secret).also { probe(source, it) }

    fun activate(source: Source, token: String) {
        require(token.isNotEmpty())
        sessions[source.id] = token
    }

    private fun probe(source: Source, token: String) {
        val probe = call(source, "track/list", mapOf("size" to "1", "page" to "1"), token).data()
        checkPage(probe)
    }

    private fun get(source: Source, route: String, query: Map<String, String>, position: Long? = null): Response {
        val token = sessions[source.id] ?: if (source.fnKeep) {
            savedToken(source.id).also { if (it.isNotBlank()) sessions.putIfAbsent(source.id, it) }
        } else ""
        if (token.isBlank()) throw IOException("请在来源中重新授权飞牛音乐")
        val response = call(source, route, query, token, position = position)
        val json = response.body?.contentType()?.subtype == "json"
        val expired = response.code == 401 || (json && runCatching {
            JSONObject(response.peekBody(2048).string()).optInt("code") == 99999
        }.getOrDefault(false))
        if (expired) {
            response.close()
            sessions.replace(source.id, token, "")
            throw IOException("飞牛音乐授权失效，请在来源中重新授权")
        }
        return response
    }

    private fun checkPage(data: JSONObject): Int {
        val total = data.optInt("total", -1)
        if (total < 0 || data.optJSONArray("list") == null) throw IOException("飞牛曲库格式不匹配")
        return total
    }

    // Hear Isle synthesizes a filename from the track GUID for chart-only entries.
    // Do not filter arbitrary hashed filenames, real paths, or songs merely lacking art.
    private fun isChartStream(row: JSONObject): Boolean {
        val guid = row.text("guid")
        val path = row.optJSONObject("audioSpec")?.text("path") ?: return false
        if (guid.isBlank() || path.indexOf('.') != 32 || path.length <= 33 || '/' in path || '\\' in path) return false
        return path.take(32) == digest(guid, "SHA-256").take(32)
    }

    suspend fun scan(source: Source, stamp: Long, save: suspend (List<Track>) -> Unit) {
        val seen = HashSet<String>()
        pages(source, "track/list", mapOf("sort" to "createdAt,desc")) { rows ->
            val localRows = rows.filterNot(::isChartStream)
            if (localRows.isNotEmpty()) save(localRows.map { row ->
                val track = parseTrack(source.id, row, stamp)
                if (!seen.add(track.remoteId)) throw IOException("飞牛曲库分页重复，请重新扫描")
                track
            })
        }
    }

    private suspend fun pages(source: Source, route: String, query: Map<String, String>,
                              consume: suspend (List<JSONObject>) -> Unit) {
        var count = 0
        var page = 1
        var expected = -1
        do {
            currentCoroutineContext().ensureActive()
            val data = get(source, route, query + mapOf("page" to page.toString(), "size" to "100")).data()
            val total = checkPage(data)
            val rows = data.getJSONArray("list")
            if (page == 1) expected = total
            if (total != expected || count + rows.length() > expected ||
                (rows.length() == 0 && count < expected)) throw IOException("飞牛曲库分页已变化，请重新扫描")
            currentCoroutineContext().ensureActive()
            if (rows.length() > 0) consume(List(rows.length()) { rows.optJSONObject(it) ?: throw IOException("飞牛列表格式错误") })
            count += rows.length()
            page++
        } while (count < expected)
    }

    // Don't replace cached playlists until every page is available. Local playlists have UUID ids.
    suspend fun playlists(source: Source): List<Playlist> {
        val result = mutableListOf<Playlist>()
        suspend fun add(key: String, name: String, route: String, query: Map<String, String>) {
            val ids = linkedSetOf<String>()
            pages(source, route, query) { rows ->
                for (row in rows) {
                    if (isChartStream(row)) continue
                    val guid = row.text("guid").ifBlank { throw IOException("飞牛歌单缺少歌曲标识") }
                    if (!ids.add(trackId(source.id, guid))) throw IOException("飞牛歌单分页重复")
                }
            }
            result.add(Playlist("fnmusic:" + trackId(source.id, key), source.id, name, JSONArray(ids.toList()).toString(), key))
        }
        add("likes", "喜欢的歌曲", "favorite-track/list", mapOf("sort" to "favoriteAt,desc"))
        val lists = linkedMapOf<String, String>()
        pages(source, "playlist/list", emptyMap()) { rows ->
            for (row in rows) {
                val guid = row.text("guid")
                if (guid.startsWith("fnchart-")) continue
                if (guid.isBlank() || guid in lists) throw IOException("飞牛歌单标识缺失或重复")
                lists[guid] = row.text("name").ifBlank { "未命名歌单" }
            }
        }
        for ((guid, name) in lists) {
            add("list:$guid", name, "track/playlist-detail/list", mapOf("playlistGUID" to guid))
        }
        return result
    }

    private fun JSONObject.text(key: String) = (opt(key) as? String).orEmpty().trim()

    private fun parseTrack(id: String, row: JSONObject, stamp: Long): Track {
        val guid = row.text("guid").ifBlank { throw IOException("飞牛曲目缺少标识") }
        val spec = row.optJSONObject("audioSpec") ?: JSONObject()
        val album = row.optJSONObject("album") ?: JSONObject()
        val artists = row.optJSONArray("artists")
        val names = (0 until (artists?.length() ?: 0)).mapNotNull { artists?.optJSONObject(it)?.text("name") }
            .filter(String::isNotBlank).joinToString(" / ")
        val file = spec.text("path").substringAfterLast('/')
        val cover = row.text("coverId").ifBlank { album.text("coverId") }
        val track = Track(trackId(id, guid), id, remoteId = guid, path = guid,
            title = row.text("title").ifBlank { file.substringBeforeLast('.').ifBlank { "未命名歌曲" } },
            artist = names.ifBlank { "未知歌手" }, album = album.text("name").ifBlank { "未知专辑" },
            duration = row.optLong("duration").takeIf { it > 0 } ?: spec.optLong("duration"),
            size = spec.optLong("size").coerceAtLeast(0), scan = stamp, fileName = file,
            format = spec.text("format").ifBlank { file.substringAfterLast('.', "") }.uppercase(),
            bitrate = spec.optLong("bitrate"), sampleRate = spec.optLong("sampleRate"), coverOrigin = cover)
        // No coverId can mean artwork is embedded, not that the track is complete.
        return track
    }

    fun cover(source: Source, id: String): ByteArray =
        get(source, "static/cover", mapOf("coverId" to id, "size" to "512")).use {
            if (!it.isSuccessful || it.body?.contentType()?.type != "image") throw IOException("飞牛封面不可用")
            it.limitedBytes()
        }

    fun lyrics(source: Source, guid: String): String {
        val data = get(source, "lyric/list", mapOf("trackGUID" to guid)).data()
        val rows = data.optJSONArray("list") ?: return ""
        val lyrics = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.filter { it.text("content").isNotEmpty() }
        return (lyrics.find { it.text("guid") == data.text("preferred") } ?: lyrics.firstOrNull())?.text("content").orEmpty()
    }

    fun reader(source: Source, guid: String, size: Long) = httpRangeReader(size) { position ->
        get(source, "track/stream", mapOf("guid" to guid), position).also {
            if (it.body?.contentType()?.let { type -> type.type == "text" || type.subtype == "json" } == true) {
                it.close()
                throw IOException("飞牛音乐未返回音频")
            }
        }
    }
}
