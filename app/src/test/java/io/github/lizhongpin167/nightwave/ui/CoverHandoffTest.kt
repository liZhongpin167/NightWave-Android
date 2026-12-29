package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.*
import org.junit.Test

class CoverHandoffTest {
    @Test fun exactKeyOnlyAndIndependentHosts() {
        val frames = CoverHandoff<Any>()
        val cover = Any()
        val release = frames.hold("a", 512, cover)
        assertSame(cover, frames.read("a", 512))
        assertNull(frames.read("b", 512))
        assertNull(frames.read("a", 128))
        assertNull(CoverHandoff<Any>().read("a", 512))
        release()
        assertNull(frames.read("a", 512))
    }

    @Test fun glassWashNeverReplacesSharpCoverAtSameSize() {
        val frames = CoverHandoff<Any>()
        val cover = Any()
        val wash = Any()
        val release = frames.hold("a", 112, cover)
        val releaseWash = frames.hold("a", 112, wash, blur = 10)
        assertSame(cover, frames.read("a", 112))
        assertSame(wash, frames.read("a", 112, blur = 10))
        assertNull(frames.read("a", 112, blur = 8))
        assertNull(frames.read("b", 112, blur = 10))
        release()
        assertSame(wash, frames.read("a", 112, blur = 10))
        releaseWash()
        assertNull(frames.read("a", 112, blur = 10))
    }

    @Test fun interruptedPopCannotEvictTheReturningCover() {
        val frames = CoverHandoff<Any>()
        val cover = Any()
        val outgoing = frames.hold("a", 512, cover)
        val returning = frames.hold("a", 512, cover)
        val other = frames.hold("b", 512, Any())
        outgoing()
        other()
        assertSame(cover, frames.read("a", 512))
        val upgraded = Any()
        val fresh = frames.hold("a", 512, upgraded)
        assertSame(upgraded, frames.read("a", 512))
        fresh()
        assertSame(cover, frames.read("a", 512))
        returning()
        assertNull(frames.read("a", 512))
    }
}
