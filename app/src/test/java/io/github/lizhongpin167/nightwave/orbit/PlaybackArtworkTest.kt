package io.github.lizhongpin167.nightwave.orbit

import org.junit.Assert.*
import org.junit.Test

class PlaybackArtworkTest {
    private val song=Row("empathy","artist","track-A")
    private val playing=Now("local",song,true,12345)
    private val art=song.copy(image="art-A")
    private val other=art.copy(uri="track-B",image="art-B")
    @Test fun queueFallbackDoesNotChangePosition(){
        assertEquals(playing.copy(row=art),playing.withLibraryArt(null,listOf(other,art),null,null))
    }
    @Test fun neverMatchTitlesOrMissingIds(){
        assertSame(playing,playing.withLibraryArt(playing.copy(row=other),listOf(other),null,listOf(other)))
        val missing=playing.copy(row=song.copy(uri=null))
        assertSame(missing,missing.withLibraryArt(null,listOf(art.copy(uri=null)),null,null))
    }
    @Test fun originalIdFindsRelinkedCover(){
        assertEquals("art-A",playing.copy(row=song.copy(uri="relinked"),original="track-A")
            .withLibraryArt(null,emptyList(),listOf(art),null).row.image)
    }
    @Test fun savedAndPreviousCoverSurviveSparseSamples(){
        val first=playing.withLibraryArt(null,emptyList(),null,listOf(art))
        assertEquals("art-A",playing.withLibraryArt(first,emptyList(),null,null).row.image)
        val fresh=playing.copy(row=art.copy(image="new"))
        assertSame(fresh,fresh.withLibraryArt(first,emptyList(),null,null))
    }
}
