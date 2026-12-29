package io.github.lizhongpin167.nightwave.playback

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.graphics.*
import android.media.session.MediaController as SystemController
import android.media.session.MediaSession as SystemSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.ui.previousTrack
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class NotificationTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()

    @Test fun offlineMediaNotification() = isolatedSession()
    @Test fun unreadableQueueRecoversOnceAndRespectsPause() = isolatedSession(::verifyQueueRecovery)

    @Test fun previousStillStepsBackLateInTheSong() = isolatedSession { player, track ->
        // Repeated media IDs are legal. It is the actual queue index that must change.
        instrument.runOnMainSync {
            player.repeatMode = androidx.media3.common.Player.REPEAT_MODE_OFF
            player.shuffleModeEnabled = false
            player.setMediaItems(listOf(track.mediaItem(), track.mediaItem()), 1, 30_000L)
            player.prepare()
            player.play()
        }
        fun playingAt(index: Int, minMs: Long): Boolean {
            var active = false
            instrument.runOnMainSync {
                active = player.isPlaying && player.currentMediaItemIndex == index && player.currentPosition >= minMs
            }
            return active
        }
        await("second queue slot past restart threshold") { playingAt(1, 30_000L) }
        instrument.runOnMainSync { player.previousTrack() }
        await("previous selects the first slot, not the start of the second") { playingAt(0, 200L) }
    }

    private fun isolatedSession(checkQueue: ((MediaController, Track) -> Unit)? = null) {
        assumeTrue(Build.VERSION.SDK_INT == 36 && Build.HARDWARE in listOf("ranchu", "goldfish") &&
            InstrumentationRegistry.getArguments().getString("notificationFixture") == "isolated")
        val app = instrument.targetContext.applicationContext as NightWaveApp
        val manager = requireNotNull(app.getSystemService(NotificationManager::class.java))
        fun cards() = manager.activeNotifications.map { it.notification }
            .filter { it.extras.containsKey(Notification.EXTRA_MEDIA_SESSION) }
        check(cards().isEmpty()) { "Isolated emulator must have no active playback" }
        val queue = app.getSharedPreferences("queue", Context.MODE_PRIVATE)
        val saved = queue.all
        val id = "notification-" + UUID.randomUUID()
        val wav = File(app.cacheDir, "$id.wav")
        val cover = File(app.cacheDir, "$id #1.png")
        val track = Track(id, id, path = wav.path, downloadPath = wav.path, duration = 60_000,
            title = "江面微光", artist = "夜航 · 静音测试", album = "Horizon", cover = cover.path)
        try {
            makeFixtures(wav, cover)
            runBlocking { app.repository.dao.insertCloud(listOf(track)) }
            // Empty activity from ui-test-manifest: foreground for audio focus, no update checks.
            ActivityScenario.launch(ComponentActivity::class.java).use {
                val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
                val future = MediaController.Builder(app, token)
                    .setApplicationLooper(app.mainLooper).buildAsync()
                try {
                    val player = future.get(15, TimeUnit.SECONDS)
                    if (checkQueue != null) {
                        checkQueue(player, track)
                        return@use
                    }
                    instrument.runOnMainSync {
                        player.setMediaItem(track.mediaItem())
                        player.prepare()
                        player.play()
                    }
                    await("one posted media notification with artwork") {
                        cards().singleOrNull()?.let { n ->
                            n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() == track.title &&
                                n.getLargeIcon() != null
                        } == true
                    }
                    val n = cards().single()
                    assertEquals(track.artist, n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
                    assertEquals(R.drawable.ic_nw_media, requireNotNull(n.smallIcon).resId)
                    assertEquals(app.playbackActivity(), n.contentIntent)
                    assertNotNull(requireNotNull(n.getLargeIcon()).loadDrawable(app))
                    val session = requireNotNull(n.extras.getParcelable(
                        Notification.EXTRA_MEDIA_SESSION, SystemSession.Token::class.java))
                    val system = SystemController(app, session)
                    await("system session playing") { system.playbackState?.state == PlaybackState.STATE_PLAYING }
                    Log.i("NWNotifyTest", "ready")
                    SystemClock.sleep(8_000)
                    system.transportControls.pause()
                    await("system session paused") { system.playbackState?.state == PlaybackState.STATE_PAUSED }
                    system.transportControls.play()
                    await("system session resumed") { system.playbackState?.state == PlaybackState.STATE_PLAYING }
                    instrument.runOnMainSync { player.stop(); player.clearMediaItems() }
                    await("notification removed") { cards().isEmpty() }
                    Log.i("NWNotifyTest", "play, pause, resume and stop verified")
                } finally {
                    instrument.runOnMainSync {
                        if (future.isDone && !future.isCancelled) {
                            runCatching { future.get() }.getOrNull()?.let { player ->
                                if (player.currentMediaItem?.mediaId?.startsWith(id) == true) {
                                    player.stop()
                                    player.clearMediaItems()
                                }
                            }
                        }
                        MediaController.releaseFuture(future)
                    }
                }
            }
        } finally {
            runBlocking {
                app.repository.dao.deleteTrack(id)
                if (checkQueue != null) app.repository.dao.deleteTrack("$id-unavailable")
            }
            wav.delete()
            cover.delete()
            // Restore only PlaybackService.saveQueue() keys, not unrelated preferences.
            val editor = queue.edit()
            for (key in listOf("ids", "repeat", "shuffle", "album", "nightwave.roam", "index", "currentId", "position")) {
                when (val v = saved[key]) {
                    null -> editor.remove(key)
                    is Int -> editor.putInt(key, v)
                    is Boolean -> editor.putBoolean(key, v)
                    is String -> editor.putString(key, v)
                    is Long -> editor.putLong(key, v)
                    is Set<*> -> editor.putStringSet(key, v.filterIsInstance<String>().toSet())
                }
            }
            check(editor.commit())
        }
    }

    private fun verifyQueueRecovery(player: MediaController, good: Track) {
        // Both errors originate in TrackDataSource, before any provider I/O. One track
        // has no row, one has a row but no source, so we can check its history in Room.
        val app = instrument.targetContext.applicationContext as NightWaveApp
        val unavailable = Track(good.id + "-unavailable", good.id, path = "missing", title = "Missing source")
        runBlocking { app.repository.dao.insertCloud(listOf(unavailable)) }
        val bad = listOf(unavailable.copy(id = good.id + "-absent", sourceId = "qqmusic:fixture").mediaItem(),
            unavailable.mediaItem())
        fun until(label: String, test: () -> Boolean) = await(label, timeout = 35_000) {
            var ok = false
            instrument.runOnMainSync { ok = test() }
            ok
        }
        instrument.runOnMainSync {
            player.repeatMode = androidx.media3.common.Player.REPEAT_MODE_ALL
            player.shuffleModeEnabled = false
            player.setMediaItems(bad + good.mediaItem())
            player.prepare()
            player.play()
        }
        until("skip both unreadable entries and actually play the silent WAV") {
            player.isPlaying && player.currentMediaItem?.mediaId == good.id && player.currentPosition > 150
        }
        val queue = app.getSharedPreferences("queue", Context.MODE_PRIVATE)
        assertEquals(2, queue.getInt("index", -1))
        assertEquals(good.id, queue.getString("currentId", null))
        assertEquals(3, org.json.JSONArray(queue.getString("ids", "[]")).length())
        await("only the audible track reaches recent history") {
            runBlocking { (app.repository.dao.track(good.id)?.recent ?: 0L) > 0L }
        }
        assertEquals(0L, runBlocking { requireNotNull(app.repository.dao.track(unavailable.id)).recent })
        instrument.runOnMainSync { player.setMediaItems(bad); player.prepare(); player.play() }
        until("all-bad repeat-all queue must stop at the second item") {
            player.currentMediaItemIndex == 1 && !player.playWhenReady && player.playerError != null
        }
        instrument.runOnMainSync {
            player.setMediaItems(listOf(bad.first(), good.mediaItem()))
            player.prepare()
            player.play()
            player.pause()
        }
        until("paused load must fail without launching the next track") {
            player.playerError != null && player.currentMediaItemIndex == 0 && !player.playWhenReady
        }
        SystemClock.sleep(500)
        instrument.runOnMainSync {
            assertEquals(0, player.currentMediaItemIndex)
            assertEquals(false, player.playWhenReady)
        }
    }

    private fun await(label: String, timeout: Long = 15_000, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + timeout
        while (!condition()) {
            if (SystemClock.elapsedRealtime() >= end) fail("Timeout: $label")
            SystemClock.sleep(100)
        }
    }

    private fun makeFixtures(wav: File, cover: File) {
        val size = 16_000 * 2 * 60
        val pcm = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
        pcm.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(16_000).putInt(32_000)
            .putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
        wav.writeBytes(pcm.array())
        val bitmap = Bitmap.createBitmap(480, 480, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, 0f, 480f,
            intArrayOf(0xff182556.toInt(), 0xffbe789b.toInt(), 0xffffbd88.toInt()), null, Shader.TileMode.CLAMP)
        canvas.drawPaint(paint)
        paint.shader = null
        paint.color = 0xffffe4aa.toInt()
        canvas.drawCircle(288f, 213f, 82f, paint)
        paint.color = 0xff284473.toInt()
        canvas.drawRect(0f, 260f, 480f, 480f, paint)
        paint.color = 0xffffc394.toInt()
        paint.strokeWidth = 6f
        for (i in 0..12) {
            val x = 288f + (i % 3 - 1) * 13
            val y = 270f + i * 13
            canvas.drawLine(x - 55 + i * 4, y, x + 55 - i * 4, y, paint)
        }
        cover.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
    }
}
