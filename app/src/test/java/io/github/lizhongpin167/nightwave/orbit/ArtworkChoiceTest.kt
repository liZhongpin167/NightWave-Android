package io.github.lizhongpin167.nightwave.orbit

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class ArtworkChoiceTest {
    private fun pick(images: String) = JsonParser.parseString("""{"images":[$images]}""").asJsonObject.art()

    @Test fun squareCropUsesBothDimensionsAndKeepsUrlUntouched() {
        assertEquals("https://i.scdn.co/large?q=1", pick("""
            {"url":"https://i.scdn.co/thumb","width":64,"height":64},
            {"url":"https://i.scdn.co/wide","width":2048,"height":90},
            {"url":"https://i.scdn.co/large?q=1","width":640,"height":640},
            {"url":"https://i.scdn.co/same","width":640,"height":640}
        """))
    }

    @Test fun ignoresMalformedEntriesAndFallsBackInOrder() {
        assertNull(pick("""null,{},42,{"url":" "},{"url":123}"""))
        assertEquals("https://i.scdn.co/original", pick("""
            null, {"url":"https://i.scdn.co/original","height":null},
            {"url":"https://i.scdn.co/other","width":"?","height":800}
        """))
    }
}
