package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.provider.MusicSource
import io.github.lizhongpin167.nightwave.provider.SourceCenter
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LibraryEntry22Test {
    @get:Rule val rule = createComposeRule()
    private val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
    private val language = UiLanguage(Language.SYSTEM, Language.ZH, resources) {}

    @Test fun phoneAndTabletHaveJustOneRowAboveTheShelf() {
        val width = mutableIntStateOf(350)
        val nav = LibraryNavigation(MusicSource.QQ, 0, mutableFloatStateOf(0f)) {}
        rule.setContent {
            CompositionLocalProvider(LocalLanguage provides language, LocalLibraryNavigation provides nav) {
                Box(Modifier.requiredWidth(width.intValue.dp)) {
                    LibraryLanding { Box(Modifier.fillMaxSize().testTag("shelf")) }
                }
            }
        }
        fun bounds(tag: String) = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        for (size in listOf(350, 960)) {
            rule.runOnIdle { width.intValue = size }
            rule.onNodeWithTag("unified-library").assertDoesNotExist()
            rule.onNodeWithTag("platform-picker").assertExists()
            for (source in MusicSource.available) rule.onNodeWithTag("platform-" + source.key).assertExists()
            assertEquals(bounds("library-sources").top, bounds("library-switcher").top)
            assertEquals(bounds("library-sources").bottom, bounds("library-switcher").bottom)
            assertEquals(6f, (bounds("shelf").top - bounds("library-sources").bottom).value, 1f)
        }
    }

    @Test fun pickerNeverOffersAllMusicEvenWithoutAShare() {
        val actions = mutableListOf<String>()
        val share = mutableStateOf<MusicSource?>(null)
        rule.setContent {
            CompositionLocalProvider(LocalLanguage provides language) {
                SourceCenter(MusicSource.QQ, share.value, Appearance(motion = false), null,
                    close = { actions.add("close") }, confirm = { actions.add("switch") })
            }
        }
        rule.onNodeWithText(resources.getString(R.string.all_library_13)).assertDoesNotExist()
        rule.onNodeWithTag("unified-library").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(emptyList<String>(), actions)
            share.value = MusicSource.SPOTIFY
        }
        rule.onNodeWithText(resources.getString(R.string.all_library_13)).assertDoesNotExist()
        rule.onNodeWithTag("unified-library").assertDoesNotExist()
    }
}
