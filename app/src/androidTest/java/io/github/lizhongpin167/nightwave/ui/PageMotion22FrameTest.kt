package io.github.lizhongpin167.nightwave.ui

import androidx.activity.ComponentActivity
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PageMotion22FrameTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun rapidBackRewindsTheSameSearchPairAndPopsOnceWithPredictiveOff() {
        var route by mutableStateOf("library")
        var calls = 0
        lateinit var progress: State<Float>
        lateinit var clock: PageClock<String>
        rule.setContent {
            CompositionLocalProvider(LocalPredictiveBack provides false) {
                val visible = route
                val back = { calls++; route = "library" }
                clock = rememberPageClock(visible, "library", visible != "library", back,
                    false, { _, _ -> false }, { _, _ -> false }, search = { it == "search" })
                progress = clock.pages.animateFloat({ tween(NightMotion.PEER, easing = LinearEasing) },
                    label = "search test") { if (it == "search") 1f else 0f }
                ArtworkPage(visible, "library", true, back, clock = clock) {
                    Box(Modifier.fillMaxSize())
                }
            }
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        try {
            rule.runOnIdle { route = "search" }
            rule.mainClock.advanceTimeBy(112)
            rule.runOnIdle {
                assertTrue(clock.searching && progress.value > 0f && progress.value < 1f)
                repeat(2) { rule.activity.onBackPressedDispatcher.onBackPressed() }
            }
            rule.mainClock.advanceTimeBy(48)
            rule.runOnIdle {
                assertEquals(1, calls)
                assertEquals("library", clock.pages.currentState)
                assertEquals("search", clock.pages.targetState)
                assertTrue(clock.searching)
            }
        } finally { rule.mainClock.autoAdvance = true }
        rule.runOnIdle {
            assertEquals(0f, progress.value, .001f)
            assertFalse(clock.searching)
            assertEquals("library", clock.pages.targetState)
        }
    }

    @Test fun retappingOriginDuringLongFlightDoesNotCommitTheMiddleTab() {
        var selection by mutableIntStateOf(0)
        val commits = mutableListOf<Int>()
        lateinit var pager: PagerState
        rule.setContent {
            pager = rememberNavigationPager(selection, 3, true) { commits += it; selection = it }
            HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize()) }
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        try {
            rule.runOnIdle { selection = 2 }
            rule.mainClock.advanceTimeBy(96)
            rule.runOnIdle { selection = 0 }
            rule.mainClock.advanceTimeBy(480)
        } finally { rule.mainClock.autoAdvance = true }
        rule.runOnIdle {
            assertEquals(0, pager.currentPage)
            assertEquals(0f, pager.currentPageOffsetFraction, .001f)
            assertTrue(commits.isEmpty())
        }
    }
}
