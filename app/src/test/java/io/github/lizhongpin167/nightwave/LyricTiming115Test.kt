package io.github.lizhongpin167.nightwave

import io.github.lizhongpin167.nightwave.data.*
import org.junit.Assert.*
import org.junit.Test

class LyricTiming115Test {
    @Test fun prefixUtf16OffsetAndRest() {
        val cue = Lyrics.parse("[offset:50]\n[150,600](150,200,0)🌙(450,300,0) A").single()
        assertEquals("🌙 A",cue.text)
        assertEquals(100L,cue.time)
        assertEquals(LyricWord(0,2,100L,300L),cue.highlightedWord(100))
        assertNull(cue.highlightedWord(320))
        assertEquals(2,cue.highlightedWord(401)?.from)
        assertNull(cue.highlightedWord(700))
    }
    @Test fun invalidTimingKeepsOnlyText() {
        val cue=Lyrics.parse("[50,300](50,100,0)A(20,100,0)B").single()
        assertEquals("AB",cue.text)
        assertTrue(cue.words.isEmpty())
    }
    @Test fun layersAlignByTimestampNotIndex() {
        val cues = Lyrics.parse(Lyrics.withLayers("[150,500](150,250,0)A\n[900,500](900,250,0)B",
            "[00:00.900]甲", ""))
        assertTrue(cues[0].translation.isEmpty())
        assertEquals("甲", cues[1].translation)
    }

    @Test fun plainTimestampsRemainUsable() {
        assertEquals(120L, Lyrics.parse("[00:00.12]X").single().time)
    }
}
