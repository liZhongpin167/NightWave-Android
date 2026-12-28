package com.lladlam.melox.core.network

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

// NightWave host adapter. No disk cache, shared browser cookies or request logging.
internal object MeloXHttpClient {
    fun trusted(url: HttpUrl): Boolean {
        val h = url.host
        return url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
            (h == "qq.com" || h.endsWith(".qq.com") || h.endsWith(".qpic.cn") || h.endsWith(".qqmusic.cn"))
    }
    val shared = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS).readTimeout(28, TimeUnit.SECONDS)
        .callTimeout(35, TimeUnit.SECONDS).followSslRedirects(false)
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            if (!trusted(request.url)) throw IOException("Blocked provider origin")
            chain.proceed(request)
        }.build()
}
