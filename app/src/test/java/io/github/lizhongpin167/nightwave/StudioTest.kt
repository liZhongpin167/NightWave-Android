package io.github.lizhongpin167.nightwave

import io.github.lizhongpin167.nightwave.playback.*
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.equalizerHz
import io.github.lizhongpin167.nightwave.data.withEqGain
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class StudioTest {
    private fun rms(hz:Int,t:Tone,amplitude:Int=3000):Double {
        val filter=ToneFilter(44100,1)
        var power=0.0
        repeat(132300) { i ->
            val value=filter.sample((sin(i*2*PI*hz/44100)*amplitude).toInt(),0,t).toDouble()
            if(i>=88200) power+=value*value
        }
        return sqrt(power/44100)
    }
    private val flat=Tone(1f,1f,1f,false)
    @Test fun neutralAndSeparateChannels(){
        val filter=ToneFilter(44100,2)
        for(x in -32768..32767) assertEquals(x,filter.sample(x,0,flat).toInt())
        assertEquals(0,filter.sample(0,1,flat.copy(low=2f)).toInt())
    }
    @Test fun legacyThreeBandProfiles(){
        for((hz,boost) in listOf(55 to flat.copy(low=2f),900 to flat.copy(mid=2f),12000 to flat.copy(high=2f)))
            assertTrue(rms(hz,boost)>rms(hz,flat)*1.4)
    }
    @Test fun everyFrequencyBoostsAndCutsItsOwnCenterByTheRequestedDb() {
        assertEquals(listOf(31, 63, 125, 250, 500, 1000, 2000, 4000, 8000, 16000), equalizerHz)
        for (hz in equalizerHz) {
            val dry = rms(hz, flat)
            for (db in listOf(-6, 6)) {
                val tone = Tone(Appearance().withEqGain(hz, db))
                val actual = 20 * log10(rms(hz, tone) / dry)
                assertEquals("$hz Hz", db.toDouble(), actual, .05)
            }
        }
        val boost = Tone(Appearance().withEqGain(1000, 9))
        assertEquals(1.0, rms(63, boost) / rms(63, flat), .01)
        assertEquals(1.0, rms(16000, boost) / rms(16000, flat), .01)
    }
    @Test fun noAliasingAboveNyquistOrStateLeakingAcrossChannelsAndResets() {
        val top = Tone(Appearance().withEqGain(16000, 6))
        assertTrue(ToneFilter(32000, 2).bypass(top))
        assertTrue(ToneFilter(22050, 2).bypass(top))
        val filter = ToneFilter(48000, 2)
        assertFalse(filter.bypass(top))
        assertEquals(32767, filter.sample(32767, 0, top).toInt())
        assertEquals(0, filter.sample(0, 1, top).toInt())
        assertTrue(filter.bypass(flat))
        assertEquals(0, filter.sample(0, 0, top).toInt())
        assertFalse(filter.bypass(flat.copy(level = true)))
    }
    @Test fun dynamics(){
        val leveled=flat.copy(level=true)
        assertTrue(rms(440,leveled,1000)>rms(440,flat,1000))
        assertTrue(rms(440,leveled,27000)<rms(440,flat,27000))
    }
}
