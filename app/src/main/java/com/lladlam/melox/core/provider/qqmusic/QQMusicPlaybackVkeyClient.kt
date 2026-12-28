// MiMo Music 1.3.1 / MeloX-Android, GPL-3.0. NightWave 2026-12-25: see THIRD_PARTY_NOTICES.md.
package com.lladlam.melox.core.provider.qqmusic

import com.lladlam.melox.core.music.model.AudioQualityTier
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.model.MusicTrack
import com.lladlam.melox.core.music.model.PlaybackResolution
import com.lladlam.melox.core.music.model.ProviderTrackMetadata
import java.io.IOException
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * QQ Music playback resolver following the current music.vkey.GetVkey/UrlGetVkey
 * request shape. The candidate list is ordered from the requested tier down to a
 * safe fallback and the returned PlaybackResolution reports the tier that really
 * produced a purl instead of pretending the requested tier succeeded.
 */
class QQMusicPlaybackVkeyClient(
    private val sessionProvider: () -> QQMusicSession,
    private val httpClient: OkHttpClient = com.lladlam.melox.core.network.MeloXHttpClient.shared,
) {
    suspend fun resolve(
        track: MusicTrack,
        requestedQuality: AudioQualityTier,
    ): PlaybackResolution = withContext(Dispatchers.IO) {
        require(track.id.source == MusicSource.QQMusic)
        val metadata = (track.providerMetadata as? ProviderTrackMetadata.QQMusic)
            ?: ProviderTrackMetadata.QQMusic(songMid = track.id.value)
        val songMid = metadata.songMid.takeIf(String::isNotBlank) ?: track.id.value
        val session = sessionProvider()
        val candidates = requestedQuality.qqPlaybackCandidates()
        // 同一品质同时尝试多种 QQ 文件命名（songMid×2 / songMid+mediaMid / mediaMid / songMid），
        // 合并为批量请求，既兼容服务端命名差异，也把网络往返控制在 1–2 次。
        val media = metadata.mediaMid?.takeIf(String::isNotBlank)
        val entries = mutableListOf<Pair<QQPlaybackCandidate, String>>()
        for (candidate in candidates) {
            val names = linkedSetOf(candidate.fileName(songMid, media))
            if (media != null) {
                names += "${candidate.prefix}$songMid$media${candidate.extension}"
                names += "${candidate.prefix}$media${candidate.extension}"
            }
            names += "${candidate.prefix}$songMid${candidate.extension}"
            names.forEach { fileName -> entries += candidate to fileName }
        }

        var lastReason: String? = null
        val businessCodes = linkedSetOf<Int>()
        for (batch in entries.chunked(16)) {
            val result = runCatching {
                requestUrl(
                    songMid = songMid,
                    filenames = batch.map { it.second },
                    session = session,
                )
            }
            val payload = result.getOrNull()
            if (payload != null) {
                val candidate = matchedQqCandidate(batch, payload.chosenFileName,
                    payload.url.toHttpUrlOrNull()?.pathSegments?.lastOrNull())
                return@withContext PlaybackResolution.Playable(
                    url = payload.url,
                    requestedQuality = requestedQuality,
                    actualQuality = candidate?.actualTier,
                    bitrate = candidate?.bitrate,
                    format = candidate?.extension?.removePrefix("."),
                )
            }
            when (val failure = result.exceptionOrNull()) {
                is QQVkeyBusinessException -> {
                    businessCodes += failure.businessCode
                    lastReason = failure.message
                }
                null -> Unit
                else -> lastReason = failure.message ?: lastReason
            }
        }

        if (!session.isLoggedIn) {
            PlaybackResolution.LoginRequired
        } else {
            PlaybackResolution.Unavailable(
                reason = businessCodes.qqVkeyFinalReason()
                    ?: lastReason
                    ?: "QQ音乐没有返回可播放的 ${requestedQuality.qqDisplayName()} 音源",
            )
        }
    }

    private data class QQVkeyPayload(
        val url: String,
        val chosenFileName: String,
    )

    private fun requestUrl(
        songMid: String,
        filenames: List<String>,
        session: QQMusicSession,
    ): QQVkeyPayload? {
        val guid = freshGuid()
        val param = JSONObject()
            .put("filename", JSONArray(filenames))
            .put("guid", guid)
            .put("songmid", JSONArray(List(filenames.size) { songMid }))
            .put("songtype", JSONArray(List(filenames.size) { 0 }))

        val comm = JSONObject()
            .put("cv", 13020508)
            .put("v", 13020508)
            .put("QIMEI36", randomQimei36())
            .put("ct", "19")
            .put("tmeAppID", "qqmusic")
            .put("format", "json")
            .put("inCharset", "utf-8")
            .put("outCharset", "utf-8")
        if (session.isLoggedIn) {
            comm.put("qq", session.uin)
            comm.put("authst", session.musicKey)
            comm.put("tmeLoginType", if (session.musicKey.startsWith("W_X")) "1" else "2")
        }
        val payload = JSONObject()
            .put("comm", comm)
            .put(
                "req_0",
                JSONObject()
                    .put("module", "music.vkey.GetVkey")
                    .put("method", "UrlGetVkey")
                    .put("param", param),
            )

        val request = Request.Builder()
            .url("https://u.y.qq.com/cgi-bin/musicu.fcg")
            .header("User-Agent", "QQMusic 14090008(android 15)")
            .header("Accept", "application/json, text/plain, */*")
            .header("Referer", "https://y.qq.com/")
            .apply { if (session.cookie.isNotBlank()) header("Cookie", session.cookie) }
            .post(payload.toString().toRequestBody(JsonMediaType))
            .build()

        httpClient.newCall(request).execute().use { response ->
            val body = requireNotNull(response.body).string()
            if (!response.isSuccessful) throw IOException("QQ音乐音源请求失败：HTTP ${response.code}")
            if (body.isBlank()) throw IOException("QQ音乐音源返回空响应")
            val root = JSONObject(body)
            val req = root.optJSONObject("req_0") ?: throw IOException("QQ音乐音源响应缺少 req_0")
            val code = req.optInt("code", 0)
            if (code != 0) {
                throw IOException(
                    req.optString("message")
                        .ifBlank { req.optString("msg") }
                        .ifBlank { "QQ音乐音源错误码 $code" },
                )
            }
            val data = req.optJSONObject("data") ?: return null
            val retcode = data.optInt("retcode", 0)
            if (retcode != 0 && retcode != 104009) {
                throw QQVkeyBusinessException(retcode)
            }
            val infos = data.optJSONArray("midurlinfo") ?: return null
            val sip = data.optJSONArray("sip") ?: JSONArray()
            val domain = (0 until sip.length())
                .mapNotNull { index -> sip.optString(index).trim().takeIf(String::isNotBlank) }
                .firstOrNull { it.contains("isure", ignoreCase = true) }
                ?: (0 until sip.length())
                    .mapNotNull { index -> sip.optString(index).trim().takeIf(String::isNotBlank) }
                    .firstOrNull { !it.startsWith("http://ws", ignoreCase = true) }
                ?: "https://isure.stream.qqmusic.qq.com/"

            var lastBusinessCode = 0
            for (index in 0 until infos.length()) {
                val info = infos.optJSONObject(index) ?: continue
                val purl = info.optString("purl").trim().ifBlank { info.optString("wifiurl").trim() }
                val result = info.optInt("result", 0)
                if (purl.isBlank()) {
                    if (result != 0) lastBusinessCode = result
                    continue
                }
                val fileName = info.optString("filename").trim()
                val url = if (purl.startsWith("https://") || purl.startsWith("http://")) {
                    secureUrl(purl)
                } else {
                    secureUrl(domain + purl)
                }
                return QQVkeyPayload(url = url, chosenFileName = fileName)
            }
            if (retcode != 0) throw QQVkeyBusinessException(retcode)
            if (lastBusinessCode != 0) throw QQVkeyBusinessException(lastBusinessCode)
            return null
        }
    }

    private fun freshGuid(): String = buildString(32) {
        val chars = "0123456789abcdef"
        repeat(32) { append(chars[Random.nextInt(chars.length)]) }
    }

    private fun randomQimei36(): String = buildString(36) {
        val chars = "0123456789abcdef"
        repeat(36) { append(chars[Random.nextInt(chars.length)]) }
    }

    private fun secureUrl(value: String): String =
        if (value.startsWith("http://", ignoreCase = true)) {
            "https://${value.substringAfter("://")}"
        } else {
            value
        }

    private companion object {
        val JsonMediaType = "application/json; charset=utf-8".toMediaType()
    }
}

