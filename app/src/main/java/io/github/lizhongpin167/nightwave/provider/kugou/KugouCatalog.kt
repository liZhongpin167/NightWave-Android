package io.github.lizhongpin167.nightwave.provider.kugou

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

// Public catalog only. A catalog ID or an audio hash is not a playback entitlement.
internal enum class KgKind(val path: String) {
    SONG("song"), ARTIST("singer"), ALBUM("album"), PLAYLIST("special"), CHART("rank")
}

internal data class KgQuery(val kind: KgKind, val term: String = "", val collection: Long = 0) {
    init {
        require(if (collection > 0) term.isEmpty() && kind != KgKind.SONG
            else collection == 0L && term.isNotBlank() && term.length <= 120 && kind != KgKind.CHART)
    }

    fun url(page: Int): HttpUrl {
        require(page in 1..MAX_PAGES)
        val b = HttpUrl.Builder().scheme("https").host("mobileservice.kugou.com")
            .addPathSegments("api/v3")
        if (collection > 0) {
            b.addPathSegment(kind.path).addPathSegment("song")
                .addQueryParameter(kind.path + "id", collection.toString())
        } else {
            b.addPathSegment("search").addPathSegment(kind.path)
                .addQueryParameter("keyword", term).addQueryParameter("showtype", "0")
        }
        return b.addQueryParameter("page", page.toString()).addQueryParameter("pagesize", PAGE_SIZE.toString())
            .addQueryParameter("version", "9108").addQueryParameter("plat", "0").build()
    }

    companion object {
        const val PAGE_SIZE = 20
        const val MAX_PAGES = 100
    }
}

internal data class KgItem(
    val key: String, val title: String, val subtitle: String,
    val artwork: String = "", val duration: Int = 0, val size: Int? = null,
    val children: KgQuery? = null, val hash: String? = null, val vip: Boolean = false,
    val albumId: String = "", val catalogId: String = "", val artist: String = "", val album: String = ""
)
internal data class KgPage(val rows: List<KgItem>, val more: Boolean)
internal class KgUnavailable : IOException()

private val trackHash = Regex("[a-fA-F0-9]{32}")
private val markup = Regex("</?(?:em|em1|strong|b|font)(?: [^>]*)?>", RegexOption.IGNORE_CASE)

private fun JSONObject.label(field: String): String =
    (opt(field) as? String)?.take(512)?.replace(markup, "")?.trim().orEmpty()

internal fun kgCover(value: String?): String {
    val raw = value.orEmpty().trim().replace("\\/", "/").replace("&amp;", "&")
        .replace("{size}", "500").replace("%7Bsize%7D", "500", ignoreCase = true)
    val url = (if (raw.startsWith("//")) "https:$raw" else raw).toHttpUrlOrNull() ?: return ""
    if (!url.host.endsWith(".kugou.com") || url.username.isNotEmpty() || url.password.isNotEmpty() ||
        url.port != (if (url.isHttps) 443 else 80)) return ""
    return url.newBuilder().scheme("https").port(443).build().toString()
}

private fun JSONObject.cover(): String {
    for (obj in listOfNotNull(this, optJSONObject("album_info"), optJSONObject("albuminfo"),
        optJSONObject("trans_param"), optJSONObject("TransParam"), optJSONObject("audio_info"))) {
        for (key in listOf("sizable_cover", "Image", "image", "imgurl", "ImgUrl", "cover",
            "album_sizable_cover", "cd_url", "union_cover", "album_img", "img", "pic")) {
            val url = kgCover(obj.label(key))
            if (url.isNotBlank()) return url
        }
    }
    return ""
}

