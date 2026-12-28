package io.github.lizhongpin167.nightwave

import io.github.lizhongpin167.nightwave.data.RadioCandidate
import io.github.lizhongpin167.nightwave.playback.nextRadio
import org.junit.Assert.*
import org.junit.Test

class RadioTest {
    private val songs = listOf(RadioCandidate("a","local",true), RadioCandidate("b","local",true),
        RadioCandidate("c","nas",false))

    @Test fun localBridgeThenAllSources() {
        assertEquals("b" to false, songs.nextRadio(setOf("a"),"a",true))
        assertEquals("c" to false, songs.nextRadio(setOf("a","b"),"b",false))
    }

    @Test fun wrapNeverRepeatsCurrent() {
        val (id, wrapped) = songs.nextRadio(setOf("a","b","c"),"b",false)!!
        assertTrue(wrapped)
        assertNotEquals("b",id)
        assertNull(songs.take(1).nextRadio(setOf("a"),"a",true))
    }
}
