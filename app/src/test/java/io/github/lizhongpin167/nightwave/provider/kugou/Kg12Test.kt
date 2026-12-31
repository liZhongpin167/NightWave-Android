package io.github.lizhongpin167.nightwave.provider.kugou

import com.musicone.source.sdk.*
import org.junit.Assert.*
import org.junit.Test

class Kg12Test {
    private fun row(ch: Char, owner: String = "one") = requireNotNull(
        KgItem("id", "Test $ch", "Artist", hash = ch.toString().repeat(32)).details(owner)
    )

    @Test fun liftStartsBeforeTheOldFortyPercentDelay() {
        assertTrue(kgReveal(.2f, 0) > 0f)
        assertTrue(kgReveal(.3f, 0) > kgReveal(.3f, 3))
        assertTrue(kgReveal(.3f, 3) > kgReveal(.3f, 6))
    }

    @Test fun reversibleMotionIsMonotonicAndClamped() {
        for (order in 0..10) {
            val values = (-1..101).map { kgReveal(it / 100f, order) }
            assertEquals(0f, values.first(), 0f)
            assertEquals(1f, values.last(), 0f)
            assertTrue(values.zipWithNext().all { it.first <= it.second })
        }
    }

    @Test fun recentMergesWithoutLeakingAcrossAccounts() {
        val a = row('a')
        val b = row('b')
        val c = row('c')
        assertEquals(listOf(a, b, c), kgRecent("one", listOf(a, b, row('c', "other")),
            listOf(c, b, a, row('a', "other"))))
        assertTrue(kgRecent("other", listOf(a), listOf(b)).isEmpty())
    }

    @Test fun albumReferenceAndValidCoverSurviveMissingMetadata() {
        val ref = SourceEntityRef("kugou-album:123", "Demo", "album")
        val test = row('c').copy(albumRef = ref, artwork = SourceArtwork(url = "//imge.kugou.com/test/{size}/img.jpg"))
        assertEquals("123", test.albumId)
        assertEquals("https://imge.kugou.com/test/500/img.jpg", test.coverUrl)
        assertEquals("", kgCover("https://imge.kugou.com.attacker.invalid/no"))
    }
}
