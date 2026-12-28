package io.github.lizhongpin167.nightwave

import io.github.lizhongpin167.nightwave.playback.*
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
    @Test fun threeBands(){
        for((hz,boost) in listOf(55 to flat.copy(low=2f),900 to flat.copy(mid=2f),12000 to flat.copy(high=2f)))
            assertTrue(rms(hz,boost)>rms(hz,flat)*1.4)
    }
    @Test fun dynamics(){
        val leveled=flat.copy(level=true)
        assertTrue(rms(440,leveled,1000)>rms(440,flat,1000))
        assertTrue(rms(440,leveled,27000)<rms(440,flat,27000))
    }
}
