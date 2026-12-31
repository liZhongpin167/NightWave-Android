package io.github.lizhongpin167.nightwave.lyrics

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.UnsupportedCharsetException

internal const val IMPORT_BYTE_LIMIT = 128 * 1024

internal enum class ImportProblem { FORMAT, SIZE, EMPTY, ACCOUNT, READ, SAVE }
internal class LyricImportError(val problem: ImportProblem) : Exception(problem.name)

private val lyricMimes = setOf(
    "text/plain", "text/lrc", "text/x-lrc", "application/lrc", "application/x-lrc", "audio/lrc", "audio/x-lrc"
)

internal fun acceptsLyricDocument(name: String?, mime: String?, uriLeaf: String? = null): Boolean {
    // An explicit extension wins over misleading MIME labels and URI document IDs.
    fun supported(value: String) = value.endsWith(".lrc", ignoreCase = true) || value.endsWith(".txt", ignoreCase = true)
    val display = name.orEmpty().trim()
    if ('.' in display) return supported(display)
    if (supported(uriLeaf.orEmpty().trim())) return true
    return mime?.substringBefore(';')?.trim()?.lowercase() in lyricMimes
}

internal class LyricDocument(val bytes: ByteArray, val found: LyricResult.Found)

internal fun readLyricDocument(input: InputStream): LyricResult.Found = validatedDocument(input).found

internal fun validatedDocument(input: InputStream): LyricDocument {
    // Do not rely on provider-reported length. One extra byte distinguishes an
    // exactly full file from a truncated one, including for pipe-backed streams.
    val bytes = ByteArray(IMPORT_BYTE_LIMIT + 1)
    var used = 0
    while (used < bytes.size) {
        val count = input.read(bytes, used, bytes.size - used)
        if (count < 0) break
        if (count == 0) throw LyricImportError(ImportProblem.READ)
        used += count
    }
    if (used > IMPORT_BYTE_LIMIT) throw LyricImportError(ImportProblem.SIZE)
    val document = bytes.copyOf(used)
    val text = decodeLyricText(document)
    if (text.length > 100_000 || text.count { it == '\n' } >= 2_000 ||
        text.lineSequence().any { it.length > 1_500 }) throw LyricImportError(ImportProblem.SIZE)
    val found = lyricContent(text) as? LyricResult.Found ?: throw LyricImportError(ImportProblem.EMPTY)
    // Repeated timestamps can expand a short source into many more UI/AI rows.
    if (found.lines.size > 2_000 || found.lines.sumOf { it.text.length } > 100_000)
        throw LyricImportError(ImportProblem.SIZE)
    return LyricDocument(document, found)
}

// Only infer an encoding without a BOM for recognizable timed lyrics. A generic
// binary or broken UTF-8 document must not silently turn into untimed AI input.
private val cuePrefix = Regex("""(?m)^[ \t]*\[(?:\d{1,7}:[0-5]\d(?:[.:]\d{1,3})?|\d{1,12},\d{1,12})]""")

internal fun decodeLyricText(bytes: ByteArray): String {
    fun invalid(): Nothing = throw LyricImportError(ImportProblem.FORMAT)
    fun starts(a: Int, b: Int) = bytes.size >= 2 && bytes[0] == a.toByte() && bytes[1] == b.toByte()
    val utf8Bom = starts(0xef, 0xbb) && bytes.getOrNull(2) == 0xbf.toByte()
    val encoding = when {
        starts(0xff, 0xfe) || starts(0xfe, 0xff) -> Charsets.UTF_16
        starts('['.code, 0) -> Charsets.UTF_16LE
        starts(0, '['.code) -> Charsets.UTF_16BE
        else -> Charsets.UTF_8
    }
    var inferred = encoding == Charsets.UTF_16LE || encoding == Charsets.UTF_16BE
    fun decode(charset: Charset) = charset.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    val decoded = try {
        decode(encoding)
    } catch (_: CharacterCodingException) {
        if (utf8Bom || encoding != Charsets.UTF_8) invalid()
        inferred = true
        // GB18030 also reads legacy GBK and GB2312 LRC files.
        try {
            decode(Charset.forName("GB18030"))
        } catch (_: UnsupportedCharsetException) { invalid() }
          catch (_: CharacterCodingException) { invalid() }
    }
    val text = decoded.removePrefix("\uFEFF").replace("\r\n", "\n")
        .replace('\r', '\n').replace('\t', ' ').trimEnd('\n')
    if (inferred && !cuePrefix.containsMatchIn(text)) invalid()
    if (text.any { (it.isISOControl() && it != '\n') || it in '\u2028'..'\u202e' ||
        it in '\u2066'..'\u2069' || it == '\uFFFD' }) invalid()
    return text
}

/** One in-memory recording per process. Only the opaque, account-bound recording
 * fingerprint is kept, never the URI, file path, account id or file permission. */
internal class LyricImportSession {
    private var current: Pair<String, LyricResult.Found>? = null

    fun set(recording: String, lyrics: LyricResult.Found) {
        require(recording.isNotBlank())
        current = recording to lyrics
    }

    fun read(recording: String): LyricResult.Found? = current?.takeIf { it.first == recording }?.second

    fun remove(recording: String) {
        if (current?.first == recording) current = null
    }

    val hasEntry get() = current != null
}
