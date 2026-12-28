package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class VoyageLanguageTest {
    @Test fun firstSupportedLanguageWins() {
        assertEquals(Language.EN,preferredLanguage(listOf("en-GB","zh-CN")))
        assertEquals(Language.ZH,preferredLanguage(listOf("de-DE","zh-Hans-CN","en-US")))
        assertEquals(Language.EN,preferredLanguage(listOf("de-DE","en-AU","zh-CN")))
    }
    @Test fun chineseVariantsShareTheCurrentTranslation() {
        for (tag in listOf("zh","zh-CN","zh-TW","zh-Hant-HK","ZH-sg"))
            assertEquals(Language.ZH,preferredLanguage(listOf(tag)))
    }
    @Test fun emptyAndUnsupportedLanguagesUseEnglish() {
        assertEquals(Language.EN,preferredLanguage(emptyList()))
        assertEquals(Language.EN,preferredLanguage(listOf("ja-JP","fr","de")))
    }
}
