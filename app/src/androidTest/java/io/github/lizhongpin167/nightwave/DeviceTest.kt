package io.github.lizhongpin167.nightwave

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.*
import io.github.lizhongpin167.nightwave.source.HostKeyConfirmation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Synthetic local fixtures only; never reads the user's NAS or music. */
@RunWith(AndroidJUnit4::class)
class DeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val app get() = compose.activity.application as NightWaveApp
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun playbackCacheReusesPartialRangesAndEvictsLeastRecent() {
        val directory = File(app.cacheDir, "qa-cache-${UUID.randomUUID()}")
        val evictor = io.github.lizhongpin167.nightwave.playback.PlaybackCacheEvictor(16)
        val cache = androidx.media3.datasource.cache.SimpleCache(directory, evictor,
            androidx.media3.database.StandaloneDatabaseProvider(app))
        try {
            var fetched = 0
            val upstream = androidx.media3.datasource.DataSource.Factory {
                object : androidx.media3.datasource.DataSource {
                    private val bytes = androidx.media3.datasource.ByteArrayDataSource(ByteArray(8) { it.toByte() })
                    override fun open(spec: androidx.media3.datasource.DataSpec) = bytes.open(spec)
                    override fun getUri() = bytes.uri
                    override fun addTransferListener(listener: androidx.media3.datasource.TransferListener) = Unit
                    override fun close() = bytes.close()
                    override fun read(buffer: ByteArray, offset: Int, count: Int): Int =
                        bytes.read(buffer, offset, count).also { if (it > 0) fetched += it }
                }
            }
            val factory = androidx.media3.datasource.cache.CacheDataSource.Factory().setCache(cache)
                .setUpstreamDataSourceFactory(upstream)
            fun read(key: String, size: Int): ByteArray {
                val source = factory.createDataSource()
                val spec = androidx.media3.datasource.DataSpec.Builder()
                    .setUri("http://fixture.invalid/audio").setKey(key).setLength(size.toLong()).build()
                val buffer = ByteArray(size)
                try {
                    source.open(spec)
                    var position = 0
                    while (position < size) {
                        val count = source.read(buffer, position, size - position)
                        assertTrue(count > 0)
                        position += count
                    }
                    return buffer
                } finally { source.close() }
            }
            assertArrayEquals(byteArrayOf(0, 1, 2, 3), read("old", 4))
            assertEquals(4, fetched)
            assertArrayEquals(ByteArray(8) { it.toByte() }, read("old", 8))
            assertEquals(8, fetched)
            Thread.sleep(20)
            read("new", 8)
            evictor.resize(cache, 8)
            assertTrue(cache.getCachedSpans("old").isEmpty())
            assertTrue(cache.isCached("new", 0, 8))
            read("new", 8)
            assertEquals(16, fetched)
            evictor.resize(cache, 0)
            assertEquals(0L, cache.cacheSpace)
        } finally {
            cache.release()
            directory.deleteRecursively()
        }
    }

    private fun writeSilence(audio: File, samples: Int) {
        val header = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + samples * 2).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000)
            .putShort(2).putShort(16).put("data".toByteArray()).putInt(samples * 2).array()
        audio.outputStream().use { it.write(header); it.write(ByteArray(samples * 2)) }
    }

    private fun assertMiniThenOpen() {
        val action = androidx.compose.ui.semantics.SemanticsActions.OnClick
        val mini = compose.onNode(SemanticsMatcher("mini player") {
            action in it.config && it.config[action].label == "打开播放页"
        })
        compose.waitUntil(8000) { mini.isDisplayed() }
        compose.onNodeWithContentDescription("收起播放页").assertDoesNotExist()
        mini.performClick()
        compose.waitUntil(8000) { compose.onNodeWithContentDescription("收起播放页").isDisplayed() }
    }

    @Test fun playlistStaysInPlace() {
        org.junit.Assume.assumeTrue(android.os.Build.FINGERPRINT.contains("generic") ||
            android.os.Build.HARDWARE in listOf("ranchu", "goldfish"))
        val id = UUID.randomUUID().toString()
        val file = File(app.cacheDir, "$id.wav")
        val tracks = List(120) { index -> Track("$id-$index", "local",
            path = android.net.Uri.fromFile(file).toString(), title = "Row " + index.toString().padStart(3,'0'),
            duration = 60000, format = "WAV") }
        val dao = app.repository.dao
        try {
            writeSilence(file, 8000 * 60)
            runBlocking {
                dao.saveTracks(tracks)
                dao.savePlaylist(Playlist(id,"local","Test $id",org.json.JSONArray(tracks.map { it.id }).toString()))
            }
            compose.onNode(hasText("音乐库") and hasClickAction()).performClick()
            compose.onNode(hasText("我的歌单") and hasClickAction()).performClick()
            compose.waitUntil(8000) { compose.onNodeWithText("Test $id").isDisplayed() }
            compose.onNodeWithText("Test $id").performClick()
            compose.waitUntil(8000) { compose.onNodeWithText("Row 000").isDisplayed() }
            compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("Row 000")) and
                SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange))
                .performScrollToIndex(59)
            val anchor = compose.onNodeWithText("Row 059")
            val top = anchor.getUnclippedBoundsInRoot().top
            compose.onNodeWithText("Row 060").performClick()
            val model = compose.runOnIdle {
                androidx.lifecycle.ViewModelProvider(compose.activity)[io.github.lizhongpin167.nightwave.ui.PlayerModel::class.java]
            }
            compose.waitUntil(10000) { model.state.value.id == tracks[60].id && model.state.value.playing }
            anchor.assertIsDisplayed()
            assertMiniThenOpen()
            compose.waitForIdle()
            compose.onNodeWithContentDescription("收起播放页").performClick()
            compose.waitUntil(8000) { anchor.isDisplayed() }
            compose.waitForIdle()
            assertEquals(top, anchor.getUnclippedBoundsInRoot().top)
            compose.runOnUiThread { model.controller?.pause(); Unit }
        } finally {
            runBlocking { dao.deletePlaylist(id); tracks.forEach { dao.deleteTrack(it.id) } }
            file.delete()
        }
    }

    @Test fun offlineMusicShowsFilesAndKeepsTransferTasksSeparate() {
        val repository = app.repository
        val source = Source("qa-offline-${UUID.randomUUID()}", "Offline QA", "FTP", "127.0.0.1", port = 1)
        val track = Track("${source.id}-saved", source.id, path = "/not-networked.wav", title = "Offline QA song")
        val missing = track.copy(id = "${source.id}-missing", title = "Offline QA missing")
        val paused = track.copy(id = "${source.id}-paused", title = "Offline QA paused")
        val directory = File(app.filesDir, "downloads").apply { mkdirs() }
        val audio = File(directory, "${track.id}.audio")
        val partial = File(directory, "${paused.id}.part")
        writeSilence(audio, 8000 * 15)
        partial.writeBytes(ByteArray(32))
        runBlocking {
            repository.dao.saveSource(source)
            repository.dao.saveTracks(listOf(track.copy(downloadPath = audio.absolutePath),
                missing.copy(downloadPath = File(directory, "${missing.id}.audio").absolutePath), paused))
            repository.dao.saveDownload(Download(track.id, "complete", audio.length(), audio.length()))
            repository.dao.saveDownload(Download(missing.id, "complete", 100, 100))
            repository.dao.saveDownload(Download(paused.id, "paused", 32, 200))
        }
        try {
            val back = {
                android.os.ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation()
                    .uiAutomation.executeShellCommand("input keyevent 4")).use { it.readBytes() }
            }
            if (compose.onNodeWithContentDescription("收起播放页").isDisplayed()) back()
            compose.onNodeWithText("音乐库").performClick();compose.onNodeWithText("已下载").performScrollTo().performClick()
            compose.waitUntil(8000) { compose.onAllNodesWithText(track.title).onFirst().isDisplayed() }
            compose.onNodeWithText(missing.title).assertDoesNotExist()
            compose.onNodeWithText(paused.title).assertDoesNotExist()
            compose.onNodeWithText("离线音乐").assertDoesNotExist()
            val songTop = compose.onNodeWithText(track.title).getUnclippedBoundsInRoot().top
            val screen = compose.onRoot().getUnclippedBoundsInRoot()
            val screenHeight = screen.bottom - screen.top
            assertTrue("Downloaded music starts below the toolbar", songTop < screenHeight * .25f)
            compose.onNodeWithContentDescription("下载任务").performClick()
            compose.onNodeWithText(missing.title).assertIsDisplayed()
            compose.onNodeWithText(paused.title).assertIsDisplayed()
            compose.onNodeWithText("离线文件缺失").assertIsDisplayed()
            compose.onNodeWithContentDescription("取消下载 ${paused.title}").performClick()
            compose.waitUntil(8000) { !partial.exists() }
            back()
            runBlocking { repository.removeSource(source, deleteFiles = false) }
            assertNull(runBlocking { repository.dao.source(source.id) })
            assertTrue(audio.isFile)
            compose.waitUntil(8000) { compose.onAllNodesWithText(track.title).onFirst().isDisplayed() }
            compose.onNodeWithText(track.title).performClick()
            val model = compose.runOnIdle { androidx.lifecycle.ViewModelProvider(compose.activity)[io.github.lizhongpin167.nightwave.ui.PlayerModel::class.java] }
            compose.waitUntil(12000) { model.state.value.id == track.id && model.state.value.playing }
            compose.onNodeWithContentDescription("收起播放页").assertDoesNotExist()
            compose.waitUntil(8000) { compose.onNodeWithContentDescription("歌曲操作").isDisplayed() }
            compose.onNodeWithContentDescription("歌曲操作").performClick()
            compose.onNodeWithText("删除离线副本").performClick()
            compose.waitUntil(8000) { !audio.exists() && runBlocking { repository.dao.track(track.id) } == null }
            assertNull(runBlocking { repository.dao.track(track.id) })
        } finally {
            runBlocking {
                listOf(track, missing, paused).forEach { repository.dao.deleteDownload(it.id) }
                repository.dao.deleteTracks(source.id)
                repository.dao.deleteSource(source.id)
            }
            audio.delete()
            partial.delete()
        }
    }


    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun voyageStorage() = runBlocking {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("voyageFixture")=="isolated")
        val repo=app.repository
        val tree=MusicFiles.tree(app)
        check(tree!=null) { "Use Android picker on the isolated emulator first" }
        val cover=File(app.filesDir,"example.jpg")
        app.resources.openRawResource(R.drawable.voyage_0).use { input ->cover.outputStream().use{input.copyTo(it)} }
        val file=File(app.cacheDir,"demo.wav")
        val id="layoutTest"+UUID.randomUUID()
        val t=Track(id,"fixture",title="Midnight",artist="NW",album="Moon",path="music.wav",
            fileName="music.wav",lyrics="[00:00]Music",cover=cover.absolutePath)
        val path=MusicFiles.publish(app,t,file)
        check(MusicFiles.readable(app,path))
        repo.dao.saveTrack(t.copy(downloadPath=path))
        val reader=io.github.lizhongpin167.nightwave.playback.TrackDataSource(app)
        try {
            val size=reader.open(androidx.media3.datasource.DataSpec(android.net.Uri.parse("nightwave://audio/$id")))
            if(app.getSharedPreferences("music_tree",0).getBoolean("sidecars",false)) assertEquals(file.length(),size)
            else {
                assertTrue(size>file.length())
                val meta=com.kyant.taglib.TagLib.getMetadata(app.contentResolver.openFileDescriptor(android.net.Uri.parse(path),"r")!!.detachFd(),true)!!
                assertEquals(t.lyrics,meta.propertyMap["LYRICS"]?.first())
                assertTrue(meta.pictures.isNotEmpty())
            }
            val header=ByteArray(4)
            assertEquals(4,reader.read(header,0,4))
            assertEquals("RIFF",String(header))
        } finally {reader.close()}
        repo.scan(requireNotNull(repo.dao.source("local")))
        val rows=repo.dao.sourceTracks("local")
        assertTrue(rows.any{it.fileName=="Normal.wav"})
        assertFalse(rows.any{it.fileName.contains("Recording") || it.fileName.contains("Midnight")})
    }

    @Test fun transitions() = runBlocking {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("voyageFixture")=="isolated")
        val prefs=app.preferences
        val before=prefs.appearance.first()
        val model=compose.runOnIdle{androidx.lifecycle.ViewModelProvider(compose.activity)[io.github.lizhongpin167.nightwave.ui.PlayerModel::class.java]}
        compose.waitUntil(10000){model.controller!=null}
        val songs=listOf(440,660).map { hz ->
            val file=File(app.cacheDir,"qa$hz.wav")
            val samples=22050*8
            val header=java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray()).putInt(36+samples*2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(22050).putInt(44100).putShort(2).putShort(16).put("data".toByteArray()).putInt(samples*2)
            val body=java.nio.ByteBuffer.allocate(samples*2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            repeat(samples){body.putShort((kotlin.math.sin(it*hz*2.0*Math.PI/22050)*900).toInt().toShort())}
            file.outputStream().use{it.write(header.array());it.write(body.array())}
            Track("qa$hz","local",path=android.net.Uri.fromFile(file).toString(),title="Fixture $hz",
                artist="Studio",album="Signals",duration=8000,format="WAV")
        }
        app.repository.dao.saveSource(Source("local","Local","LOCAL"))
        app.repository.dao.saveTracks(songs.map { it.copy(album = it.title) })
        try {
            // A manual single-song queue stays finite. Album repeat overrides radio.
            compose.runOnUiThread {
                val c = model.controller!!
                c.repeatMode = 0
                c.shuffleModeEnabled = false
                model.play(songs.first(), songs.take(1))
            }
            compose.waitUntil(10000){model.state.value.playing}
            Thread.sleep(400)
            compose.runOnUiThread {
                val c = model.controller!!
                assertEquals(1, c.mediaItemCount)
                c.repeatMode = 1
                model.play(songs.first(), songs.take(1), fromAlbum = true)
            }
            Thread.sleep(450)
            compose.runOnUiThread {
                val c = model.controller!!
                assertEquals(1, c.mediaItemCount)
                c.repeatMode = 0
                c.pause()
            }
            for(fade in listOf(0,3)){
                prefs.save(before.copy(preload=true,fadeSeconds=fade,level=true,bass=2))
                Thread.sleep(400)
                compose.runOnUiThread{
                    val c=model.controller!!
                    c.repeatMode=0
                    c.shuffleModeEnabled=false
                    model.play(songs.first(), songs.take(1), fromAlbum = true)
                }
                compose.waitUntil(10000){model.state.value.id=="qa440" && model.state.value.playing}
                val start=android.os.SystemClock.elapsedRealtime()
                compose.waitUntil(14000){model.state.value.id=="qa660" && model.state.value.playing}
                val elapsed=android.os.SystemClock.elapsedRealtime()-start
                android.util.Log.i("WaveTest","fade=$fade transitionMs=$elapsed")
                assertTrue("fade=$fade transitionMs=$elapsed",if(fade==0) elapsed in 7400L..9200L else elapsed in 4400L..6500L)
                val manager=app.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
                val samples=mutableListOf<Float>()
                repeat(4){
                    Thread.sleep(330)
                    compose.runOnUiThread { samples.add(model.controller!!.volume) }
                    android.util.Log.i("WaveTest","fade=$fade active=${manager.activePlaybackConfigurations.size} volume=${samples.last()}")
                }
                if(fade>0) {
                    assertTrue("volume ramp $samples", samples.first()<samples.last() && samples.last()<1f)
                }
                compose.runOnUiThread{
                    val c=model.controller!!
                    assertEquals(2,c.mediaItemCount)
                    // With only two songs the next round trims old history.
                    assertEquals("qa660",c.currentMediaItem!!.mediaId)
                    assertEquals("qa440",c.getMediaItemAt(c.nextMediaItemIndex).mediaId)
                    assertTrue(c.currentPosition>200)
                    c.pause()
                }
                compose.waitUntil(3000){!model.state.value.playing}
                Thread.sleep(250)
                android.util.Log.i("WaveTest","paused active=${manager.activePlaybackConfigurations.size}")
            }
            compose.runOnUiThread {
                val c = model.controller!!
                c.shuffleModeEnabled = true
                model.play(songs.first(), songs.take(1), fromAlbum = true)
            }
            compose.waitUntil(6000){model.state.value.id=="qa440" && model.state.value.playing}
            compose.runOnUiThread { model.seek(6900) }
            compose.waitUntil(6000){model.state.value.id=="qa660" && model.state.value.playing}
            compose.runOnUiThread { model.controller!!.pause();model.controller!!.shuffleModeEnabled=false }
            android.util.Log.i("WaveTest", "shuffle album -> radio OK")
        } finally {prefs.save(before)}
        Unit
    }

    @Test fun menuThemes() = runBlocking {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("voyageFixture")=="isolated")
        val original = app.preferences.appearance.first()
        val prefs = app.cloud.prefs
        val wifi = prefs.getString("wifi", null)
        val folder = app.getExternalFilesDir("polish")!!.apply { mkdirs() }
        try {
            prefs.edit().putString("wifi", "auto").apply()
            compose.onNode(hasText("管理") and hasClickAction()).performClick()
            compose.onNodeWithText("音质").performScrollTo()
                .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.waitUntil(5000) { compose.onAllNodesWithText("Wi-Fi").fetchSemanticsNodes().isNotEmpty() }
            for (style in listOf("glass", "miuix")) for (palette in listOf("flow", "mono_dark", "mono_light")) {
                app.preferences.save(original.copy(uiStyle=style, theme=palette))
                Thread.sleep(750)
                compose.onNodeWithText("自动").performClick()
                compose.waitForIdle()
                Thread.sleep(420)
                compose.onNodeWithText("无损").assertIsDisplayed()
                val image = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                File(folder, "menu-$style-$palette.png").outputStream().use {
                    image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
                }
                image.recycle()
                compose.onNodeWithText("无损").performClick()
                compose.waitForIdle()
                assertEquals("super", prefs.getString("wifi", null))
                compose.onNodeWithText("自动").assertDoesNotExist()
                compose.onNodeWithText("无损").performClick()
                compose.waitForIdle()
                compose.onNodeWithText("自动").performClick()
                compose.waitForIdle()
                assertEquals("auto", prefs.getString("wifi", null))
            }
        } finally {
            prefs.edit().putString("wifi", wifi).apply()
            app.preferences.save(original)
        }
    }

    @Test fun voyageNavigation() = runBlocking {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("voyageFixture")=="isolated")
        val dao=app.repository.dao
        dao.saveSource(Source("local","手机音乐","LOCAL"))
        app.preferences.save(app.preferences.appearance.first().copy(uiStyle="glass",theme="flow",floatingNavigation=true,
            liquidNavigation=true,predictiveBack=true,motion=true,touchFeedback=false))
        val pictures=listOf(R.drawable.voyage_0,R.drawable.voyage_1,R.drawable.voyage_2,R.drawable.voyage_3,R.drawable.voyage_4,R.drawable.voyage_5)
        val folder=app.getExternalFilesDir("polish")!!.apply{mkdirs()}
        fun shot(name:String) {
            compose.waitForIdle()
            Thread.sleep(900)
            val image=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            File(folder,"$name.png").outputStream().use{image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}
            image.recycle()
        }
        val wave=File(app.cacheDir,"demo.wav")
        val samples=22050*90
        val header=java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(36+samples*2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(22050).putInt(44100).putShort(2).putShort(16).put("data".toByteArray()).putInt(samples*2)
        wave.outputStream().use {it.write(header.array());it.write(ByteArray(samples*2))}
        val modifiedBase=System.currentTimeMillis()+5000
        val songs=pictures.mapIndexed { i,res ->
            val image=File(app.cacheDir,"scene$i.jpg")
            app.resources.openRawResource(res).use{input->image.outputStream().use{input.copyTo(it)}}
            Track("voyage$i","local",path=android.net.Uri.fromFile(wave).toString(),
                title=listOf("Close The Distance","Hero","Healing","Edges","Adelie","Nirvana")[i],
                artist=listOf("MYRNE","Cash Cash","Hayes Kramer / Le Youth","Lahar","Lane 8","Zach Sorgen")[i],
                album="Album $i",cover=image.absolutePath,modified=modifiedBase-i,
                duration=90000,format="WAV",favorite=i%2==0)
        }
        dao.saveTracks(songs)
        listOf("午夜公路","潮汐之间","橘色日落").forEachIndexed{i,n->dao.savePlaylist(Playlist("demo$i","local",n,"[\"voyage"+(i+3)+"\"]"))}
        compose.onNodeWithText("首页").performClick()
        val model=compose.runOnIdle{androidx.lifecycle.ViewModelProvider(compose.activity)[io.github.lizhongpin167.nightwave.ui.PlayerModel::class.java]}
        compose.waitUntil(10000){model.controller!=null}
        compose.runOnIdle {model.play(songs.first(),songs)}
        compose.waitUntil(15000){model.state.value.playing}
        shot("home")
        compose.onNodeWithText("Hero").performTouchInput { swipe(center,center.copy(x=center.x-570f),320) }
        compose.waitForIdle()
        compose.onNodeWithText("Nirvana").assertIsDisplayed()
        shot("latest")
        compose.onNodeWithText("Nirvana").performTouchInput { swipe(center,center.copy(x=center.x+570f),320) }
        compose.waitForIdle()
        compose.onNodeWithText("挖掘专辑").assertExists()
        compose.onNodeWithText("音乐库").performClick()
        compose.onNodeWithText("扫描本机").assertDoesNotExist()
        shot("library")
        compose.onNodeWithText("管理").performClick()
        shot("manage")
        compose.onNodeWithText("扫描本机").assertDoesNotExist()
        compose.onNodeWithContentDescription("添加音乐来源").performClick()
        compose.onNodeWithText("NAS 账号").assertDoesNotExist()
        compose.onNodeWithText("HTTP").assertExists()
        compose.onNodeWithText("音乐独立账号").assertExists()
        shot("source")
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("外观与动效").performScrollTo().performClick()
        shot("appearance")
        compose.onNodeWithText("播放页动画").assertDoesNotExist()
        compose.onNodeWithText("动画时长", substring = true).assertDoesNotExist()
        compose.onNodeWithText("播放进度条").assertExists()
        val predictive = compose.onNode(hasText("预测性返回") and isToggleable()).performScrollTo()
        predictive.assertIsOn().performClick()
        compose.waitUntil(5000){runBlocking{!app.preferences.appearance.first().predictiveBack}}
        compose.waitForIdle()
        predictive.assertIsOff().performClick()
        compose.onNodeWithText("要开启预测性返回吗？").assertIsDisplayed()
        shot("predictive")
        compose.onNodeWithText("取消").performClick()
        predictive.assertIsOff().performClick()
        compose.onNodeWithText("开启").performClick()
        compose.waitUntil(5000){runBlocking{app.preferences.appearance.first().predictiveBack}}
        val toggle = compose.onNode(hasText("触感反馈") and isToggleable()).performScrollTo()
        toggle.assertIsOff().performClick()
        compose.waitUntil(5000) { runBlocking { app.preferences.appearance.first().touchFeedback } }
        compose.waitForIdle()
        toggle.assertIsOn()
        compose.onNodeWithText("试一试").assertDoesNotExist()
        Thread.sleep(200)
        shot("haptic")
        toggle.performClick()
        compose.waitUntil(5000) { runBlocking { !app.preferences.appearance.first().touchFeedback } }
        compose.waitForIdle()
        toggle.assertIsOff()
        compose.onNodeWithText("试一试").assertDoesNotExist()
        compose.onNodeWithText("柔白").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("流彩玻璃").performClick()
        compose.waitForIdle()
        val dispatcher=compose.activity.onBackPressedDispatcher
        val style = compose.onNodeWithText("界面风格")
        val original = style.getUnclippedBoundsInRoot()
        repeat(2) { pass ->
            val side = if (pass == 0) androidx.activity.BackEventCompat.EDGE_LEFT else androidx.activity.BackEventCompat.EDGE_RIGHT
            val event = androidx.activity.BackEventCompat(300f,500f,.35f,side)
            compose.runOnUiThread{dispatcher.dispatchOnBackStarted(event)}
            Thread.sleep(120)
            compose.runOnUiThread{dispatcher.dispatchOnBackProgressed(event)}
            Thread.sleep(500)
            compose.onNodeWithText("音源管理").assertExists()
            val moved = style.getUnclippedBoundsInRoot().left - original.left
            assertTrue("wrong direction: $moved", if (pass == 0) moved.value > 0 else moved.value < 0)
            shot("seek$pass")
            compose.runOnUiThread{if(pass==0) dispatcher.dispatchOnBackCancelled() else dispatcher.onBackPressed()}
            Thread.sleep(750)
            if(pass==0) {
                style.assertIsDisplayed()
                assertEquals(original, style.getUnclippedBoundsInRoot())
                compose.onNodeWithText("音源管理").assertDoesNotExist()
            }
        }
        compose.onNodeWithText("音源管理").assertExists()
        shot("returned")
        compose.onNodeWithText("Close The Distance").performClick()
        assertMiniThenOpen()
        shot("player")
        compose.onNodeWithContentDescription("播放列表").performClick()
        shot("queue")
        compose.onNodeWithText("Hero").performClick()
        compose.waitUntil(5000){model.state.value.id=="voyage1" && model.state.value.playing}
        compose.onNodeWithText("历史播放").performClick()
        shot("history")
        compose.onNodeWithContentDescription("收起队列").performClick()
        compose.waitForIdle()
        val old = app.preferences.appearance.first()
        app.preferences.save(old.copy(hideArt=true))
        shot("hidden")
        compose.onNodeWithContentDescription("显示歌词文本").assertDoesNotExist()
        compose.onNodeWithContentDescription("显示歌词").performClick()
        compose.onNodeWithText("暂未读取到歌词").assertExists()
        compose.onNodeWithContentDescription("隐藏歌词").performClick()
        app.preferences.save(old)
        compose.onNodeWithContentDescription("收起播放页").performClick()
        compose.waitForIdle()
        compose.runOnUiThread { model.controller?.pause(); Unit }
    }

    @Test fun embeddedAudio() {
        val folder=app.getExternalFilesDir("polish")!!.apply{mkdirs()}
        val cover=File(app.cacheDir,"art.jpg")
        app.resources.openRawResource(R.drawable.voyage_0).use{input->cover.outputStream().use{input.copyTo(it)}}
        val errors=mutableListOf<String>()
        for(ext in listOf("mp3","flac","m4a","wav","ogg")) {
            runCatching {
                val input=File(app.cacheDir,"sample.$ext")
                InstrumentationRegistry.getInstrumentation().context.assets.open("tone.$ext").use{src->input.outputStream().use{src.copyTo(it)}}
                val t=Track("test","local",path="tone.$ext",title="夜航",artist="Moon",album="Isle",lyrics="[00:01.00]夜航")
                val out=AudioTags.prepare(app.cacheDir,input,ext,t,cover,"image/jpeg")
                out.copyTo(File(folder,"embedded.$ext"),overwrite=true)
                val meta=com.kyant.taglib.TagLib.getMetadata(android.os.ParcelFileDescriptor.open(out,android.os.ParcelFileDescriptor.MODE_READ_ONLY).detachFd(),true)!!
                assertEquals("Isle",meta.propertyMap["ALBUM"]?.first())
                assertEquals("夜航",meta.propertyMap["TITLE"]?.first())
                assertEquals("Moon",meta.propertyMap["ARTIST"]?.first())
                assertEquals(t.lyrics,meta.propertyMap["LYRICS"]?.first())
                assertTrue(meta.pictures.isNotEmpty())
                out.delete()
            }.onFailure{errors.add("$ext: $it")}
        }
        assertTrue(errors.toString(),errors.isEmpty())

    }

    @Test fun emptyLibraryAndSettingsAreUsable() {
        compose.onNodeWithText("NightWave").assertIsDisplayed()
        compose.onNodeWithText("管理").performClick();compose.onNodeWithText("外观与动效").performScrollTo().performClick()
        compose.onNodeWithText("界面风格").assertIsDisplayed()
        compose.onNodeWithText("背景模糊  16 px").assertExists()
    }
    @Test fun playerVisualInspection() = runBlocking {
        compose.activityRule.scenario.onActivity { activity ->
            activity.getSharedPreferences("last_page", android.content.Context.MODE_PRIVATE).edit()
                .clear().commit()
        }
        compose.activityRule.scenario.recreate()
        app.preferences.save(app.preferences.appearance.first().copy(
            uiStyle = "glass", theme = "flow", lyricProgress = true, lyricGlow = true))
        if (compose.onNodeWithContentDescription("收起播放页").isDisplayed()) {
            compose.onNodeWithContentDescription("收起播放页").performClick()
        }
        compose.onNodeWithText("音乐库").performClick();compose.onNodeWithText("全部歌曲").performClick()
        compose.waitUntil(10000) { compose.onNodeWithText("全部", useUnmergedTree = true).isDisplayed() }
        compose.onNodeWithText("全部", useUnmergedTree = true).performClick()
        val art=File(app.cacheDir,"qa-cover.png")
        val bitmap=android.graphics.Bitmap.createBitmap(600,600,android.graphics.Bitmap.Config.ARGB_8888)
        val canvas=android.graphics.Canvas(bitmap);val paint=android.graphics.Paint()
        paint.shader=android.graphics.LinearGradient(0f,0f,600f,600f,intArrayOf(0xff723749.toInt(),0xffbe684f.toInt(),0xffebc477.toInt()),null,android.graphics.Shader.TileMode.CLAMP)
        canvas.drawRect(0f,0f,600f,600f,paint);paint.shader=null;paint.color=android.graphics.Color.WHITE;paint.textSize=55f;canvas.drawText("NIGHTWAVE",90f,315f,paint)
        art.outputStream().use {bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}
        val wave=File(app.cacheDir,"qa-wave.wav")
        val samples=44100*30
        val header=java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(36+samples*2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(44100).putInt(88200).putShort(2).putShort(16).put("data".toByteArray()).putInt(samples*2)
        wave.outputStream().use {it.write(header.array());it.write(ByteArray(samples*2))}
        val preview = Track("qa-visual", "local", path = android.net.Uri.fromFile(wave).toString(),
            title = "Midnight / 夜航", artist = "Synthetic preview", album = "After Hours",
            cover = art.absolutePath, lyrics = "[00:00]让音乐慢慢流过今晚\n[00:03]Test lyrics",
            duration = 30_000, format = "WAV")
        val next = preview.copy(id = "qa-visual-next", title = "Nightfall", lyrics = "")
        app.repository.dao.saveTracks(listOf(preview, next))
        compose.waitUntil(10000) {compose.onAllNodesWithText("Midnight / 夜航").fetchSemanticsNodes().isNotEmpty()}
        compose.onAllNodesWithText("Midnight / 夜航").onFirst().performClick()
        assertMiniThenOpen()
        compose.waitForIdle()
        val screenshots=app.getExternalFilesDir("qa")!!.apply {mkdirs()}
        fun capture(name:String) {compose.waitForIdle(); Thread.sleep(100); InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().let { image -> File(screenshots,name).outputStream().use {image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)} }}
        compose.mainClock.advanceTimeBy(700);Thread.sleep(500)
        compose.onNodeWithContentDescription("专辑封面，点击切换歌词").performClick();compose.mainClock.advanceTimeBy(700);compose.waitForIdle();Thread.sleep(500);capture("lyrics.png")
        compose.onNodeWithText("返回封面").assertDoesNotExist()
        compose.onRoot().performTouchInput {
            click(androidx.compose.ui.geometry.Offset(width * .88f, height * .38f))
        }
        compose.onNodeWithContentDescription("专辑封面，点击切换歌词").assertIsDisplayed()
        compose.onNodeWithContentDescription("显示歌词").performClick()
        compose.onNodeWithText("让音乐慢慢流过今晚").assertIsDisplayed()
        compose.onNodeWithContentDescription("显示封面").performClick()
        compose.onNodeWithContentDescription("专辑封面，点击切换歌词").assertIsDisplayed()
        compose.onNodeWithContentDescription("专辑封面，点击切换歌词").performClick()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(5000) { compose.onNodeWithContentDescription("专辑封面，点击切换歌词").isDisplayed() }
        val model = compose.runOnIdle {
            androidx.lifecycle.ViewModelProvider(compose.activity)[io.github.lizhongpin167.nightwave.ui.PlayerModel::class.java]
        }
        compose.waitUntil(8000) { model.state.value.playRequested }
        compose.onNodeWithContentDescription("收藏").performClick()
        compose.waitUntil(5000) { compose.onNodeWithContentDescription("取消收藏").isDisplayed() }
        compose.onNodeWithContentDescription("取消收藏").performClick()
        compose.waitUntil(5000) { compose.onNodeWithContentDescription("收藏").isDisplayed() }
        compose.onNodeWithContentDescription("暂停").performClick()
        compose.waitUntil(5000) { !model.state.value.playRequested }
        compose.onNodeWithContentDescription("歌曲进度").performTouchInput {
            click(center.copy(x = width * .20f))
        }
        compose.waitUntil(5000) { model.position.value in 5_500L..6_500L }
        compose.waitForIdle()
        capture("player-short-progress.png")
        compose.onNodeWithContentDescription("歌曲进度").performTouchInput {
            swipe(start = center.copy(x = width * .20f), end = center.copy(x = width * .70f))
        }
        compose.waitUntil(5000) { model.position.value in 19_000L..23_000L }
        compose.onNodeWithContentDescription("播放").performClick()
        compose.waitUntil(5000) { model.state.value.playing }
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
        capture("player.png")
        compose.onNodeWithContentDescription("暂停").performClick()
        compose.waitUntil(5000) { !model.state.value.playRequested }
        val artwork = compose.onNodeWithContentDescription("专辑封面，点击切换歌词")
        artwork.performTouchInput { down(center); moveTo(androidx.compose.ui.geometry.Offset(width * .82f, height * .18f)) }
        capture("player-cover-held.png")
        artwork.performTouchInput { up() }
        compose.waitForIdle()
        artwork.assertIsDisplayed()
        capture("player-cover-returned.png")
        val timeline = compose.onNodeWithContentDescription("歌曲进度")
        timeline.performTouchInput { down(center.copy(x = width * .25f)) }
        capture("player-glow-held-25.png")
        timeline.performTouchInput { moveTo(center.copy(x = width * .75f)) }
        capture("player-glow-held-75.png")
        timeline.performTouchInput { up() }
        compose.waitForIdle()
        app.preferences.save(app.preferences.appearance.first().copy(uiStyle = "miuix"))
        compose.waitForIdle(); Thread.sleep(600)
        capture("player-miuix-transparent.png")
        app.preferences.save(app.preferences.appearance.first().copy(uiStyle = "glass"))
        compose.waitForIdle(); Thread.sleep(600)
        compose.onNodeWithContentDescription("播放").performClick()
        compose.waitUntil(5000) { model.state.value.playing }
        compose.onNodeWithContentDescription("播放列表").performClick()
        compose.onNodeWithText("历史播放").performClick()
        compose.onNodeWithText("当前播放").performClick()
        val initialShuffle = model.state.value.shuffle
        compose.onNodeWithContentDescription("随机播放").performClick()
        compose.waitUntil(5000) { model.state.value.shuffle != initialShuffle }
        compose.onNodeWithContentDescription("随机播放").performClick()
        compose.waitUntil(5000) { model.state.value.shuffle == initialShuffle }
        val initialRepeat = model.state.value.repeat
        repeat(3) {
            val previous = model.state.value.repeat
            compose.onNodeWithContentDescription("循环模式").performClick()
            compose.waitUntil(5000) { model.state.value.repeat != previous }
        }
        assertEquals(initialRepeat, model.state.value.repeat)
        if (initialShuffle) {
            compose.onNodeWithContentDescription("随机播放").performClick()
            compose.waitUntil(5000) { !model.state.value.shuffle }
        }
        compose.onNodeWithContentDescription("收起队列").performClick()
        compose.onNodeWithContentDescription("下一首").performClick()
        compose.waitUntil(5000) { model.state.value.id == next.id }
        compose.onNodeWithContentDescription("上一首").performClick()
        compose.waitUntil(5000) { model.state.value.id == preview.id }
        compose.onNodeWithContentDescription("收起播放页").performClick();compose.mainClock.advanceTimeBy(700);compose.waitForIdle();Thread.sleep(300);capture("library-glass.png")
        compose.onNodeWithText("管理").performClick();compose.onNodeWithText("外观与动效").performScrollTo().performClick();compose.mainClock.advanceTimeBy(700);compose.waitForIdle()
        compose.onNodeWithText("Miuix").performClick()
        compose.waitUntil(10000) {runBlocking {app.preferences.appearance.first()}.uiStyle=="miuix"}
        compose.waitForIdle();Thread.sleep(500);capture("settings-miuix.png")
        compose.onNodeWithText("流彩玻璃").assertDoesNotExist()
        compose.onNodeWithText("柔白").assertIsSelected()
        compose.onNodeWithText("音乐库").performClick();compose.onNodeWithText("全部歌曲").performClick();compose.mainClock.advanceTimeBy(700);compose.waitForIdle();Thread.sleep(400);capture("library-miuix.png")
        compose.onNodeWithText("专辑",useUnmergedTree=true).performClick();compose.waitForIdle();Thread.sleep(300);capture("albums-miuix.png")

        app.preferences.save(app.preferences.appearance.first().copy(uiStyle = "glass", theme = "mono_dark"))
        compose.waitForIdle()
        compose.onAllNodesWithText("Midnight / 夜航").onLast().performClick()
        compose.waitForIdle(); Thread.sleep(500); capture("player-glass-mono-dark-panel.png")
        app.preferences.save(app.preferences.appearance.first().copy(theme = "mono_light"))
        compose.waitForIdle(); Thread.sleep(500); capture("player-glass-mono-light-panel.png")
        compose.onNodeWithContentDescription("收起播放页").performClick()
        compose.onNodeWithText("管理").performClick();compose.onNodeWithText("外观与动效").performScrollTo().performClick()
        compose.onNodeWithText("流彩玻璃").assertExists()
        capture("settings-glass-three-themes.png")

    }
    @Test fun navigationAppearanceTogglesStayIndependent() {
        val previous = runBlocking { app.preferences.appearance.first() }
        try {
            runBlocking {
                app.preferences.save(previous.copy(
                    uiStyle = "glass", motion = true, floatingNavigation = true, liquidNavigation = true
                ))
            }
            if (compose.onNodeWithContentDescription("收起播放页").isDisplayed()) {
                compose.onNodeWithContentDescription("收起播放页").performClick()
            }
            val settings = compose.onNode(hasText("管理") and hasClickAction())
            settings.performClick()
            compose.onNodeWithText("外观与动效").performScrollTo()
                .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            val floating = compose.onNode((hasText("悬浮底栏") or hasText("悬浮侧栏")) and isToggleable())
            val liquid = compose.onNode((hasText("液态玻璃底栏") or hasText("液态玻璃侧栏")) and isToggleable())
            liquid.performScrollTo().assertIsDisplayed()
            val floatingBounds = settings.getUnclippedBoundsInRoot()

            liquid.performClick()
            compose.waitUntil(5000) { !runBlocking { app.preferences.appearance.first() }.liquidNavigation }
            liquid.assertIsOff()
            floating.assertIsOn()
            assertEquals(floatingBounds, settings.getUnclippedBoundsInRoot())

            liquid.performClick()
            compose.waitUntil(5000) { runBlocking { app.preferences.appearance.first() }.liquidNavigation }
            liquid.assertIsOn()
            assertEquals(floatingBounds, settings.getUnclippedBoundsInRoot())

            floating.performClick()
            compose.waitUntil(5000) { !runBlocking { app.preferences.appearance.first() }.floatingNavigation }
            floating.assertIsOff()
            liquid.assertIsOn()
            assertNotEquals(floatingBounds, settings.getUnclippedBoundsInRoot())

            liquid.performScrollTo().performClick()
            compose.waitUntil(5000) { !runBlocking { app.preferences.appearance.first() }.liquidNavigation }
            floating.assertIsOff()
            liquid.assertIsOff()
            settings.assertIsDisplayed()
        } finally {
            runBlocking { app.preferences.save(previous) }
        }
    }

    @Test fun navigationDragAndActivityReopenRememberDestinationAndSource() {
        val previous = runBlocking { app.preferences.appearance.first() }
        try {
            runBlocking {
                app.preferences.save(previous.copy(uiStyle = "glass", floatingNavigation = true, liquidNavigation = true))
            }
            val close = compose.onNodeWithContentDescription("收起播放页")
            val library = compose.onNodeWithText("音乐库")
            compose.waitUntil(5000) { close.isDisplayed() || library.isDisplayed() }
            if (close.isDisplayed()) close.performClick()
            library.performClick()
            compose.onNodeWithText("全部歌曲").performClick()
            val filter = compose.onNodeWithText("手机音乐")
            if (!filter.isDisplayed()) {
                compose.onNodeWithText("全部来源").performClick()
                filter.performClick()
            }
            library.performTouchInput {
                swipe(center, center + androidx.compose.ui.geometry.Offset(width * 1.35f, 0f))
            }
            compose.onAllNodesWithText("管理").onLast().assertIsSelected()
            compose.activityRule.scenario.recreate()
            compose.onAllNodesWithText("管理").onLast().assertIsSelected()
            library.performClick()
            filter.assertIsDisplayed()
        } finally {
            runBlocking { app.preferences.save(previous) }
        }
    }

    @Test fun libraryBackRestoresDeepAlbumAndCategoryScroll() {
        val repository = app.repository
        val source = Source("qa-scroll-${UUID.randomUUID()}", "滚动测试曲库", "LOCAL")
        val wave = File.createTempFile("qa-album", ".wav", app.cacheDir)
        val samples = 8000 * 12
        val header = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".encodeToByteArray()).putInt(36 + samples * 2).put("WAVEfmt ".encodeToByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
            .put("data".encodeToByteArray()).putInt(samples * 2).array()
        wave.outputStream().use { it.write(header); it.write(ByteArray(samples * 2)) }
        runBlocking {
            repository.dao.saveSource(source)
            repository.dao.saveTracks((0..35).map {
                val number = it.toString().padStart(2, '0')
                Track("qa-scroll-$number", source.id, path = android.net.Uri.fromFile(wave).toString(),
                    title = "歌曲 $number", artist = "歌手 $number", album = "专辑 $number", favorite = true, lyrics = "[00:00]测试歌词", duration = 12000)
            })
            repository.dao.saveDownload(Download("qa-scroll-18", "running", 50, 100))
        }
        try {
            compose.onNodeWithText("音乐库").performClick();compose.onNodeWithText("全部歌曲").performClick()
            val verticalScroll = SemanticsMatcher.keyIsDefined(
                androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)
            compose.waitUntil(8000) { compose.onAllNodes(verticalScroll).fetchSemanticsNodes().size == 1 }
            compose.onNode(verticalScroll).performScrollToIndex(0)
            compose.waitUntil(8000) { compose.onNodeWithText("全部", useUnmergedTree = true).isDisplayed() }
            val sourceFilter = compose.onNodeWithText("全部来源")
            val localFilter = compose.onNodeWithText("手机音乐")
            when {
                sourceFilter.isDisplayed() -> sourceFilter.performClick()
                localFilter.isDisplayed() -> localFilter.performClick()
                else -> error("Source selector unavailable")
            }
            compose.onNodeWithText(source.name).performClick()
            compose.onNodeWithText("全部", useUnmergedTree = true).performClick()
            compose.waitUntil(8000) { compose.onNodeWithText("歌曲 00").isDisplayed() }
            compose.onNodeWithText("专辑").performClick()
            compose.waitUntil(8000) { compose.onNodeWithText("专辑 00").isDisplayed() }
            val verticalList = compose.onNode(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange) and hasAnyDescendant(hasText("专辑 00")))
            verticalList.performScrollToIndex(7)
            compose.onNodeWithText("搜索音乐").assertIsDisplayed()
            compose.onNodeWithText("专辑").assertIsDisplayed()
            compose.onNodeWithText("专辑 18").performClick()
            compose.waitUntil(8000) { compose.onNodeWithText("歌曲 18").isDisplayed() }
            compose.onNodeWithText("下载中 · 50%").assertIsDisplayed()
            compose.onNodeWithText("歌曲 18").performClick()
            val cover = compose.onNodeWithContentDescription("专辑封面，点击切换歌词")
            compose.waitUntil(8000) { cover.isDisplayed() }
            cover.performClick()
            compose.onNodeWithText("测试歌词").assertIsDisplayed()
            repeat(3) { step ->
                compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
                when (step) {
                    0 -> compose.waitUntil(8000) { cover.isDisplayed() }
                    1 -> compose.waitUntil(8000) { compose.onNodeWithText("下载中 · 50%").isDisplayed() && !cover.isDisplayed() }
                    2 -> compose.waitUntil(8000) { compose.onAllNodesWithText("专辑 18").onFirst().isDisplayed() && !compose.onNodeWithText("下载中 · 50%").isDisplayed() }
                }
            }
            compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitUntil(8000) { compose.onNodeWithText("歌曲 00").isDisplayed() }
            compose.onNodeWithText("专辑").performClick()
            compose.waitUntil(8000) { compose.onNodeWithText("专辑 18").isDisplayed() }
        } finally {
            runBlocking {
                repository.dao.deleteDownload("qa-scroll-18")
                repository.dao.deleteTracks(source.id)
                repository.dao.deleteSource(source.id)
            }
            wave.delete()
        }
    }

    @Test fun keystoreCredentialsRoundTrip() {
        val id = "test-${UUID.randomUUID()}"
        app.secrets.save(id,"test-password","private-test","phrase")
        assertEquals("test-password", app.secrets.read(id).getString("password"))
        assertEquals("private-test", app.secrets.read(id).getString("privateKey"))
        app.secrets.remove(id)
    }
    @Test fun webdavIndexAndSeek() = runBlocking {
        val host = InstrumentationRegistry.getArguments().getString("fixtureHost")
        Assume.assumeTrue("Requires explicit synthetic fixtureHost", host != null)
        val source = Source("test-dav", "Test DAV", "WEBDAV", "http://$host:18981/")
        val rows = app.remote.list(source,source.endpoint)
        assertTrue(rows.any { it.name == "测试.wav" && !it.directory })
        val audio = rows.first { it.name == "测试.wav" }
        app.remote.reader(source,audio.path,audio.size).use {
            val buffer=ByteArray(4)
            assertEquals(4,it.readAt(0,buffer,0,4)); assertEquals("RIFF",String(buffer))
            assertEquals(4,it.readAt(8,buffer,0,4)); assertEquals("WAVE",String(buffer))
        }
    }
    @Test fun webdavIndexPersistsSidecarAndReusesMetadata() = runBlocking {
        val host = InstrumentationRegistry.getArguments().getString("fixtureHost")
        Assume.assumeTrue("Requires explicit synthetic fixtureHost", host != null)
        val source = Source("test-index-${UUID.randomUUID()}", "Test index", "WEBDAV", "http://$host:18981/")
        try {
            app.repository.scan(source)
            val listed = app.repository.dao.sourceTracks(source.id).first { it.fileName == "测试.wav" }
            assertTrue(listed.lyricPath.endsWith(".lrc"))
            val cached = checkNotNull(app.repository.enrich(listed.id, strict = true))
            assertTrue(cached.lyrics.contains("合成测试音乐"))
            assertFalse(MetadataCache.needsRead(cached))
            app.repository.scan(source)
            val refreshed = checkNotNull(app.repository.dao.track(listed.id))
            assertEquals(cached.lyrics, refreshed.lyrics)
            assertEquals(cached.metadataKey, refreshed.metadataKey)
            assertFalse(MetadataCache.needsRead(refreshed))
        } finally {
            app.repository.removeSource(source)
        }
    }

    @Test fun smbListAndRandomRead() = runBlocking {
        val host=InstrumentationRegistry.getArguments().getString("fixtureHost")
        Assume.assumeTrue("Requires explicit synthetic fixtureHost",host!=null)
        val source=Source("test-smb","Test SMB","SMB","smb://$host/Music","fixture",port=1445)
        app.secrets.save(source.id,"fixture-password")
        try {
            val audio=app.remote.list(source,"").first {it.name=="测试.wav"}
            app.remote.reader(source,audio.path,audio.size).use {
                val buffer=ByteArray(4);assertEquals(4,it.readAt(8,buffer,0,4));assertEquals("WAVE",String(buffer))
            }
        } finally {app.secrets.remove(source.id)}
    }
    @Test fun ftpsProtectsDirectoryAndRandomReads() = runBlocking {
        val encoded = InstrumentationRegistry.getArguments().getString("fixtureCert")
        Assume.assumeTrue("Requires explicit FTPS fixture certificate", encoded != null)
        val certificate = java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(
            java.io.ByteArrayInputStream(java.util.Base64.getDecoder().decode(encoded!!))
        )
        val trust = java.security.KeyStore.getInstance(java.security.KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("fixture", certificate)
        }
        val managers = javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm())
        managers.init(trust)
        val remote = io.github.lizhongpin167.nightwave.source.RemoteAccess(app, app.secrets, app.remote.http) {
            managers.trustManagers.filterIsInstance<javax.net.ssl.X509TrustManager>().single()
        }
        for ((kind, port) in listOf("FTPS" to 12221, "FTPS_IMPLICIT" to 12290)) {
            val source = Source("qa-$kind", kind, kind, "ftps://10.0.2.2:$port", "fixture")
            app.secrets.save(source.id, "fixture-password")
            try {
                val prompt = runCatching { app.remote.list(source, "/") }.exceptionOrNull()
                    as io.github.lizhongpin167.nightwave.source.FtpsCertificateConfirmation
                assertFalse(prompt.changed)
                app.repository.dao.saveSource(source)
                assertEquals(0, app.repository.dao.saveSourcePin(source.id, "ftps://other.example", source.port, kind, prompt.pin))
                assertEquals(1, app.repository.dao.saveSourcePin(source.id, source.endpoint, source.port, kind, prompt.pin))
                val accepted = requireNotNull(app.repository.dao.source(source.id))
                val changed = runCatching { app.remote.list(accepted.copy(hostKey = prompt.pin.dropLast(1) + "Z"), "/") }
                    .exceptionOrNull() as io.github.lizhongpin167.nightwave.source.FtpsCertificateConfirmation
                assertTrue(changed.changed)
                assertEquals(prompt.fingerprint, changed.fingerprint)
                assertTrue(remote.list(source, "/").any { it.name == "测试.wav" })
                val file = app.remote.list(accepted, "/").single { it.name == "测试.wav" }
                app.remote.reader(accepted, file.path, file.size).use { reader ->
                    val bytes = ByteArray(4)
                    assertEquals(4, reader.readAt(8, bytes, 0, 4))
                    assertEquals("WAVE", String(bytes))
                    assertEquals(4, reader.readAt(0, bytes, 0, 4))
                    assertEquals("RIFF", String(bytes))
                }
            } finally {
                app.repository.dao.deleteSource(source.id)
                app.secrets.remove(source.id)
            }
        }
    }

    @Test fun removeLargeMusicSourceWhileObservingLibrary() = runBlocking {
        val repo = app.repository
        val source = Source(UUID.randomUUID().toString(), "Fixture", "FNMUSIC")
        val dao = repo.dao
        dao.saveSource(source)
        val songs = (1..2742).map { n ->
            Track(trackId(source.id,"song$n"),source.id,path="song$n",title="Song $n",lyrics="x".repeat(1600))
        }
        dao.saveTracks(songs)
        dao.saveDownload(Download(songs.first().id))
        val other = Source(UUID.randomUUID().toString(), "Other", "FNMUSIC")
        dao.saveSource(other)
        val control = songs.first().copy(id=trackId(other.id,"control"),sourceId=other.id)
        dao.saveTrack(control)
        val stream = async(kotlinx.coroutines.Dispatchers.IO) {
            var seen = false
            kotlinx.coroutines.withTimeout(90000) {
                dao.tracks().first { rows ->
                    val count = rows.count { it.sourceId == source.id }
                    if (count == songs.size) seen = true
                    seen && count == 0
                }
            }
        }
        kotlinx.coroutines.delay(1200)
        repo.removeSource(source, deleteFiles = true)
        stream.await()
        assertNull(dao.source(source.id))
        assertNull(dao.download(songs.first().id))
        assertNotNull(dao.track(control.id))
        repo.removeSource(other)
    }

    @Test fun removingWebDavSourceStopsPlaybackAndRemovesItsQueueItems() = runBlocking {
        val host = InstrumentationRegistry.getArguments().getString("fixtureHost")
        Assume.assumeTrue("Requires explicit synthetic fixtureHost", host != null)
        val repository = app.repository
        val source = repository.saveRemoteSource(
            RemoteSourceInput("Removal QA", SourceKind.WEBDAV, "${requireNotNull(host)}:18981", ""), null
        )
        try {
            val file = repository.browse(source, "/").first { it.name == "测试.wav" }
            val track = Track(trackId(source.id, file.path), source.id, path = file.path,
                title = "Removal QA remote song", size = file.size)
            repository.dao.saveTrack(track)
            val model = compose.runOnIdle {
                androidx.lifecycle.ViewModelProvider(compose.activity)[io.github.lizhongpin167.nightwave.ui.PlayerModel::class.java]
            }
            compose.waitUntil(10000) { model.controller != null }
            compose.runOnIdle { model.play(track, listOf(track)) }
            compose.waitUntil(12000) { model.state.value.id == track.id && model.state.value.playing }
            compose.runOnIdle { model.removeSource(source, deleteFiles = false) }
            compose.waitUntil(10000) {
                !model.state.value.playRequested && runBlocking { repository.dao.source(source.id) == null }
            }
            compose.runOnIdle { assertEquals(0, model.controller?.mediaItemCount) }
            assertNull(repository.dao.track(track.id))
        } finally {
            if (repository.dao.source(source.id) != null) repository.removeSource(source)
        }
    }

    @Test fun ftpPassiveListingAndSeek() = runBlocking {
        val host=InstrumentationRegistry.getArguments().getString("fixtureHost")
        Assume.assumeTrue(host!=null)
        val source=Source("test-ftp","Test FTP","FTP",host!!,"fixture",port=12221)
        app.secrets.save(source.id,"fixture-password")
        try {
            val audio=app.remote.list(source,"/").first {it.name=="测试.wav"}
            app.remote.reader(source,audio.path,audio.size).use {
                val buffer=ByteArray(4);assertEquals(4,it.readAt(8,buffer,0,4));assertEquals("WAVE",String(buffer))
                assertEquals(4,it.readAt(0,buffer,0,4));assertEquals("RIFF",String(buffer))
            }
            val flac = app.remote.list(source, "/").first { it.name == "index.flac" }
            app.repository.dao.saveSource(source)
            val track = Track(trackId(source.id, flac.path), source.id, path = flac.path,
                title = "index", size = flac.size, format = "FLAC", lyricPath = "/missing.lrc")
            app.repository.dao.saveTrack(track)
            val indexed = requireNotNull(app.repository.enrich(track.id, strict = true))
            assertEquals("FTP Album Fixture", indexed.title)
            assertEquals("FTP Artist", indexed.artist)
            assertEquals("FTP Album", indexed.album)
            assertEquals("[00:01]Hi", indexed.lyrics)
            assertEquals(2000L, indexed.duration)
            assertTrue(File(indexed.cover).isFile)
            assertFalse(MetadataCache.needsRead(indexed))
        } finally { app.repository.removeSource(source, deleteFiles = true) }
    }
    @Test fun sftpMustConfirmFingerprintBeforeReading() = runBlocking {
        val host=InstrumentationRegistry.getArguments().getString("fixtureHost")
        Assume.assumeTrue("Requires explicit synthetic fixtureHost",host!=null)
        val source=Source("test-sftp","Test SFTP","SFTP",host!!,"fixture",port=12222)
        app.secrets.save(source.id,"fixture-password")
        try {
            val error=runCatching {app.remote.list(source,".")}.exceptionOrNull()
            assertTrue("Expected host confirmation, got ${error?.javaClass?.name}: ${error?.message}, cause=${error?.cause?.stackTraceToString()}",error is HostKeyConfirmation)
            val verified=source.copy(hostKey=(error as HostKeyConfirmation).fingerprint)
            val audio=app.remote.list(verified,".").first {it.name=="测试.wav"}
            app.remote.reader(verified,audio.path,audio.size).use {
                val buffer=ByteArray(4);assertEquals(4,it.readAt(8,buffer,0,4));assertEquals("WAVE",String(buffer))
            }
        } finally {app.secrets.remove(source.id)}
    }
}
