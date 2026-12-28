package io.github.lizhongpin167.nightwave

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.lizhongpin167.nightwave.ui.AboutWave
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DeveloperCardTest {
    @get:Rule val compose = createComposeRule()

    @Test fun aboutOpensOnlyTheDeveloperProfileOnTap() {
        val opened = mutableListOf<String>()
        val links = object : UriHandler {
            override fun openUri(uri: String) { opened.add(uri) }
        }
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides links) { AboutWave() }
        }
        val card = compose.onNode(hasText("ZhongLiJan") and hasText("github.com/liZhongpin167"))
        card.performScrollTo().assertIsDisplayed().assertHasClickAction()
        compose.runOnIdle { assertTrue(opened.isEmpty()) }
        card.performClick()
        compose.runOnIdle { assertEquals(listOf("https://github.com/liZhongpin167"), opened) }
    }
}
