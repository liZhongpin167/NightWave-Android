package io.github.lizhongpin167.nightwave

import com.lladlam.melox.core.provider.qqmusic.QQMusicApiClient
import io.github.lizhongpin167.nightwave.data.Lyrics
import java.util.Base64
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LyricLayers104Test {
    @Test fun enhancedLrcUsesVisibleUtf16RangesAndAnExplicitLastStop() {
        val line = Lyrics.parse("[offset:100]\n[00:01]<00:01>  样本 <00:02.50>🚀B<00:03>").single()
        assertEquals("样本 🚀B", line.text)
        assertEquals(listOf(900L, 2400L), line.words.map { it.start })
        assertNull(line.highlightedWord(899))
        assertEquals("样本 ", line.highlightedWord(900)!!.let { line.text.substring(it.from, it.until) })
        assertEquals("🚀B", line.highlightedWord(2400)!!.let { line.text.substring(it.from, it.until) })
        assertNull(line.highlightedWord(2900))
        assertEquals(1f, Lyrics.progress(line, 6000, 2950), 0f)
    }

    @Test fun inlineMillisecondsRespectWordDurationsAndSilentGaps() {
        val line = Lyrics.parse("[1000,2000]A(1000,300) B(1900,900)").single()
        assertEquals("A B", line.text)
        assertEquals(1000L, line.time)
        assertEquals(0, line.highlightedWord(1200)!!.from)
        assertNull(line.highlightedWord(1300))
        assertEquals(1900L, line.highlightedWord(1950)!!.start)
        assertNull(line.highlightedWord(2800))
        assertEquals(.5f, Lyrics.progress(line, 3000, 1700), 0f)
    }

    @Test fun ordinaryLinesAndInvalidWordTimingsNeverInventWordHighlight() {
        val lines = Lyrics.parse("[00:01]A B\n[00:02]<00:03>K<00:02>L\n[00:04][00:06]<00:04>M")
        assertEquals(listOf("A B", "KL", "M", "M"), lines.map { it.text })
        assertTrue(lines[0].words.isEmpty())
        assertTrue(lines[1].words.isEmpty())
        assertTrue(lines[3].words.isEmpty())
    }

    @Test fun layerOffsetsMissingCuesAndDuplicatesDoNotDesynchronize() {
        val raw = "[00:01]A\n[00:02]B\n[00:03]C"
        val joined = Lyrics.withLayers(raw, "[offset:20]\n[00:01.02]甲\n[00:03.02]丙",
            "[00:01]A\n[00:02]//\n[00:03]bing")
        val lines = Lyrics.parse(joined)
        assertEquals(raw, Lyrics.original(joined))
        assertEquals(listOf("甲", "", "丙"), lines.map { it.translation })
        assertEquals(listOf("", "", "bing"), lines.map { it.romanization })
        assertEquals(2, Lyrics.active(lines, 3000))
    }

    @Test fun singleResponseCanContainPlainAndBase64TracksAndBadExtrasAreOptional() {
        val raw = "[00:01]x"
        val translated = Base64.getEncoder().encodeToString("[00:01]y".toByteArray())
        val body = JSONObject().put("lyric", raw).put("trans", translated).put("roma", "[00:01]z")
        val line = Lyrics.parse(read(body)).single()
        assertEquals("x", line.text)
        assertEquals("y", line.translation)
        assertEquals("z", line.romanization)
        assertEquals(raw, read(body.put("trans","!!").put("roma", JSONObject.NULL)))
    }

    private fun read(json: JSONObject): String = runBlocking {
        var calls = 0
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .message("OK").code(200).body(json.toString().toResponseBody()).build()
        }.build()
        QQMusicApiClient(httpClient = http).lyricText("sample").also { assertEquals(1, calls) }
    }
}
