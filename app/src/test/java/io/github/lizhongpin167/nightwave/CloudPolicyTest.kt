package io.github.lizhongpin167.nightwave

import io.github.lizhongpin167.nightwave.cloud.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.net.InetAddress
import org.junit.Test
import org.junit.Assert.*

class CloudPolicyTest {
    @Test fun networkBoundary() {
        for(host in listOf("::1","192.168.1.2","127.0.0.1","10.1.2.3","100.64.1.1","fc00::1","169.254.169.254","172.16.0.1"))
            assertFalse(CloudHttp.publicAddress(InetAddress.getByName(host)))
        assertTrue(CloudHttp.publicAddress(InetAddress.getByName("1.1.1.1")))
        val hosts=setOf("example.com")
        CloudHttp.checkUrl("https://example.com/path".toHttpUrl(),hosts)
        for(url in listOf("http://example.com","https://example.com.attacker.com","https://name@example.com","https://example.com:8443"))
            assertTrue(runCatching { CloudHttp.checkUrl(url.toHttpUrl(),hosts) }.isFailure)
    }
    @Test fun feedsAndLimits() {
        assertEquals(listOf("https://example.org/a.js"),subscription("""{"plugins":[{"url":"https://example.org/a.js"}]}"""))
        assertTrue(runCatching { subscription("""["file:///tmp/a.js"]""") }.isFailure)
        assertTrue(runCatching { readScript(ByteArray(524289).inputStream()) }.isFailure)
    }
    @Test fun persistedPlugin() {
        val plugin=Plugin("Fixture","1","code","",setOf("example.org"),true,false)
        assertEquals(plugin,Plugin.decode(plugin.encode()))
        assertEquals(plugin.id,plugin.copy(version="2").id)
    }
}
