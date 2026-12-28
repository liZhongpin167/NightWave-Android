package io.github.lizhongpin167.nightwave.orbit

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeSelectionTest {
    private val lists=(1..13).map { Row("同名","", "spotify:playlist:$it") }
    @Test fun automaticSkipsUnavailableAndRepeated() {
        assertEquals(lists.take(7),homeLists(listOf(Row("","",null),lists.first())+lists,null))
    }
    @Test fun manualOrderSurvivesRefresh() {
        assertEquals(listOf(lists.last(),lists.first()),homeLists(lists.reversed(),
            listOf(lists.last().uri!!,"removed",lists.first().uri!!,lists.first().uri!!)))
    }
    @Test fun manualEmptyIsNotDefault() {
        assertEquals(emptyList<Row>(),homeLists(lists,emptyList()))
    }
    @Test fun selectionIsBounded() {
        assertEquals(7,homeLists(lists,lists.mapNotNull{it.uri}).size)
    }
}
