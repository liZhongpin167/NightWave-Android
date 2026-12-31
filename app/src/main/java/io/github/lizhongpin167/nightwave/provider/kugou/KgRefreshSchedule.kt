package io.github.lizhongpin167.nightwave.provider.kugou

import android.content.SharedPreferences

// Same validity / retry windows as MusicOne, scoped to this account across restarts.
// A manual account refresh bypasses the schedule; a playlist refresh never does.
internal fun kgProfileDue(now: Long, lastAttempt: Long, lastSuccess: Long): Boolean {
    if (lastAttempt > 0 && now - lastAttempt in 0L until 5 * 60_000L) return false
    return lastSuccess <= 0 || now - lastSuccess !in 0L until 6 * 60 * 60_000L
}

internal class KgRefreshSchedule(private val prefs: SharedPreferences) {
    private fun active(owner: String) = prefs.getString("owner", null) == cacheId(owner)
    fun due(owner: String): Boolean = !active(owner) || kgProfileDue(
        System.currentTimeMillis(), prefs.getLong("attempt", 0), prefs.getLong("success", 0)
    )
    fun record(owner: String, success: Boolean) {
        val now = System.currentTimeMillis()
        val entry = prefs.edit()
        if (!active(owner)) entry.clear()
        entry.putString("owner", cacheId(owner)).putLong("attempt", now)
        if (success) entry.putLong("success", now)
        entry.apply()
    }
    fun clear() = prefs.edit().clear().apply()
}
