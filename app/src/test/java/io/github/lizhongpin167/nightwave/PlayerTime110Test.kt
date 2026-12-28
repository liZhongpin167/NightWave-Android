package io.github.lizhongpin167.nightwave

import io.github.lizhongpin167.nightwave.data.*
import io.github.lizhongpin167.nightwave.ui.NightMotion
import org.junit.Assert.*
import org.junit.Test

class PlayerTime110Test {
    @Test fun oldDefaultsAndExplicitTiming() {
        assertEquals(720, Appearance().playerTransitionMs)
        for (old in listOf(null,420,480)) assertEquals(720,playerTime(old,false,false))
        assertEquals(720,playerTime(480,true,false))
        for (manual in listOf(200,420,520,640,720,800)) assertEquals(manual,playerTime(manual,true,false))
        assertEquals(480,playerTime(480,true,true))
    }

    @Test fun playerHasRoomToMoveAfterFirstQuarter() {
        val curve = NightMotion.Player
        assertTrue(curve.transform(.25f) in .2f.. .44f)
        assertTrue(curve.transform(.25f) < NightMotion.Smooth.transform(.25f))
        assertTrue(curve.transform(.5f) in .56f.. .86f)
        assertTrue((0..99).all { curve.transform(it/100f) <= curve.transform((it+1)/100f) })
        assertEquals(150,NightMotion(true,true).duration(640))
        assertEquals(0,NightMotion(false).duration(640))
    }
}
