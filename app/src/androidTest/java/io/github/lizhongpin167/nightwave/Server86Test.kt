package io.github.lizhongpin167.nightwave

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.*
import io.github.lizhongpin167.nightwave.ui.*
import io.github.lizhongpin167.nightwave.playback.TrackDataSource
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.*
import org.junit.*

class Server86Test {
    @get:Rule val compose=createComposeRule()
    private val app get()=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as NightWaveApp
    @Before fun isolated(){
        Assume.assumeTrue(android.os.Build.MODEL.contains("sdk",true) &&
            InstrumentationRegistry.getArguments().getString("scopeFixture")=="isolated")
    }
    @Test fun certificateKeepsForm(){
        val model=PlayerModel(app)
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalNightMotion provides NightMotion(false)) {
                LoginForm(model,null,SourceKind.FTPS,false,{},{})
            }
        }
        val fields=compose.onAllNodes(hasSetTextAction())
        fields[0].performTextReplacement("10.0.2.2:12225")
        fields[1].performTextReplacement("fixture")
        fields[2].performTextReplacement("fixture-password")
        compose.onNodeWithText("连接服务器").performScrollTo().performClick()
        compose.waitUntil(12000) {compose.onAllNodesWithText("核对服务器证书").fetchSemanticsNodes().isNotEmpty()}
        fields[0].assertExists()
        compose.onNodeWithText("取消").performClick()
        fields[0].assertTextContains("10.0.2.2:12225")
        fields[1].assertTextContains("fixture")
    }
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun streamSilentFixture(){
        val secret=InstrumentationRegistry.getArguments().getString("fixture").orEmpty()
        Assume.assumeTrue(secret.isNotBlank())
        runBlocking(Dispatchers.IO) {
            val repo=app.repository
            val source=repo.saveRemoteSource(RemoteSourceInput("QA",SourceKind.NAVIDROME,"http://10.0.2.2:14585/qa","fixture",password=secret),null)
            try {
                repo.scan(source)
                val track=repo.dao.sourceTracks(source.id).single()
                check(track.title.contains("Silence"))
                for(rate in listOf(0,128,320,0)){
                    app.cloud.prefs.edit().putInt("server_wifi",rate).putInt("server_mobile",rate).apply()
                    val reader=TrackDataSource(app)
                    val data=ByteArray(8192)
                    try {
                        reader.open(DataSpec.Builder().setUri("nightwave://song/"+track.id).build())
                        val count=reader.read(data,0,data.size)
                        check(count>=4)
                        val raw=String(data,0,4)=="RIFF"
                        android.util.Log.i("Wave86","rate=$rate raw=$raw read=$count")
                        check(raw==(rate==0))
                    } finally {reader.close()}
                }
            } finally {repo.removeSource(source)}
        }
    }
}
