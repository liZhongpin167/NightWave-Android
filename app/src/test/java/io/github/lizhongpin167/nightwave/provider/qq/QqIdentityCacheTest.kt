package io.github.lizhongpin167.nightwave.provider.qq

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class QqIdentityCacheTest {
    private val owner = "qqmusic:fixture-a"
    private val avatar = "https://thirdqq.qlogo.cn/g?spec=100"
    private fun record(url: String = avatar) = JSONObject().put("owner", owner).put("name", "Demo")
        .put("avatar", url).put("benefits", true).toString()

    @Test fun offlineIdentityIsBoundToTheCurrentLogin() {
        val shelf = readQqIdentity(owner, record())
        assertEquals("Demo", shelf.name)
        assertEquals(avatar, shelf.avatar)
        assertNull(shelf.benefits)
        assertEquals(QqShelf(), readQqIdentity("qqmusic:fixture-b", record()))
        assertEquals(QqShelf(), readQqIdentity("spotify:fixture-a", record()))
        assertEquals(QqShelf(), readQqIdentity(owner, "{"))
    }

    @Test fun offlineRestorationRejectsForeignOrSensitiveImageReferences() {
        for (url in listOf("file:///tmp/x", "https://qlogo.cn.invalid/test", "http://qpic.cn/a",
            "https://x.qq.com/a?access_token=fixture", "https://x.qq.com/a?Ticket=fixture")) {
            val shelf = readQqIdentity(owner, record(url))
            assertEquals("Demo", shelf.name)
            assertNull(shelf.avatar)
        }
    }
}
