package io.github.lizhongpin167.nightwave.ui

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import io.github.lizhongpin167.nightwave.provider.qq.QqCard
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Sample the glass outside the hero, not the foreground cover itself. */
class PlaylistWashFrameTest {
    @get:Rule val rule = createComposeRule()

    private fun sample(): Int {
        val bitmap = rule.onNodeWithTag("glass").captureToImage().asAndroidBitmap()
        return bitmap.getPixel(bitmap.width / 2, bitmap.height / 5)
    }

    private fun red() = android.graphics.Color.red(sample())

    private val cover = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
        eraseColor(android.graphics.Color.RED)
    }

    @Composable private fun Host(content: @Composable () -> Unit) {
        CompositionLocalProvider(
            LocalCoverScope provides rememberCoroutineScope(),
            LocalCoverHandoff provides remember { CoverHandoff<Bitmap>() },
            LocalFlowGlass provides true
        ) {
            Box(Modifier.size(200.dp, 300.dp).background(Color.Black).testTag("glass")) { content() }
        }
    }

    @Test fun samePlaylistRemountRetainsWashAndOtherUrlNeverBorrowsIt() {
        var leg by mutableIntStateOf(0)
        rule.setContent {
            Host {
                key(leg) {
                    val url = if (leg == 2) "other" else "same"
                    val image = remember { mutableStateOf<Bitmap?>(if (leg == 0) cover else null) }
                    CompositionLocalProvider(LocalPlaylistImage provides PlaylistImage(url, image)) {
                        PlaylistCoverFrame(url, rememberLazyListState(), null) {}
                    }
                }
            }
        }
        rule.waitUntil(5000) { red() > 50 }
        rule.mainClock.autoAdvance = false
        try {
            rule.mainClock.advanceTimeBy(400)
            val original = red()
            rule.runOnIdle { leg = 1 }
            rule.mainClock.advanceTimeByFrame()
            val first = red()
            rule.mainClock.advanceTimeBy(96)
            val held = red()
            rule.runOnIdle { leg = 2 }
            rule.mainClock.advanceTimeByFrame()
            val changed = red()
            Log.i("WashTest", "remount original=$original first=$first held=$held other=$changed")
            assertEquals(original.toDouble(), first.toDouble(), 2.0)
            assertEquals(original.toDouble(), held.toDouble(), 2.0)
            assertTrue(changed <= 2)
        } finally { rule.mainClock.autoAdvance = true }
    }

    @Test fun actualPageClockNeverDropsWashWhenFlightEndsOrStarts() {
        var route by mutableStateOf("library")
        val pixels = mutableStateOf<Bitmap?>(cover)
        rule.setContent {
            Host {
                CompositionLocalProvider(LocalArtworkPreview provides ("card" to pixels)) {
                    val art = rememberPlaylistImage(if (route == "detail") "card" else "")
                    val clock = rememberPageClock(route, "library", true, { route = "library" },
                        true, { _, _ -> true }, { _, _ -> false }).withScaffoldArtwork { _, _ -> true }
                    CompositionLocalProvider(LocalPlaylistImage provides art) {
                        ArtworkPage(route, "library", true, { route = "library" },
                            playlistCover = { _, _ -> true }, clock = clock) { shown ->
                            if (shown == "detail") {
                                PlaylistCoverFrame("card", rememberLazyListState(), LocalTabArtwork.current) {}
                            } else Spacer(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
        rule.mainClock.autoAdvance = false
        try {
            rule.runOnIdle { route = "detail" }
            rule.mainClock.advanceTimeBy(320)
            val entering = List(16) { rule.mainClock.advanceTimeByFrame(); red() }
            rule.mainClock.advanceTimeBy(500)
            val peak = red()
            rule.runOnIdle { route = "library" }
            val returning = List(12) { rule.mainClock.advanceTimeByFrame(); red() }
            rule.mainClock.advanceTimeBy(600)
            val final = red()
            Log.i("WashTest", "enter=$entering peak=$peak return=$returning final=$final")
            assertTrue("wash never displayed: $peak", peak > 50)
            assertTrue("arrival dropout: $entering", entering.zipWithNext().all { (a,b) -> b >= a - 3 })
            assertTrue("return first frame: $returning", returning.first() >= peak * .8f)
            assertTrue("return discontinuity: $returning",
                (listOf(peak) + returning).zipWithNext().all { (a,b) -> a - b < peak * .25f && b <= a + 3 })
            assertTrue(final <= 2)
        } finally { rule.mainClock.autoAdvance = true }
    }

    @Test fun dismissingTintNeverDarkensBelowBaseColor() {
        val list = MusicPlaylistSummary(MusicResourceId(MusicSource.QQMusic, "42"), "test", dirId = 201)
        val place = QqPlace("id", null, QqCard("42", "test"), list)
        var visible by mutableStateOf(true)
        rule.setContent {
            Host {
                Box(Modifier.fillMaxSize().background(Color(0xff908080))) {
                    PlaylistAtmosphere(if (visible) place else null, null)
                }
            }
        }
        val initial = red()
        rule.mainClock.autoAdvance = false
        try {
            rule.runOnIdle { visible = false }
            val values = List(15) { rule.mainClock.advanceTimeBy(32); red() }
            val last = values.last()
            Log.i("WashTest", "tint=$initial -> $values")
            assertTrue("unexpected dark dip: $values", values.min() >= minOf(initial, last) - 3)
            assertEquals(144, last)
        } finally { rule.mainClock.autoAdvance = true }
    }
}
