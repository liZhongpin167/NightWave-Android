package io.github.lizhongpin167.nightwave.orbit

import com.google.gson.JsonParser
import io.github.lizhongpin167.nightwave.ui.Rail
import io.github.lizhongpin167.nightwave.ui.railFor
import io.github.lizhongpin167.nightwave.ui.tabletDisplay
import io.github.lizhongpin167.nightwave.playback.cachePlayback
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.net.SocketTimeoutException

class WidePlaybackTest {
    @Test fun deviceClassificationUsesDpNotLandscapePixels() {
        assertFalse(tabletDisplay(392,1080,2.75f))
        assertTrue(tabletDisplay(720,1800,2.5f))
        assertFalse(tabletDisplay(411,1440,3.5f))
        assertTrue(tabletDisplay(420,1600,2f)) // split on tablet
    }

    @Test fun olderAndroidAndUnknownMetrics() {
        assertTrue(tabletDisplay(600,0,0f))
        assertFalse(tabletDisplay(599,0,2f))
        assertFalse(tabletDisplay(0,0,0f))
        assertFalse(tabletDisplay(0,1600,Float.NaN))
    }

    @Test fun phonesKeepCompactControlsWhenRotated() {
        assertEquals(Rail.Bottom,railFor(false,392,850))
        assertEquals(Rail.Compact,railFor(false,818,344))
        assertEquals(Rail.Compact,railFor(false,1040,655))
        assertFalse(Rail.Compact.largeArt)
    }

    @Test fun tabletCanAlsoHaveANarrowOrShortWindow() {
        assertEquals(Rail.Expanded,railFor(true,1152,720))
        assertEquals(Rail.Bottom,railFor(true,720,1152))
        assertEquals(Rail.Bottom,railFor(true,600,760))
        assertEquals(Rail.Bottom,railFor(true,1024,1366))
        assertEquals(Rail.Bottom,railFor(true,720,720))
        assertEquals(Rail.Tablet,railFor(true,900,720))
        assertEquals(Rail.Compact,railFor(true,818,344))
        assertEquals(Rail.Bottom,railFor(true,501,680))
        assertEquals(Rail.Bottom,railFor(true,480,365))
    }
    @Test fun onlyOriginalServerStreamsUseThePlaybackCache() {
        assertFalse(cachePlayback("LOCAL", false, 0) { error("Local music must bypass the cache") })
        assertFalse(cachePlayback("SMB", true, 0) { 512 })
        assertFalse(cachePlayback("SUBSONIC", false, 128) { 512 })
        assertTrue(cachePlayback("SUBSONIC", false, 0) { 512 })
        assertTrue(cachePlayback("SMB", false, 0) { 512 })
        assertFalse(cachePlayback("SMB", false, 0) { 0 })
    }
    @Test fun deviceNameDoesNotReplaceIdentity() {
        val data=JsonParser.parseString("""{"devices":[{"id":"desk","name":"书房: 夜航","is_restricted":false}]}""").asJsonObject
        assertTrue(verifiedEngine(data,"desk","书房: 夜航"))
        assertFalse(verifiedEngine(data,"other","书房: 夜航"))
        assertFalse(verifiedEngine(data,"desk"))
        assertEquals("书房: 夜航",playerName(" 书房: 夜航 "))
        assertNull(playerName("  "))
        assertNull(playerName("a".repeat(33)))
        assertNull(playerName("a\nb"))
    }
    @Test fun failedPageOnlyIsRepeated() = runBlocking {
        val offsets=mutableListOf<Int>()
        val budget=ReadBudget()
        val shelf=collectPages { offset ->
            budget.read({assertEquals(2000L,it)}) {
                offsets.add(offset)
                if(offset==1 && offsets.size==2) throw SocketTimeoutException()
                Page(listOf(Row("a","b",null)),offset,3,(offset+1).takeIf{it<3})
            }
        }
        assertEquals(listOf(0,1,1,2),offsets)
        assertEquals(3,shelf.rows.size)
    }
    @Test fun boundedRetriesAndNoWrites() = runBlocking {
        val waits=mutableListOf<Long>()
        val budget=ReadBudget()
        val failure=runCatching {budget.read<Unit>({ waits.add(it) }) { throw SocketTimeoutException() }}
        assertTrue(failure.exceptionOrNull() is SocketTimeoutException)
        assertEquals(listOf(2000L,4000L,8000L),waits)
        for (e in listOf(Expired(),Incomplete(),HttpError(403,null),HttpError(429,12))) {
            assertSame(e,runCatching {ReadBudget().read<Unit>({fail()}) {throw e}}.exceptionOrNull())
        }
    }
}
