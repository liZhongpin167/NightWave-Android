package io.github.lizhongpin167.nightwave.orbit

import com.google.gson.annotations.SerializedName
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.net.ssl.HttpsURLConnection

const val REDIRECT = "io.nightwave.orbitlab.nw://callback"
private const val ACCOUNTS = "https://accounts.spotify.com"
internal const val API = "https://api.spotify.com/v1"
private val random = SecureRandom()
private fun encode(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
private fun nonce() = encode(ByteArray(48).also(random::nextBytes))
internal fun form(vararg pairs: Pair<String,String>) = pairs.joinToString("&") {
    it.first + "=" + URLEncoder.encode(it.second, "UTF-8").replace("+", "%20")
}

internal fun validClientId(id: String) = id.length == 32 && id.all { it in '0'..'9' || it in 'a'..'f' }

class CallbackIssue(tag: String, reason: String) : IllegalArgumentException("$tag · $reason")

class Login(val id: String, private val verifier: String = nonce(), private val state: String = nonce(), val remoteRequested:Boolean=false,val webRequested:Boolean=false,val streamRequested:Boolean=false, val extra:Set<String> = emptySet()) {
    init { require(validClientId(id)) }
    private var used = false
    fun authorize() = "$ACCOUNTS/authorize?" + form(
        "response_type" to "code", "client_id" to id, "redirect_uri" to REDIRECT,
        "scope" to ("user-library-read playlist-read-private playlist-read-collaborative" +
            (if(remoteRequested) " app-remote-control" else "") +
            (if(webRequested || streamRequested) " user-read-playback-state user-modify-playback-state" else "") +
            (if(streamRequested) " streaming $TASTE $HISTORY_READ" else "") +
            extra.intersect(EDIT_SCOPES).joinToString("") { " $it" }),
        "state" to state, "code_challenge_method" to "S256",
        "code_challenge" to encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray())),
        "show_dialog" to "true"
    )

    // Browser may serialize an empty path as "/" or append an empty fragment.
    // Keep the registered redirect_uri identical at authorization and exchange.
    fun accept(url: String): String? {
        if (used) throw CallbackIssue("R1", "这次授权已经使用，请重新登录")
        val u = try { URI(url) } catch (_: java.net.URISyntaxException) {
            throw CallbackIssue("R2", "浏览器返回的链接格式异常")
        }
        if (u.scheme != "io.nightwave.orbitlab.nw" || u.rawAuthority != "callback" ||
            u.rawPath !in listOf("", "/")) throw CallbackIssue("R3", "返回地址与应用不一致")
        if (!u.rawFragment.isNullOrEmpty()) throw CallbackIssue("R4", "返回链接有额外片段")
        val fields = mutableMapOf<String,String>()
        val query = u.rawQuery ?: throw CallbackIssue("R5", "返回链接缺少授权参数")
        for (field in query.split('&')) {
            if (field.isEmpty()) continue
            val pair = field.split('=', limit = 2)
            if (pair.size != 2) throw CallbackIssue("R6", "返回参数格式异常")
            val key = URLDecoder.decode(pair[0], "UTF-8")
            if (key.isEmpty() || key in fields) throw CallbackIssue("R7", "返回参数为空或重复")
            fields[key] = URLDecoder.decode(pair[1], "UTF-8")
        }
        if ("state" !in fields) throw CallbackIssue("R8", "授权请求标识丢失")
        if (fields["state"] != state) throw CallbackIssue("R9", "这不是本次登录的回调，请关闭旧授权页")
        if (("code" in fields) == ("error" in fields) || fields["code"]?.isBlank() == true)
            throw CallbackIssue("R10", "没有收到唯一有效的授权结果")
        used = true
        return fields["code"]
    }

    fun exchange(code:String) = grant(request("$ACCOUNTS/api/token",body=form(
        "client_id" to id, "grant_type" to "authorization_code", "code" to code,
        "redirect_uri" to REDIRECT, "code_verifier" to verifier
    )))
}

class Grant(val access:String, val refresh:String, val scopes:String, val expires:Long) {
    val web get()=scopes.split(" ").containsAll(listOf("user-read-playback-state","user-modify-playback-state"))
    val streaming get()="streaming" in scopes.split(" ")
    val sdk get()="app-remote-control" in scopes.split(" ")
}
fun grant(j:JsonObject, old:String="", scopes:String="", now:Long=System.currentTimeMillis())=Grant(
    j.get("access_token").asString.also{require(it.isNotBlank())},
    j.str("refresh_token")?.takeIf{it.isNotBlank()} ?: old, j.str("scope") ?: scopes,
    now+1000L*(j.str("expires_in")?.toLongOrNull() ?: 3600L)
)
fun renew(id:String, previous:Grant)=grant(request("$ACCOUNTS/api/token",body=form(
    "client_id" to id,"grant_type" to "refresh_token","refresh_token" to previous.refresh
)),previous.refresh,previous.scopes)

