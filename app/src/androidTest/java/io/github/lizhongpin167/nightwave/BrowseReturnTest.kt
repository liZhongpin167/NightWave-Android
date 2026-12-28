package io.github.lizhongpin167.nightwave

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.ui.PlayerStage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class BrowseReturnTest {
    @get:Rule val compose = createComposeRule()

    @Test fun returnAfterAnimation() = roundTrip(true)
    @Test fun returnWithoutAnimation() = roundTrip(false)

    private fun roundTrip(motion: Boolean) {
        val expanded = mutableStateOf(false)
        val image = mutableStateOf<Bitmap?>(null)
        lateinit var scroll: LazyListState
        compose.setContent {
            PlayerStage(null, expanded.value, Appearance(motion = motion), false, true,
                { expanded.value = false }, image) { full, _ ->
                if (full) Text("Full player")
                else rememberSaveableStateHolder().SaveableStateProvider("hub") {
                    scroll = rememberLazyListState()
                    LazyColumn(Modifier.fillMaxSize(), state = scroll) {
                        items(200) { Text("Row $it", Modifier.height(52.dp)) }
                    }
                }
            }
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(97)
        compose.onNode(hasScrollToIndexAction()).performTouchInput {
            down(center); moveBy(androidx.compose.ui.geometry.Offset(0f, -56f)); advanceEventTime(500); up()
        }
        compose.waitForIdle()
        val before = compose.runOnIdle { scroll.firstVisibleItemIndex to scroll.firstVisibleItemScrollOffset }
        check(before.first >= 97)
        repeat(2) {
            compose.runOnIdle { expanded.value = true }
            compose.waitForIdle()
            compose.onNodeWithText("Full player").assertExists()
            compose.onNode(hasScrollToIndexAction()).assertDoesNotExist()
            compose.runOnIdle { expanded.value = false }
            compose.waitForIdle()
            compose.runOnIdle {
                assertEquals(before, scroll.firstVisibleItemIndex to scroll.firstVisibleItemScrollOffset)
            }
        }
    }
}
