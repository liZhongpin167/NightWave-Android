package io.github.lizhongpin167.nightwave.data

import androidx.datastore.preferences.core.*
import org.junit.Assert.*
import org.junit.Test

class AppearanceDeltaTest {
    private val stale = Appearance()
    private val actual = stale.copy(homeBlur = 9f, blur = 7f, navigationBlur = 14f)

    @Test fun unrelatedChangeDoesNotResetAnyBlur() {
        val disk = mutablePreferencesOf()
        disk.applyAppearanceChanges(null, actual)
        disk.applyAppearanceChanges(stale, stale.copy(touchFeedback = false))
        assertEquals(actual.copy(touchFeedback = false), disk.readAppearance())
    }

    @Test fun threePendingSlidersMergeInAnyOrder() {
        val changes = listOf(stale.copy(homeBlur = 9f), stale.copy(blur = 7f), stale.copy(navigationBlur = 14f))
        for (first in changes) for (second in changes - first) {
            val disk = mutablePreferencesOf()
            for (change in listOf(first, second, (changes - first - second).single()))
                disk.applyAppearanceChanges(stale, change)
            assertEquals(actual, disk.readAppearance())
            assertEquals(3, disk.asMap().size)
        }
    }

    @Test fun explicitResetIsAllowedAndNeighborsArePreserved() {
        val disk = mutablePreferencesOf()
        disk.applyAppearanceChanges(stale, actual)
        val reset = actual.copy(blur = stale.blur)
        disk.applyAppearanceChanges(actual, reset)
        assertEquals(reset, disk.readAppearance())
        disk.applyAppearanceChanges(reset, reset.copy(blur = -1f, homeBlur = 26f, navigationBlur = 33f))
        assertEquals(reset.copy(blur = 0f, homeBlur = 24f, navigationBlur = 32f), disk.readAppearance())
    }

    @Test fun noOpLeavesLegacyKeysAndUnrelatedPreferencesAlone() {
        val disk = mutablePreferencesOf(stringPreferencesKey("unknown") to "untouched",
            floatPreferencesKey("navigationBlur") to 7.5f, intPreferencesKey("bass") to 5)
        val snapshot = disk.asMap().toMap()
        disk.applyAppearanceChanges(stale, stale)
        assertEquals(snapshot, disk.asMap())
        disk.applyAppearanceChanges(stale, stale.withStyle("miuix"))
        assertEquals("mono_light", disk.readAppearance().theme)
        snapshot.forEach { (key, value) -> assertEquals(value, disk.asMap()[key]) }
    }
}
