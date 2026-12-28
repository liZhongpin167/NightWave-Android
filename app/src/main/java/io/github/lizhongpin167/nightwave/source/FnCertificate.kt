package io.github.lizhongpin167.nightwave.source

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/** A pin is the SHA-256 of the whole leaf certificate, scoped to one HTTPS origin. */
internal object FnCertificate {
    private fun fingerprint(cert: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString(":") {
            (it.toInt() and 255).toString(16).padStart(2, '0').uppercase()
        }

    private fun scoped(base: OkHttpClient, endpoint: String, pin: String,
                       presented: (String) -> Unit): OkHttpClient {
        val origin = endpoint.toHttpUrl()
        require(origin.isHttps && origin.username.isEmpty() && origin.password.isEmpty())
        val trust = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
                throw CertificateException("No client certificates")
            }
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                val leaf = chain.firstOrNull() ?: throw CertificateException("Missing certificate")
                leaf.checkValidity()
                val actual = fingerprint(leaf)
                presented(actual)
                if (pin.isEmpty() || actual != pin) throw CertificateException("Unconfirmed NAS certificate")
            }
        }
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        return base.newBuilder().sslSocketFactory(tls.socketFactory, trust)
            .followRedirects(false).followSslRedirects(false)
            .addInterceptor { chain ->
                val url = chain.request().url
                if (!url.isHttps || url.host != origin.host || url.port != origin.port)
                    throw IOException("飞牛证书与服务器地址不匹配")
                chain.proceed(chain.request())
            }
            .hostnameVerifier { host, session ->
                host == origin.host && pin.isNotEmpty() &&
                    fingerprint(session.peerCertificates.first() as X509Certificate) == pin
            }.build()
    }

    // Reject the handshake during discovery; no HTTP request or credentials are sent.
    fun inspect(endpoint: String): String {
        var seen: String? = null
        val probe = scoped(OkHttpClient.Builder().retryOnConnectionFailure(false).build(), endpoint, "") { seen = it }
        try {
            probe.newCall(Request.Builder().url(endpoint).head().build()).execute().close()
        } catch (e: IOException) {
            return seen ?: throw e
        }
        throw IOException("未取得服务器证书")
    }

    fun client(base: OkHttpClient, endpoint: String, key: String): OkHttpClient {
        require(key.startsWith("$endpoint|")) { "飞牛地址已改变，请重新核对证书" }
        val pin = key.substringAfter('|')
        require(pin.matches(Regex("([A-F0-9]{2}:){31}[A-F0-9]{2}"))) { "飞牛证书指纹格式错误" }
        return scoped(base, endpoint, pin) {}
    }
}
