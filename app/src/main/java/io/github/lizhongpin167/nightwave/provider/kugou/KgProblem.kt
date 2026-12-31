package io.github.lizhongpin167.nightwave.provider.kugou

import androidx.media3.datasource.HttpDataSource
import com.musicone.source.kugou.KgSourceFailure
import com.musicone.source.sdk.SourceOperationException
import io.github.lizhongpin167.nightwave.R
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

internal enum class KgProblem(val label: Int) {
    AUTH(R.string.kg_issue_auth),
    OWNER(R.string.kg_issue_owner),
    VERIFY(R.string.kg_issue_verify),
    BLOCKED(R.string.kg_issue_blocked),
    MISSING(R.string.kg_issue_missing),
    NO_URL(R.string.kg_issue_no_url),
    QUALITY(R.string.kg_issue_quality),
    PROBE(R.string.kg_issue_probe),
    ADDRESS(R.string.kg_issue_address),
    URL(R.string.kg_issue_url),
    HOST(R.string.kg_issue_host),
    PORT(R.string.kg_issue_port),
    PLAIN(R.string.kg_issue_plain),
    LEGACY(R.string.kg_issue_legacy),
    LIMIT(R.string.kg_issue_limit),
    DENIED(R.string.kg_issue_denied),
    RESPONSE(R.string.kg_issue_response),
    NETWORK(R.string.kg_issue_network),
    TIMEOUT(R.string.kg_issue_timeout),
    TLS(R.string.kg_issue_tls),
    OPEN(R.string.kg_issue_open),
    READ(R.string.kg_issue_read),
    HTTP(R.string.kg_issue_http),
    MEDIA(R.string.kg_issue_media),
    FORMAT(R.string.kg_issue_format),
    PENDING(R.string.kg_issue_pending),
    QUEUE(R.string.kg_issue_queue),
    DNS(R.string.kg_issue_dns);

    fun tag(status: Int? = null) = "KG-" + name + (status?.takeIf { it in 100..599 }?.let { "-$it" } ?: "")
    companion object {
        fun parse(value: String): KgProblem? =
            if (!value.startsWith("KG-")) null else entries.firstOrNull { it.name == value.drop(3).substringBefore('-') }
    }
}

// These are the only details retained for a failed attempt. Never forward an exception
// message or cause to Media3: either may contain a signed URL or account data.
internal class KgLoadFailure(val tag: String) : IOException(tag)

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun kgIssue(error: Exception, stage: KgProblem): String {
    if (error is KgLoadFailure) return error.tag
    if (error is KgSourceFailure) return KgProblem.valueOf(error.fault.name).tag()
    if (error is SourceOperationException) return when (error.code) {
        "AUTH_REQUIRED" -> KgProblem.AUTH
        "TRACK_UNAVAILABLE" -> KgProblem.MISSING
        "PLAYBACK_RETRY_REQUIRED" -> KgProblem.BLOCKED
        else -> KgProblem.RESPONSE
    }.tag()
    val causes = generateSequence<Throwable>(error) { it.cause }.take(6).toList()
    val http = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
    if (http != null) return KgProblem.HTTP.tag(http.responseCode)
    return when {
        causes.any { it is UnknownHostException } -> KgProblem.DNS
        causes.any { it is SSLException } -> KgProblem.TLS
        causes.any { it is SocketTimeoutException } -> KgProblem.TIMEOUT
        stage == KgProblem.RESPONSE && error is IOException -> KgProblem.NETWORK
        else -> stage
    }.tag()
}