private fun JSONObject.item(kind: KgKind): KgItem? {
    if (kind != KgKind.SONG) {
        val id = optLong(kind.path + "id", 0)
        val name = label(kind.path + "name")
        if (id <= 0 || name.isEmpty()) return null
        val by = if (kind == KgKind.PLAYLIST) label("nickname") else if (kind == KgKind.ALBUM) label("singername") else ""
        return KgItem("kugou:${kind.path}:$id", name, by, cover(),
            size = optInt("songcount", -1).takeIf { it >= 0 }, children = KgQuery(kind, collection = id))
    }
    val file = label("filename")
    val name = label("songname").ifBlank { file.substringAfter(" - ").trim() }
    val artist = label("singername").ifBlank { file.substringBefore(" - ", "").trim() }
    val album = label("album_name").ifBlank { label("albumname") }
    val hash = label("hash").takeIf(trackHash::matches)?.uppercase()
    val albumId = optLong("album_id", optLong("albumid", 0L)).coerceAtLeast(0L)
    val id = optLong("album_audio_id", 0L).takeIf { it > 0 }?.toString()
        ?: hash?.let { "$albumId:$it" } ?: return null
    if (name.isEmpty()) return null
    // Catalog label only, independent of the signed-in user's membership or playback rights.
    val pay = optInt("pay_type", optInt("paytype", optInt("PayType", 0)))
    val privilege = optInt("privilege", optInt("Privilege", 0))
    val vip = (pay > 0 && (pay and 1) != 0) || privilege == 8 || privilege == 10
    return KgItem("kugou:song:$id", name, listOf(artist, album).filter(String::isNotBlank).joinToString(" · "),
        cover(), optInt("duration", 0).coerceIn(0, 86400), hash = hash, vip = vip,
        albumId = albumId.takeIf { it > 0 }?.toString().orEmpty(),
        catalogId = optLong("album_audio_id").takeIf { it > 0 }?.toString().orEmpty(),
        artist = artist, album = album)
}

internal fun parseKgPage(query: KgQuery, page: Int, body: String): KgPage {
    val json = try { JSONObject(body) } catch (_: org.json.JSONException) { throw KgUnavailable() }
    if (json.optInt("status", 0) != 1) throw KgUnavailable()
    val data = json.optJSONObject("data")
    val items = data?.optJSONArray("info") ?: json.optJSONArray("data") ?: throw KgUnavailable()
    val total = data?.optInt("total", -1) ?: -1
    val kind = if (query.collection == 0L) query.kind else KgKind.SONG
    val rows = (0 until items.length()).mapNotNull { items.optJSONObject(it)?.item(kind) }
    if (items.length() > 0 && rows.isEmpty()) throw KgUnavailable()
    return KgPage(rows, data != null && page < KgQuery.MAX_PAGES && items.length() >= KgQuery.PAGE_SIZE &&
        (total < 0 || page * KgQuery.PAGE_SIZE < total))
}

internal data class KgChart(val id: Long, val name: String, val frequency: String) {
    val daily get() = frequency in setOf("每天", "每日", "每日更新", "每天更新", "日更")
}

internal fun parseKgCharts(body: String): List<KgChart> {
    val json = try { JSONObject(body) } catch (_: org.json.JSONException) { throw KgUnavailable() }
    if (json.optInt("status", 0) != 1) throw KgUnavailable()
    val items = json.optJSONObject("data")?.optJSONArray("info") ?: json.optJSONArray("data") ?: throw KgUnavailable()
    return (0 until items.length()).mapNotNull { index ->
        val item = items.optJSONObject(index) ?: return@mapNotNull null
        val id = item.optLong("rankid", 0)
        val name = item.label("rankname")
        if (id <= 0 || name.isBlank()) return@mapNotNull null
        KgChart(id, name, item.label("update_frequency"))
    }.distinctBy { it.id }.ifEmpty { throw KgUnavailable() }
}

internal class KugouCatalog(private val client: OkHttpClient = http) {
    suspend fun fetch(query: KgQuery, page: Int) = load(query.url(page)) { parseKgPage(query, page, it) }

    suspend fun charts(): List<KgChart> {
        val url = HttpUrl.Builder().scheme("https").host("mobileservice.kugou.com")
            .addPathSegments("api/v3/rank/list").addQueryParameter("showtype", "2")
            .addQueryParameter("version", "9108").addQueryParameter("plat", "0").build()
        return load(url, ::parseKgCharts)
    }

    private suspend fun <T> load(url: HttpUrl, parse: (String) -> T): T = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(Request.Builder().url(url).header("Accept", "application/json").build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) {
                try {
                    val result = response.use {
                        if (!it.isSuccessful) throw KgUnavailable()
                        val source = it.body?.source() ?: throw KgUnavailable()
                        if (source.request(2_097_153L)) throw KgUnavailable()
                        parse(source.readUtf8())
                    }
                    continuation.resume(result)
                } catch (e: IOException) { continuation.resumeWithException(e) }
            }
        })
    }

    private companion object {
        val http = OkHttpClient.Builder().followRedirects(false).cookieJar(CookieJar.NO_COOKIES)
            .callTimeout(15, TimeUnit.SECONDS).build()
    }
}
