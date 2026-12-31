package io.github.lizhongpin167.nightwave.unified

import io.github.lizhongpin167.nightwave.orbit.Now
import io.github.lizhongpin167.nightwave.orbit.Row
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedSpotifyPlaybackTest {
    private val uri = "spotify:track:0123456789ABCDEFGHIJKL"
    private val song = Now("renderer", Row("test", "artist", uri, duration = 90_000), true, 100)
    private fun ticket() = UnifiedSpotifyTurn("owner", uri, song.phone) {}
    private fun live() = ticket().also { it.accept(song) }

    @Test fun waitsForReceiptAndRejectsPausedOrDifferentContext() {
        val request = ticket()
        request.observe(song, 0, song)
        assertEquals(UnifiedStatus.STARTING, request.status)
        for (bad in listOf(null, song.copy(playing = false), song.copy(phone = "other"),
            song.copy(context = "spotify:album:context"))) {
            val other = ticket()
            other.accept(bad)
            assertEquals(UnifiedStatus.FAILED, other.status)
            assertFalse(other.active)
        }
    }

    @Test fun relinkedTrackCanPauseAndResumeOnSameRendererOnly() {
        val request = ticket()
        val relinked = song.copy(row = song.row.copy(uri = "relinked"), original = uri)
        request.accept(relinked)
        assertEquals(UnifiedStatus.PLAYING, request.status)
        val paused = relinked.copy(playing = false, pos = 4_000)
        request.observe(relinked, 4_000, paused)
        assertEquals(UnifiedStatus.PAUSED, request.status)
        request.observe(paused, 4_000, relinked)
        assertEquals(UnifiedStatus.PLAYING, request.status)
        request.observe(relinked, 89_999, relinked.copy(phone = "elsewhere"))
        assertEquals(UnifiedStatus.REPLACED, request.status)
        request.observe(relinked, 90_000, relinked)
        assertFalse(request.active)
    }

    @Test fun requiresEndEvidenceAndKeepsManualPause() {
        for (atEnd in listOf(null, song.copy(playing = false, pos = 0),
            song.copy(playing = false, pos = 90_000))) {
            val request = live()
            request.observe(song, 90_000, atEnd)
            assertEquals(UnifiedStatus.ENDED, request.status)
        }
        val manual = live()
        manual.controlIntent("pause")
        manual.observe(song, 89_900, song.copy(playing = false, pos = 89_900))
        assertEquals(UnifiedStatus.PAUSED, manual.status)
        val takeover = live()
        takeover.observe(song, 90_000, song.copy(row = song.row.copy(uri = "other")))
        assertEquals(UnifiedStatus.REPLACED, takeover.status)
        val early = live()
        early.observe(song, 1_500, null)
        assertEquals(UnifiedStatus.REPLACED, early.status)
    }

    @Test fun preflightCancellationRejectsWriteAndLateReceipt() {
        val stopped = ticket()
        stopped.cancel(UnifiedStatus.REPLACED)
        assertTrue(runCatching { stopped.beforeWrite() }.exceptionOrNull() is CancellationException)
        assertFalse(stopped.attempted)
        stopped.accept(song)
        assertEquals(UnifiedStatus.REPLACED, stopped.status)
        val jobCancelled = UnifiedSpotifyTurn("owner", uri, song.phone) { throw CancellationException() }
        assertTrue(runCatching { jobCancelled.beforeWrite() }.exceptionOrNull() is CancellationException)
        assertFalse(jobCancelled.attempted)
        val uncertain = ticket()
        uncertain.beforeWrite()
        uncertain.cancel(UnifiedStatus.FAILED)
        assertTrue(uncertain.attempted)
    }

    @Test fun onlyTheConfirmedRemoteOccurrenceMayPollInBackground() {
        val request = ticket()
        assertFalse(request.needsConnectConfirmation(false, song))
        request.accept(song)
        assertTrue(request.needsConnectConfirmation(false, song))
        assertFalse(request.needsConnectConfirmation(true, song))
        assertFalse(request.needsConnectConfirmation(false, song.copy(phone = "other")))
        assertFalse(request.needsConnectConfirmation(false, song.copy(playing = false)))
        assertFalse(request.needsConnectConfirmation(false, song.copy(context = "playlist")))
        request.observe(song, 10_000, song.copy(playing = false))
        assertFalse(request.needsConnectConfirmation(false, song))
    }

    @Test fun aMissingRemoteSampleIsNotAnEndReceipt() {
        val request = live()
        assertFalse(request.staleRemote(false, song, 89_999))
        assertFalse(request.staleRemote(true, song, 90_000))
        assertTrue(request.staleRemote(false, song, 90_000))
        request.cancel(UnifiedStatus.SUSPENDED)
        request.observe(song, 90_000, null)
        assertEquals(UnifiedStatus.SUSPENDED, request.status)
        assertFalse(request.active)
    }
}
