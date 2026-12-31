package com.musicone.source.kugou

import org.json.JSONObject
import org.json.JSONArray
import android.util.Log

/** Collapse a burst of identical refusals without persisting any credentials or responses.
 * 30227 is not a confirmed login-expiry code. Never turn it into empty results. */
internal class DirectoryTransport(
    private val upstream: KugouCollectionTransport = KugouCloudCollectionTransport(),
    private val clock: () -> Long = android.os.SystemClock::elapsedRealtime,
    private val generation: () -> Long
) : KugouCollectionTransport {
    private var refusedOwner = ""
    private var refusedGeneration = -1L
    private var until = 0L
    override fun post(session: KugouSession, path: String, body: JSONObject, extra: Map<String, String>,
                      encrypted: Boolean, router: String?): JSONObject {
        if (path != "/v7/get_all_list") {
            val result = try {
                upstream.post(session, path, body, extra, encrypted, router)
            } catch (error: PlatformApiException) {
                Kg20Session.checkChange(path, error.apiCode ?: 0)
                throw error
            }
            Kg20Session.checkChange(path, kugouResponseErrorCode(result))
            return result
        }
        return synchronized(this) {
            val revision = generation()
            if (session.userId == refusedOwner && refusedGeneration == revision && clock() < until) {
                Kg19Directory.note("directory cooldown=30227")
                throw PlatformApiException("Directory temporarily unavailable", 30227)
            }
            val response = upstream.post(session, path, body, extra, encrypted, router)
            if (response.optInt("error_code", response.optInt("errcode",0)) == 30227) {
                refusedOwner = session.userId
                refusedGeneration = revision
                until = clock() + 30_000L
            }
            response
        }
    }
}

/** Private KG19 trial. Only classifications and bounded counters, never API text or account fields. */
object Kg19Directory {
    @Volatile var diagnostics = false
    // Never start a cloud playlist track download during the tablet directory check.
    internal fun checkRequest(url: String) {
        if (diagnostics && url.substringBefore('?').endsWith("/get_list_all_file")) {
            note("directory detail_blocked")
            throw IllegalStateException("Directory-only diagnostic")
        }
    }
    fun note(label: String) {
        if (diagnostics) Log.w("NWKG19", label)
    }
    private fun field(obj: JSONObject?, key: String) = when {
        obj == null || !obj.has(key) -> "missing"
        obj.isNull(key) -> "null"
        obj.opt(key) is JSONArray -> "array"
        obj.opt(key) is JSONObject -> "object"
        else -> "scalar"
    }
    private fun number(obj: JSONObject?, key: String) =
        obj?.opt(key)?.toString()?.toIntOrNull()?.takeIf { it in -9999999..9999999 }?.toString() ?: "-"
    private fun hint(root: JSONObject): String {
        val msg = listOf("error", "msg", "message", "errmsg", "error_msg", "err_msg")
            .joinToString(" ") { root.optString(it).take(128) }.trim().lowercase()
        return when {
            msg.isEmpty() -> "none"
            "频繁" in msg || "限流" in msg || "too many" in msg -> "limited"
            "验证" in msg || "captcha" in msg -> "verify"
            "登录" in msg || "token" in msg || "login" in msg -> "session"
            "风控" in msg || "风险" in msg -> "risk"
            "权限" in msg || "禁止" in msg || "拒绝" in msg -> "denied"
            "版本" in msg || "升级" in msg -> "version"
            "参数" in msg || "param" in msg -> "parameter"
            "签名" in msg || "sign" in msg -> "signature"
            "空" in msg || "不存在" in msg || "没有" in msg -> "empty"
            "成功" in msg || "success" in msg -> "ok"
            else -> "other"
        }
    }
    fun summary(http: Int, bytes: ByteArray): String {
        val prefix = "http=$http bytes=" + bytes.size
        if (bytes.size > 2_097_152) return "$prefix large"
        val root = try { JSONObject(bytes.toString(Charsets.UTF_8)) } catch (_: Exception) {
            return "$prefix non_json"
        }
        val data = root.optJSONObject("data")
        val info = data?.optJSONArray("info")
        val rows = (0 until (info?.length() ?: 0)).mapNotNull { info?.optJSONObject(it) }
        return "$prefix status=" + number(root, "status") + " error_code=" + number(root,"error_code") +
            " errcode=" + number(root,"errcode") + " code=" + number(root,"code") + " hint=" + hint(root) +
            " data=" + field(root,"data") + " info=" + field(data,"info") + " count=" + number(data,"count") +
            " total=" + number(data,"total") + " list=" + field(data,"list") +
            " rows=" + (info?.length() ?: -1) + " valid=" + rows.count { (it.optLong("listid") > 0L) } +
            " favorite=" + rows.count { it.optInt("is_def") == 2 }
    }
    internal fun observe(route: String, http: Int, bytes: ByteArray) {
        try {
            note("directory route=$route " + summary(http, bytes))
            if (route != "v7" || bytes.size > 2_097_152) return
            val rows = JSONObject(bytes.toString(Charsets.UTF_8)).optJSONObject("data")
                ?.optJSONArray("info") ?: return
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val flag = row.optInt("is_def", -1)
                val kind = when {
                    flag == 2 -> "heart"
                    flag == 1 -> "system"
                    else -> continue
                }
                val defaultLabel = row.optString("name").ifBlank { row.optString("specialname") } == "默认收藏"
                note("directory kind=$kind flag=$flag defaultLabel=$defaultLabel count=" + number(row, "count"))
            }
        } catch (_: Exception) { /* diagnostics only */ }
    }
}
