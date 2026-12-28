package io.github.lizhongpin167.nightwave.orbit

import io.github.lizhongpin167.nightwave.ui.*
import org.junit.Assert.*
import org.junit.Test

class PlayerRegressionTest {
    private val rows = List(746) { Row("song $it", "artist", "id:$it", "cover:$it", 90000) }
    private val playing = Now("local", rows.first(), true, 0)

    @Test fun progressIsNotMetadata() {
        val cursor = OrbitQueue(rows).cursor(playing)
        assertEquals(playing.snapshot(cursor), playing.copy(pos = 70000).snapshot(cursor))
        assertNotEquals(playing.snapshot(cursor), playing.copy(playing = false).snapshot(cursor))
    }

    @Test fun nextSongNeverInheritsPreviousCover() {
        val incoming = playing.copy(row = rows[1].copy(image = null))
        val next = incoming.withLibraryArt(playing, rows, null, null)
        assertEquals("cover:1", next.snapshot(OrbitQueue(rows).cursor(next)).metadata?.cover)
        assertEquals("", incoming.snapshot(QueueCursor(0,-1)).metadata?.cover)
    }

    @Test fun relinkAndQueueBounds() {
        val queue = OrbitQueue(rows + rows.first().copy(uri = null), rows.lastIndex)
        val last = playing.copy(row = rows.last().copy(uri = "replacement"), original = rows.last().uri)
        val cursor = queue.cursor(last)
        assertEquals(746, cursor.count)
        assertEquals(745, cursor.index)
        assertEquals(744, cursor.firstVisible)
        assertTrue(last.snapshot(cursor).canNext)
        assertEquals(0,queue.stepIndex(last,true))
        assertFalse(queue.cursor(playing).valid)
        assertFalse(queue.cursor(null).valid)
    }

    @Test fun queueWindowIsBoundedAndIndependent() {
        val ids = OrbitQueue(rows).ids.toMutableList()
        val head = playWindow(ids, 0)
        assertEquals(ids.take(50), head)
        assertEquals(listOf(ids.last()), playWindow(ids, 745))
        assertTrue(playWindow(ids, 746).isEmpty())
        ids.clear()
        assertEquals(50, head.size)
    }

    @Test fun optionalFeaturesDefaultOff() {
        val actions = PlayerActions()
        assertFalse(actions.lyrics)
        assertNull(actions.mode)
        assertNull(actions.favorite)
        assertNull(actions.original)
        assertNull(actions.devices)
        assertFalse(playing.copy(row=rows[0].copy(duration=0)).snapshot(QueueCursor(1,0)).canSeek)
    }

    @Test fun idleSamplingIsBounded() {
        assertNull(samplePeriod(true, false, false))
        assertNull(samplePeriod(false, false, true))
        assertNull(samplePeriod(false, false, false))
        assertEquals(5000L, samplePeriod(true, false, true))
        for (local in listOf(true, false)) {
            assertTrue(samplePeriod(local, true, false)!! > samplePeriod(local, true, true)!!)
        }
    }

    @Test fun slidingBlurMatchesClampedReference() {
        val rng = java.util.Random(73)
        for ((w,h) in listOf(1 to 1, 1 to 13, 3 to 2, 17 to 21)) for (radius in 1..8) {
            val actual = IntArray(w*h) { rng.nextInt() }
            var expected = actual.copyOf()
            repeat(6) { pass ->
                expected = IntArray(w*h) { i ->
                    var color = 0
                    for (shift in 0..24 step 8) {
                        val sum = (-radius..radius).sumOf { offset ->
                            val x = i % w
                            val y = i / w
                            val j = if (pass % 2 == 0) y*w + (x+offset).coerceIn(0,w-1)
                                else (y+offset).coerceIn(0,h-1)*w + x
                            expected[j] ushr shift and 255
                        }
                        color = color or (sum / (2*radius+1) shl shift)
                    }
                    color
                }
            }
            blurPixels(actual,w,h,radius)
            assertArrayEquals(expected,actual)
        }
    }

    @Test fun remotePreviewWithoutWriteScopeDoesNotExposeTransport() {
        val item = previewState(playing, "desktop")
        assertEquals("desktop", item.previewDevice)
        assertTrue(item.playing)
        assertFalse(item.canSeek || item.canNext || item.canPrevious || item.canToggle)
        assertEquals(rows.first().image, item.metadata?.cover)
    }

    private fun desktop() = decodeResponse("""{
        "device":{"id":"pc","is_active":true,"is_private_session":false,"is_restricted":false},
        "currently_playing_type":"track","actions":{"disallows":{}}
    }""")

    @Test fun connectPreviewExposesSupportedControlsWithoutLocalQueue() {
        val item = previewState(playing.copy(phone = "pc"), "Studio", desktop())
        assertTrue(item.canToggle && item.canSeek && item.canNext && item.canPrevious)
        assertEquals("Studio", item.previewDevice)
        assertTrue(item.playing)
        assertTrue(Playing().canToggle)
    }

    @Test fun restrictionsApplyPerActionAndDirection() {
        val data = desktop()
        val disallowed = data.obj("actions")!!.obj("disallows")!!
        for (key in listOf("pausing", "skipping_prev", "seeking")) disallowed.addProperty(key, true)
        val target = playing.copy(phone = "pc")
        val item = previewState(target, "Studio", data)
        assertFalse(item.canToggle || item.canPrevious || item.canSeek)
        assertTrue(item.canNext)
        assertTrue(previewState(target.copy(playing = false), "Studio", data).canToggle)
        disallowed.addProperty("resuming", true)
        disallowed.addProperty("skipping_next", true)
        assertFalse(remoteAllowed(data, "pc", "play"))
        assertFalse(remoteAllowed(data, "pc", "next"))
    }

    @Test fun previewNeverStartsOrRetargetsPlayback() {
        val data = desktop()
        assertFalse(remoteAllowed(data, "pc", "start"))
        assertFalse(remoteAllowed(data, "other", "next"))
        assertFalse(remoteAllowed(data, "", "pause"))
        data.addProperty("currently_playing_type", "ad")
        assertFalse(remoteAllowed(data, "pc", "next"))
        for (key in listOf("is_restricted", "is_private_session", "is_active")) {
            val changed = desktop()
            changed.obj("device")!!.addProperty(key, key != "is_active")
            assertFalse(remoteAllowed(changed, "pc", "seek"))
        }
    }

    @Test fun excludePrivateAndRestrictedSessions() {
        val device = com.google.gson.JsonObject()
        val data = com.google.gson.JsonObject().apply { add("device", device) }
        assertNull(previewDevice(data))
        device.addProperty("is_private_session", false)
        device.addProperty("is_restricted", false)
        assertEquals("Spotify Connect", previewDevice(data))
        device.addProperty("is_restricted", true)
        assertNull(previewDevice(data))
        device.addProperty("is_restricted", false)
        device.addProperty("is_private_session", true)
        assertNull(previewDevice(data))
    }

    @Test fun standbyUsesRealShelfWithoutClaimingPlayback() {
        val prior = standby(rows, "id:323")
        assertEquals("id:323", prior.id)
        assertEquals("上次播放", prior.standbyLabel)
        assertFalse(prior.canNext || prior.canSeek || prior.playing || prior.playRequested)
        assertNull(prior.previewDevice)
        val fallback = standby(listOf(rows.first().copy(uri = null), rows[1]), "absent")
        assertEquals("id:1", fallback.id)
        assertEquals("最近收藏", fallback.standbyLabel)
        assertNull(standby(emptyList(), "id:323").metadata)
    }
}
