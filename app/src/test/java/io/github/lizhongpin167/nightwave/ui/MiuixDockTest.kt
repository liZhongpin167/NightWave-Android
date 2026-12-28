package io.github.lizhongpin167.nightwave.ui

import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.VectorPath
import org.junit.Assert.*
import org.junit.Test

class MiuixDockTest {
    @Test fun bothDocksUseOneSetOfSolidIcons() {
        assertEquals(listOf("首页", "音乐库", "管理"), waveDestinations.map { it.title })
        assertEquals(listOf(WaveIcons.MiHome, WaveIcons.MiLibrary, WaveIcons.MiGear),
            waveDestinations.map { it.icon })
    }

    @Test fun albumTiersAndCutoutsSurvivePathParsing() {
        for ((index, contours) in listOf(1, 4, 2).withIndex()) {
            val vector = waveDestinations[index].icon
            val path = vector.root[0] as VectorPath
            assertNotNull(path.fill)
            assertNull(path.stroke)
            assertEquals(contours, path.pathData.count { it is PathNode.MoveTo })
            if (contours > 1) assertEquals(PathFillType.EvenOdd, path.pathFillType)
        }
    }
}
