package io.github.lizhongpin167.nightwave

import io.github.lizhongpin167.nightwave.source.FnCertificate
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Paths
import java.security.KeyStore
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

class FnCertificateTest {
    @Test fun untrustedLeafWithWrongDnsRequiresExactOriginAndFingerprint() {
        val dir = Files.createTempDirectory("nw-test-cert")
        val file = dir.resolve("test.p12")
        val tool = Paths.get(System.getProperty("java.home"), "bin",
            if (System.getProperty("os.name").orEmpty().startsWith("Windows")) "keytool.exe" else "keytool")
        val gen = ProcessBuilder(tool.toString(), "-genkeypair", "-alias", "fixture", "-keyalg", "RSA",
            "-keystore", file.toString(), "-storetype", "PKCS12", "-storepass", "fixture",
            "-dname", "CN=fnOS", "-ext", "SAN=dns:fnOS", "-validity", "1").redirectErrorStream(true).start()
        val output = gen.inputStream.bufferedReader().readText()
        assertEquals(output, 0, gen.waitFor())
        val keys = KeyStore.getInstance("PKCS12")
        Files.newInputStream(file).use { keys.load(it, "fixture".toCharArray()) }
        Files.delete(file)
        Files.delete(dir)
        val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        km.init(keys, "fixture".toCharArray())
        val tls = SSLContext.getInstance("TLS").apply { init(km.keyManagers, null, null) }
        MockWebServer().use { server ->
            server.useHttps(tls.socketFactory, false)
            val url = server.url("/")
            val endpoint = url.toString().trimEnd('/')
            val base = OkHttpClient.Builder().retryOnConnectionFailure(false).build()
            val request = Request.Builder().url(url).header("Cookie","music-token=fixture").build()
            assertThrows(IOException::class.java) { base.newCall(request).execute().close() }
            val pin = FnCertificate.inspect(endpoint)
            assertEquals(95,pin.length)
            assertEquals(0,server.requestCount)
            val wrong = FnCertificate.client(base,endpoint,"$endpoint|" + List(32){"00"}.joinToString(":"))
            assertThrows(IOException::class.java) { wrong.newCall(request).execute().close() }
            assertEquals(0,server.requestCount)
            val client = FnCertificate.client(base,endpoint,"$endpoint|$pin")
            assertThrows(IOException::class.java) {
                client.newCall(request.newBuilder().url(url.newBuilder().port(1).build()).build()).execute().close()
            }
            server.enqueue(MockResponse().setBody("ok"))
            client.newCall(request).execute().use { assertEquals("ok",it.body!!.string()) }
            assertEquals(1,server.requestCount)
            assertEquals("music-token=fixture",server.takeRequest().getHeader("Cookie"))
        }
    }
}
