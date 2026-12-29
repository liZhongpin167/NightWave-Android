package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable

// A grid is a LazyColumn of rows. Keep a card ordinal as well as the row index so
// five -> four -> five columns doesn't drift one row on every rotation.
internal fun gridAnchor(row: Int, before: Int, columns: Int, previous: Int): Int {
    if (row < before) return -1
    val first = (row - before) * columns
    return if (previous in first until first + columns) previous else first
}

@Composable internal fun rememberGridVisitScroll(columns: Int, leading: Int, loading: Boolean): LazyListState {
    val scroll = rememberVisitScroll(loading)
    var oldColumns by rememberSaveable { mutableIntStateOf(columns) }
    var oldLeading by rememberSaveable { mutableIntStateOf(leading) }
    var anchor by rememberSaveable { mutableIntStateOf(-1) }
    if (!loading && (columns != oldColumns || leading != oldLeading)) {
        val row = scroll.firstVisibleItemIndex
        val offset = scroll.firstVisibleItemScrollOffset
        val first = gridAnchor(row, oldLeading, oldColumns, anchor)
        SideEffect {
            oldColumns = columns
            oldLeading = leading
            anchor = first
            if (first >= 0 && (row > 0 || offset > 0))
                scroll.requestScrollToItem(leading + first / columns, offset)
        }
    }
    return scroll
}

/**
 * The route's SaveableStateProvider owns the real index and pixel offset. A temporary list
 * containing only a header (or the first network page) must not clamp them to zero. Keep the
 * real state outside measurement until this visit has rows again. No saved songs or account data.
 */
@Composable
internal fun rememberVisitScroll(loading: Boolean): LazyListState {
    val saved = rememberLazyListState()
    var waiting by remember(saved) {
        mutableStateOf(loading && (saved.firstVisibleItemIndex != 0 || saved.firstVisibleItemScrollOffset != 0))
    }
    if (!waiting) return saved
    val preview = remember { LazyListState() }
    if (loading) return preview
    SideEffect {
        // Respect a new position chosen during a slow reload instead of jumping back over it.
        if (preview.firstVisibleItemIndex != 0 || preview.firstVisibleItemScrollOffset != 0)
            saved.requestScrollToItem(preview.firstVisibleItemIndex, preview.firstVisibleItemScrollOffset)
        waiting = false
    }
    return saved
}
