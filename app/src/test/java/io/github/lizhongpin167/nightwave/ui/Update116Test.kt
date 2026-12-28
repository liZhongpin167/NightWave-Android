package io.github.lizhongpin167.nightwave.ui

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class Update116Test {
    private val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val sample = """{"schema":1,"package":"nightwave.test","channels":{"stable":{"versionName":"1.0","versionCode":117,"url":"https://example.org/v.apk","bytes":3,"sha256":"$hash","notes":"Test"},"beta":null}}"""
    private fun read(json:String = sample, version:Int=116, lane:UpdateLane=UpdateLane.STABLE,
                     root:String="https://example.org/feed.json", trial:Boolean=false) =
        parseFeed(json,root.toHttpUrl(),trial,"nightwave.test",lane,version)
    @Test fun onlySelectedNewerBuild() {
        assertEquals(117,read()!!.build)
        assertNull(read(version=117))
        assertNull(read(version=118))
        assertNull(read(lane=UpdateLane.BETA))
        assertThrows(Exception::class.java){read(lane=UpdateLane.NIGHTLY)}
    }
    @Test fun rejectInvalidData() {
        listOf(sample.replace("nightwave.test","wrong"),sample.replace(hash,"bad"),
            sample.replace("example.org","other.org"),sample.replace("https:","http:"),
            sample.replace("117","-1"),sample.replace(":3,",":999999999,"),"{").forEach {
            assertThrows(Exception::class.java){read(it)}
        }
    }
    @Test fun httpOnlyOnTrialLoopback() {
        val local=sample.replace("https://example.org","http://127.0.0.1:38116")
        assertThrows(Exception::class.java){read(local,root=TRIAL_FEED)}
        assertNotNull(read(local,root=TRIAL_FEED,trial=true))
        assertThrows(Exception::class.java){read(local,root=TRIAL_FEED+"x",trial=true)}
    }
    @Test fun correctLengthAndDigestRequired() {
        fun copy(s:String):String {
            val sink=ByteArrayOutputStream()
            verifyTransfer(s.byteInputStream(),sink,read()!!){}
            return sink.toString("UTF-8")
        }
        assertEquals("abc",copy("abc"))
        for(s in listOf("ab","abcd","abd")) assertThrows(Exception::class.java){copy(s)}
    }
    @Test fun dailyCheck() {
        assertTrue(checkDue(5,0))
        assertFalse(checkDue(DAY_MS,1))
        assertTrue(checkDue(DAY_MS+1,1))
        assertTrue(checkDue(1,10))
    }
    @Test fun resumeHonorsOptOutAndDailyReminder() {
        assertFalse(automaticDue(false, DAY_MS, 0, 0))
        assertTrue(automaticDue(true, DAY_MS, 0, 0))
        assertFalse(automaticDue(true, DAY_MS, 1, 0))
        assertTrue(automaticDue(true, DAY_MS + 1, 1, 0))
    }
    @Test fun offlineRetryDoesNotWaitForTomorrow() {
        assertFalse(automaticDue(true, 61000, 0, 1001))
        assertTrue(automaticDue(true, 61001, 0, 1001))
        assertTrue(automaticDue(true, 10, 20, 30))
    }
    @Test fun queueDoesNotOverplayOrDeleteHistory() {
        val q = listOf("a","b","c","a","a")
        fun place(key:String, at:Int=1)=nextPlacement(q.size,at,key){q[it]}
        assertEquals(QueuePlacement(2,3),place("a"))
        assertEquals(QueuePlacement(2,2),place("c"))
        assertEquals(QueuePlacement(2,null),place("d"))
        assertEquals(QueuePlacement(5,null),place("c",4))
        assertNull(place("b"))
        assertNull(place("a",-1))
    }
}
