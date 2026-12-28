package io.github.lizhongpin167.nightwave

import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.*
import io.github.lizhongpin167.nightwave.source.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

// Opt-in, disposable Android emulator only. All endpoints are loopback fixtures.
class PortalLoginTest {
    @Test fun allServices() {
        val secret=InstrumentationRegistry.getArguments().getString("fixture").orEmpty()
        assumeTrue(secret.isNotEmpty() && android.os.Build.MODEL.contains("sdk",true))
        val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as NightWaveApp
        val repo=app.repository
        val cases=listOf(SourceKind.FNMUSIC to 18886, SourceKind.NIGHTWAVE to 18885,
            SourceKind.NAVIDROME to 14585, SourceKind.SUBSONIC to 14585, SourceKind.WEBDAV to 18981,
            SourceKind.SMB to 18445,SourceKind.SFTP to 12222,SourceKind.FTP to 12221,
            SourceKind.FTPS to 12225,SourceKind.FTPS_IMPLICIT to 12290)
        val failures=mutableListOf<String>()
        runBlocking(Dispatchers.IO) {
            for ((kind,port) in cases) {
                val web=kind.sonic || kind in listOf(SourceKind.NIGHTWAVE,SourceKind.FNMUSIC,SourceKind.WEBDAV)
                val input=RemoteSourceInput("Portal QA "+kind.label,kind,
                    (if(web)"http://" else "")+"10.0.2.2:"+port+(if(kind.sonic)"/qa" else ""),"fixture",
                    share=if(kind==SourceKind.SMB)"Music" else "",password=if(kind.sonic)secret else "fixture-password")
                try {
                    if(kind==SourceKind.FNMUSIC) app.remote.fnMusic.verify(Source("probe","probe",kind.name,input.address,input.username),input.password!!)
                    val source=try { repo.saveRemoteSource(input,null) }
                    catch(e:HostKeyConfirmation) {
                        repo.saveRemoteSource(input.copy(acceptedIdentity=e.fingerprint),null)
                    } catch(e:FtpsCertificateConfirmation) {
                        repo.saveRemoteSource(input.copy(acceptedIdentity=e.pin),null)
                    }
                    try {
                        repo.scan(source)
                        val tracks=repo.dao.sourceTracks(source.id)
                        assertTrue(tracks.any { it.title.contains("Silence",true) })
                        android.util.Log.i("Portal85","$kind LOGIN and INDEX OK: "+tracks.size)
                    } finally { repo.removeSource(source) }
                } catch(e:Throwable) {
                    failures.add(kind.name)
                    android.util.Log.e("Portal85","$kind failure: "+e.javaClass.simpleName+" "+e.message?.substringBefore("?")?.take(120)+" "+e.stackTrace.firstOrNull())
                }
            }
        }
        assertTrue("Failed: $failures",failures.isEmpty())
    }
}
