package com.lladlam.melox.core.provider.qqmusic

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class MusicBenefits(
    val tier: MusicMembership = MusicMembership.UNKNOWN,
    val green: Boolean = false,
    val expires: LocalDate? = null,
    val signals: String = "",
    val expiryClock: LocalTime? = null
)

private val serviceZone = ZoneId.of("Asia/Shanghai")
internal fun musicToday(): LocalDate = LocalDate.now(serviceZone)
private val containers = setOf("musicvip", "musicvipinfo", "greenlevelinfo", "greenvip", "greendiamond",
    "greendiamondinfo", "supervip", "supervipinfo", "vipinfo", "memberinfo", "membership", "vip")
private val lists = setOf("viplist", "badgelist", "memberlist", "medallist", "vipinfolist")
private val flags = setOf("ismusicvip", "isvip", "isgreenvip", "isgreendiamond", "issupervip")
private val detect = containers + lists + flags + setOf("isactive", "isvalid", "isopen", "isexpired", "isexpire",
    "vipname", "viptype", "vipicon", "viplevel", "vipstatus", "vipflag", "vipendtime", "vipexpiretime",
    "expiresat", "expiretime", "expiredate", "endtime", "enddate", "status", "type", "name", "icon", "active")

private fun String.norm() = lowercase().replace("_", "")
internal data class MusicExpiry(val day: LocalDate, val clock: LocalTime? = null)

// QQ may return a wall-clock string, not the timestamp exported by API wrappers.
// Never synthesize a midnight time when the service only supplied a calendar day.
internal fun musicExpiry(raw: String): MusicExpiry? {
    val value = raw.trim()
    if (value.isBlank() || value.length > 35) return null
    return try {
        fun LocalDateTime.expiry() = MusicExpiry(toLocalDate(), toLocalTime())
        when {
            value.matches(Regex("[0-9]{8}")) -> MusicExpiry(LocalDate.parse(value, DateTimeFormatter.BASIC_ISO_DATE))
            value.matches(Regex("[0-9]{10}")) ->
                Instant.ofEpochSecond(value.toLong()).atZone(serviceZone).toLocalDateTime().expiry()
            value.matches(Regex("[0-9]{13}")) ->
                Instant.ofEpochMilli(value.toLong()).atZone(serviceZone).toLocalDateTime().expiry()
            value.length == 10 -> MusicExpiry(LocalDate.parse(value))
            else -> {
                val iso = value.replace(' ', 'T')
                if (iso.endsWith("Z") || iso.indexOf('+', 10) >= 0 || iso.indexOf('-', 10) >= 0)
                    java.time.OffsetDateTime.parse(iso).atZoneSameInstant(serviceZone).toLocalDateTime().expiry()
                else LocalDateTime.parse(iso).expiry()
            }
        }.takeIf { it.day.year in 2000..2100 }
    } catch (_: java.time.DateTimeException) { null }
}

// Diagnostic tokens are a closed vocabulary of field names and shapes. No arbitrary keys,
// field contents, IDs, URLs, numeric codes or response strings reach the UI or logs.
internal fun benefitsOf(data: JSONObject, creator: JSONObject?, today: LocalDate = musicToday()): MusicBenefits {
    val evidence = linkedSetOf<String>()
    val candidates = mutableListOf<MusicBenefits>()
    var explicitNo = false
    fun inspect(obj: JSONObject, scope: String, group: String = "", depth: Int = 0) {
        val keys = obj.keys().asSequence().associateBy { it.norm() }
        fun text(vararg fields: String): String {
            for (field in fields) {
                val key = keys[field] ?: continue
                if (!obj.isNull(key)) return obj.optString(key).trim()
            }
            return ""
        }
        fun flag(vararg fields: String): Boolean? = when (text(*fields).lowercase()) {
            "true", "1" -> true
            "false", "0" -> false
            else -> null
        }
        for ((field, key) in keys) {
            if (field !in detect) {
                if ("vip" in field || "diamond" in field || "member" in field) evidence += "$scope.other"
                continue
            }
            if (depth == 0 && field !in containers && field !in flags && field !in lists && !field.startsWith("vip")) continue
            val part = obj.opt(key)
            val type = when (part) {
                is JSONObject -> "obj"
                is JSONArray -> if (part.length() == 0) "empty" else "list"
                is Number -> "num"
                is Boolean -> "bool"
                is String -> "str"
                else -> "null"
            }
            evidence += "$scope.$field:$type"
            if (depth >= 2) continue
            if (field in containers && part is JSONObject) inspect(part, field, field, depth + 1)
            if (field in lists && part is JSONArray) {
                for (i in 0 until minOf(64, part.length())) {
                    part.optJSONObject(i)?.let { inspect(it, field, field, depth + 1) }
                }
            }
        }
        val title = if (depth == 0) text("vipname") else text("vipname", "name")
        val green = title in setOf("绿钻", "绿钻豪华版", "豪华绿钻", "绿钻会员", "QQ音乐绿钻", "Green Diamond") ||
            group in setOf("greenvip", "greendiamond", "greendiamondinfo")
        val sup = title in setOf("超级会员", "QQ音乐超级会员", "Super VIP") || group in setOf("supervip", "supervipinfo")
        val music = green || sup || title in setOf("QQ音乐会员", "QQ Music VIP") || group in setOf("musicvip", "musicvipinfo")
        // An unrecognised badge (including a numeric badge ID) can be unrelated to music.
        if (group in lists && !music) return
        val generic = flag("ismusicvip", "isvip")
        val specific = flag("isgreenvip", "isgreendiamond")
        val superFlag = flag("issupervip")
        val enabled = if (depth > 0) flag("isactive", "active", "isvalid", "isopen") else null
        if (depth == 0 && generic == false) explicitNo = true
        if (depth > 0 && (enabled == false || flag("isexpired", "isexpire") == true)) return
        val active = generic == true || specific == true || superFlag == true ||
            (music && enabled == true && generic != false)
        if (!active) return
        val end = if (depth == 0) text("vipexpiretime", "vipendtime") else
            text("vipexpiretime", "vipendtime", "expiresat", "expiretime", "expiredate", "endtime", "enddate")
        val expiry = musicExpiry(end)
        val date = expiry?.day
        if (date != null && date < today) return
        val tier = if (superFlag == true || (sup && superFlag != false)) MusicMembership.SUPER_VIP else MusicMembership.VIP
        candidates += MusicBenefits(tier, tier == MusicMembership.VIP && (specific == true || green && specific != false), date, expiryClock = expiry?.clock)
    }
    inspect(data, "data")
    if (creator != null) inspect(creator, "profile")
    val best = candidates.maxWithOrNull(compareBy<MusicBenefits>({ it.tier.ordinal }, { it.green }, { it.expires != null }))
        ?: MusicBenefits(if (explicitNo) MusicMembership.STANDARD else MusicMembership.UNKNOWN)
    return best.copy(signals = evidence.joinToString(" ").take(480))
}
