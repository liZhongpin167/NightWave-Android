package io.github.lizhongpin167.nightwave.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.Track
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.util.Locale

/** Real player and queue shell. The test supplies only inert playback and synthetic rows. */
class QueueRecall131Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val song = Track("queue", "fixture", path = "", title = "云端微光", artist = "夜航",
        cover = "fixture", duration = 180000L)
    private val port = object : PlayerPort {
        override val state = MutableStateFlow(Playing(song.id, duration = song.duration, metadata = song))
        override val position = MutableStateFlow(63000L)
        override val actions = PlayerActions()
        override fun seek(value: Long) { error("unexpected seek") }
        override fun toggle() { error("unexpected toggle") }
        override fun previous() { error("unexpected previous") }
        override fun next() { error("unexpected next") }
    }
    private lateinit var scroll: LazyListState
    private var exits = 0

    @Before fun isolated() {
        Assume.assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
    }

    private fun label(history: Boolean, index: Int) =
        (if (history) "历史" else "队列") + " · " + (index + 1).toString().padStart(2, '0')

    @Composable private fun FixtureQueue(close: () -> Unit) {
        var history by rememberSaveable { mutableStateOf(false) }
        val tabs = rememberSaveableStateHolder()
        QueueSheet(close) { dismiss ->
            val colors = MaterialTheme.colorScheme
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                listOf("当前播放", "历史播放").forEachIndexed { i, title ->
                    Text(title, Modifier.weight(1f).waveClick { history = i == 1 }.padding(8.dp),
                        fontWeight = FontWeight.Bold, fontSize = 16.sp,
                        color = if (history == (i == 1)) colors.primary else colors.onSurface.copy(alpha = .65f))
                }
                WaveIconButton({ dismiss(close) }) { Icon(WaveIcons.Down, "收起队列", Modifier.rotate(-90f)) }
            }
            tabs.SaveableStateProvider(history) {
                val state = rememberQueueScroll(QueueCursor(60, 1), follow = !history)
                SideEffect { scroll = state }
                LazyColumn(Modifier.fillMaxWidth().weight(1f), state = state) {
                    items(60) { i ->
                        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 9.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            val art = if (i % 2 == 0) R.drawable.voyage_1 else R.drawable.local_tide
                            Image(painterResource(art), null, Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)),
                                contentScale = ContentScale.Crop)
                            Column(Modifier.padding(start = 12.dp)) {
                                Text(label(history, i), fontWeight = FontWeight.Medium)
                                Text("夜航", fontSize = 12.sp, color = colors.onSurface.copy(alpha = .65f))
                            }
                        }
                    }
                }
            }
        }
    }

    private fun render(wide: Boolean) {
        val cfg = Configuration(app.resources.configuration).apply { setLocale(Locale.SIMPLIFIED_CHINESE) }
        val language = UiLanguage(Language.ZH, Language.ZH, app.createConfigurationContext(cfg).resources) {}
        val style = Appearance(motion = true, predictiveBack = false)
        val width = if (wide) 1140 else 390
        val height = if (wide) 680 else 820
        rule.setContent {
            NightWaveTheme(style, "") { _, _, _ ->
                BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val px = minOf(constraints.maxWidth.toFloat() / width, constraints.maxHeight.toFloat() / height)
                    CompositionLocalProvider(LocalDensity provides Density(px, 1f), LocalTablet provides wide,
                        LocalLanguage provides language, LocalNightMotion provides remember { NightMotion(true) },
                        LocalPredictiveBack provides false) {
                        Box(Modifier.size(width.dp, height.dp).clipToBounds().testTag("queue-window")) {
                            BackHandler { exits++ }
                            val links = PlayerLinks(painterResource(R.drawable.local_tide), Modifier, Modifier, null, true)
                            ExpandedPlayer(song, port.state.value, style, port, null, links, true, null,
                                queue = { close -> FixtureQueue(close) }, close = { exits++ })
                        }
                    }
                }
            }
        }
        advance(96)
    }

    private fun advance(ms: Long = 600) {
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun tap(description: String) {
        rule.onNodeWithContentDescription(description).assertIsDisplayed().performTouchInput { click() }
    }

    private fun checkAnchor(history: Boolean, index: Int, offset: Int) {
        rule.onNodeWithText(label(history, index + 1)).assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(index, scroll.firstVisibleItemIndex)
            assertEquals(offset, scroll.firstVisibleItemScrollOffset)
        }
    }

    private fun exercise(wide: Boolean) {
        val prefix = if (wide) "qq104-rail-wide-" else "qq104-rail-"
        fun frame(name: String): Float {
            val panel = rule.onNodeWithTag("queue-panel", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
            File(app.cacheDir, "$prefix$name.png").outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            return panel.left
        }
        rule.mainClock.autoAdvance = false
        try {
            render(wide)
            tap("播放列表")
            advance(112)
            val opening = frame("opening")
            advance()
            val opened = frame("open")
            val window = rule.onNodeWithTag("queue-window").fetchSemanticsNode().boundsInRoot
            assertTrue("panel must enter from the right: $opening -> $opened", opening > opened + 2f)
            assertEquals(wide, opened > window.center.x)
            rule.onNodeWithText(label(false, 0)).assertIsDisplayed()
            rule.runOnIdle { scroll.requestScrollToItem(59) }
            advance(64)
            rule.onNodeWithText(label(false, 59)).assertIsDisplayed()
            rule.runOnIdle { scroll.requestScrollToItem(14, 13) }
            advance(64)
            checkAnchor(false, 14, 13)
            rule.onNodeWithText("历史播放").performTouchInput { click() }
            advance(96)
            rule.onNodeWithText(label(true, 0)).assertIsDisplayed()
            rule.runOnIdle { scroll.requestScrollToItem(35, 17) }
            advance(64)
            checkAnchor(true, 35, 17)
            rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
            advance(112)
            val closing = frame("closing")
            assertTrue("panel must leave to the right: $opened -> $closing", closing > opened + 2f)
            advance()
            rule.onNodeWithTag("queue-panel", useUnmergedTree = true).assertDoesNotExist()
            rule.runOnIdle { assertEquals(0, exits) }
            tap("播放列表")
            advance()
            checkAnchor(true, 35, 17)
            assertEquals(opened, frame("restored"), 1.5f)
            rule.onNodeWithText("当前播放").performTouchInput { click() }
            advance(96)
            checkAnchor(false, 14, 13)
            tap("收起队列")
            advance()
            tap("播放列表")
            advance()
            checkAnchor(false, 14, 13)
            rule.runOnIdle { assertEquals(0, exits) }
        } finally { rule.mainClock.autoAdvance = true }
    }

    @Test fun phone() = exercise(false)
    @Test fun tablet() = exercise(true)
}
