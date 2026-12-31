package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageMotion22Test {
    @Test fun reversingOnlyTheVisiblePartUsesOneBudgetAndRespectsLightMotion() {
        val full = NightMotion(true)
        val light = NightMotion(true, light = true)
        val off = NightMotion(false)
        var previous = 0
        for (step in 0..100) {
            val progress = step / 100f
            val ms = full.retraceDuration(progress)
            assertTrue(ms in previous..NightMotion.PEER)
            assertTrue(light.retraceDuration(progress) in 0..minOf(ms, NightMotion.FAST))
            assertEquals(0, off.retraceDuration(progress))
            previous = ms
        }
        assertEquals(0, full.retraceDuration(0f))
        assertEquals(NightMotion.PRESS, full.retraceDuration(.01f))
        assertEquals(148, full.retraceDuration(.5f))
        assertEquals(NightMotion.PEER, full.retraceDuration(1f))
    }

    @Test fun searchLiftAndReturnStayOnTheSameTrackFromToolbarToTablet() {
        for (height in listOf(128, 790, 1800, 2560)) {
            val foreground = searchPageOffset(height, true)
            val background = searchPageOffset(height, false)
            assertTrue(foreground > 0 && foreground <= height * .03f)
            assertTrue(background < 0 && -background <= foreground / 2)
        }
        var last = 0f
        for (frame in 0..100) {
            val fraction = NightMotion.Search.transform(frame / 100f)
            assertTrue(fraction >= last && fraction <= 1f)
            last = fraction
        }
        assertEquals(1f, last, 0f)
    }
}
