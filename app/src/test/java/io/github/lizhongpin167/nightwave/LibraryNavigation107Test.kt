package io.github.lizhongpin167.nightwave

import io.github.lizhongpin167.nightwave.provider.MusicSource
import io.github.lizhongpin167.nightwave.ui.qqSongPage
import io.github.lizhongpin167.nightwave.ui.switchDirection
import org.junit.Assert.*
import org.junit.Test

class LibraryNavigation107Test {
    @Test fun navigationFollowsPlatformOrder() {
        val active = MusicSource.available
        active.forEachIndexed { i, a ->
            active.forEachIndexed { j, b -> assertEquals(j.compareTo(i), switchDirection(a, b)) }
        }
    }
    @Test fun onlyPublicSongIdentifiersCanLeaveTheApp() {
        assertEquals("https://y.qq.com/n/ryqq/songDetail/abc123", qqSongPage("abc123"))
        listOf("", " ", "abc/../", "a?".plus("secret"), "a#id", "a".repeat(65), "https://example.org")
            .forEach { assertNull(qqSongPage(it)) }
    }
}
