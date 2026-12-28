// Read-only comment format adapted from ShuiGongYU/Melodia QqCommentService.kt
// (f4959c756c71), GPL-3.0. No publishing, reactions or account changes.
package io.github.lizhongpin167.nightwave.provider.qq

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class QqComment(val id: String, val nickname: String, val text: String, val seconds: Long)

internal data class QqDiscussion(
    val comments: List<QqComment> = emptyList(),
    val nextPage: Int = 0,
    val cursor: String = "",
    val more: Boolean = true
)

private val emojiCode = Regex("""\[em]e\d+\[/em]""")

private fun JSONObject.field(key: String): String =
    when (val value = opt(key)) {
        is String, is Number -> value.toString().trim()
        else -> ""
    }

/** Cursors are opaque strings, including values outside the range of a signed Long. */
internal class QqComments(private val read: suspend (String, String, JSONObject) -> JSONObject) {
    suspend fun load(songId: Long, hot: Boolean, previous: QqDiscussion): QqDiscussion = withContext(Dispatchers.IO) {
        require(songId > 0)
        if (!previous.more) return@withContext previous
        val p = JSONObject().put("BizType", 1).put("BizId", songId.toString())
            .put("LastCommentSeqNo", previous.cursor).put("PageSize", 20)
            .put("PageNum", previous.nextPage).put("PicEnable", 1)
        if (hot) p.put("HotType", 1).put("WithAirborne", 0)
        else p.put("HashTagID", "").put("AudioEnable", 1).put("SelfSeeEnable", 1)

        val response = read("music.globalComment.CommentRead",
            if (hot) "GetHotCommentList" else "GetNewCommentList", p)
        if (response.optInt("SubCode", 0) != 0) throw IOException("Comments unavailable")
        val list = response.optJSONObject("CommentList") ?: throw IOException("Missing comment list")
        val rows = list.optJSONArray("Comments")
        val seen = previous.comments.mapTo(hashSetOf()) { it.id }
        val fresh = mutableListOf<QqComment>()
        var cursor = ""
        for (i in 0 until (rows?.length() ?: 0)) {
            val item = rows?.optJSONObject(i) ?: continue
            // Advance past omitted or deleted comments, too.
            cursor = item.field("SeqNo").takeUnless { it == "0" }.orEmpty()
            val id = item.field("CmId")
            val body = item.field("Content").replace(emojiCode, "").trim()
            if (id.isBlank() || body.isBlank() || !seen.add(id)) continue
            val timestamp = item.optLong("PubTime", 0L).takeIf { it in 1L..253402300799L } ?: 0L
            fresh += QqComment(id, item.field("Nick"), body, timestamp)
        }
        val next = list.optInt("HasMore") == 1 || list.optBoolean("HasMore")
        QqDiscussion(previous.comments + fresh, previous.nextPage + 1, cursor,
            next && fresh.isNotEmpty() && (cursor.isEmpty() || cursor != previous.cursor))
    }
}
