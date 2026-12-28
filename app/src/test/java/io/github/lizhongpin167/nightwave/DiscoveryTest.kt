package io.github.lizhongpin167.nightwave

import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.ui.unheardAlbums
import org.junit.Assert.assertEquals
import org.junit.Test

class DiscoveryTest {
    @Test fun excludeWholePlayedAlbumButKeepOtherSourcesAndArtists() {
        val t=Track("first","one",path="a.mp3",title="Song",artist="Solo",albumArtist="Band",album="Live")
        val songs=listOf(t,t.copy(id="second",artist="Guest",recent=42),
            t.copy(id="third",sourceId="two"),t.copy(id="fourth",albumArtist="Different"),
            t.copy(id="unknown",album="未知专辑"),t.copy(id="none",album=""))
        assertEquals(setOf("third","fourth"),unheardAlbums(songs).map{it.id}.toSet())
    }
}
