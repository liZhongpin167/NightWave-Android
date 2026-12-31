package io.github.lizhongpin167.nightwave.ui

import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ReleaseUpdateTest {
    @Test fun stable133OnlyAcceptsTheReleaseAssetAndOnlyOnce() {
        val file = "NightWave-1.2.0-133-Release.apk"
        val item = release(133).put("tag_name", "v1.2.0-133")
        val asset = item.getJSONArray("assets").getJSONObject(0)
        fun name(s: String) {
            asset.put("name", s).put("browser_download_url", "${github.page}/download/v1.2.0-133/$s")
        }
        name(file)
        val update = parse(item, installed = 132)!!
        assertEquals(133, update.build)
        assertEquals("1.2.0", update.version)
        assertNull(parse(item, installed = 133))
        for (suffix in listOf("unsigned.apk", "Optimized-Trial.apk", "source.zip")) {
            name("NightWave-1.2.0-133-$suffix")
            assertNull(parse(item, installed = 132))
        }
    }

    private val pin = "ab".repeat(32)
    private fun tag(n: Int) = "v1.0.0-$n"
    private fun apk(n: Int) = "NightWave-1.0.0-$n-Release.apk"
    private fun address(n: Int, repo: UpdateSource = github) =
        "${repo.page}/download/${tag(n)}/${apk(n)}"

    private fun release(n: Int = 131, repo: UpdateSource = github, link: String = address(n, repo),
                        hash: String = "sha256:$pin", body: String = "New", size: Long = 42) =
        JSONObject().put("tag_name", tag(n)).put("body", body)
            .put("assets", JSONArray().put(JSONObject().put("name", apk(n))
                .put("size", size).put("browser_download_url", link).put("digest", hash)))

    private fun feed(vararg values: JSONObject) =
        JSONArray().apply { values.forEach { put(it) } }.toString()

    private fun parse(value: JSONObject, lane: UpdateLane = UpdateLane.STABLE, installed: Int = 130) =
        releaseCandidate(github, feed(value), lane, installed)

    private fun checkCatalogs(vararg data: String?) = runBlocking {
        checkReleases(UpdateLane.BETA, 130) { api ->
            data[updateSources.indexOfFirst { it.api == api }] ?: throw IOException("offline")
        }
    }

    @Test fun newestBuildWinsEvenWithSameVersionName() {
        val item = releaseCandidate(github, feed(release(132), release(131)), UpdateLane.STABLE, 130)!!
        assertEquals(132, item.build)
        assertEquals("1.0.0", item.version)
        assertEquals(pin, item.sha)
        assertEquals(address(132), item.url.toString())
        assertNull(parse(release(), installed = 131))
        assertNull(parse(release(), installed = 132))
        assertNull(releaseCandidate(github, "[]", UpdateLane.STABLE, 130))
    }

    @Test fun lanesDraftsAndOtherDownloads() {
        val beta = release().put("prerelease", true)
        val nightly = release(link = "").put("tag_name", "nightly")
        assertNull(parse(release().put("draft", true)))
        assertNull(parse(beta))
        assertNotNull(parse(beta, UpdateLane.BETA))
        assertNotNull(parse(release(), UpdateLane.BETA))
        assertNull(parse(nightly, UpdateLane.BETA))
        assertNotNull(parse(nightly, UpdateLane.NIGHTLY))
        assertNull(parse(release(), UpdateLane.NIGHTLY))
        assertNull(parse(release().put("assets", JSONArray())))
        val other = release()
        other.getJSONArray("assets").getJSONObject(0).put("name", "other.apk")
        assertNull(parse(other))
    }

    @Test fun checksumInMarkdownOrDigestNotDisplayed() {
        for (prefix in listOf("SHA256:", "- SHA256: ", " * SHA-256: ", "+ sha256：")) {
            val r = release(hash = "", body = "更新说明\n$prefix$pin")
            val item = parse(r)!!
            assertEquals("更新说明", item.notes)
            assertEquals(pin, item.sha)
        }
        val r = release(body = "Notes\nSHA256: $pin")
        r.getJSONArray("assets").getJSONObject(0).put("digest", JSONObject.NULL)
        assertEquals(pin, parse(r)!!.sha)
        assertEquals(pin, parse(release(hash = pin))!!.sha)
        assertEquals("New", parse(release())!!.english)
    }

    @Test fun rejectsUnsafeOrBrokenAttachments() {
        for (r in listOf(release(hash = ""), release(hash = "abc"), release(size = 0),
                release(size = MAX_APK + 1), release(body = "SHA256: " + "00".repeat(32)),
                release(link = address(132)), release(link = address(131) + "?token=a"),
                release(link = address(131).replace("github.com", "example.org")),
                release(link = address(131).replace("https:", "http:")),
                release(link = "").put("tag_name", ".."))) {
            assertThrows(BadMetadata::class.java) { parse(r) }
        }
        assertThrows(BadMetadata::class.java) { releaseCandidate(github, "<html>", UpdateLane.BETA, 130) }
        assertEquals(131, releaseCandidate(github, feed(release(132, hash = ""), release()),
            UpdateLane.BETA, 130)!!.build)
    }

    @Test fun redirectsOnlyForReleaseAssets() {
        val url = address(131).toHttpUrl()
        val cdn = "https://release-assets.githubusercontent.com/abc/123?signed=test"
        assertEquals(cdn, updateRedirect(url, url, cdn).toString())
        for (bad in listOf("/login", cdn.replace("https:", "http:"), cdn.replace(".com", ".com.evil.test"),
                cdn.replace(".com", ".com:444"), cdn.replace("://", "://user@"), cdn + "#fragment")) {
            assertThrows(Exception::class.java) { updateRedirect(url, url, bad) }
        }
        assertThrows(Exception::class.java) { updateRedirect(github.api, github.api, cdn) }
    }

    @Test fun configuredSources() {
        assertEquals("https://github.com/liZhongpin167/NightWave-Android/releases", github.page.toString())
        assertEquals("https://api.github.com/repos/liZhongpin167/NightWave-Android/releases", github.api.toString().substringBefore('?'))
        assertEquals(listOf(github), updateSources)
        assertEquals(131, checkCatalogs(feed(release())).item!!.build)
        assertNull(checkCatalogs("[]").item)
        assertThrows(IOException::class.java) { checkCatalogs(null) }
        assertThrows(BadMetadata::class.java) { checkCatalogs(feed(release(hash = ""))) }
    }
}
