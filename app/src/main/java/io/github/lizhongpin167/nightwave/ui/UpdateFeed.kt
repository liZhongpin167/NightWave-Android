package io.github.lizhongpin167.nightwave.ui

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.json.JSONArray
import java.io.InputStream
import java.io.IOException
import org.json.JSONException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.OutputStream
import java.security.MessageDigest

internal const val MAX_APK = 150L * 1024 * 1024
internal const val DAY_MS = 86_400_000L
internal const val TRIAL_FEED = "http://127.0.0.1:38116/versions.json"
internal enum class UpdateLane { STABLE, BETA, NIGHTLY }
internal val selectableUpdateLanes = listOf(UpdateLane.STABLE, UpdateLane.BETA)
internal fun restoredUpdateLane(saved: String?, betaDefault: Boolean): UpdateLane = when (saved) {
    UpdateLane.NIGHTLY.name -> UpdateLane.STABLE
    else -> selectableUpdateLanes.firstOrNull { it.name == saved }
        ?: if (betaDefault) UpdateLane.BETA else UpdateLane.STABLE
}
internal data class Candidate(val version: String, val build: Int, val url: HttpUrl,
    val bytes: Long, val sha: String, val notes: String, val english: String)

internal fun checkDue(now: Long, last: Long) = last <= 0L || now < last || now - last >= DAY_MS

// A failed connection is not a successful daily check. Suppress repeated
// foreground events briefly, without blocking a manual retry.
internal fun automaticDue(enabled: Boolean, now: Long, checked: Long, failed: Long) =
    enabled && checkDue(now, checked) && (failed <= 0L || now < failed || now - failed >= 60_000L)

internal fun parseFeed(text: String, base: HttpUrl, trial: Boolean, packageName: String,
                       lane: UpdateLane, installed: Int): Candidate? {
    require(base.isHttps || (trial && base.toString() == TRIAL_FEED))
    val root = JSONObject(text)
    require(root.getString("package") == packageName && root.getInt("schema") == 1)
    val channels = root.getJSONObject("channels")
    val key = lane.name.lowercase()
    require(channels.has(key))
    if (channels.isNull(key)) return null
    val item = channels.getJSONObject(key)
    val number = item.get("versionCode").toString().also { require(it.matches(Regex("[1-9][0-9]{0,9}"))) }.toInt()
    if (number <= installed) return null
    val version = item.getString("versionName")
    val url = item.getString("url").toHttpUrl()
    val bytes = item.getLong("bytes")
    val hash = item.getString("sha256").lowercase()
    require(version.matches(Regex("[0-9][0-9A-Za-z._+-]{0,47}")))
    require(url.scheme == base.scheme && url.host == base.host && url.port == base.port &&
        url.username.isEmpty() && url.password.isEmpty() && url.fragment == null &&
        url.query == null && url.encodedPath.endsWith(".apk"))
    require(bytes in 1..MAX_APK && hash.matches(Regex("[a-f0-9]{64}")))
    val notes = item.getString("notes").trim()
    val en = item.optString("notesEn").trim().ifBlank { notes }
    require(notes.isNotEmpty() && notes.length <= 3000 && en.length <= 3000)
    return Candidate(version, number, url, bytes, hash, notes, en)
}

internal fun verifyTransfer(source: InputStream, sink: OutputStream, item: Candidate, progress: (Int) -> Unit) {
    val hash = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(32768)
    var read = 0L
    var last = -1
    while (true) {
        val n = source.read(buffer)
        if (n < 0) break
        read += n
        require(read <= item.bytes)
        val percent = (read * 100 / item.bytes).toInt()
        if (percent != last) { progress(percent); last = percent }
        hash.update(buffer, 0, n)
        sink.write(buffer, 0, n)
    }
    require(read == item.bytes && hash.digest().joinToString("") { "%02x".format(it) } == item.sha)
}

internal data class Change(val version: String, val build: Int, val zh: String, val en: String)

internal fun releaseNotes(json: String): List<Change> {
    val list = JSONArray(json)
    return List(list.length()) { index ->
        val item = list.getJSONObject(index)
        Change(item.getString("version"), item.getInt("build"), item.getString("zh"), item.getString("en"))
    }
}

// Release descriptions belong to the update prompt only. History ships with the app.
internal fun installedNotes(bundled: List<Change>, installed: Int) =
    bundled.filter { it.build <= installed }.distinctBy { it.build }.sortedByDescending { it.build }

// All traffic starts at a configured repository. Never discover an origin from release text.
internal data class UpdateSource(val page: HttpUrl, val api: HttpUrl, val attachment: Regex? = null) {
    fun isAttachment(url: HttpUrl) = url.sameOrigin(page) && url.query == null &&
        attachment?.matches(url.encodedPath) == true
}

private val officialName = Regex("""NightWave-([0-9][a-zA-Z0-9._+-]{0,47})-([1-9][0-9]{0,9})-Release\.apk""")
private val checksum = Regex("[0-9a-f]{64}")
private val checksumLine = Regex("""^\s*(?:[-*+]\s+)?sha-?256\s*[:：]\s*(.*?)\s*$""", RegexOption.IGNORE_CASE)
private val assetHosts = setOf("release-assets.githubusercontent.com", "objects.githubusercontent.com",
    "github-releases.githubusercontent.com", "github-production-release-asset-2e65be.s3.amazonaws.com")

internal fun HttpUrl.sameOrigin(other: HttpUrl) =
    scheme == other.scheme && host == other.host && port == other.port

