package io.github.lizhongpin167.nightwave.ui

import android.graphics.Bitmap
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.media3.datasource.*
import androidx.media3.datasource.cache.ContentMetadata
import androidx.test.platform.app.InstrumentationRegistry
import com.musicone.source.sdk.*
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.*
import io.github.lizhongpin167.nightwave.playback.kgStream
import io.github.lizhongpin167.nightwave.provider.kugou.*
import java.io.File
import java.util.UUID
import org.junit.*
import org.junit.Assert.*

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class KgTablet09Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @Before fun isolated() {
        Assume.assumeTrue(Build.HARDWARE == "ranchu" &&
            InstrumentationRegistry.getArguments().getString("kgFixture") == "sandbox")
    }
    @Test fun replaySkipsUpstreamAndResumesFromFirstHole() {
        val app = rule.runOnUiThread { ViewModelProvider(rule.activity)[PlayerModel::class.java].app }
        val cache = app.audioCache
        val key = "kg9:" + UUID.randomUUID()
        val data = ByteArray(65536) { (it % 127).toByte() }
        val requests = mutableListOf<Long>()
        val factory = DataSource.Factory {
            val bytes = ByteArrayDataSource(data)
            object: DataSource by bytes {
                override fun open(spec: DataSpec): Long {
                    requests.add(spec.position)
                    return bytes.open(spec)
                }
            }
        }
        fun read(count: Int, cacheOn: Boolean = true) {
            val stream = kgStream(if (cacheOn) cache else null, factory)
            try {
                stream.open(DataSpec.Builder().setUri("nightwave://track/" + UUID.randomUUID()).setKey(key).build())
                val result = ByteArray(count)
                var n = 0
                while (n < count) {
                    val got = stream.read(result, n, count - n)
                    check(got > 0)
                    n += got
                }
                assertArrayEquals(data.copyOf(count), result)
            } finally { stream.close() }
        }
        try {
            read(8192)
            assertEquals(8192L, cache.getCachedBytes(key, 0, Long.MAX_VALUE))
            read(data.size)
            assertEquals(listOf(0L, 8192L), requests)
            assertEquals(data.size.toLong(), ContentMetadata.getContentLength(cache.getContentMetadata(key)))
            read(data.size)
            assertEquals(2, requests.size)
            read(data.size, false)
            assertEquals(3, requests.size)
        } finally { cache.removeResource(key) }
    }

    @Test fun tabletShelvesPlaylistAndPlayer() {
        val model = rule.runOnUiThread { ViewModelProvider(rule.activity)[PlayerModel::class.java] }
        val vm = rule.runOnUiThread { ViewModelProvider(rule.activity)[KgAccount::class.java] }
        check(vm.profile == null)
        val rows = (1..8).map { SourceCollection(TrackIdentity("kg", "demo", "$it"),
            "fixture-$it", "Playlist $it — a long name", count = 120, accountFavorites = it == 1) }
        val songs = (1..12).map { KgItem("item", "Test track $it", "Test", artist = "Example",
            hash = "a".repeat(32)).details("demo")!! }
        val visit = KgVisit("kg:list:1", "", rows.first(), "demo")
        val song = Track("kugou:demo:1", "kugou:demo", path = "", title = "Test track", artist = "Artist",
            album = "Album", duration = 180000)
        rule.runOnUiThread {
            fun fixture(name: String, value: Any) {
                val prop = vm.javaClass.getDeclaredField(name + "\$delegate").apply { isAccessible = true }
                @Suppress("UNCHECKED_CAST")
                (prop.get(vm) as MutableState<Any>).value = value
            }
            fixture("sections", mapOf(SourceLibrarySection.CREATED_COLLECTIONS to rows))
            fixture("tracks", songs)
            fixture("daily", songs)
            model.app.kugou.reports.value = mapOf(song.id to KgReport("HI_RES", "flac", 1800000, false, KgHit.FULL))
        }
        var screen by mutableIntStateOf(0)
        rule.setContent {
            val style = Appearance(motion = false)
            NightWaveTheme(style, "") { _, _, _ ->
                CompositionLocalProvider(LocalTablet provides true, LocalPageWidth provides 864) {
                    val pad = PaddingValues(16.dp)
                    Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                        Box(Modifier.width(864.dp).fillMaxHeight()) {
                            key(screen) {
                                when (screen) {
                                    0, 1 -> KgLanding(vm, screen, false, rememberLazyListState(), pad, {}, { _, _ -> })
                                    2 -> KgTracks(vm, visit, false, pad) { _, _ -> }
                                    3 -> ExpandedPlayer(song, Playing(song.id, duration = song.duration, metadata = song),
                                        style, model, null, PlayerLinks(painterResource(R.drawable.local_tide),
                                        Modifier, Modifier, null, true), true, null, {}, {})
                                }
                            }
                        }
                    }
                }
            }
        }
        fun save(name: String) {
            rule.waitForIdle()
            val bitmap = if (name == "quality") {
                // The player and the modal occupy separate windows. Capture this
                // isolated virtual display as a whole rather than either root.
                rule.onNode(hasText("FLAC", substring = true)).assertIsDisplayed()
                // The dialog has its own window; semantics can precede SurfaceFlinger.
                rule.mainClock.advanceTimeBy(700)
                rule.waitForIdle()
                android.os.SystemClock.sleep(900)
                InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            } else rule.onRoot().captureToImage().asAndroidBitmap()
            File(model.app.cacheDir, "kg09-$name.png").outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        fun row(i: Int) = rule.onNodeWithText(rows[i].title).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(row(1).right < row(2).left)
        assertEquals(row(1).center.y, row(3).center.y, 2f)
        save("home")
        rule.runOnIdle { screen = 1 }
        rule.onNodeWithText(rows[1].title).assertIsDisplayed()
        save("library")
        rule.runOnIdle { screen = 2 }
        rule.onNodeWithText("Test track 1").assertIsDisplayed()
        save("detail")
        rule.runOnIdle { screen = 3 }
        rule.onNodeWithText("Hi-Res").assertIsDisplayed()
        save("player")
        rule.onNodeWithText("Hi-Res").performClick()
        rule.waitUntil(5000) { rule.onAllNodes(hasText("FLAC", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        save("quality")
    }
}
