package io.github.lizhongpin167.nightwave

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.font.FontFamily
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
    private fun picture(name: String): Bitmap {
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
        check(slot in setOf("", "phone", "tablet", "landscape"))
        File(app.cacheDir, "qq104-" + slot + name + ".png").outputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        return bitmap
    }
    private fun verticalList() = compose.onNode(hasScrollToIndexAction() and
        SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))

    private fun railFrom(title: String) = compose.onNode(hasScrollToIndexAction() and
        SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange) and
        hasAnyDescendant(hasText(title)))

    private fun home(lang: Language) {
        // A duplicate must not consume a slot, and a wide screen must not add a fifth shortcut.
        val homeShelf = shelf.copy(saved = listOf(shelf.lists.last()) + shelf.saved +
            listOf(list("4", "Night Drive"), list("5", "Overflow playlist")))
        val songs = listOf("Quiet Signal", "Cloud Break", "Horizon", "Aurora").mapIndexed { i, title ->
            Track("sample-$i", gateway.owner, path = "", title = title, artist = "Demo $i",
                cover = "android.resource://${app.packageName}/${R.drawable.voyage_1}")
        }
        fun seed(kind: QqKind, rows: QqResult) {
            gateway.browseCache[kind, ""] = QqBrowseCache.Page(1, rows)
        }
        fun batch(prefix: String) = List(18) { i ->
            songs[i % songs.size].copy(id = "$prefix-$i", title = "$prefix $i")
        }
        seed(QqKind.DAILY, QqResult(tracks = batch("Daily")))
        seed(QqKind.RADIO, QqResult(tracks = batch("Station")))
        seed(QqKind.RECOMMENDED, QqResult(playlists = listOf(list("52", "Forest Walk"))))
        seed(QqKind.RANKS, QqResult(ranks = List(16) { QqCard("rank-$it", "Chart $it") }))
        seed(QqKind.NEW_SONGS, QqResult(tracks = songs))
        gateway.browseCache[QqKind.NEW_ALBUMS, ""] = QqBrowseCache.Page(1, QqResult(albums =
            listOf("Amber", "Blue Hour", "Twilight").mapIndexed { i, title ->
                QqCard("record-$i", title, "android.resource://${app.packageName}/" +
                    listOf(R.drawable.voyage_0, R.drawable.voyage_1, R.drawable.voyage_2)[i], "Demo $i")
            }))
        lateinit var root: androidx.compose.foundation.lazy.LazyListState
        show(lang) {
            val vm: QqLibrary = viewModel()
            val hub = remember { QqHub(vm, gateway, {}, {}) }
            root = rememberLazyListState()
            Column {
                HomeIdentity(shelf.name, shelf.avatar, false, Modifier.padding(horizontal = 16.dp), gateway.owner)
                QqHome(QqScreen(step = QqStep.LIBRARY, shelf = homeShelf, gateway = gateway), 0,
                    root, PaddingValues(16.dp), hub, viewModel<PlayerModel>())
            }
        }
        compose.onNodeWithText("Luna").assertIsDisplayed()
        val en = lang == Language.EN
        val personal = if (en) "My Playlists" else "个人歌单"
        val liked = if (en) "Liked Songs" else "我喜欢"
        val heading = compose.onNodeWithText(personal).assertHasClickAction().assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val refresh = compose.onNodeWithContentDescription(if (en) "Refresh QQ Music library" else "刷新 QQ 音乐曲库")
            .assertHasClickAction().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        Assert.assertEquals(heading.center.y, refresh.center.y, 1f)
        Assert.assertTrue(refresh.left >= heading.right)
        val shortcut = compose.onNodeWithText(liked).assertHasClickAction().assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        picture("home-" + lang.name)
        compose.onNodeWithText("2091-02-03", substring = true).assertDoesNotExist()
        compose.onNodeWithText(if (lang == Language.EN) "QQ Music membership" else "QQ 音乐会员权益")
            .assertDoesNotExist()
        compose.onNodeWithTag("library-switcher").assertDoesNotExist()
        // Refresh is part of the personal header, not an extra footer after the last shelf.
        val sections = listOf("lists", "daily", "radio", "picks", "ranks", "albums", "new")
        compose.runOnIdle { Assert.assertEquals(sections.size, root.layoutInfo.totalItemsCount) }
        fun section(key: String, title: String, first: String, end: Pair<Int, String>? = null) {
            val index = sections.indexOf(key)
            verticalList().performScrollToIndex(index)
            compose.runOnIdle {
                Assert.assertEquals(key, root.layoutInfo.visibleItemsInfo.single { it.index == index }.key)
            }
            compose.onNodeWithText(title).assertHasClickAction().assertIsDisplayed()
            val firstRow = compose.onNodeWithText(first).assertHasClickAction().performScrollTo().assertIsDisplayed()
            if (key == "daily" || key == "radio" || key == "new") {
                val rail = railFrom(first).fetchSemanticsNode().boundsInRoot
                Assert.assertEquals(shortcut.left, rail.left, 1f)
                // Allow the grouped cell's own inset, not a second carousel gutter.
                val inset = firstRow.fetchSemanticsNode().boundsInRoot.left - rail.left
                Assert.assertTrue("$key: first row inset $inset px", inset in 0f..with(compose.density) { 12.dp.toPx() })
            }
            if (end != null) {
                railFrom(first).performScrollToIndex(end.first)
                compose.onNodeWithText(end.second).assertHasClickAction().performScrollTo().assertIsDisplayed()
            }
            compose.onNodeWithText(if (en) "Explore music" else "发现音乐").assertDoesNotExist()
            compose.onNodeWithText(if (en) "Saved Albums" else "收藏专辑").assertDoesNotExist()
            compose.onNodeWithText(album.title).assertDoesNotExist()
        }
        section("lists", personal, liked)
        for (title in listOf("Midnight Drive", "Saved collection", "Night Drive")) {
            compose.onNodeWithText(title).assertHasClickAction().performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithText("Overflow playlist").assertDoesNotExist()
        section("daily", if (en) "Daily Picks" else "每日推荐", "Daily 0", 5 to "Daily 17")
        section("radio", if (en) "Radio" else "音乐电台", "Station 0", 5 to "Station 17")
        section("picks", if (en) "Playlists for Luna" else "专属于Luna的歌单", "Forest Walk")
        section("ranks", if (en) "Charts" else "排行榜", "Chart 0", 15 to "Chart 15")
        section("albums", if (en) "New Albums" else "新碟上架", "Amber")
        section("new", if (en) "New Songs" else "新歌速递", "Quiet Signal", 1 to "Aurora")
        verticalList().performScrollToIndex(sections.lastIndex)
        compose.runOnIdle {
            Assert.assertEquals("new", root.layoutInfo.visibleItemsInfo.last().key)
        }
        compose.onNodeWithText(if (en) "Explore music" else "发现音乐").assertDoesNotExist()
    }
    @Test fun homeEn() = home(Language.EN)
    @Test fun homeZh() = home(Language.ZH)
    private fun seedShelf(vm: QqLibrary, fixture: QqShelf = shelf) {
        // Preserve the production session guards; only seed the isolated fixture VM.
        @Suppress("UNCHECKED_CAST")
        val field = QqLibrary::class.java.getDeclaredField("state").apply { isAccessible = true }
            .get(vm) as kotlinx.coroutines.flow.MutableStateFlow<QqScreen>
        // Supply the first local track so LikedPreview never has to ask the service for it.
        field.value = QqScreen(step = QqStep.LIBRARY, shelf = fixture, gateway = gateway,
            opened = fixture.lists.first { it.dirId == 201 },
            songs = listOf(Track("liked-1", gateway.owner, path = "", title = "Seaside",
                cover = "android.resource://${app.packageName}/${R.drawable.voyage_1}")))
    }
    private fun membership(lang: Language) {
        show(lang) {
            val vm: QqLibrary = viewModel()
            val player: PlayerModel = viewModel()
            val account = remember(vm) { vm.also { seedShelf(it) } }
            QqPage(account, 2, "", rememberLazyListState(), player, {}, false, {}, {}, true)
        }
        compose.onNodeWithText("Luna").assertIsDisplayed()
        compose.onNodeWithText(if (lang == Language.EN) "QQ Music membership" else "QQ 音乐会员权益")
            .assertIsDisplayed().performClick()
        compose.onNodeWithText("2091-02-03", substring = true).assertIsDisplayed()
    }
    @Test fun membershipEn() = membership(Language.EN)
    @Test fun membershipZh() = membership(Language.ZH)
    @Test fun likedCollectionJourney() {
        val favorite = list("42", "我喜欢", 201).copy(trackCount = 1896,
            artworkUrl = "android.resource://" + app.packageName + "/" + R.drawable.qq_wave)
        val rows = List(400) { i ->
            Track("qqmusic:test$i", gateway.owner, "id$i", "", if (i == 1) "Overwater" else "Night $i",
                artist = "NightWave", metadataKey = "${i + 1}|")
        }
        show(Language.ZH) {
            val vm: QqLibrary = viewModel()
            val player: PlayerModel = viewModel()
            val nav = remember(vm) {
                QqLibrary::class.java.getDeclaredField("started").apply { isAccessible = true }.setBoolean(vm, true)
                @Suppress("UNCHECKED_CAST")
                val field = QqLibrary::class.java.getDeclaredField("state").apply { isAccessible = true }
                    .get(vm) as kotlinx.coroutines.flow.MutableStateFlow<QqScreen>
                field.value = QqScreen(QqStep.LIBRARY, shelf = shelf.copy(lists = listOf(favorite)),
                    gateway = gateway, opened = favorite, songs = rows, trackError = true, syncing = true,
                    likes = QqLikes(gateway.owner, "42", rows.mapTo(hashSetOf()) { it.remoteId }, false))
                LibraryNavigation(Platform.QQ, 1, mutableFloatStateOf(0f)) {}
            }
            CompositionLocalProvider(LocalLibraryNavigation provides nav, LocalModePicker provides {}) {
                NightWave(player, qq = true)
            }
        }
        fun swatch(): Int {
            val cover = compose.onNodeWithTag("liked-cover", useUnmergedTree = true).assertIsDisplayed()
            val pixels = try {
                cover.captureToImage().asAndroidBitmap()
            } catch (_: ComposeTimeoutException) {
                // As with picture(), a dialog surface may still be detaching. Retry only
                // the frame grab, never an assertion, tap, navigation, or service request.
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                cover.captureToImage().asAndroidBitmap()
            }
            val sample = pixels.getPixel(pixels.width / 2, pixels.height / 7)
            Assert.assertTrue("Blue-violet, not the server's artwork",
                android.graphics.Color.blue(sample) - android.graphics.Color.red(sample) > 48)
            return sample
        }
        compose.onNodeWithText("我喜欢").performScrollTo().assertIsDisplayed()
        val initialColor = swatch()
        picture("favorites-home")
        compose.onNodeWithText("我喜欢").performClick()
        compose.onNodeWithText("播放全部").assertExists()
        Assert.assertEquals(android.graphics.Color.blue(initialColor).toDouble(),
            android.graphics.Color.blue(swatch()).toDouble(), 4.0)
        compose.onNodeWithText("继续加载").assertExists()
        picture("favorites-open")
        compose.onNodeWithText("Overwater").performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithContentDescription("歌曲操作")[1].performClick()
        compose.onNodeWithText("QQ 音乐 · 我喜欢").performClick()
        compose.onNodeWithText("这会同步更改你的 QQ 音乐曲库。").assertExists()
        compose.onAllNodesWithText("取消喜欢").assertCountEquals(2)
        // Never submit a cloud change. This fixture has no login or QQ session.
        compose.onNodeWithText("取消").performClick()
        compose.onNode(hasScrollToIndexAction() and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).performScrollToIndex(96)
        picture("favorites-down")
        compose.onNodeWithText("我喜欢").assertIsDisplayed()
        swatch()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("我喜欢").assertIsDisplayed()
        compose.onNode(hasContentDescription("首页") or hasText("首页")).performClick()
        verticalList().performScrollToNode(hasText("我喜欢"))
        compose.onNodeWithText("我喜欢").performScrollTo().assertIsDisplayed()
        swatch()
        picture("favorites-pinned")
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithText("我喜欢").performClick()
            compose.mainClock.advanceTimeBy(208)
            picture("favorites-flight")
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.onNodeWithText("播放全部").assertIsDisplayed()
        swatch()
        compose.onNodeWithContentDescription("在歌单里搜索").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("water")
        compose.onNodeWithText("Overwater").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Night 0").assertDoesNotExist()
    }
    // A deterministic local PNG exercises the same decoder, clipping and shared layer as a
    // real cover. The gold disk and turquoise sea also give us landmarks at thumbnail scale.
    private fun moonlitCoast(): Bitmap = Bitmap.createBitmap(900, 900, Bitmap.Config.ARGB_8888).apply {
        val canvas = Canvas(this)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, 0f, 562f, intArrayOf(
            0xff0b143e.toInt(), 0xff384ca2.toInt(), 0xff9c73bc.toInt(), 0xffffa083.toInt()),
            floatArrayOf(0f, .48f, .79f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, 900f, 562f, paint)
        paint.shader = RadialGradient(612f, 252f, 256f, 0xaaffb766.toInt(), 0x00ffb766, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, 900f, 550f, paint)
        paint.shader = null
        val random = kotlin.random.Random(104)
        paint.color = 0xcce0eeff.toInt()
        repeat(130) {
            canvas.drawCircle(random.nextFloat() * 900, random.nextFloat() * 202, 1f + random.nextFloat() * 2f, paint)
        }
        paint.color = 0xffffd578.toInt()
        canvas.drawCircle(612f, 252f, 108f, paint)
        fun ridge(rgb: Int, vararg heights: Int) {
            val land = Path().apply {
                moveTo(0f, 560f)
                heights.forEachIndexed { i, h -> lineTo(i * 900f / heights.lastIndex, h.toFloat()) }
                lineTo(900f, 560f)
                close()
            }
            paint.color = rgb
            canvas.drawPath(land, paint)
        }
        ridge(0xff625195.toInt(), 396, 429, 365, 411, 378, 455, 412, 484, 433, 457, 381, 419, 353)
        ridge(0xff303c7c.toInt(), 402, 361, 436, 396, 475, 499, 464, 492, 509, 461, 443, 385)
        ridge(0xff102451.toInt(), 440, 474, 438, 508, 522, 544, 550, 537, 497, 464)
        paint.shader = LinearGradient(0f, 550f, 0f, 900f, intArrayOf(
            0xff65c9d2.toInt(), 0xff078698.toInt(), 0xff083663.toInt()), floatArrayOf(0f, .46f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 550f, 900f, 900f, paint)
        paint.shader = null
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = 0xbaffde93.toInt()
        repeat(32) { i ->
            val x = 612f + (random.nextFloat() - .5f) * (70 + i * 4)
            val half = 12f + random.nextFloat() * 47f
            paint.strokeWidth = 2f + random.nextFloat() * 5f
            canvas.drawLine(x - half, 555f + i * 8, x + half, 555f + i * 8, paint)
        }
        paint.style = Paint.Style.STROKE
        repeat(7) { i ->
            val y = 647f + i * 46f
            paint.color = if (i % 2 == 0) 0x9027e0d8.toInt() else 0x80224c85.toInt()
            paint.strokeWidth = 5f + i * 1.5f
            canvas.drawPath(Path().apply {
                moveTo(0f, y)
                cubicTo(255f, y - 123f, 358f, y + 101f, 558f, y + 15f)
                cubicTo(782f, y - 74f, 830f, y - 54f, 930f, y - 25f)
            }, paint)
        }
    }

    // Find a *sharp*, solid moon. A blurred backdrop has neither this colour plateau
    // nor the two dark edges, and must never be measured as the moving foreground.
    private fun moon(frame: Bitmap): Rect? {
        fun gold(c: Int) = (c shr 16 and 255) >= 248 && (c shr 8 and 255) in 206..220 && (c and 255) in 111..129
        val row = IntArray(frame.width)
        var left = 0
        var y = 0
        var diameter = 0
        for (j in 0 until frame.height) {
            frame.getPixels(row, 0, row.size, 0, j, row.size, 1)
            var run = 0
            for (x in row.indices) {
                if (gold(row[x])) { run++; continue }
                if (run > diameter && run >= 4) {
                    val margin = 2 + run / 6
                    if (x - run >= margin && x + margin < row.size &&
                        (row[x - run - margin] shr 16 and 255) < 218 && (row[x + margin] shr 16 and 255) < 218) {
                        left = x - run
                        diameter = run
                        y = j
                    }
                }
                run = 0
            }
        }
        if (diameter == 0) return null
        val x = left + diameter / 2
        var top = y
        var bottom = y + 1
        while (top > 0 && gold(frame.getPixel(x, top - 1))) top--
        while (bottom < frame.height && gold(frame.getPixel(x, bottom))) bottom++
        return Rect(left, top, left + diameter, bottom).takeIf {
            kotlin.math.abs(it.height() - diameter) <= 2 + diameter / 8
        }
    }

    // Project the screen-space moon centre and diameter onto the actual end points.
    // Both position and size must follow the same path, independent of the chosen easing.
    private fun assertCoverPath(leg: String, start: Rect, end: Rect, frames: Map<Long, Rect>) {
        val dx = end.exactCenterX() - start.exactCenterX()
        val dy = end.exactCenterY() - start.exactCenterY()
        val dd = (end.width() - start.width()).toFloat()
        val length = kotlin.math.sqrt(dx * dx + dy * dy + dd * dd)
        val tolerance = maxOf(.018f, 3f / length)
        val progress = frames.map { (ms, disk) ->
            val x = disk.exactCenterX() - start.exactCenterX()
            val y = disk.exactCenterY() - start.exactCenterY()
            val d = disk.width() - start.width()
            val t = (x * dx + y * dy + d * dd) / (length * length)
            val error = maxOf(kotlin.math.abs(x - dx * t), kotlin.math.abs(y - dy * t), kotlin.math.abs(d - dd * t))
            Assert.assertTrue("$leg @${ms}ms: off path by $error px ($disk)", error <= maxOf(4f, length * .035f))
            Assert.assertTrue("$leg @${ms}ms: outside the endpoints ($t)", t in -tolerance..(1f + tolerance))
            t
        }
        Assert.assertTrue("$leg: too few intermediate positions $progress", progress.count { it in 0.05f..0.95f } >= 3)
        for ((a, b) in progress.zipWithNext()) {
            Assert.assertTrue("$leg: reversal or jump in 32 ms $progress", b - a in -tolerance..(.36f + tolerance))
        }
        for ((a, b, c) in progress.windowed(3)) {
            if (b in 0.1f..0.9f) Assert.assertTrue("$leg: stalled mid-flight $progress", c - a > tolerance)
        }
    }

    @Test fun coveredCollectionJourney() {
        val png = File.createTempFile("qq104-coast-", ".png", app.cacheDir)
        val automatic = compose.mainClock.autoAdvance
        val sample = app.resources.configuration.screenWidthDp in 1..599 &&
            InstrumentationRegistry.getArguments().getString("screenSlot") != "tablet"
        val trace = StringBuilder("phase,clock_ms,center_x_px,center_y_px,diameter_px\n")
        fun record(phase: String, ms: Long, disk: Rect) {
            trace.appendLine("$phase,$ms,${disk.exactCenterX()},${disk.exactCenterY()},${disk.width()}")
        }
        try {
            png.outputStream().use { check(moonlitCoast().compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val rows = List(36) { i -> Track("qqmusic:coast$i", gateway.owner, "coast$i", "",
                "Tide ${i + 1}", artist = "NightWave", metadataKey = "${i + 1}|") }
            val playlist = list("73", "月落潮汐", 7).copy(trackCount = rows.size,
                artworkUrl = android.net.Uri.fromFile(png).toString())
            show(Language.ZH) {
                val vm: QqLibrary = viewModel()
                val player: PlayerModel = viewModel()
                val nav = remember(vm) {
                    QqLibrary::class.java.getDeclaredField("started").apply { isAccessible = true }.setBoolean(vm, true)
                    @Suppress("UNCHECKED_CAST")
                    val state = QqLibrary::class.java.getDeclaredField("state").apply { isAccessible = true }
                        .get(vm) as kotlinx.coroutines.flow.MutableStateFlow<QqScreen>
                    state.value = QqScreen(QqStep.LIBRARY, shelf = QqShelf("Luna", lists = listOf(playlist)),
                        gateway = gateway, opened = playlist, songs = rows, syncing = true)
                    LibraryNavigation(Platform.QQ, 1, mutableFloatStateOf(0f)) {}
                }
                CompositionLocalProvider(LocalLibraryNavigation provides nav, LocalModePicker provides {}) {
                    NightWave(player, qq = true)
                }
            }
            val hero = compose.onNodeWithTag("playlist-full-cover", useUnmergedTree = true)
            val liked = compose.onNodeWithTag("liked-cover", useUnmergedTree = true)
            fun awaitImage(node: SemanticsNodeInteraction) {
                compose.waitUntil(12_000) { moon(node.captureToImage().asAndroidBitmap()) != null }
            }
            fun inspect(frame: Bitmap): Rect {
                liked.assertDoesNotExist()
                val disk = checkNotNull(moon(frame)) { "Lost the original moon in the foreground cover" }
                val x = disk.centerX() - disk.width() * 7 / 5
                val sky = Color(frame.getPixel(x, disk.centerY()))
                val sea = Color(frame.getPixel(x, disk.centerY() + disk.width() * 2))
                Assert.assertTrue("Night sky should stay on the left of the moon", sky.blue > sky.red + .16f)
                Assert.assertTrue("Turquoise wave should stay below the sky", sea.green > sea.red + .12f)
                return disk
            }
            fun flight(leg: String, keyMs: Long, frames: MutableMap<Long, Rect>, keyImage: () -> Bitmap): Rect {
                val clock = compose.mainClock
                if (!sample) {
                    clock.advanceTimeBy(keyMs)
                    return inspect(keyImage())
                }
                val start = clock.currentTime
                clock.advanceTimeBy(48)
                compose.waitForIdle() // Place both endpoints and let the source layer record.
                val first = if (leg == "in") 80L else 96L
                for (ms in first..(first + 256L) step 32L) {
                    clock.advanceTimeBy(start + ms - clock.currentTime)
                    val disk = if (ms == keyMs) inspect(keyImage()) else {
                        val frame = compose.onRoot().captureToImage().asAndroidBitmap()
                        checkNotNull(moon(frame)) { "$leg @${ms}ms: foreground image disappeared" }
                    }
                    record(leg, clock.currentTime - start, disk)
                    frames[ms] = disk
                }
                return frames.getValue(keyMs)
            }
            val incoming = linkedMapOf<Long, Rect>()
            val outgoing = linkedMapOf<Long, Rect>()
            // Select the real Home tab regardless of the last page saved by another QA case.
            compose.onNode(hasContentDescription("首页") or hasText("首页")).performClick()
            verticalList().performScrollToNode(hasText(playlist.title))
            val entry = compose.onNodeWithText(playlist.title)
            entry.performScrollTo().assertIsDisplayed()
            hero.assertDoesNotExist()
            awaitImage(compose.onRoot())
            val home = inspect(picture("covered-home"))
            record("home", 0, home)
            compose.mainClock.autoAdvance = false
            entry.performClick()
            val entering = flight("in", 112L, incoming) { picture("covered-in") }
            compose.mainClock.autoAdvance = true
            compose.onNodeWithText("播放全部").assertIsDisplayed()
            awaitImage(hero.assertIsDisplayed())
            val bounds = hero.fetchSemanticsNode().boundsInRoot
            val full = inspect(picture("covered-open"))
            record("open", 0, full)
            Assert.assertTrue("Full original square", kotlin.math.abs(bounds.width - bounds.height) <= 2f)
            Assert.assertTrue("Cover must expand beyond thumbnail size", full.width() > home.width() * 2)
            Assert.assertEquals(.24f, full.width() / bounds.width, .025f)
            Assert.assertEquals(.68f, (full.exactCenterX() - bounds.left) / bounds.width, .035f)
            Assert.assertEquals(.28f, (full.exactCenterY() - bounds.top) / bounds.height, .035f)
            compose.mainClock.autoAdvance = false
            compose.onNodeWithContentDescription("返回").performClick()
            val leaving = flight("out", 192L, outgoing) { picture("covered-out") }
            compose.mainClock.autoAdvance = true
            entry.assertIsDisplayed()
            hero.assertDoesNotExist()
            compose.onNodeWithText("播放全部").assertDoesNotExist()
            awaitImage(compose.onRoot())
            val restored = inspect(picture("covered-restored"))
            record("restored", 0, restored)
            for (flight in listOf(entering, leaving)) {
                Assert.assertTrue("Expected an intermediate cover: $home -> $flight -> $full",
                    flight.width() > home.width() && flight.width() < full.width())
            }
            Assert.assertEquals(home.exactCenterX(), restored.exactCenterX(), 2f)
            Assert.assertEquals(home.exactCenterY(), restored.exactCenterY(), 2f)
            Assert.assertEquals(home.width().toFloat(), restored.width().toFloat(), 2f)
            if (sample) {
                assertCoverPath("in", home, full, incoming)
                assertCoverPath("out", full, restored, outgoing)
            }
        } finally {
            compose.mainClock.autoAdvance = automatic
            png.delete()
            if (sample) File(app.cacheDir, "qq104-phone-covered-motion.csv").writeText(trace.toString())
        }
    }
    // Reproduce the case where the player is expanded over Management, not the library.
    // The isolated AVD uses a synthetic Room row, a disconnected player and a cached artist.
    @Test fun playerArtistBackFromManagement() = playerArtistBack(false)
    @Test fun playerCoArtistBackFromManagement() = playerArtistBack(true)

    private fun playerArtistBack(multiple: Boolean) {
        val prefs = app.getSharedPreferences("last_page", 0)
        val savedTab = prefs.getInt("qq_tab", 0)
        val savedPlayer = prefs.getBoolean("qq_player", false)
        val credits = if (multiple) """,["other","Other artist"]""" else ""
        val song = Track("qqmusic:layout:ripple-artist", gateway.owner, "ripple-artist", "",
            "Ripple test", artist = if (multiple) "Northern Lights / Other artist" else artist.title,
            duration = 180000L, metadataKey = """1|[0,"",[["artist","Northern Lights"]$credits]]""")
        val dao = (app.applicationContext as NightWaveApp).repository.dao
        val old = kotlinx.coroutines.runBlocking { dao.track(song.id) }
        gateway.browseCache[QqKind.ARTIST, artist.id] = QqBrowseCache.Page(1,
            QqResult(header = artist, playlists = listOf(list("17", "Artist playlist"))))
        gateway.browseCache[QqKind.ARTIST_ALBUMS, artist.id] = QqBrowseCache.Page(1, QqResult(albums = listOf(album)))
        lateinit var dispatcher: androidx.activity.OnBackPressedDispatcher
        try {
            prefs.edit().putInt("qq_tab", 2).putBoolean("qq_player", true).apply()
            kotlinx.coroutines.runBlocking { dao.saveTracks(listOf(song)) }
            show(Language.ZH) {
                val vm: QqLibrary = viewModel()
                val player: PlayerModel = viewModel()
                dispatcher = checkNotNull(androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current)
                    .onBackPressedDispatcher
                remember(vm) {
                    QqLibrary::class.java.getDeclaredField("started").apply { isAccessible = true }.setBoolean(vm, true)
                    seedShelf(vm)
                    PlayerModel::class.java.getDeclaredMethod("releasePlayback").apply { isAccessible = true }.invoke(player)
                    player.state.value = Playing(song.id, duration = song.duration)
                    true
                }
                CompositionLocalProvider(LocalModePicker provides {}) { NightWave(player, qq = true) }
            }
            val collapse = compose.onNodeWithContentDescription("收起播放页")
            compose.waitUntil(10000) { compose.onAllNodesWithContentDescription("收起播放页").fetchSemanticsNodes().isNotEmpty() }
            collapse.assertIsDisplayed()
            compose.onNodeWithText(song.artist).performTouchInput { click() }
            if (multiple) compose.onNodeWithText(artist.title).performClick()
            compose.onNodeWithContentDescription("返回").assertIsDisplayed()
            // A solo credit appears a second time inside the dock's song row.
            compose.onNode(hasText(artist.title) and !hasText(song.title)).assertIsDisplayed()
            collapse.assertDoesNotExist()
            if (multiple) compose.onNodeWithContentDescription("返回").performClick()
            else compose.runOnUiThread { dispatcher.onBackPressed() }
            collapse.assertIsDisplayed()
            compose.onNodeWithText(song.title).assertIsDisplayed()
            collapse.performClick()
            compose.runOnIdle { Assert.assertEquals(2, prefs.getInt("qq_tab", -1)) }
            collapse.assertDoesNotExist()
        } finally {
            prefs.edit().putInt("qq_tab", savedTab).putBoolean("qq_player", savedPlayer).apply()
            kotlinx.coroutines.runBlocking { if (old == null) dao.deleteTrack(song.id) else dao.saveTracks(listOf(old)) }
        }
    }

    @Test fun artistChildrenReturnOneVisitAtATimeInTheRealShell() {
        val cache = gateway.browseCache
        val child = list("17", "Artist playlist")
        val releases = (1..8).map { QqCard("a$it", "Release $it") } + album
        cache[QqKind.ARTIST, artist.id] = QqBrowseCache.Page(1,
            QqResult(header = artist, playlists = listOf(child)))
        cache[QqKind.ARTIST_ALBUMS, artist.id] = QqBrowseCache.Page(1, QqResult(albums = releases))
        cache[QqKind.ALBUM, album.id] = QqBrowseCache.Page(1,
            QqResult(header = album, artists = listOf(artist)))
        lateinit var dispatcher: androidx.activity.OnBackPressedDispatcher
        show(Language.ZH) {
            val vm: QqLibrary = viewModel()
            val player: PlayerModel = viewModel()
            dispatcher = checkNotNull(androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current)
                .onBackPressedDispatcher
            val nav = remember(vm) {
                // Prevent both session restoration and I/O. open() has no owner, so seed its result.
                QqLibrary::class.java.getDeclaredField("started").apply { isAccessible = true }
                    .setBoolean(vm, true)
                @Suppress("UNCHECKED_CAST")
                val field = QqLibrary::class.java.getDeclaredField("state").apply { isAccessible = true }
                    .get(vm) as kotlinx.coroutines.flow.MutableStateFlow<QqScreen>
                field.value = QqScreen(QqStep.LIBRARY, shelf = shelf.copy(lists = listOf(child)),
                    gateway = gateway, opened = child)
                LibraryNavigation(Platform.QQ, 1, mutableFloatStateOf(0f)) {}
            }
            CompositionLocalProvider(LocalLibraryNavigation provides nav, LocalModePicker provides {}) {
                NightWave(player, qq = true)
            }
        }
        verticalList().performScrollToNode(hasText("关注歌手"))
        compose.onNodeWithText("关注歌手").performScrollTo().performClick()
        compose.onNodeWithText(artist.title).performClick()
        compose.onNodeWithText("Release 1").performScrollTo()
        compose.onNode(hasScrollToIndexAction() and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)).performScrollToIndex(8)
        val cover = compose.onNodeWithText(album.title)
        val x = cover.assertIsDisplayed().getUnclippedBoundsInRoot().left
        cover.performClick()
        compose.onNodeWithText(artist.title, substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText(artist.title).assertExists()
        Assert.assertEquals(x.value, cover.assertIsDisplayed().getUnclippedBoundsInRoot().left.value, .5f)
        compose.onNodeWithText(child.title).performScrollTo().performClick()
        compose.onNodeWithText(child.title).assertIsDisplayed()
        compose.runOnUiThread {
            dispatcher.onBackPressed()
            dispatcher.onBackPressed() // two callbacks before the next composition must only pop once
        }
        compose.onNodeWithText(artist.title).assertExists()
        compose.onNodeWithText(child.title).assertIsDisplayed()
        compose.onNodeWithTag("library-switcher").assertDoesNotExist()
        compose.runOnUiThread { dispatcher.onBackPressed() }
        compose.onNodeWithText("关注歌手").assertIsDisplayed()
        compose.onNodeWithTag("library-switcher").assertDoesNotExist()
        compose.runOnUiThread { dispatcher.onBackPressed() }
        compose.onNodeWithTag("library-switcher").assertIsDisplayed()
    }
    @Test fun partialQqAlbum() {
        show(Language.ZH) {
            val vm: QqLibrary = viewModel()
            val hub = remember { QqHub(vm, gateway, {}, {}) }
            val partial = shelf.copy(issues = mapOf(QqGroup.ALBUMS to QqReadIssue(QqProblem.NETWORK)))
            QqLibrarySectionPage(QqScreen(step = QqStep.LIBRARY, shelf = partial, gateway = gateway),
                QqLibrarySection.ALBUMS, PaddingValues(16.dp), hub)
        }
        compose.onNodeWithText("连接中断", substring = true).assertIsDisplayed()
        compose.onNodeWithText("重试").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText(album.title).assertIsDisplayed()
        picture("album-retry")
    }
    @Test fun effectsScope() {
        lateinit var dispatcher: androidx.activity.OnBackPressedDispatcher
        show(Language.ZH) {
            dispatcher = checkNotNull(androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current)
                .onBackPressedDispatcher
            var route by remember { mutableStateOf("") }
            val open: (String) -> Unit = { route = it }
            val back: () -> Unit = { route = managementParent(route) }
            Column {
                Row { BrowserHeading(route.ifEmpty { "管理" }, route.isNotEmpty(), back = back) }
                Box(Modifier.weight(1f)) {
                    ArtworkPage(route, managementParent(route), true, back) { page ->
                        if (page.isEmpty()) Column(Modifier.verticalScroll(rememberScrollState())) {
                            Panel { CommonPreferences(true, {}, open) }
                        } else ManagementPage(page, Appearance(motion = false), open, back) {}
                    }
                }
            }
        }
        compose.onNodeWithText(SOUND_ROUTE).performScrollTo().performClick()
        compose.onNodeWithText("这些设置适用于", substring = true).assertDoesNotExist()
        compose.onNodeWithText("预加载下一首").assertIsDisplayed()
        compose.onNodeWithText("完成").assertDoesNotExist()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("预加载下一首").assertDoesNotExist()
        compose.onNodeWithText(LIKE_SYNC_ROUTE).performScrollTo().performClick()
        compose.onNodeWithText("完成").assertDoesNotExist()
        verticalList().performScrollToNode(hasText(MIGRATION_ROUTE))
        compose.onNodeWithText(MIGRATION_ROUTE).performScrollTo().assertHasClickAction()
        compose.runOnUiThread { dispatcher.onBackPressed() }
        compose.onNodeWithText("管理").assertIsDisplayed()
        compose.onNodeWithText(SOUND_ROUTE).performScrollTo().assertHasClickAction()
    }
    @Test fun appearanceKeepsControlsWithoutHelperCopy() {
        show(Language.ZH) { AppearancePanel(Appearance(motion = false), null) {} }
        compose.onNodeWithText("中文和英文字体可以分别设置。").assertDoesNotExist()
        compose.onNodeWithText("重置字体").assertExists()
        compose.onNodeWithText("背景亮度").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("歌词与按钮保持清晰").assertDoesNotExist()
    }
    @Test fun independentFonts() {
        // This fixture changes preferences; never run it on an existing user profile.
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("fontFixture") == "fresh")
        val prefs = (app.applicationContext as NightWaveApp).preferences
        show(Language.ZH) {
            val current by prefs.appearance.collectAsState(initial = null)
            current?.let {
                CompositionLocalProvider(LocalDisplayFonts provides rememberDisplayFonts(it.fonts)) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        DisplayFontPanel(it.fonts)
                    }
                }
            }
        }
        fun defaults(n: Int) {
            compose.waitUntil(5000) {
                compose.onAllNodesWithText("夜航默认").fetchSemanticsNodes().size == n
            }
        }
        defaults(2)
        compose.onAllNodesWithText("夜航默认")[0].performClick()
        compose.onNodeWithText("系统衬线").performClick()
        defaults(1)
        compose.onNodeWithText("夜航默认").performClick()
        compose.onNodeWithText("等宽字体").performClick()
        defaults(0)
        compose.onNodeWithText("系统衬线").assertIsDisplayed()
        compose.onNodeWithText("等宽字体").assertIsDisplayed()
        compose.onNodeWithText("中文和英文字体可以分别设置。").assertDoesNotExist()
        compose.onNodeWithText("不会上传", substring = true).assertDoesNotExist()
        compose.onNodeWithText("32 MB", substring = true).assertDoesNotExist()
        val preview = compose.onNodeWithText("夜航 · NightWave", substring = true)
            .fetchSemanticsNode().config[SemanticsProperties.Text].first()
        fun face(index: Int) = preview.spanStyles.firstOrNull { index in it.start until it.end }?.item?.fontFamily
        Assert.assertEquals(FontFamily.Serif, face(0))
        Assert.assertEquals(FontFamily.Monospace, face(preview.text.indexOf("NightWave")))
        Assert.assertNull(face(preview.text.indexOf("23:08")))
        picture("fonts-zh")
        compose.onNodeWithText("重置字体").performScrollTo().performClick()
        defaults(2)
    }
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
        fun cards(first: QqCard) = listOf(first) + (1..9).map { i ->
            QqCard("${first.id}-$i", "${first.title} $i")
        }
        val fixture = shelf.copy(albums = cards(album), artists = cards(artist))
        var back: () -> Unit = {}
        var picked = false
        var selected: Platform? = null
        show(Language.ZH) {
            val vm: QqLibrary = viewModel()
            val root = rememberLazyListState()
            var route by remember { mutableStateOf("") }
            val hub = remember {
                seedShelf(vm, fixture)
                QqHub(vm, gateway, {}, { route = it })
            }
            val nav = remember { LibraryNavigation(Platform.QQ, 0, mutableFloatStateOf(0f)) { selected = it } }
            val rendered = route
            back = { route = hub.pop(rendered) }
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
            val entry = hasText(tab) and hasClickAction()
            verticalList().performScrollToNode(entry)
            if (item == album.title || item == artist.title) {
                verticalList().performScrollToNode(hasText(item))
                compose.onNodeWithText(item).performScrollTo().assertIsDisplayed().assertHasClickAction()
                railFrom(item).performScrollToIndex(9)
                compose.onNodeWithText("$item 9").assertIsDisplayed().assertHasClickAction()
                verticalList().performScrollToNode(entry)
            }
            compose.onNode(entry).assertIsDisplayed().performClick()
            compose.onNodeWithTag("library-switcher").assertDoesNotExist()
            compose.onNodeWithText(item).assertIsDisplayed()
            if (item == artist.title) picture("artists")
            compose.runOnIdle { back() }
            verticalList().performScrollToIndex(0)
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
        val autoHide = tablet || slot == "landscape"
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
        if (slot == "landscape") {
            val sleeve = compose.onNode(hasContentDescription("专辑封面", substring = true))
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
            val unit = with(compose.density) { 1.dp.toPx() }
            val title = song.fetchSemanticsNode().boundsInRoot
            val fold = compose.onNodeWithContentDescription("收起播放页").fetchSemanticsNode().boundsInRoot
            check(kotlin.math.abs(sleeve.center.y - root.center.y) < 12 * unit) { "Cover too low: $sleeve vs $root" }
            check(sleeve.left > fold.right && title.left > sleeve.right + 16 * unit)
            check(title.top >= focus.fetchSemanticsNode().boundsInRoot.bottom && title.height >= 24 * unit)
        }
        check(visible(status))
        val navigation = visible(nav)
        picture("player-show")
        compose.mainClock.advanceTimeBy(PLAYER_IDLE_MS + 600L)
        if (autoHide) {
            compose.waitUntil(8000) { !visible(status) }
            focus.assertDoesNotExist()
        } else {
            focus.assertIsDisplayed()
            check(visible(status))
        }
        check(visible(nav) == navigation)
        check((song.fetchSemanticsNode().boundsInRoot.center - original).getDistance() < 1.5f)
        picture("player-idle")
        if (autoHide) {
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
                                if (tab == 0) HomeIdentity(shelf.name, shelf.avatar, false,
                                    Modifier.padding(horizontal = 16.dp), gateway.owner)
                                else WavePageTitle(if (tab == 1) "Lists" else "Preferences",
                                    false, Modifier.padding(start = 20.dp).height(52.dp))
                                Box(Modifier.weight(1f)) {
                                    if (tab < 2) QqHome(QqScreen(step = QqStep.LIBRARY, shelf = shelf, gateway = gateway),
                                        tab, rememberLazyListState(), PaddingValues(16.dp), hub, viewModel<PlayerModel>())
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
        compose.onNodeWithText(if (en) "My Playlists" else "个人歌单").assertHasClickAction().assertIsDisplayed()
        picture("dock-" + suffix)
        verticalList().performScrollToNode(hasText("Midnight Drive"))
        compose.onNodeWithText("Midnight Drive").assertHasClickAction().assertIsDisplayed()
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