// Do not guess a rendition from the request order: responses can be sparse or reordered.
internal fun matchedQqCandidate(
    entries: List<Pair<QQPlaybackCandidate, String>>, reported: String, pathName: String?
): QQPlaybackCandidate? {
    val file = entries.firstOrNull { it.second == reported }?.first
    val path = entries.firstOrNull { it.second == pathName }?.first
    if (file != null && path != null && file != path) return null
    return file ?: path
}

internal class QQVkeyBusinessException(
    val businessCode: Int,
) : IOException(qqVkeyBusinessReason(businessCode))

internal fun qqVkeyBusinessReason(code: Int): String = when (code) {
    22 -> "该歌曲需要 QQ音乐会员或付费购买，当前账号无播放权限（22）"
    104003 -> "当前 QQ音乐账号没有该音源的播放权限（104003）"
    104004 -> "QQ音乐 VKey 获取失败（104004）"
    104009 -> "QQ音乐登录态已失效，请重新登录 QQ 音乐（104009）"
    104013 -> "QQ音乐当前播放设备受限（104013）"
    else -> "QQ音乐音源授权失败（$code）"
}

internal fun Set<Int>.qqVkeyFinalReason(): String? = when {
    22 in this -> qqVkeyBusinessReason(22)
    104009 in this -> qqVkeyBusinessReason(104009)
    104013 in this -> qqVkeyBusinessReason(104013)
    104003 in this -> qqVkeyBusinessReason(104003)
    104004 in this -> qqVkeyBusinessReason(104004)
    isNotEmpty() -> qqVkeyBusinessReason(first())
    else -> null
}

