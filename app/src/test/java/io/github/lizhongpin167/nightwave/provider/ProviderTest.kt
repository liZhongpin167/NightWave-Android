package io.github.lizhongpin167.nightwave.provider

import io.github.lizhongpin167.nightwave.ui.ListeningMode
import io.github.lizhongpin167.nightwave.ui.FirstStop
import org.junit.Assert.*
import org.junit.Test

class ProviderTest {
    @Test fun onlyImplementedSourcesAreSelectable() {
        val installed = io.github.lizhongpin167.nightwave.provider.apple.appleEnabled
        val expected = mutableListOf("local", "spotify", "qqmusic", "kugou")
        if (installed) expected.add("apple")
        assertEquals(expected, MusicSource.available.map { it.key })
        if (!installed) assertEquals(MusicSource.SPOTIFY, MusicSource.restore(ListeningMode.ONLINE, "apple"))
    }

    @Test fun deviceQqAndKugouShareTheLibraryShell() {
        assertEquals(listOf(MusicSource.LOCAL, MusicSource.QQ, MusicSource.KUGOU),
            MusicSource.entries.filter { it.usesLibraryPlayer })
        val online = FirstStop.choices(ListeningMode.ONLINE).map { it.source }
        val expected = mutableListOf(MusicSource.SPOTIFY, MusicSource.QQ, MusicSource.KUGOU)
        assertEquals(expected, online)
    }

    @Test fun unknownSourceDoesNotChangeLocalOrUnconfiguredMode() {
        assertEquals(listOf(FirstStop.DEVICE, FirstStop.SERVER), FirstStop.choices(ListeningMode.LOCAL))
        assertEquals(FirstStop.SPOTIFY, FirstStop.defaultFor(ListeningMode.ONLINE))
        assertEquals(MusicSource.LOCAL, MusicSource.restore(ListeningMode.LOCAL, "unknown-service"))
        assertNull(MusicSource.restore(null, "unknown-service"))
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
