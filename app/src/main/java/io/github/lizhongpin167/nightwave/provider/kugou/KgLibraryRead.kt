package io.github.lizhongpin167.nightwave.provider.kugou

import com.musicone.source.kugou.KgSourceFailure
import com.musicone.source.sdk.*
import io.github.lizhongpin167.nightwave.R
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class KgLibraryIssue(val label: Int, val pause: Boolean = true) {
    NETWORK(R.string.kg_issue_network),
    DNS(R.string.kg_issue_dns),
    TLS(R.string.kg_issue_tls),
    TIMEOUT(R.string.kg_issue_timeout),
    LIMIT(R.string.kg_issue_limit),
    VERIFY(R.string.kg_issue_verify),
    DENIED(R.string.kg_library_denied),
    SESSION(R.string.kg_library_session),
    DIRECTORY_30227(R.string.kg_issue_directory_30227, false),
    RESPONSE(R.string.kg_issue_response, false)
}

// Directory requests sometimes carry the HTTP status only in a fixed transport
// message. Never show, persist or log the message, and never infer expiry from it.
private val requestStatus = Regex("""酷狗云歌单请求失败（(?:HTTP )?([1-5]\d\d)）""")
private val limited = Regex("""请求过?于?频繁|操作过?于?频繁|访问过?于?频繁|too many requests|rate limit""", RegexOption.IGNORE_CASE)
private val verification = Regex("""需[要做]?验证|请.{0,8}验证|安全验证|人机验证|验证码|captcha""", RegexOption.IGNORE_CASE)

internal fun libraryIssue(error: Throwable): KgLibraryIssue {
    val causes = generateSequence(error) { it.cause }.take(8).toList()
    causes.filterIsInstance<CancellationException>().firstOrNull()?.let { throw it }
    for (cause in causes) {
        if (KgServiceStatus.verification(cause)) return KgLibraryIssue.VERIFY
        val code = when (cause) {
            is SourceOperationException -> cause.code
            is KgSourceFailure -> cause.fault.name
            else -> null
        }
        when (code) {
            "VERIFY", "VERIFICATION_REQUIRED" -> return KgLibraryIssue.VERIFY
            "LIMIT", "RATE_LIMITED" -> return KgLibraryIssue.LIMIT
            "AUTH", "AUTH_REQUIRED", "OWNER", com.musicone.source.kugou.Kg20Session.PENDING -> return KgLibraryIssue.SESSION
        }
        if (KgServiceStatus.platform(cause) || code == "PLAYBACK_RETRY_REQUIRED" || code == "DENIED" || code == "BLOCKED") {
            val hint = cause.message.orEmpty().take(192)
            val status = KgServiceStatus.code(cause)?.takeIf { it != 0 }
                ?: requestStatus.matchEntire(hint)?.groupValues?.get(1)?.toIntOrNull()
            when {
                status == 429 || limited.containsMatchIn(hint) -> return KgLibraryIssue.LIMIT
                verification.containsMatchIn(hint) -> return KgLibraryIssue.VERIFY
                status == 30227 -> return KgLibraryIssue.DIRECTORY_30227
                status == 401 -> return KgLibraryIssue.SESSION
                status == 403 || code != null -> return KgLibraryIssue.DENIED
                status == 408 || status == 504 -> return KgLibraryIssue.TIMEOUT
            }
        }
    }
    return when {
        causes.any { it is UnknownHostException } -> KgLibraryIssue.DNS
        causes.any { it is SocketTimeoutException } -> KgLibraryIssue.TIMEOUT
        causes.any { it is SSLException } -> KgLibraryIssue.TLS
        causes.any { it is IOException } -> KgLibraryIssue.NETWORK
        else -> KgLibraryIssue.RESPONSE
    }
}

internal enum class KgSessionCheck { CURRENT, EXPIRED, DETACHED, UNKNOWN }

internal fun checkKgSession(owner: String, state: SourceAccountState?): KgSessionCheck = when {
    state == null -> KgSessionCheck.UNKNOWN
    state.status == SourceSessionStatus.GUEST ||
        (state.account != null && state.account?.id != owner) -> KgSessionCheck.DETACHED
    state.status == SourceSessionStatus.EXPIRED -> KgSessionCheck.EXPIRED
    state.status == SourceSessionStatus.AUTHENTICATED && state.account?.id == owner -> KgSessionCheck.CURRENT
    else -> KgSessionCheck.UNKNOWN
}

internal suspend fun <T> readKg(block: suspend () -> T): Result<T> = try {
    Result.success(withContext(Dispatchers.IO) { block() })
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

internal fun List<SourceCollection>.belongsTo(owner: String) = all {
    it.identity.sourceId == "com.musicone.source.kugou" &&
        (it.identity.accountId == null || it.identity.accountId == owner)
}

internal typealias KgDirectorySnapshot = Map<SourceLibrarySection, Result<List<SourceCollection>>>

// One request for the directory. A section conversion failure is not a directory failure.
// Never publish a different account's data or clear an old section on a failed read.
internal suspend fun readKgShelves(
    owner: String,
    current: () -> Boolean,
    fetch: suspend () -> KgDirectorySnapshot,
    publish: suspend (SourceLibrarySection, List<SourceCollection>) -> Unit
): Map<SourceLibrarySection, KgLibraryIssue> {
    if (!current()) return emptyMap()
    val response = readKg(fetch)
    if (!current()) return emptyMap()
    val snapshot = response.getOrElse { error ->
        val issue = libraryIssue(error)
        return SourceLibrarySection.entries.associateWith { issue }
    }
    val errors = mutableMapOf<SourceLibrarySection, KgLibraryIssue>()
    for (part in SourceLibrarySection.entries) {
        if (!current()) break
        val result = snapshot[part]
        val rows = result?.getOrNull()
        when {
            rows == null -> errors[part] = result?.exceptionOrNull()?.let(::libraryIssue) ?: KgLibraryIssue.RESPONSE
            !rows.belongsTo(owner) -> errors[part] = KgLibraryIssue.SESSION
            else -> publish(part, rows)
        }
    }
    return errors
}