internal data class QQPlaybackCandidate(
    val prefix: String,
    val extension: String,
    val actualTier: AudioQualityTier,
    val bitrate: Int? = null,
) {
    /**
     * 官方 GetVkey 当前实测格式：`F000{songMid}{songMid}.flac`（歌曲 mid 重复两次）。
     * 调用方还会补充 songMid+mediaMid / mediaMid / songMid 等兼容变体批量尝试。
     */
    fun fileName(songMid: String, mediaMid: String?): String {
        return "$prefix$songMid$songMid$extension"
    }
}

internal fun AudioQualityTier.qqPlaybackCandidates(): List<QQPlaybackCandidate> = when (this) {
    AudioQualityTier.Standard -> listOf(
        QQPlaybackCandidate("M500", ".mp3", AudioQualityTier.Standard, 128_000),
    )
    AudioQualityTier.High -> listOf(
        QQPlaybackCandidate("M800", ".mp3", AudioQualityTier.High, 320_000),
        QQPlaybackCandidate("M500", ".mp3", AudioQualityTier.Standard, 128_000),
    )
    AudioQualityTier.Lossless -> listOf(
        QQPlaybackCandidate("F000", ".flac", AudioQualityTier.Lossless),
        QQPlaybackCandidate("M800", ".mp3", AudioQualityTier.High, 320_000),
        QQPlaybackCandidate("M500", ".mp3", AudioQualityTier.Standard, 128_000),
    )
    AudioQualityTier.HiResolution -> listOf(
        // Prefer the highest ordinary lossless representation available here and
        // report the actual tier honestly rather than labelling FLAC as Hi-Res.
        QQPlaybackCandidate("F000", ".flac", AudioQualityTier.Lossless),
        QQPlaybackCandidate("M800", ".mp3", AudioQualityTier.High, 320_000),
        QQPlaybackCandidate("M500", ".mp3", AudioQualityTier.Standard, 128_000),
    )
    AudioQualityTier.Immersive -> listOf(
        QQPlaybackCandidate("Q001", ".flac", AudioQualityTier.Immersive),
        QQPlaybackCandidate("Q000", ".flac", AudioQualityTier.Immersive),
        QQPlaybackCandidate("F000", ".flac", AudioQualityTier.Lossless),
        QQPlaybackCandidate("M800", ".mp3", AudioQualityTier.High, 320_000),
        QQPlaybackCandidate("M500", ".mp3", AudioQualityTier.Standard, 128_000),
    )
    AudioQualityTier.Master -> listOf(
        QQPlaybackCandidate("AI00", ".flac", AudioQualityTier.Master),
        QQPlaybackCandidate("F000", ".flac", AudioQualityTier.Lossless),
        QQPlaybackCandidate("M800", ".mp3", AudioQualityTier.High, 320_000),
        QQPlaybackCandidate("M500", ".mp3", AudioQualityTier.Standard, 128_000),
    )
}

private fun AudioQualityTier.qqDisplayName(): String = when (this) {
    AudioQualityTier.Standard -> "标准"
    AudioQualityTier.High -> "高品质"
    AudioQualityTier.Lossless -> "无损"
    AudioQualityTier.HiResolution -> "Hi-Res"
    AudioQualityTier.Immersive -> "沉浸/臻品"
    AudioQualityTier.Master -> "母带"
}
