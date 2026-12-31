package com.musicone.source.kugou

import com.musicone.source.sdk.SourceOperationException

/** A rejected collection operation is not a verdict about the account. No account
 * data, response text, or URLs may enter these diagnostics. */
object Kg20Session {
    const val PENDING = "KG_SESSION_UNCONFIRMED"
    const val CHANGE = "KG_WRITE_UNCONFIRMED"

    enum class Renewal { ACCEPT, REJECT, INCONCLUSIVE }

    fun renewal(expired: Boolean, code: Int, hasCredential: Boolean, sameOwner: Boolean): Renewal = when {
        expired && !hasCredential && code in setOf(20017, 20018, 301, 401) -> Renewal.REJECT
        !expired && code == 0 && hasCredential && sameOwner -> Renewal.ACCEPT
        else -> Renewal.INCONCLUSIVE
    }

    internal fun note(stage: String) {
        runCatching { android.util.Log.w("NWKG20", "session $stage") }
    }

    internal fun pending(): Nothing {
        note("renew=unconfirmed")
        throw SourceOperationException(PENDING, "Account check unavailable", true)
    }

    // Only a positive reply from token renewal may replace credentials. Only an
    // explicit expiry from that endpoint may tell the caller to mark expired.
    internal fun validated(current: String?, result: KugouTokenRefreshResult?): String? {
        if (result == null || current.isNullOrBlank()) pending()
        val cookie = result.refreshedCookie
        val fields = cookie?.cookieValues()
        val decision = renewal(result.sessionExpired, result.errorCode,
            !fields?.get("token").isNullOrBlank(), fields?.get("userid") == current)
        return when (decision) {
            Renewal.REJECT -> {
                note("renew=rejected code=" + result.errorCode)
                null
            }
            Renewal.INCONCLUSIVE -> pending()
            Renewal.ACCEPT -> cookie ?: pending()
        }
    }

    fun checkChange(path: String, code: Int) {
        if (path != "/cloudlist.service/v6/add_song" && path != "/v4/delete_songs") return
        if (code !in KUGOU_AUTH_EXPIRED_CODES) return
        note("stage=" + (if (path.endsWith("add_song")) "add" else "remove") + " rejected code=" + code)
        // Do not propagate a PlatformApiException to executeWithRefresh: it
        // re-enters the entire write block. The application owns reconciliation.
        throw SourceOperationException(CHANGE, "Collection change not confirmed", false)
    }
}
