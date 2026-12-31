package io.github.lizhongpin167.nightwave

import io.github.lizhongpin167.nightwave.ui.Text

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.ui.*
import io.github.lizhongpin167.nightwave.orbit.coverTravel
import org.junit.*

/** Reproduce the top level Pager -> tab -> lazy list tree, not a standalone art destination. */
class TabSwitch109Test {
    @get:Rule val rule = createComposeRule()
    @Before fun isolated() {
        Assume.assumeTrue(Build.HARDWARE in setOf("goldfish","ranchu") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
    }

    @Test fun animatedTabsWithLazyContent() {
        val tab = mutableIntStateOf(2)
        rule.setContent {
            val selected = tab.intValue
            val pager = rememberNavigationPager(selected, ROOT_TAB_COUNT, true) { tab.intValue = it }
            val saved = rememberSaveableStateHolder()
            Column(Modifier.fillMaxSize()) {
                RootTabPager(state = pager, selected = selected, previous = null, userScrollEnabled = true,
                    modifier = Modifier.weight(1f).fillMaxWidth()) { index ->
                    saved.SaveableStateProvider(index) {
                        val list = rememberLazyListState()
                        ArtworkPage("", "", selected == index, {}) {
                            LazyColumn(Modifier.fillMaxSize().testTag("page-$index"), state = list) {
                                items(80) { row ->
                                    Row(Modifier.fillMaxWidth().height(68.dp)) {
                                        if (index != 2) Box(Modifier.size(54.dp).coverTravel("album-$row").background(Color.Blue))
                                        Text("Tab $index / item $row")
                                    }
                                }
                            }
                        }
                    }
                }
                Row { repeat(3) { i ->
                    Button(onClick = { tab.intValue = i }, modifier = Modifier.testTag("tab-$i")) { Text("Tab $i") }
                } }
            }
        }
        rule.waitForIdle()
        // Drive subsequent selections before the first page animation settles.
        rule.mainClock.autoAdvance = false
        try {
            repeat(3) {
                for (i in listOf(0, 2, 1, 0, 2, 0, 1)) {
                    rule.runOnUiThread { tab.intValue = i }
                    rule.mainClock.advanceTimeBy(48L)
                }
            }
        } finally {
            rule.mainClock.autoAdvance = true
        }
        rule.waitForIdle()
        rule.onNodeWithTag("page-1").assertIsDisplayed()
        rule.runOnIdle { Assert.assertEquals(1, tab.intValue) }
        repeat(3) {
            for (i in listOf(1,0,1,2,0,2)) {
                rule.onNodeWithTag("tab-$i").performClick()
                rule.waitForIdle()
                rule.onNodeWithTag("page-$i").assertIsDisplayed()
                rule.runOnIdle { Assert.assertEquals(i,tab.intValue) }
            }
        }
    }
}
