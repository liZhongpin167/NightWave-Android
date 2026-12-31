package io.github.lizhongpin167.nightwave.lyrics.ai

import io.github.lizhongpin167.nightwave.data.LyricLine
import io.github.lizhongpin167.nightwave.lyrics.LyricResult.Found
import io.github.lizhongpin167.nightwave.lyrics.isLyricBody
import io.github.lizhongpin167.nightwave.lyrics.isLyricCredit
import java.nio.ByteBuffer
import java.security.MessageDigest
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class AiSettings(
    val enabled: Boolean = false,
    val endpoint: String = "https://api.deepseek.com",
    val model: String = "deepseek-flash",
    val language: String = "zh-Hans",
    val hasKey: Boolean = false,
    // Make an edit, including a Key-only edit, a distinct StateFlow snapshot.
    internal val generation: Long = 0,
    val profileId: String = "primary",
    val name: String = "",
    // Set only after a user confirms the change from this exact saved address.
    // This belongs to the editor draft, never to stored settings or a cache key.
    internal val reuseFrom: String? = null
)

internal enum class AiError {
    CONFIG, KEY, DISABLED, EMPTY, LIMIT, ACCOUNT, AUTH, QUOTA, RATE, NETWORK, RESPONSE, STORAGE, STALE, BUSY,
    TRUNCATED, ROW_MISMATCH
}

// Do not attach a response, endpoint, provider exception or request header to the public failure.
internal class AiException(val reason: AiError) : Exception(reason.name)
internal fun fail(reason: AiError): Nothing = throw AiException(reason)

private val endpointPattern = Regex("""https://[A-Za-z0-9.:\[\]-]+(?:/[A-Za-z0-9._~-]+)*/?""", RegexOption.IGNORE_CASE)
private val modelPattern = Regex("""[A-Za-z0-9][A-Za-z0-9_+./:-]{0,159}""")
private val profileIdPattern = Regex("""[A-Za-z0-9_-]{1,64}""")
internal fun validModelId(value: String) = modelPattern.matches(value)
private val languagePattern = Regex("""[A-Za-z]{2,3}(?:-[A-Za-z0-9]{2,8}){0,3}""")

internal fun AiSettings.chatUrl(): HttpUrl {
    if (!profileIdPattern.matches(profileId) || name.trim().length > 40 || name.unsafeLine()) fail(AiError.CONFIG)
    val raw = endpoint.trim()
    if (raw.length > 512 || !endpointPattern.matches(raw) || raw.split('/').any { it == "." || it == ".." } ||
        !validModelId(model) || !languagePattern.matches(language)) fail(AiError.CONFIG)
    val url = raw.removeSuffix("/").toHttpUrlOrNull() ?: fail(AiError.CONFIG)
    if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
        url.query != null || url.fragment != null) fail(AiError.CONFIG)
    return if (url.encodedPath.endsWith("/chat/completions")) url
        else url.newBuilder().addPathSegments("chat/completions").build()
}

internal fun fingerprint(vararg parts: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val size = ByteBuffer.allocate(4)
    for (part in parts) {
        val bytes = part.toByteArray()
        size.putInt(0, bytes.size)
        digest.update(size.array())
        digest.update(bytes)
    }
    return digest.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
}

internal data class AiRow(val id: Int, val text: String)
internal data class AiAnswer(val id: Int, val translation: String)

// A file location, address, credential-looking line or lyric credit is never a translation prompt.
private val privateText = Regex(
    """(?i)://|www\.|\\|(?:^|\s)(?:[a-z]:/|[~.]?/[\w.]|\.\./|[\w.+-]+@[\w.-]+)""" +
        """|\b(?:cookie|authorization|access_token|api[_-]?key|password|account|sessionid)\s*[:=]|\bbearer\s+"""
)
private const val MAX_LINE = 1_500
private const val MAX_ROWS = 2_000

// Keep normal Unicode (including paired emoji and joiners), but not invisible direction
// overrides, invalid UTF-16, or a hidden second line. These can also defeat the consent preview.
private fun String.unsafeLine(): Boolean = indices.any { i ->
    val c = this[i]
    when {
        c.isHighSurrogate() -> getOrNull(i + 1)?.isLowSurrogate() != true
        c.isLowSurrogate() -> getOrNull(i - 1)?.isHighSurrogate() != true
        else -> c.isISOControl() || c in '\u2028'..'\u202E' || c in '\u2066'..'\u2069' || c == '\uFFFD'
    }
}

