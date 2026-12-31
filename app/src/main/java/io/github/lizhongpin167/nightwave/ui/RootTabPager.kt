package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier

internal const val ROOT_TAB_COUNT = 3
internal const val ROOT_TAB_NEIGHBORS = ROOT_TAB_COUNT - 1

// The pager always owns three small, keyed slots. Only mount the heavy content
// needed on this frame/transition. In particular a cold start must not compose
// two other libraries, register hidden back handlers or start their requests.
internal fun rootTabNeeded(
    page: Int, selected: Int, current: Int, offset: Float, previous: Int?
): Boolean {
    if (page !in 0 until ROOT_TAB_COUNT) return false
    if (previous != null) return page == selected || page == previous
    if (page in minOf(selected, current)..maxOf(selected, current)) return true
    return (offset > 0f && page == current + 1) || (offset < 0f && page == current - 1)
}

/**
 * KG22R2: recycling one main-tab subcomposition as a different tab could throw
 * in ComposerImpl.endReuseFromRoot during animateScrollToPage. Keep the outer
 * slots live instead of re-entering setContentWithReuse. The caller still owns
 * per-tab saveable state, the animation clock and predictive-back transforms.
 * This fixed-size policy is not for the variable-sized library/search pagers.
 */
@Composable
internal fun RootTabPager(
    state: PagerState, selected: Int, previous: Int?, userScrollEnabled: Boolean,
    modifier: Modifier = Modifier, content: @Composable (Int) -> Unit
) {
    HorizontalPager(
        state = state, modifier = modifier, key = { it },
        beyondViewportPageCount = ROOT_TAB_NEIGHBORS, userScrollEnabled = userScrollEnabled
    ) { page ->
        val needed by remember(state, page, selected, previous) {
            derivedStateOf {
                rootTabNeeded(page, selected, state.currentPage, state.currentPageOffsetFraction, previous)
            }
        }
        Box(Modifier.fillMaxSize(), propagateMinConstraints = true) {
            if (needed) content(page)
        }
    }
}
