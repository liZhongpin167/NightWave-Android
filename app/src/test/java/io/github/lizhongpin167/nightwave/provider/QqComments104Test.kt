package io.github.lizhongpin167.nightwave.provider

import io.github.lizhongpin167.nightwave.provider.qq.QqComments
import io.github.lizhongpin167.nightwave.provider.qq.QqDiscussion
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class QqComments104Test {
    @Test fun hotPagingUsesOpaqueCursorAndDeduplicatesBoundary() = runBlocking {
        val cursor = "18446744073709551620"
        var calls = 0
        val api = QqComments { module, method, param ->
            assertEquals("music.globalComment.CommentRead", module)
            assertEquals("GetHotCommentList", method)
            assertEquals(1, param.getInt("BizType"))
            assertEquals("210", param.getString("BizId"))
            assertEquals(1, param.getInt("HotType"))
            assertEquals(calls, param.getInt("PageNum"))
            if (calls++ == 0) {
                assertEquals("", param.getString("LastCommentSeqNo"))
                JSONObject("""{"CommentList":{"HasMore":1,"Comments":[
                    {"CmId":"a","Nick":"Listener","SeqNo":"$cursor","Content":"first"}]}}""")
            } else {
                assertEquals(cursor, param.getString("LastCommentSeqNo"))
                JSONObject("""{"CommentList":{"HasMore":0,"Comments":[
                    {"CmId":"a","SeqNo":"$cursor","Content":"first"},
                    {"CmId":"b","Content":"second","SeqNo":"1"}]}}""")
            }
        }
        val first = api.load(210, true, QqDiscussion())
        val second = api.load(210, true, first)
        assertEquals(listOf("a", "b"), second.comments.map { it.id })
        assertFalse(second.more)
        assertSame(second, api.load(210, true, second))
        assertEquals(2, calls)
    }

    @Test fun newestSkipsMissingTextAndStopsOnRepeatedResults() = runBlocking {
        val api = QqComments { _, method, param ->
            assertEquals("GetNewCommentList", method)
            assertFalse(param.has("HotType"))
            JSONObject("""{"CommentList":{"HasMore":true,"Comments":[null,{"CmId":"1","Content":null},
               {"CmId":"2","SeqNo":"3","Content":"now[em]e123[/em]","PubTime":1700000000}]}}""")
        }
        val page = api.load(2, false, QqDiscussion())
        assertEquals("now", page.comments.single().text)
        assertEquals(1700000000L, page.comments.single().seconds)
        assertTrue(page.more)
        val repeated = api.load(2, false, page)
        assertEquals(page.comments, repeated.comments)
        assertFalse(repeated.more)
    }

    @Test fun failuresDoNotBecomeEmptyPages() {
        for (body in listOf("{}", """{"SubCode":5,"CommentList":{}}""")) {
            val api = QqComments { _, _, _ -> JSONObject(body) }
            assertThrows(IOException::class.java) { runBlocking { api.load(1, false, QqDiscussion()) } }
        }
        val api = QqComments { _, _, _ -> error("Unexpected call") }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { api.load(0, true, QqDiscussion()) } }
    }
}
