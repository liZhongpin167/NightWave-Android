package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ProviderQueueSwipeTest {
    @get:Rule val rule = createComposeRule()

    @Test fun nextOnlyOnLeftRelease() {
        var count = 0
        var plays = 0
        rule.setContent {
            Box(Modifier.width(310.dp).testTag("row")) {
                QueueSwipe(true, null, { count++ }, leftNextId = "song") {
                    Box(Modifier.fillMaxWidth().height(56.dp)
                        .surfacePull(RoundedCornerShape(18.dp)).clickable { plays++ })
                }
            }
        }
        val row = rule.onNodeWithTag("row")
        row.performTouchInput { click() }
        row.performTouchInput { swipeRight() }
        row.performTouchInput { down(center); moveTo(Offset(width * .4f, center.y)); up() }
        row.performTouchInput { down(centerRight); moveTo(center); cancel() }
        row.performTouchInput { down(centerRight); moveTo(center); moveTo(centerRight); up() }
        rule.runOnIdle { assertEquals(0, count) }
        row.performTouchInput {
            down(centerRight)
            moveTo(center)
            moveTo(centerRight)
            moveTo(centerLeft)
            up()
        }
        rule.runOnIdle {
            assertEquals(1, count)
            assertEquals(1, plays)
        }
    }

    @Test fun verticalDragStillScrollsTheList() {
        var count = 0
        lateinit var scroll: androidx.compose.foundation.ScrollState
        rule.setContent {
            scroll = rememberScrollState()
            Column(Modifier.size(280.dp, 216.dp).testTag("list").verticalScroll(scroll)) {
                repeat(12) { i ->
                    QueueSwipe(true, null, { count++ }, leftNextId = "song-$i") {
                        Box(Modifier.fillMaxWidth().height(54.dp))
                    }
                }
            }
        }
        rule.onNodeWithTag("list").performTouchInput {
            swipe(Offset(width * .65f, height * .89f), Offset(width * .35f, height * .1f))
        }
        rule.runOnIdle {
            assertTrue(scroll.value > 0)
            assertEquals(0, count)
        }
    }
}
