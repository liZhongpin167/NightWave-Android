package io.github.lizhongpin167.nightwave

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.*
import io.github.lizhongpin167.nightwave.playback.TrackDataSource
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

// Opt-in only: disposable emulator + loopback Navidrome with one 24s silent WAV.
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class SonicFixtureTest {
    @Test fun importAndPlay() {
        val args = InstrumentationRegistry.getArguments()
        val secret = args.getString("fixture").orEmpty()
        assumeTrue(secret.isNotEmpty() && android.os.Build.MODEL.contains("sdk", true))
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as NightWaveApp
        val repo = app.repository
        runBlocking(Dispatchers.IO) {
            for (kind in listOf(SourceKind.NAVIDROME,SourceKind.SUBSONIC)) {
                val input=RemoteSourceInput("QA "+kind.label,kind,"http://10.0.2.2:14584/qa","test84",password=secret)
                val source=repo.saveRemoteSource(input,null)
                try {
                    repo.scan(source)
                    val t=repo.dao.sourceTracks(source.id).single()
                    assertEquals(24000L,t.duration)
                    val playlist=repo.dao.sourcePlaylists(source.id).first { it.name=="QA" }
                    assertTrue(playlist.syncedList && playlist.trackIds.contains(t.id))
                    assertEquals("Silence",t.title)
                    assertTrue(app.remote.sonic.cover(source,t.coverOrigin).isNotEmpty())
                    withTimeout(30000) {
                        while (repo.dao.track(t.id)?.cover.isNullOrEmpty()) delay(200)
                    }
                    assertTrue(java.io.File(repo.dao.track(t.id)!!.cover).length() > 0)
                    android.util.Log.i("WaveFixture",kind.label+" artwork cached by worker")
                    app.remote.reader(source,t.path,t.size).use { r ->
                        val buf=ByteArray(4)
                        assertEquals(4,r.readAt(0,buf,0,4))
                        assertEquals("RIFF",String(buf))
                        assertEquals(4,r.readAt(88500,buf,0,4))
                    }
                    withContext(Dispatchers.Main) {
                        val player=ExoPlayer.Builder(app).build()
                        try {
                            val media=ProgressiveMediaSource.Factory { TrackDataSource(app) }
                                .createMediaSource(MediaItem.fromUri("nightwave://track/"+t.id))
                            player.setMediaSource(media)
                            player.prepare()
                            player.play()
                            suspend fun waitFor(ms: Long) = withTimeout(20000) {
                                while (player.playbackState!=Player.STATE_READY || player.currentPosition < ms) {
                                    player.playerError?.let { throw it }
                                    delay(100)
                                }
                            }
                            waitFor(400)
                            player.seekTo(16000)
                            waitFor(16500)
                            android.util.Log.i("WaveFixture",kind.label+" played and sought to "+player.currentPosition)
                        } finally { player.release() }
                    }
                } finally { repo.removeSource(source) }
            }
        }
    }
}
