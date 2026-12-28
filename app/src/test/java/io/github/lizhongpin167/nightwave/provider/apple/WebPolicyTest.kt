package io.github.lizhongpin167.nightwave.provider.apple

import org.junit.Assert.*
import org.junit.Test

class WebPolicyTest {
    @Test fun onlyAppleHttpsForPopup() {
        for (url in listOf("https://appleid.apple.com/auth", "https://music.apple.com:443/", "https://id.apple.com.cn/"))
            assertTrue(trustedAppleUrl(url))
        for (url in listOf("http://apple.com", "https://apple.com.invalid/", "https://user@apple.com/",
            "javascript:void(0)", "https://notapple.com", "https://apple.com:1234", "file:///tmp/test", "https://apple.com@evil.test/"))
            assertFalse(trustedAppleUrl(url))
    }
    @Test fun restrictProtectedMediaToAppPage() {
        val drm = listOf("android.webkit.resource.PROTECTED_MEDIA_ID")
        assertTrue(allowedMediaRequest(APPLE_ORIGIN + "/", drm))
        assertFalse(allowedMediaRequest("https://appleid.apple.com", drm))
        assertFalse(allowedMediaRequest(APPLE_ORIGIN, drm + "camera"))
        assertFalse(allowedMediaRequest(APPLE_ORIGIN, emptyList()))
    }
}
