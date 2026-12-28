package io.github.lizhongpin167.nightwave

import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.cloud.*
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.*

class CloudTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val cloud = CloudLibrary(inst.targetContext)
    @Test fun bridge() = runBlocking {
        val p=cloud.inspect("""
            const qs=require('qs'), axios=require('axios');
            module.exports={platform:'Fixture',version:'1',
              async search(q,page,type){
                try { await axios.get('http://127.0.0.1/') } catch (e) {
                  return {data:[{id:42,title:qs.stringify({q}),artist:type,duration:12}]}
                }
              },
              async getMediaSource(row,q){return {url:'https://example.org/'+q}},
              async getLyric(){return {rawLrc:'[00:01]test'}}
            }
        """.trimIndent(),"")
        cloud.save(p)
        try {
            val provider=cloud.provider(p)
            val track=provider.search("abc def",1).songs.single()
            assertEquals("q=abc%20def",track.title)
            assertEquals(12000L,track.duration)
            assertEquals("https://example.org/high",provider.resolve(track,"high"))
            assertEquals("[00:01]test",provider.lyrics(track))
            cloud.save(p.copy(enabled=false))
            assertTrue(runCatching { provider.resolve(track,"low") }.isFailure)
        } finally { cloud.save(p,true) }
    }
}

