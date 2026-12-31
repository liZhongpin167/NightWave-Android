package io.github.lizhongpin167.nightwave.ui

import android.content.res.Resources
import io.github.lizhongpin167.nightwave.R
import org.json.JSONObject

/** Offline compatibility for app-owned messages and old database status labels.
 * Leave routes, provider data, track names and credentials out of this class.
 */
internal class InterfaceEnglish(private val words: Map<String, String>) {
    private data class Template(
        val prefix: String, val pattern: Regex, val target: String, val translateLabel: Boolean
    )

    private val slot = Regex("%([123])")
    private val templates = words.filterKeys { "%1" in it }.entries
        // A named label ("歌单 · %1 首") must win over a user-name slot ("%1 · %2 首").
        .sortedWith(compareByDescending<Map.Entry<String, String>> { it.key.substringBefore('%').length }
            .thenByDescending { it.key.length })
        .map { (source, target) ->
            val parts = slot.split(source)
            val regex = buildString {
                append(Regex.escape(parts.first()))
                for (suffix in parts.drop(1)) {
                    val count = suffix.startsWith(" 首") || suffix.startsWith(" 张") || suffix.startsWith(" 个")
                    append(if (count) "([0-9]+)" else "(.+?)")
                    append(Regex.escape(suffix))
                }
            }.toRegex()
            Template(parts.first(), regex, target, source in labelTemplates)
        }
    fun render(key: String): String {
        words[key]?.let { return it }
        if (key.length > 1024 || key.none { it in '一'..'鿿' }) return key
        // Cached scan reports have a phase line followed by counters. Match the
        // counters individually: an optional missing-art count can follow failures.
        if ('\n' in key) return key.lines().joinToString("\n") { render(it) }
        if (" · " in key && (key.startsWith("已发现 ") || key.substringBefore(" · ") in statusPrefixes)) {
            return renderParts(key)
        }
        for ((prefix, pattern, result, translateLabel) in templates) {
            if (!key.startsWith(prefix)) continue
            val match = pattern.matchEntire(key) ?: continue
            // Inflect the template before inserting artist, playlist or server names.
            val text = countNoun.replace(result) { noun ->
                if (match.groupValues[noun.groupValues[1].toInt()] == "1") noun.value.dropLast(1)
                else noun.value
            }
            return slot.replace(text) { token ->
                val arg = match.groupValues[token.groupValues[1].toInt()]
                if (translateLabel) words[arg] ?: arg else arg
            }
        }
        return if (" · " in key) renderParts(key) else key
    }

    private fun renderParts(key: String) = key.split(" · ").joinToString(" · ") { render(it) }

    companion object {
        private val countNoun = Regex("""%([123]) (?:tracks|liked songs|songs|albums|playlists|likes|updates|update URLs)\b""")
        private val statusPrefixes = setOf("已连接", "当前音源", "正在索引", "读取完成", "播放队列")
        // Match the source format, not English wording that can change independently.
        private val labelTemplates = setOf("%1 首  ·  %2", "%1 首 · %2", "当前设备 · %1", "打开%1")
        @Volatile private var loaded: InterfaceEnglish? = null
        fun get(res: Resources): InterfaceEnglish = loaded ?: synchronized(this) {
            loaded ?: run {
                val obj = JSONObject(res.openRawResource(R.raw.interface_en).bufferedReader().use { it.readText() })
                InterfaceEnglish(obj.keys().asSequence().associateWith { obj.getString(it) }).also { loaded = it }
            }
        }
    }
}

internal fun androidLabel(context: android.content.Context, text: String): String {
    val res = context.resources
    val override = if (android.os.Build.VERSION.SDK_INT < 33)
        context.getSharedPreferences("ui_language", android.content.Context.MODE_PRIVATE)
            .getString("tag","").orEmpty() else ""
    val tags = override.ifEmpty { res.configuration.locales.toLanguageTags() }
    return if (preferredLanguage(tags.split(',')) == Language.EN) InterfaceEnglish.get(res).render(text) else text
}
