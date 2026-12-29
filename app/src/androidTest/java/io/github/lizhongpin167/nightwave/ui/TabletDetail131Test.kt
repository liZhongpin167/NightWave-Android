package io.github.lizhongpin167.nightwave.ui

import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text as Label
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*

/** Synthetic window constraints only. No account, source, audio or device-setting changes. */
class TabletDetail131Test {
    @get:Rule val rule = createComposeRule()

    @Before fun isolated() {
        Assume.assumeTrue(Build.HARDWARE in setOf("goldfish", "ranchu") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
    }

    @Test fun innerWidthAndLargeTextControlBothBreakpoints() {
        var width by mutableIntStateOf(1040)
        var height by mutableIntStateOf(720)
        var scale by mutableFloatStateOf(1.3f)
        var tablet by mutableStateOf(true)
        rule.setContent {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val px = minOf(2.5f, constraints.maxWidth.toFloat() / width, constraints.maxHeight.toFloat() / height)
                CompositionLocalProvider(LocalDensity provides Density(px, scale), LocalTablet provides tablet,
                    LocalNightMotion provides remember { NightMotion(false) }) {
                    MaterialTheme {
                        Box(Modifier.size(width.dp, height.dp).testTag("window")) {
                            Column(Modifier.fillMaxSize().readingPane(tablet)) {
                                Box(Modifier.fillMaxWidth().height(8.dp).testTag("content"))
                                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                                    PlaylistActions(play = { modifier ->
                                        NightButton({}, modifier.testTag("play")) { Label("Play all") }
                                    }, filter = { modifier ->
                                        OutlinedTextField("", {}, modifier.testTag("filter"), singleLine = true,
                                            placeholder = { Label("Filter playlist") })
                                    })
                                }
                                if (tablet) TabletArtistSummary({
                                    Box(Modifier.fillMaxWidth().height(144.dp).testTag("portrait"))
                                }) { Label("Similar artists", Modifier.testTag("actions")) }
                            }
                        }
                    }
                }
            }
        }
        fun rect(tag: String) = rule.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        fun checkLayout(split: Boolean) {
            val window = rect("window")
            val content = rect("content")
            val factor = window.width / width
            assertEquals(window.center.x, content.center.x, 1.5f)
            assertEquals((if (tablet) minOf(width, 800) else width) * factor, content.width, 2f)
            val play = rect("play")
            val filter = rect("filter")
            assertTrue(play.height >= 48 * factor - 1 && filter.height >= 48 * factor - 1)
            if (split) assertTrue(play.right < filter.left) else assertTrue(play.bottom < filter.top)
            if (tablet) {
                val portrait = rect("portrait")
                val actions = rect("actions")
                if (split) assertTrue(portrait.right < actions.left) else assertTrue(portrait.bottom <= actions.top)
            }
        }
        checkLayout(true)
        rule.runOnIdle { width = 720; height = 1100 }
        checkLayout(false)
        rule.runOnIdle { scale = 1f }
        checkLayout(true)
        rule.runOnIdle { width = 410; height = 640 }
        checkLayout(false)
        rule.runOnIdle { tablet = false; width = 920; height = 420 }
        checkLayout(false)
    }

    @Test fun artistGridRestoresSameCardAndPixelOffsetAcrossAVisitAndResize() {
        var columns by mutableIntStateOf(5)
        var leading by mutableIntStateOf(0)
        var open by mutableStateOf(false)
        lateinit var scroll: LazyListState
        rule.setContent {
            val holder = rememberSaveableStateHolder()
            if (open) Box(Modifier.size(100.dp)) else holder.SaveableStateProvider("artists") {
                val state = rememberGridVisitScroll(columns, leading, false)
                SideEffect { scroll = state }
                LazyColumn(Modifier.fillMaxSize(), state = state) {
                    if (leading == 1) item("status") { Box(Modifier.height(42.dp)) }
                    items(300 / columns, key = { "artist:" + it * columns }) {
                        Box(Modifier.fillMaxWidth().height(92.dp))
                    }
                }
            }
        }
        fun checkPosition(row: Int) = rule.runOnIdle {
            assertEquals(row, scroll.firstVisibleItemIndex)
            assertEquals(13, scroll.firstVisibleItemScrollOffset)
        }
        rule.runOnIdle { scroll.requestScrollToItem(21, 13) }
        checkPosition(21)
        rule.runOnIdle { open = true }
        rule.runOnIdle { columns = 4; leading = 1; open = false }
        checkPosition(27)
        rule.runOnIdle { columns = 5; leading = 0 }
        checkPosition(21)
    }
}
