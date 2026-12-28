package io.github.lizhongpin167.nightwave.provider

import io.github.lizhongpin167.nightwave.ui.ListeningMode
import org.junit.Assert.*
import org.junit.Test

class ProviderTest {
    @Test fun onlyImplementedSourcesAreSelectable() {
        val installed = io.github.lizhongpin167.nightwave.provider.apple.appleEnabled
        assertEquals(if (installed) listOf("local", "spotify", "qqmusic", "apple") else listOf("local", "spotify", "qqmusic"),
            MusicSource.available.map { it.key })
        if (!installed) assertEquals(MusicSource.SPOTIFY, MusicSource.restore(ListeningMode.ONLINE, "apple"))
    }

    @Test fun onlyDeviceAndQqUseTheLocalPlayer() {
        assertEquals(listOf(MusicSource.LOCAL, MusicSource.QQ),
            MusicSource.entries.filter { it.usesLibraryPlayer })
        val online = io.github.lizhongpin167.nightwave.ui.FirstStop.entries
            .filter { it.mode == ListeningMode.ONLINE }.map { it.source }
        assertEquals(listOf(MusicSource.SPOTIFY, MusicSource.QQ), online)
    }

    @Test fun servicesNeverSupplyScreens() {
        for (contract in listOf(MusicProvider::class.java, ProviderSearch::class.java,
            ProviderAccount::class.java, ProviderLibrary::class.java, ProviderCatalog::class.java)) {
            assertFalse(contract.methods.any { method ->
                method.name.startsWith("Screen") || method.parameterTypes.any {
                    it.name == "androidx.compose.runtime.Composer"
                }
            })
        }
    }

    @Test fun legacyAndUnknownSelectionsPreserveSpotify() {
        assertNull(MusicSource.restore(null, null))
        for (value in listOf(null, "local", "removed", "kugou-preview")) {
            assertEquals(MusicSource.SPOTIFY, MusicSource.restore(ListeningMode.ONLINE, value))
        }
        assertEquals(MusicSource.LOCAL, MusicSource.restore(ListeningMode.LOCAL, "kugou-preview"))
        MusicSource.available.forEach { assertEquals(it, MusicSource.restore(it.mode, it.key)) }
    }

    @Test fun sharedLinksStayWithTheirProvider() {
        val song = "a".repeat(22)
        assertEquals(SharedItem(MusicSource.SPOTIFY, "spotify:track:" + song),
            parseSharedItem("https://open.spotify.com/track/" + song))
        assertNull(parseSharedItem("https://example.org/track/" + song))
    }
}
