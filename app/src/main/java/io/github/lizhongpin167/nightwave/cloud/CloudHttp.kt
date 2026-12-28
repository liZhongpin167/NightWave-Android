package io.github.lizhongpin167.nightwave.cloud

import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.*
import java.util.concurrent.TimeUnit

internal object CloudHttp {
    fun publicAddress(ip: InetAddress): Boolean {
        if (ip.isAnyLocalAddress || ip.isLoopbackAddress || ip.isLinkLocalAddress ||
            ip.isSiteLocalAddress || ip.isMulticastAddress) return false
        val b = ip.address.map { it.toInt() and 255 }
        if (b.size == 16) return b[0] in 32..63 && !(b[0]==32 && b[1] in 1..2)
        return b[0] in 1..223 && !(b[0]==100 && b[1] in 64..127) &&
            !(b[0]==198 && b[1] in 18..19) && !(b[0]==192 && b[1]==0)
    }

    private val base = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
        .dns(object : Dns {
            override fun lookup(hostname: String) = Dns.SYSTEM.lookup(hostname)
                .also { if (!it.all(::publicAddress)) throw UnknownHostException("插件禁止访问内网") }
        }).followSslRedirects(false).connectTimeout(5,TimeUnit.SECONDS)
        .readTimeout(10,TimeUnit.SECONDS).build()

    fun checkUrl(url: HttpUrl, hosts: Set<String>?) {
        if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            (hosts != null && url.host !in hosts)) throw IOException("未授权的地址")
    }

    fun client(hosts: Set<String>?) = base.newBuilder()
        .addInterceptor { checkUrl(it.request().url, hosts); it.proceed(it.request()) }
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            checkUrl(request.url,hosts)
            val response = chain.proceed(request)
            val target = response.header("Location")?.let { request.url.resolve(it) }
            if (response.isRedirect && target != null && target.host != request.url.host) {
                response.close()
                throw IOException("禁止跨域重定向")
            }
            response
        }.build()

    fun fetch(url: String) = read(Request.Builder().url(url).build(),null).second
    private fun read(request: Request, hosts: Set<String>?): Pair<Int,String> {
        val call = client(hosts).newCall(request)
        call.timeout().timeout(8,TimeUnit.SECONDS)
        return call.execute().use {
            if (!it.isSuccessful) throw IOException("HTTP "+it.code)
            val source = it.body!!.source()
            if (source.request(512*1024L+1)) throw IOException("响应超过 512 KiB")
            it.code to source.readUtf8()
        }
    }

    fun exchange(job: JSONObject, hosts: Set<String>): JSONObject {
        val url=job.getString("url").toHttpUrl().newBuilder()
        job.optJSONObject("params")?.let { p -> p.keys().forEach { url.addQueryParameter(it,p.getString(it)) } }
        val builder=Request.Builder().url(url.build())
        val headers=job.optJSONObject("headers")
        for (key in listOf("User-Agent","Referer","Accept","Cookie")) {
            headers?.optString(key)?.takeIf { it.isNotEmpty() }?.let { builder.header(key,it) }
        }
        when (job.getString("method")) {
            "HEAD" -> builder.head()
            "GET" -> Unit
            "POST" -> {
                val body=job.get("body")
                val type=if(body is JSONObject) "application/json" else "application/x-www-form-urlencoded"
                builder.post(body.toString().toRequestBody(type.toMediaType()))
            }
            else -> throw IOException()
        }
        val request=builder.build()
        val (status,body)=read(request,hosts)
        val data=when(body.trimStart().firstOrNull()){
            '{' -> JSONObject(body)
            '[' -> org.json.JSONArray(body)
            else -> body
        }
        return JSONObject().put("status",status).put("data",data)
    }
}
