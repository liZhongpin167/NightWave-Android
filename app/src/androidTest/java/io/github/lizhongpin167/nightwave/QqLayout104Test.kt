package io.github.lizhongpin167.nightwave

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.platform.app.InstrumentationRegistry
import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.provider.qq.*
import io.github.lizhongpin167.nightwave.provider.MusicSource as Platform
import io.github.lizhongpin167.nightwave.ui.*
import com.lladlam.melox.core.provider.qqmusic.MusicBenefits
import com.lladlam.melox.core.provider.qqmusic.MusicMembership
import io.github.lizhongpin167.nightwave.data.Track
import java.util.Locale
import java.io.File
import org.junit.*

/** Isolated emulator only. Synthetic rows and cached pages, no sign-in, playback or cloud changes. */
class QqLayout104Test {
    @get:Rule val compose = createComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val gateway = QqGateway("qqmusic:layout") { error("Unexpected service call") }
    private val artist = QqCard("artist", "Northern Lights")
    private val album = QqCard("album", "Slow Orbit")
    private fun list(id: String, name: String, dir: Int = 0) =
        MusicPlaylistSummary(MusicResourceId(MusicSource.QQMusic, id), name, trackCount = 9, dirId = dir)
    private val shelf = QqShelf("Luna", listOf(list("1", "Liked", 201), list("2", "Midnight Drive", 2)),
        benefits = MusicBenefits(MusicMembership.VIP, expires = java.time.LocalDate.of(2091, 2, 3)),
        saved = listOf(list("3", "Saved collection")), albums = listOf(album), artists = listOf(artist))

