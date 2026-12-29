package io.github.lizhongpin167.nightwave.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.*
import kotlinx.coroutines.runBlocking
import org.junit.*
import java.io.File
import java.util.*

/** Isolated emulator only. Write an opaque byte range to our own random Media3 key;
 * no requests, music, or clearing other entries. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class CacheStage131Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun playerShowsOnlyTheCurrentFilesRealCache() {
        Assume.assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
        val model = rule.runOnUiThread { ViewModelProvider(rule.activity)[PlayerModel::class.java] }
        val app = model.app
        val dao = app.repository.dao
        val key = UUID.randomUUID().toString()
        val song = Track(key, key, path = "fixture.flac", title = "Blue Hour",
            artist = "NightWave", format = "FLAC", duration = 180000L, size = 8388608L)
        val entry = MetadataCache.key(song)
        val cache = app.audioCache
        val bytes = 1572864L
        val cfg = Configuration(app.resources.configuration).apply { setLocale(Locale.SIMPLIFIED_CHINESE) }
        val chinese = UiLanguage(Language.ZH, Language.ZH, app.createConfigurationContext(cfg).resources) {}
        val expected = chinese.res.getString(R.string.cache_usage, 1.5)
        try {
            runBlocking { dao.saveSource(Source(key, "Fixture", "WEBDAV")) }
            val hole = cache.startReadWrite(entry, 0L, bytes)
            try {
                val file = cache.startFile(entry, 0L, bytes)
                file.writeBytes(ByteArray(bytes.toInt()))
                cache.commitFile(file, bytes)
            } finally {
                cache.releaseHoleSpan(hole)
            }
            Assert.assertEquals(bytes, app.cachedTrackBytes(song))
            rule.waitUntil(10000) { model.sources.value.any { it.id == key } && model.controller != null }
            rule.runOnUiThread {
                model.state.value = Playing(key, duration = song.duration, metadata = song)
                model.position.value = 63000L
                model.playbackBuffer.value = PlaybackBuffer(song.id, 109000L)
            }
            rule.setContent {
                val state by model.state.collectAsState()
                val style = Appearance()
                NightWaveTheme(style, "") { _, _, _ ->
                    CompositionLocalProvider(LocalLanguage provides chinese) {
                        val links = PlayerLinks(painterResource(R.drawable.local_tide), Modifier, Modifier, null, true)
                        ExpandedPlayer(song, state, style, model, null, links, true, null,
                            { Text("Fixture queue") }, {})
                    }
                }
            }
            val label = hasText(expected, substring = true)
            rule.waitUntil(6000) { rule.onAllNodes(label).fetchSemanticsNodes().isNotEmpty() }
            rule.onNode(label).assertIsDisplayed()
            fun capture(name: String) {
                val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
                File(app.cacheDir, "qq104-cache-$name.png").outputStream().use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
            capture("player")
            rule.onNodeWithContentDescription("播放列表").assertIsDisplayed().performClick()
            rule.onNodeWithText("Fixture queue").assertIsDisplayed()
            capture("queue")
            rule.runOnUiThread { model.state.value = Playing("another") }
            rule.onNode(label).assertDoesNotExist()
        } finally {
            cache.removeResource(entry)
            runBlocking { dao.deleteSource(key) }
        }
    }
}
