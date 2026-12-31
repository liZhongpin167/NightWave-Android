package io.github.lizhongpin167.nightwave.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.lyrics.ai.AiSettings
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AiKeyInput133Test {
    @get:Rule val rule = createComposeRule()

    @Test fun onlyExplicitManualEntryCreatesAnEditorAndPasteDismissesIt() {
        val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
        val language = UiLanguage(Language.SYSTEM, Language.ZH, resources) {}
        val draft = AiServiceDraft(AiSettings())
        var reads = 0
        rule.setContent {
            CompositionLocalProvider(LocalLanguage provides language) {
                AiKeyInput(draft, enabled = true, invalid = false, edited = {}) {
                    reads++
                    draft.paste("fixture-example")
                }
            }
        }
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
        rule.runOnIdle { assertEquals(0, reads) }
        rule.onNodeWithTag("ai-key-paste").performClick()
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
        rule.onNodeWithText("fixture-example").assertDoesNotExist()
        rule.runOnIdle { assertEquals(1, reads); assertEquals("fixture-example", draft.secret) }
        rule.onNodeWithTag("ai-key-manual").performClick()
        rule.onNode(hasSetTextAction()).assertIsFocused()
        rule.onNodeWithTag("ai-key-paste").performClick()
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
        rule.runOnIdle { assertEquals(2, reads) }
    }
}
