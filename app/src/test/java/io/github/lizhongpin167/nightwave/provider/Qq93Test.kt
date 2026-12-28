package io.github.lizhongpin167.nightwave.provider.qq

import com.lladlam.melox.core.music.model.*
import com.lladlam.melox.core.network.MeloXHttpClient
import io.github.lizhongpin167.nightwave.provider.MusicSource as Service
import io.github.lizhongpin167.nightwave.ui.ListeningMode
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class Qq93Test {
    private val LIST_PAGE = 50
    @Test fun pickerUsesNativePlayer() {
        assertEquals(Service.QQ, Service.restore(ListeningMode.ONLINE, "qqmusic"))
        assertTrue(Service.QQ.usesLibraryPlayer)
        assertEquals(Service.LOCAL, Service.restore(ListeningMode.LOCAL, "qqmusic"))
    }
    @Test fun multipleLibraryPages() = runBlocking {
        val counts = mutableListOf<Int>()
        collectPages(LIST_PAGE, { page ->
            val from = (page-1)*LIST_PAGE
            Slice((from until minOf(from+LIST_PAGE, 127)).toList(),127L)
        }, { it.toString() }) { counts += it.size }
        assertEquals(listOf(50,100,127), counts)
    }
    @Test fun allSongsInOrder() = runBlocking {
        var rows = emptyList<Int>()
        collectPages(SONG_PAGE, { page ->
            val from = (page-1)*SONG_PAGE
            Slice((from until minOf(from+SONG_PAGE, 2034)).toList(),2034L)
        }, { it.toString() }) { rows = it }
        assertEquals((0 until 2034).toList(), rows)
    }
    @Test fun duplicatesAndRepeatedPageEnd() = runBlocking {
        var rows = emptyList<Int>()
        var requests = 0
        collectPages(3, { page ->
            check(++requests < 5)
            Slice(if (page == 1) listOf(1,2,3) else listOf(3,4,5),null)
        }, { it.toString() }) { rows = it }
        assertEquals(listOf(1,2,3,4,5), rows)
        assertEquals(3, requests)
    }
    @Test fun retryKeepsFirstPage() = runBlocking {
        var first = emptyList<String>()
        try {
            collectPages(1, { page -> if (page==2) throw IOException() else Slice(listOf("OK"), 2L) },
                { it }) { first = it }
            fail("Error was swallowed")
        } catch (_: IOException) { assertEquals(listOf("OK"),first) }
    }
    @Test fun identityAndOwnerAreStableAndIsolated() {
        val meta = ProviderTrackMetadata.QQMusic("mid1","media2",42L)
        val song = MusicTrack(MusicResourceId(MusicSource.QQMusic,"mid1"), "夜航 QA",
            listOf(MusicArtistRef(name = "Artist A"),MusicArtistRef(name = "Artist B")),
            durationMs = 217000, providerMetadata = meta)
        val t = song.nightTrack("qqmusic:one")
        assertEquals("Artist A / Artist B", t.artist)
        assertEquals(217000L, t.duration)
        assertEquals(meta, t.providerTrack().providerMetadata)
        assertEquals(t.id, song.copy(title = "test").nightTrack("qqmusic:one").id)
        assertNotEquals(t.id, song.nightTrack("qqmusic:two").id)
        assertTrue(t.downloadPath.isBlank())
    }
    @Test fun privateProviderTransport() {
        assertTrue(MeloXHttpClient.trusted("https://y.qq.com/".toHttpUrl()))
        assertFalse(MeloXHttpClient.trusted("https://invalid.example/".toHttpUrl()))
        assertFalse(MeloXHttpClient.trusted("http://y.qq.com/".toHttpUrl()))
    }
}
