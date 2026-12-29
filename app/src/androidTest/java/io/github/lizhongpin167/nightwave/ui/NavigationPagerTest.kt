package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

class NavigationPagerTest {
    @get:Rule val rule = createComposeRule()
    private val tab = mutableIntStateOf(1)
    private lateinit var pager: PagerState
    private val commits = mutableListOf<Int>()

    private fun showTabs() {
        rule.setContent {
            pager = rememberNavigationPager(tab.intValue, 3, true) { page ->
                assertEquals(0f, pager.currentPageOffsetFraction, 0f)
                commits += page
                tab.intValue = page
            }
            HorizontalPager(
                state = pager, userScrollEnabled = pager.settledPage != 0,
                modifier = Modifier.fillMaxSize().testTag("tabs")
            ) { Box(Modifier.fillMaxSize()) }
        }
        rule.waitForIdle()
    }

    private fun assertTab(expected: Int) {
        rule.mainClock.advanceTimeBy(500)
        rule.runOnIdle {
            assertFalse(pager.isScrollInProgress)
            assertEquals(expected, tab.intValue)
            assertEquals(expected, pager.currentPage)
            assertEquals(0f, pager.currentPageOffsetFraction, 0f)
        }
    }

    @Test fun libraryAlreadySelectedDoesNotLeaveHomeVisible() {
        showTabs()
        // Recreate the idle end state of an interrupted swipe, not a still-held finger.
        rule.runOnIdle { pager.requestScrollToPage(1, -.32f) }
        assertTab(1)
        assertEquals(emptyList<Int>(), commits)
    }

    @Test fun interruptedPageChangeCommitsOnlyAfterAlignment() {
        tab.intValue = 0
        showTabs()
        rule.runOnIdle { pager.requestScrollToPage(1, -.32f) }
        assertTab(1)
        assertEquals(listOf(1), commits)
    }

    @Test fun normalSwipesStillSettleInBothDirections() {
        showTabs()
        rule.onNodeWithTag("tabs").performTouchInput { swipeLeft() }
        assertTab(2)
        rule.onNodeWithTag("tabs").performTouchInput { swipeRight() }
        assertTab(1)
        assertEquals(listOf(2, 1), commits)
    }
}
