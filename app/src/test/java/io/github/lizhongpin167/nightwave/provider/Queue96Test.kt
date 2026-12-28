package io.github.lizhongpin167.nightwave.provider.qq

import com.lladlam.melox.core.provider.qqmusic.*
import io.github.lizhongpin167.nightwave.ui.queueEntries
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class Queue96Test {
    @Test fun firstFrameAndUpdatedTimelineCannotShareDifferentKeyLists() {
        val ids = mutableListOf<String>()
        val empty = queueEntries(ids)
        ids += listOf("A", "B", "A")
        val restored = queueEntries(ids)
        ids.clear()
        val next = queueEntries(ids)
        assertTrue(empty.isEmpty() && next.isEmpty())
        assertEquals(listOf("0:A", "0:B", "1:A"), restored.map { it.key })
        assertEquals(listOf("A", "B", "A"), restored.map { it.id })
    }

    @Test fun historySwitchAndLargeQueueProduceIndependentRows() {
        val active = queueEntries(List(1885) { "song" + it % 99 })
        val recent = queueEntries(listOf("B"))
        assertEquals(1885, active.map { it.key }.toSet().size)
        assertEquals("song3", active[1884].id)
        assertEquals("B", recent.single().id)
    }

    @Test fun namedMusicBadgeMustBeExplicitAndActive() {
        val data = JSONObject("""{"vipList":[{"vipType":1,"vipName":"绿钻","isActive":0}]}""")
        assertEquals(MusicMembership.UNKNOWN, benefitsOf(data,null).tier)
        data.getJSONArray("vipList").getJSONObject(0).put("isActive",true)
        assertEquals(MusicMembership.VIP, benefitsOf(data,null).tier)
    }
}
