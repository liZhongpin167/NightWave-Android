package io.github.lizhongpin167.nightwave.lyrics.ai

import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.lyrics.LyricResult.Found
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AiRecovery133Test {
    @get:Rule val temp = TemporaryFolder()

    @Test fun coolingReportsReasonAndOnlyAnExplicitRetryCanResend() = runBlocking {
        val vault = object: KeyProtection {
            override fun seal(site:String,key:String) = "fixture"
            override fun open(site:String,sealedKey:String) = "fake"
        }
        var calls = 0
        val ai = AiLyrics(AiStore(temp.newFolder(), vault), AiChat { _,_,_,_,rows ->
            calls++
            if (calls == 1) fail(AiError.NETWORK)
            rows.map { AiAnswer(it.id,"测试译文") }
        }) { it.id }
        ai.save(AiSettings(enabled=true,endpoint="https://example.invalid",model="test"),"fake")
        val config=ai.settings.value
        val epoch=ai.revision.value
        suspend fun run(id:String, retry:Boolean = false, visible:Boolean = true) =
            ai.automatic(Track(id, "local", path="doc", title="Test"),Found(emptyList(),"A test."),visible,
                config,epoch,userRetry=retry,reportCooling=true)
        repeat(2) {
            val e = runCatching { run("a") }.exceptionOrNull()
            assertEquals(AiError.NETWORK,(e as AiException).reason)
        }
        assertEquals(1,calls)
        assertNotNull(run("b"))
        assertNull(run("a", true, false))
        assertEquals(2,calls)
        assertNotNull(run("a",true))
        assertNotNull(run("a"))
        assertEquals(3,calls)
    }
}