private fun HttpUrl.clean() = username.isEmpty() && password.isEmpty() && fragment == null

internal fun updateRedirect(start: HttpUrl, current: HttpUrl, location: String): HttpUrl {
    // API, login and arbitrary cross-origin redirects are not APK downloads.
    val source = requireNotNull(updateSources.firstOrNull { start.sameOrigin(it.page) })
    val root = source.page
    require(start.clean() && start.query == null && (source.isAttachment(start) ||
        start.encodedPath.startsWith(root.encodedPath + "/download/") &&
        start.pathSegments.size == root.pathSegments.size + 3 &&
        officialName.matches(start.pathSegments.last())))
    val target = requireNotNull(current.resolve(location))
    require(target.clean())
    if (source == github) {
        require(target.isHttps && target.port == 443 && target.host in assetHosts && target.encodedPath != "/")
    } else require(source.isAttachment(target))
    return target
}

private fun UpdateSource.downloadUrl(tag: String, name: String, raw: String): HttpUrl {
    require(tag.isNotBlank() && tag != "." && tag != ".." && '/' !in tag && '\\' !in tag)
    val expected = page.newBuilder().addPathSegment("download")
        .addPathSegment(tag).addPathSegment(name).build()
    if (raw.isNotBlank()) {
        val url = requireNotNull(page.resolve(raw))
        if (url.clean() && isAttachment(url)) return url
        // A self-hosted service can advertise a different hostname. Only retain the
        // exact tagged path, always downloading from the configured origin.
        require(url.clean() && url.query == null && url.encodedPath == expected.encodedPath &&
            url.scheme == page.scheme && url.port == page.port && (attachment != null || url.host == page.host))
    }
    return expected
}

internal class BadMetadata : Exception()

private fun parseHash(digest: String, body: String): String {
    val hash = digest.trim().lowercase().removePrefix("sha256:")
    val stated = body.lineSequence().mapNotNull { checksumLine.matchEntire(it)?.groupValues?.get(1) }
        .map { it.trim().trim('`').lowercase() }.distinct().toList()
    require(stated.size <= 1)
    if (hash.isNotBlank()) {
        require(checksum.matches(hash) && (stated.isEmpty() || stated.single() == hash))
        return hash
    }
    return requireNotNull(stated.singleOrNull()).also { require(checksum.matches(it)) }
}

internal fun releaseCandidate(source: UpdateSource, json: String, lane: UpdateLane, installed: Int): Candidate? {
    val list = try { JSONArray(json) } catch (_: JSONException) { throw BadMetadata() }
    var best: Candidate? = null
    var invalid = false
    for (i in 0 until list.length()) {
        val release = list.optJSONObject(i) ?: throw BadMetadata()
        if (release.optBoolean("draft")) continue
        val tag = release.optString("tag_name")
        val nightly = tag.contains("nightly", ignoreCase = true)
        if (nightly != (lane == UpdateLane.NIGHTLY)) continue
        // Beta users can graduate to a newer stable version without changing lanes.
        if (lane == UpdateLane.STABLE && release.optBoolean("prerelease")) continue
        val files = release.optJSONArray("assets") ?: continue
        val body = if (release.isNull("body")) "" else release.optString("body").trim()
        for (j in 0 until files.length()) {
            val file = files.optJSONObject(j) ?: continue
            val name = file.optString("name")
            val match = officialName.matchEntire(name) ?: continue
            val version = match.groupValues[1]
            val build = match.groupValues[2].toIntOrNull() ?: continue
            if (build <= (best?.build ?: installed)) continue
            try {
                val size = file.optLong("size")
                require(size in 1..MAX_APK)
                val url = source.downloadUrl(tag, name, file.optString("browser_download_url"))
                val hash = parseHash(if (file.isNull("digest")) "" else file.optString("digest"), body)
                val note = body.lineSequence().filterNot { checksumLine.matches(it) }
                    .joinToString("\n").trim().take(3000)
                best = Candidate(version, build, url, size, hash,
                    note.ifBlank { "夜航 $version · Build $build" },
                    note.ifBlank { "NightWave $version · Build $build" })
            } catch (_: IllegalArgumentException) {
                invalid = true
            }
        }
    }
    if (best == null && invalid) throw BadMetadata()
    return best
}

internal data class UpdateCheck(val item: Candidate?, val partial: Boolean = false)

// Await both catalogs, not just the first successful HTTP response. A valid empty
// catalog or an older build on one server says nothing about the other server.
internal suspend fun checkReleases(lane: UpdateLane, installed: Int,
                                   read: (HttpUrl) -> String): UpdateCheck = coroutineScope {
    val results = updateSources.map { source ->
        async(Dispatchers.IO) {
            try {
                Result.success(releaseCandidate(source, read(source.api), lane, installed))
            } catch (e: IOException) {
                Result.failure<Candidate?>(e)
            } catch (e: BadMetadata) {
                Result.failure<Candidate?>(e)
            }
        }
    }.awaitAll()
    // awaitAll retains configuration order. Prefer GitHub on a tie.
    val best = results.mapNotNull { it.getOrNull() }.maxByOrNull { it.build }
    if (best == null) {
        if (results.any { it.exceptionOrNull() is BadMetadata }) throw BadMetadata()
        if (results.none { it.isSuccess }) throw IOException("No release catalog available")
    }
    UpdateCheck(best, best == null && results.any { it.isFailure })
}
