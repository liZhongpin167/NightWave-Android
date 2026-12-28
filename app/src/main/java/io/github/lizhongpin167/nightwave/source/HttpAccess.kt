package io.github.lizhongpin167.nightwave.source

import io.github.lizhongpin167.nightwave.data.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

class HttpAccess(private val password: (String) -> String) {
    constructor(secrets: Secrets) : this({ secrets.read(it).optString("password") })
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    fun sameOrigin(a: HttpUrl, b: HttpUrl) = a.scheme == b.scheme && a.host == b.host && a.port == b.port
    fun request(source: Source, url: String, method: String = "GET", body: RequestBody? = null,
                headers: Map<String, String> = emptyMap()): Response {
        val origin = source.endpoint.toHttpUrl()
        var target = origin.resolve(url) ?: throw IOException("地址无效")
        repeat(6) {
            val builder = Request.Builder().url(target).method(method, body)
            headers.forEach { (k, v) -> if(k != "Authorization" || sameOrigin(origin, target)) builder.header(k, v) }
            if(source.username.isNotEmpty() && sameOrigin(origin, target)) {
                builder.header("Authorization", Credentials.basic(source.username, password(source.id)))
            }
            val response = client.newCall(builder.build()).execute()
            if(response.code in setOf(301, 302, 303, 307, 308)) {
                val location = response.header("Location")
                val next = location?.let { target.resolve(it) }
                response.close()
                // All connection credentials are scoped to the configured origin.
                if(next == null || !sameOrigin(origin, next)) throw IOException("服务器重定向到了其他地址，请直接填写最终地址")
                target = next
            } else return response
        }
        throw IOException("服务器重定向次数过多")
    }
    fun bytes(source: Source, url: String, limit: Long = 2 * 1024 * 1024): ByteArray {
        request(source, url).use { response ->
            if(!response.isSuccessful) throw IOException("读取失败（HTTP ${response.code}）")
            val body = response.body ?: throw IOException("服务器没有返回内容")
            if(body.contentLength() > limit) throw IOException("内容超过大小限制")
            body.byteStream().use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while(true) { val n = input.read(buffer); if(n < 0) break; output.write(buffer, 0, n); if(output.size() > limit) throw IOException("内容超过大小限制") }
                return output.toByteArray()
            }
        }
    }
    fun reader(source: Source, url: String, size: Long): RandomReader = httpRangeReader(size) { position ->
        request(source, url, headers = mapOf("Range" to "bytes=$position-", "Accept-Encoding" to "identity"))
    }
}

internal fun httpRangeReader(size: Long, openRange: (Long) -> Response): RandomReader =
    object : RandomReader {
        override var length = size
        private var response: Response? = null
        private var input: InputStream? = null
        private var cursor = -1L
        @Synchronized override fun readAt(position: Long, buffer: ByteArray, offset: Int, count: Int): Int {
            if(count == 0) return 0
            if(length > 0 && position >= length) return -1
            if(cursor != position || input == null) {
                close()
                val next = openRange(position)
                if(!next.isSuccessful) { next.close(); throw IOException("音频读取失败（HTTP ${next.code}）") }
                if(position > 0 && next.code != 206) { next.close(); throw IOException("服务器不支持定位读取，请先下载再播放") }
                if(next.code == 206) {
                    val range = next.header("Content-Range")
                    if(range == null || !range.startsWith("bytes $position-")) { next.close(); throw IOException("服务器返回了错误的音频范围") }
                    range.substringAfterLast('/').toLongOrNull()?.let { length = it }
                } else if(length <= 0) length = next.body?.contentLength() ?: -1
                response = next; input = next.body?.byteStream(); cursor = position
            }
            val n = input?.read(buffer, offset, count) ?: -1
            if(n > 0) cursor += n
            return n
        }
        @Synchronized override fun close() { input?.close(); response?.close(); input = null; response = null; cursor = -1 }
    }
