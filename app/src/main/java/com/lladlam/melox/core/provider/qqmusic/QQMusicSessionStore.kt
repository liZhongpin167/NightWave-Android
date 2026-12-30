// MiMo Music 1.3.1 / MeloX-Android, GPL-3.0. NightWave 2026-12-25: see THIRD_PARTY_NOTICES.md.
package com.lladlam.melox.core.provider.qqmusic

import org.json.JSONObject

data class QQMusicSession(
    val cookie: String,
    val uin: String,
    val musicKey: String,
) {
    val isLoggedIn: Boolean
        get() = uin.isNotBlank() && musicKey.isNotBlank()
}

// The same login that reads directory 201 must identify its edits and collection queries.
internal fun QQMusicSession.collectionComm(): JSONObject {
    val comm = JSONObject().put("ct", 19).put("cv", 0).put("format", "json")
        .put("chid", "10003505").put("tmeAppID", "qqmusic")
    if (!isLoggedIn) return comm
    val type = cookie.split(';').asReversed().firstNotNullOfOrNull {
        when (it.substringBefore('=').trim().lowercase()) {
            "logintype", "login_type" -> it.substringAfter('=', "").trim().toIntOrNull()?.takeIf { n -> n > 0 }
            else -> null
        }
    } ?: if (musicKey.startsWith("W_X")) 1 else 2
    return comm.put("qq", uin).put("authst", musicKey).put("tmeLoginType", type)
}

object QQMusicSessionStore {
    fun parse(cookie: String): QQMusicSession {
        val values = cookieValues(cookie)
        val rawUin = values["qqmusic_uin"]
            .orEmpty()
            .ifBlank {
                if (values["login_type"] == "2") values["wxuin"].orEmpty()
                else values["uin"].orEmpty()
            }
            .ifBlank { values["wxuin"].orEmpty() }
        val uin = rawUin.filter(Char::isDigit)
        val musicKey = values["qm_keyst"]
            .orEmpty()
            .ifBlank { values["qqmusic_key"].orEmpty() }
        return QQMusicSession(
            cookie = cookie.trim(),
            uin = uin,
            musicKey = musicKey,
        )
    }

    private fun cookieValues(cookie: String): Map<String, String> = cookie
        .split(';')
        .map(String::trim)
        .mapNotNull { entry ->
            val separator = entry.indexOf('=')
            if (separator <= 0) null
            else entry.substring(0, separator).trim() to entry.substring(separator + 1).trim()
        }
        .filter { (key, _) -> key.isNotBlank() }
        .toMap()
}
