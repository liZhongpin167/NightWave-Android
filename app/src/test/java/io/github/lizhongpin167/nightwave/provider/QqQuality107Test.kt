package io.github.lizhongpin167.nightwave.provider.qq

import com.lladlam.melox.core.music.model.AudioQualityTier.*
import com.lladlam.melox.core.provider.qqmusic.QQPlaybackCandidate
import com.lladlam.melox.core.provider.qqmusic.matchedQqCandidate
import com.lladlam.melox.core.provider.qqmusic.qqPlaybackCandidates
import org.junit.Assert.*
import org.junit.Test

class QqQuality107Test {
    @Test fun preferencesUseSupportedTiersOnly() {
        assertEquals(High, QqNetwork.Wifi.parse(null))
        assertEquals(Standard, QqNetwork.Mobile.parse(null))
        assertEquals(Standard, QqNetwork.Mobile.parse("unknown"))
        assertEquals(High, QqNetwork.Wifi.parse(HiResolution.name))
        for (network in QqNetwork.entries) {
            for (tier in listOf(Standard, High, Lossless)) assertEquals(tier, network.parse(tier.name))
        }
    }

    @Test fun thePreviousTierFollowsTheCurrentOneOnlyWhenAllowed() {
        assertEquals(listOf(Standard), Standard.qqPlaybackCandidates().map { it.actualTier })
        assertEquals(listOf(High, Standard), High.qqPlaybackCandidates().map { it.actualTier })
        assertEquals(listOf(Lossless, High, Standard), Lossless.qqPlaybackCandidates().map { it.actualTier })
    }

    @Test fun sparseOrContradictoryRepliesDoNotMasqueradeAsLossless() {
        val a = QQPlaybackCandidate("a", ".flac", Lossless)
        val b = QQPlaybackCandidate("b", ".mp3", Standard)
        val items = listOf(a to "a.flac", b to "b.mp3")
        assertNull(matchedQqCandidate(items, "", null))
        assertNull(matchedQqCandidate(items, "unknown", "opaque"))
        assertNull(matchedQqCandidate(items, "a.flac", "b.mp3"))
        assertEquals(b, matchedQqCandidate(items, "", "b.mp3"))
        assertEquals(b, matchedQqCandidate(items, "b.mp3", "opaque"))
        assertEquals(a, matchedQqCandidate(items, "a.flac", "a.flac"))
    }

    @Test fun rangeReadsStayOnNegotiatedTier() {
        val fallback = QqQualityMatch(Lossless, High)
        assertEquals(High, fallback.resumeTier)
        assertTrue(fallback.compatibleWith(High))
        assertFalse(fallback.compatibleWith(Standard))
        assertFalse(fallback.compatibleWith(Lossless))
        assertEquals(High, QqQualityMatch(High, null).resumeTier)
    }

    @Test fun prefetchStaleResponsesAndAccountChangesStayIsolated() {
        val history = QqQualityHistory()
        val high = QqQualityMatch(High, High)
        val standard = QqQualityMatch(High, Standard)
        val first = history.start("A")
        val preload = history.start("B")
        val restart = history.start("A")
        history.opened(restart, standard)
        history.opened(preload, high)
        history.opened(first, high)
        assertEquals(standard, history.matches.value["A"])
        assertEquals(high, history.matches.value["B"])
        val late = history.start("A")
        assertNull(history.matches.value["A"])
        history.clear()
        history.opened(late, standard)
        assertTrue(history.matches.value.isEmpty())
    }

    @Test fun oldFeedbackHasAFixedMemoryBudget() {
        val history = QqQualityHistory()
        repeat(24) {
            history.opened(history.start("track-$it"), QqQualityMatch(High, High))
        }
        assertEquals(8, history.matches.value.size)
        assertNull(history.matches.value["track-0"])
        assertNotNull(history.matches.value["track-23"])
    }
}
