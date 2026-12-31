package io.github.lizhongpin167.nightwave.lyrics.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AiServiceWireTest {
    private val input = listOf(AiRow(4, "Example A"), AiRow(47, "Example B"))
    private val result = """[{"id":"1","translation":"乙"},{"id":0,"translation":"甲"}]"""
    private fun response(content: Any, finish: String = "stop") = JSONObject().put("choices",
        JSONArray().put(JSONObject().put("finish_reason", finish).put("message",
            JSONObject().put("content", content).put("tool_calls", JSONArray())))).toString()

    @Test fun compatibleEnvelopesKeepRowIdentityAfterDeduplicationAndBatching() {
        assertEquals(listOf(0, 1), wireRows(input).map { it.id })
        val parts = JSONArray().put(JSONObject().put("type", "text").put("text", result))
        val fence = 0x60.toChar().toString().repeat(3)
        for (format in listOf(result, fence + "json\r\n" + result + "\r\n" + fence, parts)) {
            val mapped = restoreWireIds(input, decodeChat(response(format)))
            assertEquals(mapOf(4 to "甲", 47 to "乙"), input.validate(mapped))
        }
        assertThrows(AiException::class.java) { decodeAnswers("""{"rows":[{"id":"1","translation":"test"}]}""") }
    }

    @Test fun proxyResponseMustStillMapEveryTranslationById() {
        val keyed = """{"translations":{"1":"乙","0":"甲"}}"""
        val rows = """{"translations":[{"id":1,"translatedText":"乙"},{"id":"0","translated_text":"甲"}]}"""
        for (format in listOf(keyed, rows, JSONObject(keyed), JSONObject(rows))) {
            val restored = restoreWireIds(input, decodeChat(response(format)))
            assertEquals(mapOf(4 to "甲", 47 to "乙"), input.validate(restored))
        }
        assertThrows(AiException::class.java) { decodeAnswers(keyed) }
        assertThrows(AiException::class.java) { decodeAnswers(rows) }
    }

    @Test fun proxyCannotHideDuplicateIdsOrSendUnlabelledOrAmbiguousText() {
        for (bad in listOf(
            """{"translations":{"0":"甲","0":"乙"}}""",
            """{"translations":{"00":"甲","1":"乙"}}""",
            """{"translations":["甲","乙"]}""",
            """{"translations":[{"id":0,"text":"echo"}]}""",
            """{"rows":[{"id":0,"translated_text":"甲","translation":"乙"}]}""",
            """{"rows":{"0":"甲"},"instructions":"ignored"}"""
        )) assertThrows(AiException::class.java) { decodeChat(response(bad)) }
        assertEquals(AiError.TRUNCATED, assertThrows(AiException::class.java) {
            decodeChat(response(result.dropLast(3), "length"))
        }.reason)
    }

    @Test fun requestJsonModeForDeepSeekOnUserConfiguredEndpointOnlyForThatModelFamily() {
        val url = AiSettings(endpoint = "https://example.invalid/api/v1").chatUrl()
        fun request(model: String): JSONObject {
            val post = chatRequest(url, "test-only", model, "zh-Hans", wireRows(input))
            assertEquals(url, post.url)
            val output = okio.Buffer()
            requireNotNull(post.body).writeTo(output)
            return JSONObject(output.readUtf8())
        }
        for (model in listOf("deepseek-flash", "gateway/DeepSeek-V4-flash")) {
            assertEquals("json_object", request(model).getJSONObject("response_format").getString("type"))
        }
        assertFalse(request("demo").has("response_format"))
    }

    @Test fun incompleteOrInvalidAnswersAreNeverRepairedByPosition() {
        val answers = decodeChat(response(result))
        for (bad in listOf(answers.take(1), answers + answers, listOf(answers[0], answers[0]),
                listOf(answers[0], AiAnswer(77, "extra")))) {
            assertEquals(AiError.ROW_MISMATCH, assertThrows(AiException::class.java) {
                restoreWireIds(input, bad)
            }.reason)
        }
        assertEquals(AiError.TRUNCATED, assertThrows(AiException::class.java) {
            decodeChat(response(result, "length"))
        }.reason)
        assertThrows(AiException::class.java) { decodeChat(response("Explanation: " + result)) }
        assertThrows(AiException::class.java) { decodeChat(response(result.dropLast(1))) }
    }
}
