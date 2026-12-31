package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PlaylistSearchAnchor22Test {
    @get:Rule val rule = createComposeRule()

    @Test fun closingSearchReturnsToTheOriginalRowAndPixelOffset() {
        val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
        val language = UiLanguage(Language.ZH, Language.ZH, resources) {}
        val filter = PlaylistFilter()
        lateinit var current: LazyListState
        fun position() = current.firstVisibleItemIndex to current.firstVisibleItemScrollOffset
        rule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalLanguage provides language, LocalNightMotion provides NightMotion(true)) {
                    Column(Modifier.fillMaxSize()) {
                        PlaylistFilterButton(filter)
                        val scroll = playlistScroll(filter, rememberLazyListState(70, 11))
                        SideEffect { current = scroll }
                        PlaylistSearchField(filter, scroll)
                        LazyColumn(Modifier.weight(1f), state = scroll) {
                            item { Spacer(Modifier.height(90.dp)) }
                            items(200) { Spacer(Modifier.height(52.dp)) }
                        }
                    }
                }
            }
        }
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
        rule.onNodeWithContentDescription(resources.getString(R.string.qq_filter)).performClick()
        rule.onNode(hasSetTextAction()).performTextInput("night")
        rule.runOnIdle { assertEquals(1 to 0, position()) }
        rule.onNodeWithContentDescription(resources.getString(R.string.cancel)).performClick()
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
        rule.runOnIdle { assertEquals(70 to 11, position()) }
    }
}