private val responseMarkup = Regex("""(?i)\x60{3}|</?[a-z][a-z0-9]*(?:\s+[^>]*)?/?>|^\[\d{1,7}:\d\d(?:[.:]\d{1,3})?]""")

private fun Found.sourceLines(): List<LyricLine> {
    if (lines.size > MAX_ROWS || plain.length > 100_000) fail(AiError.LIMIT)
    if (lines.isNotEmpty()) return lines
    return plain.lineSequence().take(MAX_ROWS + 1).map { LyricLine(0, it) }.toList()
}

internal fun Found.missingRows(): List<AiRow> {
    val source = sourceLines()
    if (source.size > MAX_ROWS) fail(AiError.LIMIT)
    val rows = source.mapIndexedNotNull { i, line ->
        val text = line.text.trim()
        val translation = line.translation.trim()
        if ((translation.isNotEmpty() && translation != "//") || text.isEmpty() || text == "//") return@mapIndexedNotNull null
        if (text.length > MAX_LINE) fail(AiError.LIMIT)
        if (text.unsafeLine() || privateText.containsMatchIn(text) || !text.isLyricBody()) return@mapIndexedNotNull null
        AiRow(i, text)
    }
    if (rows.isEmpty()) fail(AiError.EMPTY)
    if (rows.sumOf { it.text.length } > 80_000) fail(AiError.LIMIT)
    return rows
}

// Never send this key. Neither screen generation nor API Key belongs in the durable fingerprint.
internal fun Found.layerId(recording: String, settings: AiSettings): String {
    if (recording.isBlank()) fail(AiError.ACCOUNT)
    val parts = mutableListOf("translation-v1", recording, settings.chatUrl().toString(),
        settings.model, settings.language, if (lines.isEmpty()) "plain" else "timed")
    // Keep the old primary key byte-for-byte; other profiles may share a URL and model.
    if (settings.profileId != "primary") parts.add("profile:" + settings.profileId)
    for (line in sourceLines()) {
        parts.add(line.time.toString())
        parts.add(line.text)
        parts.add(line.translation)
    }
    return fingerprint(*parts.toTypedArray())
}

// Share an answer only for identical, trimmed source text within this one approved song.
// Preserve the first original ID; wire IDs are scoped to a single batch.
internal fun List<AiRow>.requestRows(): List<AiRow> = distinctBy { it.text }

internal fun List<AiRow>.batches(): List<List<AiRow>> {
    val result = mutableListOf<List<AiRow>>()
    var batch = mutableListOf<AiRow>()
    var units = 0
    for (row in this) {
        if (batch.size >= 32 || units + row.text.length > 2_400) {
            result.add(batch)
            batch = mutableListOf()
            units = 0
        }
        batch.add(row)
        units += row.text.length
    }
    if (batch.isNotEmpty()) result.add(batch)
    return result
}

internal fun List<AiRow>.validate(reply: List<AiAnswer>): Map<Int, String> {
    if (reply.size != size) fail(AiError.RESPONSE)
    val expected = map { it.id }.toSet()
    val output = mutableMapOf<Int, String>()
    for ((id, value) in reply) {
        val text = value.trim()
        if (id !in expected || id in output || text.isEmpty() || value.length > MAX_LINE ||
            value.unsafeLine() || privateText.containsMatchIn(text) || responseMarkup.containsMatchIn(text) ||
            !text.isLyricBody()) fail(AiError.RESPONSE)
        output[id] = text
    }
    return output
}

// Old cache entries can contain answers to English credits. Drop only those
// exact source IDs, never renumber a verse or relax validation of a live reply.
internal fun Found.overlayCached(reply: List<AiAnswer>): Found {
    val source = sourceLines()
    val seen = mutableSetOf<Int>()
    return overlay(reply.filterNot { answer ->
        if (!seen.add(answer.id)) fail(AiError.RESPONSE)
        val line = source.getOrNull(answer.id) ?: fail(AiError.RESPONSE)
        line.text.isLyricCredit()
    })
}

internal fun Found.overlay(reply: List<AiAnswer>): Found {
    val output = missingRows().validate(reply)
    if (lines.isNotEmpty()) return copy(lines = lines.mapIndexed { i, line ->
        output[i]?.let { line.copy(translation = it) } ?: line
    })
    // Do not synthesize a timeline for untimed paragraphs.
    return copy(plain = plain.lineSequence().mapIndexed { i, text ->
        output[i]?.let { text + "\n" + it } ?: text
    }.joinToString("\n"))
}