    @Before fun isolate() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated" &&
            android.os.Build.HARDWARE in listOf("ranchu", "goldfish"))
    }
    private fun show(lang: Language, content: @Composable () -> Unit) {
        val cfg = Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang.tag)) }
        val language = UiLanguage(lang, lang, app.createConfigurationContext(cfg).resources) {}
        compose.setContent {
            CompositionLocalProvider(LocalLanguage provides language,
                LocalPageWidth provides LocalConfiguration.current.screenWidthDp) {
                NightWaveTheme(Appearance(motion = false), "") { _, _, _ ->
                    Surface(Modifier.fillMaxSize()) { content() }
                }
            }
        }
    }
    @Volatile private var shellView: android.view.View? = null
    private fun picture(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync()
        // The emulator may still be composing the previous system frame after idle.
        // Wait for the root to actually commit a fresh frame before pixel capture.
        if (name.startsWith("dock-") || name.startsWith("settings-")) {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val drawn = java.util.concurrent.CountDownLatch(1)
                val root = shellView
                instrumentation.runOnMainSync {
                    val view = checkNotNull(root)
                    view.viewTreeObserver.registerFrameCommitCallback { drawn.countDown() }
                    view.invalidate()
                }
                check(drawn.await(12, java.util.concurrent.TimeUnit.SECONDS)) { "Frame not committed: $name" }
            }
        }
        // Sheets and dialogs may be in a separate window. Only capture our synthetic AVD scenes.
        val bitmap = if (name == "quality" || name == "handoff" || name.startsWith("player-")) {
            // The system dialog window has an independent enter animation.
            android.os.SystemClock.sleep(380)
            checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        } else try {
            compose.onRoot().captureToImage().asAndroidBitmap()
        } catch (timeout: ComposeTimeoutException) {
            // After a dialog, the first WindowCapture.forceRedraw can time out on the AVD.
            // Retry only pixel capture; none of the layout/navigation assertions are retried.
            android.util.Log.w("NightWaveLayout", "Retrying frame capture: " + name, timeout)
            instrumentation.waitForIdleSync()
            compose.onRoot().captureToImage().asAndroidBitmap()
        }
        val slot = InstrumentationRegistry.getArguments().getString("screenSlot").orEmpty()
        check(slot in setOf("", "phone", "tablet"))
        File(app.cacheDir, "qq104-" + slot + name + ".png").outputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }
    private fun home(lang: Language) {
        show(lang) {
            val vm: QqLibrary = viewModel()
            val hub = remember { QqHub(vm, gateway, {}, {}) }
            Column {
                WavePageTitle("NightWave", false, Modifier.padding(start = 22.dp).height(48.dp))
                QqHome(QqScreen(step = QqStep.LIBRARY, shelf = shelf, gateway = gateway), 0,
                    rememberLazyListState(), PaddingValues(16.dp), hub)
            }
        }
        compose.onNodeWithText("Luna").assertIsDisplayed()
        compose.onNodeWithText(if (lang == Language.EN) "Daily Mix" else "每日推荐").assertIsDisplayed()
        compose.onNodeWithText(if (lang == Language.EN) "New Releases" else "新碟上架").assertIsDisplayed()
        compose.onNodeWithText("2091-02-03", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("library-switcher").assertDoesNotExist()
        picture("home-" + lang.name)
    }
    @Test fun homeEn() = home(Language.EN)
    @Test fun homeZh() = home(Language.ZH)
    @Test fun titleActuallyRollsUp() {
        val heading = mutableStateOf("NightWave")
        show(Language.EN) {
            CompositionLocalProvider(LocalNightMotion provides NightMotion(true)) {
                Column { WavePageTitle(heading.value, false, Modifier.fillMaxWidth().height(48.dp)) }
            }
        }
        compose.onNodeWithText("NightWave").assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { heading.value = "Library" }
            compose.mainClock.advanceTimeBy(112)
            val old = compose.onNodeWithText("NightWave").fetchSemanticsNode().positionInRoot.y
            val incoming = compose.onNodeWithText("Library").fetchSemanticsNode().positionInRoot.y
            Assert.assertTrue("New heading enters from below", old < incoming)
            compose.mainClock.advanceTimeBy(300)
            compose.onNodeWithText("NightWave").assertDoesNotExist()
            compose.onNodeWithText("Library").assertIsDisplayed()
        } finally { compose.mainClock.autoAdvance = true }
    }
    private fun checkHeading(lang: Language) {
        val destination = mutableStateOf(QqKind.RADIO)
        show(lang) {
            Column {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    BrowserHeading(qqDiscoveryTitle(destination.value), true) {}
                }
            }
        }
        val en = lang == Language.EN
        for (kind in listOf(QqKind.RADIO, QqKind.DAILY)) {
            compose.runOnIdle { destination.value = kind }
            compose.waitForIdle()
            val title = if (kind == QqKind.RADIO) (if (en) "Radio" else "音乐电台")
                else (if (en) "Daily Picks" else "每日推荐")
            val text = compose.onNodeWithText(title).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val back = compose.onNode(hasClickAction()).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            Assert.assertTrue("Back and title should not overlap", text.left >= back.right)
            Assert.assertEquals("Same vertical centre for " + title, back.center.y, text.center.y, 1.1f)
            picture("title-" + lang.name + "-" + kind.name)
        }
    }
    @Test fun alignZh() = checkHeading(Language.ZH)
    @Test fun alignEn() = checkHeading(Language.EN)
    @Test fun glassCapsulesKeepSurroundingPixels() {
        val colors = listOf(Color(0xff15192b), Color(0xffebefff))
        show(Language.ZH) {
            Column {
                colors.forEach { bg ->
                    Box(Modifier.fillMaxWidth().background(bg).padding(12.dp)) {
                        CollectionButtons(play = { error("no playback") }, shuffle = { error("no playback") })
                    }
                }
            }
        }
        compose.waitForIdle()
        val pixels = compose.onRoot().captureToImage().asAndroidBitmap()
        val buttons = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        Assert.assertEquals(4, buttons.size)
        buttons.forEachIndexed { i, node ->
            val b = node.boundsInRoot
            val bg = colors[i / 2].toArgb()
            for (x in listOf(b.left.toInt() + 1, b.right.toInt() - 2)) {
                for (y in listOf(b.top.toInt() + 1, b.bottom.toInt() - 2)) {
                    val pixel = pixels.getPixel(x, y)
                    for (shift in listOf(0, 8, 16)) {
                        val delta = ((pixel shr shift) and 255) - ((bg shr shift) and 255)
                        Assert.assertTrue("Glass corners should show the backdrop", kotlin.math.abs(delta) <= 5)
                    }
                }
            }
            val fill = Color(pixels.getPixel((b.left + b.height * .4f).toInt(), b.center.y.toInt()))
            Assert.assertTrue("Capsule must not turn black", fill.blue > .25f)
        }
        picture("glass")
    }
    @Test fun offlineRadioShowsCount() {
        val tracks = (1..20).map { Track("id$it", "test", path = "", title = "Station $it") }
        gateway.browseCache[QqKind.RADIO, ""] = QqBrowseCache.Page(1, QqResult(tracks = tracks))
        show(Language.EN) {
            val player: PlayerModel = viewModel()
            QqDiscover(gateway, QqKind.RADIO, QqCard("", ""), player, PaddingValues(16.dp), { _, _ -> }, {}) {}
        }
        compose.onNodeWithText("20 songs").assertIsDisplayed()
        compose.onNodeWithText("Station 1").assertIsDisplayed()
        picture("radio")
    }
    @Test fun librarySections() {
        var back: () -> Unit = {}
        var picked = false
        var selected: Platform? = null
        show(Language.ZH) {
            val vm: QqLibrary = viewModel()
            val root = rememberLazyListState()
            var route by remember { mutableStateOf("") }
            val hub = remember {
                // Keep the real session guards. Seed only the isolated instrumentation ViewModel.
                @Suppress("UNCHECKED_CAST")
                val field = QqLibrary::class.java.getDeclaredField("state").apply { isAccessible = true }
                    .get(vm) as kotlinx.coroutines.flow.MutableStateFlow<QqScreen>
                field.value = QqScreen(step = QqStep.LIBRARY, shelf = shelf, gateway = gateway)
                QqHub(vm, gateway, {}, { route = it })
            }
            val nav = remember { LibraryNavigation(Platform.QQ, 0, mutableFloatStateOf(0f)) { selected = it } }
            back = { route = hub.pop() }
            CompositionLocalProvider(LocalLibraryNavigation provides nav, LocalModePicker provides { picked = true },
                LocalQqHub provides hub) {
                Column {
                    WavePageTitle(hub.here(route)?.label() ?: "音乐库", false, Modifier.padding(start = 22.dp).height(48.dp))
                    val model: PlayerModel = viewModel()
                    SlidePage(route, hub.parent(), true, back) { key ->
                        QqPage(vm, 1, key, root, model, {}, false, {}, {}, true)
                    }
                }
            }
        }
        compose.onNodeWithTag("library-switcher").assertIsDisplayed()
        compose.onNodeWithContentDescription("切换音乐平台").performClick()
        compose.runOnIdle { check(picked) }
        compose.onNodeWithText("QQ 音乐").performClick()
        compose.runOnIdle { check(selected == null) }
        picture("library")
        compose.onNodeWithTag("platform-spotify").assertIsDisplayed().performClick()
        compose.runOnIdle { check(selected == Platform.SPOTIFY) }
        for ((tab, item) in listOf("自建歌单" to "Midnight Drive", "收藏歌单" to "Saved collection",
            "收藏专辑" to album.title, "关注歌手" to artist.title)) {
            compose.onAllNodesWithText(tab)[0].performScrollTo().performClick()
            compose.onNodeWithTag("library-switcher").assertDoesNotExist()
            compose.onNodeWithText(item).assertIsDisplayed()
            if (item == artist.title) picture("artists")
            compose.runOnIdle { back() }
            compose.onNodeWithTag("library-switcher").assertIsDisplayed()
        }
    }
    @Test fun localScopesAndPlatformsAreIndependent() {
        val data = listOf(io.github.lizhongpin167.nightwave.data.Source("one", "Device", "LOCAL"),
            io.github.lizhongpin167.nightwave.data.Source("two", "NAS", "FNMUSIC"))
        val tracks = listOf(Track("demo", "one", path = "", title = "Acoustic"))
        var selected: Platform? = null
        val scope = mutableStateOf("")
        show(Language.EN) {
            val nav = remember { LibraryNavigation(Platform.LOCAL, 0, mutableFloatStateOf(0f)) { selected = it } }
            CompositionLocalProvider(LocalLibraryNavigation provides nav) {
                Column(Modifier.padding(16.dp)) {
                    LibrarySwitcher(data, tracks, scope.value) { scope.value = it }
                }
            }
        }
        compose.onNodeWithText("Device").performClick()
        compose.runOnIdle { check(scope.value == "one" && selected == null) }
        compose.onNodeWithText("NAS").performScrollTo().performClick()
        compose.runOnIdle { check(scope.value == "two" && selected == null) }
        compose.onNodeWithTag("platform-qqmusic").assertIsDisplayed().performClick()
        compose.runOnIdle { check(selected == Platform.QQ && scope.value == "two") }
        picture("local")
    }
    @Test fun sourceCapsulesTransferWidthWithoutMovingPicker() {
        val progress = mutableFloatStateOf(1f)
        show(Language.ZH) {
            val nav = remember { LibraryNavigation(Platform.SPOTIFY, 1, progress, Platform.LOCAL) {} }
            CompositionLocalProvider(LocalLibraryNavigation provides nav) {
                Box(Modifier.requiredWidth(340.dp)) { LibrarySwitcher() }
            }
        }
        fun bounds(id: String) = compose.onNodeWithTag("platform-" + id).fetchSemanticsNode().boundsInRoot
        val old = bounds("local").width
        val small = bounds("spotify").width
        val picker = bounds("picker").left
        check(old > small)
        compose.runOnIdle { progress.floatValue = .5f }
        check(kotlin.math.abs(bounds("local").width - bounds("spotify").width) <= 1f)
        check(kotlin.math.abs(bounds("picker").left - picker) <= 2f)
        compose.runOnIdle { progress.floatValue = 0f }
        check(bounds("local").width == small && bounds("spotify").width == old)
        check(bounds("picker").left == picker)
    }

    @Test fun libraryRoundTrip() {
        // Dedicated read-only AVD overlay, not the owner's phone. No account is set up.
        val prefs = app.getSharedPreferences("last_page", android.content.Context.MODE_PRIVATE)
        check(prefs.edit().putBoolean("languageTour90", true).putString("provider", "local")
            .putString("listening", "LOCAL").putInt("dock3", 0).putInt("qq_tab", 0).commit())
        val row = hasTestTag("library-sources")
        fun change(label: SemanticsMatcher, key: String) {
            val chip = hasTestTag("platform-" + key) and hasAnyAncestor(row)
            compose.onNode(chip).assertIsDisplayed()
            compose.onNode(chip).performClick()
            compose.waitUntil(10000) { prefs.getString("provider", "") == key }
            compose.waitForIdle()
            compose.onNode(chip).assertIsDisplayed().assertIsSelected()
            compose.onNode(chip and label).assertExists()
        }
        androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java).use {
            val library = hasText("音乐库") or hasText("Library") or
                hasContentDescription("音乐库") or hasContentDescription("Library")
            compose.waitUntil(12000) { compose.onAllNodes(library).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(row).assertDoesNotExist()
            compose.onNode(library).performClick()
            compose.onNode(row).assertIsDisplayed()
            change(hasText("QQ 音乐") or hasText("QQ Music"), "qqmusic")
            change(hasText("Spotify"), "spotify")
            change(hasText("我的音乐") or hasText("My Music"), "local")
            compose.onNode(row).assertIsDisplayed()
        }
    }
    @Test fun qualityAndHandoff() {
        val track = Track("demo", "qqmusic:layout", path = "", remoteId = "testMid123", title = "Slow Orbit")
        show(Language.ZH) {
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(16.dp)) {
                TimelineLabels(track.copy(album = "Hidden album"), 10L, 217000L) { error("Wrong action") }
                TrackRow(track, viewModel<PlayerModel>(), {})
            }
        }
        compose.onNodeWithText("Hidden album", substring = true).assertDoesNotExist()
        val quality = compose.onNodeWithText("音质")
        val bounds = quality.fetchSemanticsNode().boundsInRoot
        val left = compose.onNodeWithText("0:10").fetchSemanticsNode().boundsInRoot
        val right = compose.onNodeWithText("3:37").fetchSemanticsNode().boundsInRoot
        check(bounds.left > left.right && bounds.right < right.left)
        check(kotlin.math.abs(bounds.center.x - (left.left + right.right) / 2f) <= 2f)
        check(kotlin.math.abs(bounds.center.y - left.center.y) <= 2f)
        quality.performClick()
        compose.onNodeWithText("Wi-Fi").assertIsDisplayed()
        compose.onNodeWithText("非计费", substring = true).assertDoesNotExist()
        compose.onAllNodesWithText("无损")[0].performClick().assertIsSelected()
        compose.onAllNodesWithText("无损")[1].assertIsNotSelected()
        picture("quality")
        compose.onNodeWithContentDescription("关闭").performClick()
        compose.onNodeWithContentDescription("歌曲操作").performClick()
        compose.onNodeWithText("在 QQ 音乐下载").performClick()
        compose.onNodeWithText("打开 QQ 音乐").assertIsDisplayed()
        picture("handoff")
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("打开 QQ 音乐").assertDoesNotExist()
        android.os.SystemClock.sleep(320) // Let Android dispose its dialog surface before the next activity.

    }
    @Test fun sharedHeroesNavigateBothWays() {
        val cache = gateway.browseCache
        cache[QqKind.ARTIST, artist.id] = QqBrowseCache.Page(1, QqResult(header = artist))
        cache[QqKind.ARTIST_ALBUMS, artist.id] = QqBrowseCache.Page(1, QqResult(albums = listOf(album)))
        cache[QqKind.ALBUM, album.id] = QqBrowseCache.Page(1, QqResult(header = album, artists = listOf(artist)))
        show(Language.EN) {
            val player: PlayerModel = viewModel()
            var selected by remember { mutableStateOf(QqKind.ARTIST to artist) }
            QqDiscover(gateway, selected.first, selected.second, player, PaddingValues(16.dp),
                { kind, card -> selected = kind to card }, {}) {}
        }
        compose.onNodeWithText(artist.title).assertIsDisplayed()
        compose.onNodeWithText(album.title).performScrollTo().performClick()
        compose.onNodeWithText(album.title).assertIsDisplayed()
        picture("album")
        compose.onNodeWithText(artist.title, substring = true).performScrollTo().performClick()
        compose.onNodeWithText(artist.title).assertIsDisplayed()
    }

    // No transport, persistence, or account I/O should occur when changing tabs.
    @Test fun expandedChromeTimeout() {
        val player = SilentPlayer()
        val slot = InstrumentationRegistry.getArguments().getString("screenSlot")
        val tablet = slot == "tablet"
        val expanded = mutableStateOf(true)
        var unexpectedTap = false
        show(Language.ZH) {
            val view = androidx.compose.ui.platform.LocalView.current
            SideEffect { shellView = view }
            val links = PlayerLinks(androidx.compose.ui.res.painterResource(R.drawable.local_tide),
                Modifier, Modifier, null, true)
            CompositionLocalProvider(LocalTablet provides tablet, LocalNightMotion provides NightMotion(true)) {
                if (expanded.value) ExpandedPlayer(player.song, player.state.value, Appearance(motion = true),
                    player, null, links, true, { unexpectedTap = true }, null, { unexpectedTap = true })
            }
        }
        fun visible(kind: Int): Boolean = compose.runOnIdle {
            checkNotNull(androidx.core.view.ViewCompat.getRootWindowInsets(checkNotNull(shellView))).isVisible(kind)
        }
        val status = androidx.core.view.WindowInsetsCompat.Type.statusBars()
        val nav = androidx.core.view.WindowInsetsCompat.Type.navigationBars()
        val focus = compose.onNodeWithContentDescription("进入专注页")
        val song = compose.onNodeWithText("Blue Hour")
        val tap = focus.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
        val original = song.fetchSemanticsNode().boundsInRoot.center
        check(visible(status))
        val navigation = visible(nav)
        picture("player-show")
        compose.mainClock.advanceTimeBy(PLAYER_IDLE_MS + 600L)
        if (tablet) {
            compose.waitUntil(8000) { !visible(status) }
            focus.assertDoesNotExist()
        } else {
            focus.assertIsDisplayed()
            check(visible(status))
        }
        check(visible(nav) == navigation)
        check((song.fetchSemanticsNode().boundsInRoot.center - original).getDistance() < 1.5f)
        picture("player-idle")
        if (tablet) {
            // Tap the old focus position. A sleeping control must only wake up, never fire.
            compose.onRoot().performTouchInput { click(tap) }
            compose.waitUntil(4000) { visible(status) }
            focus.assertIsDisplayed()
            check(!unexpectedTap)
            compose.mainClock.advanceTimeBy(PLAYER_IDLE_MS + 600L)
            compose.waitUntil(8000) { !visible(status) }
            compose.runOnIdle { expanded.value = false }
            compose.waitUntil(4000) { visible(status) }
            check(visible(nav) == navigation)
        }
    }

    private class SilentPlayer : PlayerPort {
        val song = Track("fixture", "test", path = "", title = "Blue Hour", artist = "NightWave Studio", duration = 180000)
        override val state = kotlinx.coroutines.flow.MutableStateFlow(Playing(song.id, duration = song.duration))
        override val position = kotlinx.coroutines.flow.MutableStateFlow(63000L)
        override val actions = PlayerActions()
        override fun seek(value: Long): Unit = error("Unexpected seek")
        override fun toggle(): Unit = error("Unexpected playback")
        override fun previous(): Unit = error("Unexpected previous")
        override fun next(): Unit = error("Unexpected next")
    }

    private fun shell(lang: Language, light: Boolean) {
        val player = SilentPlayer()
        show(lang) {
            val theme = Appearance(motion = false, theme = if (light) "mono_light" else "flow")
            val view = androidx.compose.ui.platform.LocalView.current
            SideEffect { shellView = view }
            val wide = LocalConfiguration.current.smallestScreenWidthDp >= 600
            var tab by remember { mutableIntStateOf(0) }
            var enabled by remember { mutableStateOf(true) }
            val vm: QqLibrary = viewModel()
            val hub = remember { QqHub(vm, gateway, {}, {}) }
            val links = PlayerLinks(androidx.compose.ui.res.painterResource(R.drawable.local_tide),
                Modifier, Modifier, null, false)
            CompositionLocalProvider(LocalTablet provides wide) {
                NightWaveTheme(theme, "") { _, _, _ ->
                    androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                        WaveFrame(player.song, player.state.value, player, theme, links,
                            tab, tab.toFloat(), { tab = it }, {}) { bottom ->
                            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                                WavePageTitle(if (tab == 0) "NightWave" else if (tab == 1) "Lists" else "Preferences",
                                    false, Modifier.padding(start = 20.dp).height(52.dp))
                                Box(Modifier.weight(1f)) {
                                    if (tab < 2) QqHome(QqScreen(step = QqStep.LIBRARY, shelf = shelf, gateway = gateway),
                                        tab, rememberLazyListState(), PaddingValues(16.dp), hub)
                                    else Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                                        Panel {
                                            CommonPreferences(enabled, { enabled = it }, {})
                                        }
                                        Spacer(Modifier.height(12.dp))
                                        PreferenceGroup("外观与动效") {
                                            AppearanceChoices(theme, null, {}, previews = true)
                                        }
                                    }
                                }
                                bottom()
                            }
                        }
                    }
                }
            }
        }
        val en = lang == Language.EN
        val suffix = if (light) "light" else "flow"
        fun tab(label: String) = compose.onNode(hasContentDescription(label) or hasText(label))
        compose.onNodeWithText("Blue Hour").assertIsDisplayed()
        compose.onNodeWithText("Midnight Drive").assertIsDisplayed()
        picture("dock-" + suffix)
        tab(if (en) "Library" else "音乐库").performClick()
        compose.onNodeWithText("Lists").assertIsDisplayed()
        tab(if (en) "Manage" else "管理").performClick()
        compose.onNodeWithText("Preferences").assertIsDisplayed()
        compose.onNodeWithText(if (en) "Prism" else "流彩玻璃").performScrollTo().assertIsDisplayed()
        picture("settings-" + suffix)
        compose.onNode(isToggleable()).performScrollTo().assertIsOn().performClick().assertIsOff()
        tab(if (en) "Home" else "首页").performClick()
        compose.onNodeWithText("Luna").assertIsDisplayed()
        Assert.assertEquals(63000L, player.position.value)
    }
    @Test fun shellLightEnglish() = shell(Language.EN, true)
    @Test fun shellFlowChinese() = shell(Language.ZH, false)
}
