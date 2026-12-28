package io.github.lizhongpin167.nightwave.ui

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class Update125Test {
    private val base = "https://github.com/org/project/releases/latest/download/versions.json".toHttpUrl()
    @Test fun sameVersionCanUpgradeByBuild() {
        val json = """{"schema":1,"package":"app","channels":{"stable":{"versionCode":125,"versionName":"1.0.0","url":"https://github.com/org/project/releases/download/build125/night.apk","bytes":42,"sha256":"${"b".repeat(64)}","notes":"新增","notesEn":"New"}}}"""
        fun parse(build: Int) = parseFeed(json, base, false, "app", UpdateLane.STABLE, build)
        assertEquals(125, parse(124)!!.build)
        assertNull(parse(125))
        assertNull(parse(126))
    }
    @Test fun bundledHistoryOnlyContainsPublicReleases() {
        val items = releaseNotes(File("src/main/assets/release-history.json").readText())
        assertEquals(items.size, items.distinctBy { it.build }.size)
        assertTrue(items.all { it.build > 127 && it.version.isNotBlank() &&
            it.zh.isNotBlank() && it.en.isNotBlank() })
        assertTrue(installedNotes(releaseNotes("[]"), 128).isEmpty())
    }
    @Test fun historyIgnoresFutureAndDuplicateBuilds() {
        val entry = Change("1.0.0", 130, "原文", "Original")
        val entries = listOf(entry, entry.copy(build=132), entry.copy(build=131), entry.copy(zh="重复"))
        assertEquals(listOf(entry.copy(build=131),entry), installedNotes(entries,131))
    }
    @Test fun installOnlyWhenAvailableAndAllowed() {
        for (returning in listOf(false,true)) {
            for (allowed in listOf(false,true))
                assertEquals(InstallStep.UNAVAILABLE,installStep(false,allowed,returning))
            assertEquals(InstallStep.INSTALL,installStep(true,true,returning))
        }
        assertEquals(InstallStep.SETTINGS,installStep(true,false,false))
        assertEquals(InstallStep.DENIED,installStep(true,false,true))
    }
}
