package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class CloudHomeOrderTest {
    private val defaults = listOf("lists", "daily", "radio", "picks", "ranks", "albums", "new")

    @Test fun qqStartsWithPersonalPlaylists() {
        assertEquals(defaults, resolveCloudSlots("qq", null).map { it.id })
    }

    @Test fun savedOrderAndVisibilityOverrideTheNewDefault() {
        val slots = resolveCloudSlots("qq", "new;-radio;ranks;-lists;daily;albums;picks")
        assertEquals(listOf("new", "radio", "ranks", "lists", "daily", "albums", "picks"),
            slots.map { it.id })
        assertEquals(listOf("new", "ranks", "daily", "albums", "picks"),
            slots.filter { it.enabled }.map { it.id })
    }

    @Test fun partialLayoutsKeepTheirOwnFirstSection() {
        val slots = resolveCloudSlots("qq", "radio;lists;radio;obsolete")
        assertEquals(listOf("radio", "lists", "daily", "picks", "ranks", "albums", "new"),
            slots.map { it.id })
    }

    @Test fun allHiddenFallsBackToVisibleDefaults() {
        val slots = resolveCloudSlots("qq", defaults.joinToString(";") { "-$it" })
        assertEquals(defaults, slots.filter { it.enabled }.map { it.id })
    }
}
