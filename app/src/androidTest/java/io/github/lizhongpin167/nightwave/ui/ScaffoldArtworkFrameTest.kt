package io.github.lizhongpin167.nightwave.ui

import android.graphics.Bitmap
import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import io.github.lizhongpin167.nightwave.provider.qq.QqCard
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.lizhongpin167.nightwave.orbit.coverTravel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** A synthetic image: no accounts, provider, disk or network required. */
class ScaffoldArtworkFrameTest {
    @get:Rule val rule = createComposeRule()

    @Test fun compactCoverFliesAcrossTheTopInsetToTheSameShelfCard() {
        val key = requireNotNull(qqPlaylistKey("shelf", "7"))
        val bitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.CYAN)
        }
        val cover = PlaylistImage("fixture", mutableStateOf(bitmap))
        val list = MusicPlaylistSummary(MusicResourceId(MusicSource.QQMusic, "7"), "fixture", artworkUrl = "fixture")
        val title = QqPlace("playlist", null, QqCard("7", "fixture"), list, fromPage = "shelf")
        title.updateCompact(title, false, true)
        var route by mutableStateOf("playlist")
        var active: TabArtTrip? = null
        rule.setContent {
            val clock = rememberPageClock(route, "shelf", true, { route = "shelf" },
                true, { _, _ -> true }, { _, _ -> false }).withScaffoldArtwork { _, _ -> true }
            SideEffect { active = clock.trip }
            Scaffold(modifier = Modifier.size(288.dp, 320.dp).testTag("screen")
                .then(clock.trip?.scaffoldOverlay ?: Modifier), containerColor = Color.Black, topBar = {
                clock.pages.AnimatedContent(transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(150)) }) { shown ->
                    val art = headingArtwork(clock, shown)
                    Row(Modifier.fillMaxWidth().padding(top = 18.dp, start = 15.dp).height(58.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (shown == "playlist") CompositionLocalProvider(LocalTabArtwork provides art, LocalPlaylistImage provides cover) {
                            PlaylistTitleArt(title)
                        }
                    }
                }
            }) { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) {
                    ArtworkPage(route, "shelf", true, { route = "shelf" }, playlistCover = { _, _ -> true },
                        clock = clock) { shown ->
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomEnd) {
                            if (shown == "shelf") Box(Modifier.size(148.dp).testTag("card").coverTravel(key)
                                .background(Color.Cyan))
                        }
                    }
                }
            }
        }
        val host = rule.onNodeWithTag("screen")
        val offset = host.fetchSemanticsNode().boundsInRoot.topLeft
        fun bounds(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.translate(-offset)
        val start = bounds("playlist-title-cover")
        rule.mainClock.autoAdvance = false
        try {
            rule.runOnIdle { route = "shelf" }
            var target: Rect? = null
            var sampled = 0
            repeat(20) {
                rule.mainClock.advanceTimeByFrame()
                val frame = host.captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
                val pair = rule.runOnIdle { active?.pair(key) } ?: return@repeat
                val progress = rule.runOnIdle { pair.first.page.hidden.value }
                if (progress !in 0.15f..0.88f) return@repeat
                assertTrue(pair.first.page.heading)
                assertEquals(start, pair.first.bounds)
                val end = requireNotNull(pair.second.bounds)
                target = end
                val center = androidx.compose.ui.geometry.lerp(start, end, playlistCoverProgress(progress, true)).center
                val color = frame.getPixel(center.x.toInt(), center.y.toInt())
                assertTrue("missing cover at $progress", (color and 255) > 180 && (color shr 8 and 255) > 180)
                sampled++
            }
            assertTrue("missing intermediate frames", sampled >= 3)
            rule.mainClock.advanceTimeBy(750)
            assertEquals(bounds("card"), target)
            rule.onNodeWithTag("playlist-title-cover").assertDoesNotExist()
        } finally { rule.mainClock.autoAdvance = true }
    }
}
