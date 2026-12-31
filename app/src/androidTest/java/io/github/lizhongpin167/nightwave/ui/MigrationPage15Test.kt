package io.github.lizhongpin167.nightwave.ui

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Appearance
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MigrationPage15Test {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    // Use an empty host, not MainActivity or MigrationPage: neither account discovery nor login is needed.
    @Test fun activityRecreationKeepsTheApplicationMigrationState() {
        val first = compose.activity
        val state = compose.runOnUiThread { (first.application as NightWaveApp).migrationState }
        compose.activityRule.scenario.recreate()
        val second = compose.activity
        assertNotSame(first, second)
        compose.runOnUiThread { assertSame(state, (second.application as NightWaveApp).migrationState) }
    }

    private fun localized(language: Language): UiLanguage {
        val context = compose.activity
        val config = Configuration(context.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(language.tag))
        }
        return UiLanguage(language, language, context.createConfigurationContext(config).resources) {}
    }

    @Test fun migrationPreviewAndConfirmationUseLocalizedCountsAndDestination() {
        val zh = localized(Language.ZH).res
        val en = localized(Language.EN).res
        assertEquals("预览时会读取两遍歌单，用歌名和歌手在目标平台搜索，确认后才会逐首收藏",
            zh.getString(R.string.migration_help))
        assertEquals("已扫描 37 首", zh.getString(R.string.migration_scanned, 37))
        assertEquals("Songs scanned: 37", en.getString(R.string.migration_scanned, 37))
        assertEquals("迁移收藏（12 首）", zh.getString(R.string.migration_start, 12))
        assertEquals("Import likes (12)", en.getString(R.string.migration_start, 12))
        val target = "Demo 100%"
        val chinese = zh.getString(R.string.migration_warning, 12, target)
        val english = en.getString(R.string.migration_warning, 12, target)
        assertTrue(chinese, "12 首歌加入 $target" in chinese && "后台继续" in chinese)
        assertTrue(english, "12 songs to Liked Songs on $target" in english && "in the background" in english)
    }

    @Test fun changingPreviewLanguageKeepsTheSelectedThemeAndEqualizer() {
        val zh = localized(Language.ZH)
        val language = mutableStateOf(localized(Language.EN))
        val initial = Appearance(motion = false, eqOverrides = mapOf(1000 to 3))
        val style = mutableStateOf(initial)
        compose.setContent {
            CompositionLocalProvider(LocalLanguage provides language.value) {
                MaterialTheme {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        AppearanceChoices(style.value, null, { style.value = it }, previews = true)
                    }
                }
            }
        }
        compose.onNodeWithText("Prism").assertIsSelected()
        compose.onNodeWithText("Soft white").performScrollTo().performClick()
        compose.onNodeWithText("Soft white").assertIsSelected()
        compose.runOnIdle { language.value = zh }
        compose.onNodeWithText("柔白").assertIsSelected()
        compose.onNodeWithText("流彩玻璃").assertIsNotSelected()
        compose.onNodeWithText("Soft white").assertDoesNotExist()
        compose.runOnIdle { assertEquals(initial.copy(theme = "mono_light"), style.value) }
    }
}