class HttpError(val status:Int,val retry:Int?,val quota:Boolean=false):IOException()

internal fun retrySeconds(value:String?, now:Long=System.currentTimeMillis()):Int? {
    val header=value?.trim() ?: return null
    header.toLongOrNull()?.let { return it.coerceIn(1L,Int.MAX_VALUE.toLong()).toInt() }
    val deadline=runCatching {
        java.time.ZonedDateTime.parse(header,java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
            .toInstant().toEpochMilli()
    }.getOrNull() ?: return null
    return ((deadline-now+999L)/1000L).coerceIn(1L,Int.MAX_VALUE.toLong()).toInt()
}
internal fun quotaExceeded(body:String) = runCatching {
    com.google.gson.JsonParser.parseString(body).asJsonObject.obj("error")?.str("reason") == "QUOTA_EXCEEDED"
}.getOrDefault(false)
internal fun request(url:String,bearer:String?=null,body:String?=null,
                     method:String=if(body==null) "GET" else "POST",contentType:String?=null,
                     onConnect:((HttpsURLConnection)->Unit)?=null):JsonObject {
    val conn=URL(url).openConnection() as HttpsURLConnection
    try {
        onConnect?.invoke(conn)
        conn.instanceFollowRedirects=false
        conn.useCaches=false
        conn.connectTimeout=5000
        conn.readTimeout=6500
        conn.requestMethod=method
        if(bearer!=null) conn.setRequestProperty("Authorization","Bearer $bearer")
        if(method!="GET"){
            val bytes=body.orEmpty().toByteArray()
            conn.setRequestProperty("Content-Type",contentType ?: if(bearer==null) "application/x-www-form-urlencoded" else "application/json")
            conn.doOutput=true
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use{it.write(bytes)}
        }
        val status=conn.responseCode
        if (status !in 200..299) {
            val quota = status == 429 && runCatching {
                conn.errorStream?.bufferedReader()?.use { reader ->
                    val buf = CharArray(4096)
                    var count = 0
                    while (count < buf.size) {
                        val n = reader.read(buf,count,buf.size-count)
                        if (n <= 0) break
                        count += n
                    }
                    count > 0 && quotaExceeded(String(buf,0,count))
                } == true
            }.getOrDefault(false)
            throw HttpError(status,retrySeconds(conn.getHeaderField("Retry-After")),quota)
        }
        // Playback writes have no JSON payload contract. Verify through GET /me/player.
        if(status==204 || method!="GET" && url.startsWith("$API/me/player/")) return JsonObject()
        val response = conn.inputStream.bufferedReader().use { it.readText() }
        return decodeResponse(response)
    } finally {conn.disconnect()}
}

internal fun decodeResponse(body: String): JsonObject {
    if(body.isBlank()) return JsonObject()
    val value = JsonParser.parseString(body)
    return when {
        value.isJsonObject -> value.asJsonObject
        value.isJsonArray -> JsonObject().apply { add("items",value) }
        else -> throw Incomplete()
    }
}

// Rank by usable square crop, not array order. Do not invent a larger CDN URL.
// Keep the first usable entry on equal scores or when dimensions are unavailable.
fun JsonObject.art(): String? {
    val images = get("images")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
    var best: String? = null
    var bestSide = -1
    for (entry in images) {
        if (!entry.isJsonObject) continue
        val image = entry.asJsonObject
        val url = image.get("url")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
            ?.asString?.takeIf { it.isNotBlank() && !it.any(Char::isWhitespace) } ?: continue
        val width = image.str("width")?.toIntOrNull() ?: 0
        val height = image.str("height")?.toIntOrNull() ?: 0
        val side = minOf(width, height).coerceAtLeast(0)
        if (side > bestSide) {
            best = url
            bestSide = side
        }
    }
    return best
}
enum class Library(val route: String, val title: String) {
    SAVED("tracks", "喜欢的歌曲"), LISTS("playlists", "我的歌单")
}
data class Row(
    @field:SerializedName("title", alternate = ["a"]) val title: String,
    @field:SerializedName("subtitle", alternate = ["b"]) val subtitle: String,
    @field:SerializedName("uri", alternate = ["c"]) val uri: String?,
    @field:SerializedName("image", alternate = ["d"]) val image:String?=null,
    @field:SerializedName("duration", alternate = ["e"]) val duration:Int=0,
    @field:SerializedName("album", alternate = ["f"]) val album:String?=null,
    @field:SerializedName("artistUris", alternate = ["g"]) val artistUris:List<String>?=null,
    @field:SerializedName("albumUri", alternate = ["h"]) val albumUri:String?=null,
    @field:SerializedName("ownerId", alternate = ["i"]) val ownerId:String?=null,
    @field:SerializedName("snapshot") val snapshot:String?=null,
    @field:SerializedName("addedAt") val addedAt:String?=null,
    val playedAt:String?=null,
    val playedFrom:String?=null
)
data class Page(val rows: List<Row>, val offset: Int, val total: Int, val next: Int?)
const val LIMIT = 50
fun JsonObject.str(k: String) = get(k)?.takeIf { it.isJsonPrimitive }?.asString
fun JsonObject.obj(k: String) = get(k)?.takeIf { it.isJsonObject }?.asJsonObject

fun parsePage(type: Library, j: JsonObject): Page {
    val start = j.get("offset").asInt
    val total = j.get("total").asInt
    val list = j.getAsJsonArray("items").map { item ->
        val entry = item.takeIf { it.isJsonObject }?.asJsonObject
        val song = type == Library.SAVED
        val value = if (song) entry?.obj("track") ?: entry?.obj("item") else entry
        val title = value?.str("name") ?: "内容不可用"
        val description = if (song) {
            value?.get("artists")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull {
                if (it.isJsonObject) it.asJsonObject.str("name") else null
            }?.joinToString(" / ")
        } else value?.obj("owner")?.str("display_name")
        val kind = if (song) "track" else "playlist"
        val uri = value?.str("uri")?.takeIf {
            it.matches(Regex("spotify:$kind:[a-zA-Z0-9]{22}")) &&
                value.str("is_local") != "true" && entry?.str("is_local") != "true" &&
                value.str("is_playable") != "false"
        }
        Row(title, if (uri == null) "当前不可直接播放" else description.orEmpty(), uri,
            (if(song)value?.obj("album") else value)?.art(),value?.str("duration_ms")?.toIntOrNull() ?: 0,
            value?.obj("album")?.str("name"),
            value?.entriesOf("artists")?.mapNotNull{it.str("uri")}?.takeIf{it.isNotEmpty()},
            value?.obj("album")?.str("uri"),value?.obj("owner")?.str("id"),
            value?.str("snapshot_id"),entry?.str("added_at"))
    }
    // Never pass a bearer token to a server-provided next URL.
    val next = if (!j.str("next").isNullOrEmpty() && list.isNotEmpty()) start + list.size else null
    return Page(list, start, total, next)
}

class Incomplete:IOException()
data class Shelf(
    @field:SerializedName("rows", alternate = ["a"]) val rows:List<Row>,
    @field:SerializedName("pages", alternate = ["b"]) val pages:Int,
    @field:SerializedName("total", alternate = ["c"]) val total:Int
)
inline fun collectPages(fetch:(Int)->Page):Shelf {
    val rows=ArrayList<Row>()
    var total=-1
    var pages=0
    do {
        val page=fetch(rows.size)
        if(total<0) total=page.total
        if(page.offset!=rows.size || page.total!=total || total<0) throw Incomplete()
        rows.addAll(page.rows)
        pages++
        if(page.next==null){
            if(rows.size!=total) throw Incomplete()
            return Shelf(rows,pages,total)
        }
        if(page.next!=rows.size || page.rows.isEmpty() || rows.size>=total) throw Incomplete()
    } while(true)
}

// Search returns raw tracks; saved-library entries wrap each track in an item.
internal fun catalogRows(data:JsonObject):List<Row>{
    val tracks=data.obj("tracks")?:throw Incomplete()
    val items=tracks.getAsJsonArray("items")?:throw Incomplete()
    return parsePage(Library.SAVED,JsonObject().apply {
        addProperty("offset",0);addProperty("total",items.size())
        add("items",com.google.gson.JsonArray().apply {
            for(track in items)if(track.isJsonObject)add(JsonObject().apply{add("track",track)})
        })
    }).rows
}
