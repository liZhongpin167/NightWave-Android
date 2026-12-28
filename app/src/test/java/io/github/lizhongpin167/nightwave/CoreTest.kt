package io.github.lizhongpin167.nightwave

import io.github.lizhongpin167.nightwave.data.*
import io.github.lizhongpin167.nightwave.source.HttpAccess
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class CoreTest {
    @Test fun displayTitleDropsDownloadSuffixButKeepsTitleQualifiers() {
        assertEquals("When I See You", MetadataCache.displayTitle("When I See You [mqms2]"))
        assertEquals("When I See You [Live]", MetadataCache.displayTitle("When I See You [Live] [MQMS2]"))
        assertEquals("When I See You [Live]", MetadataCache.displayTitle("When I See You [Live]"))
    }

    @Test fun inferArtistAndTrackOnlyFromDelimitedFilenames() {
        val track = Track("id", "source", path = "/Music/Jeremy Zucker - Therapy.flac", title = "Jeremy Zucker - Therapy")
        assertEquals("Jeremy Zucker" to "Therapy", MetadataCache.filenameTags(track))
        assertEquals("Jeremy Zucker" to "Chelsea", MetadataCache.filenameTags(track.copy(fileName = "Jeremy Zucker _ Chelsea.flac")))
        assertNull(MetadataCache.filenameTags(track.copy(fileName = "01 - Therapy.flac")))
        assertNull(MetadataCache.filenameTags(track.copy(fileName = "Title-with-hyphens.flac")))
    }
    @Test fun metadataProbeCannotReadBeyondBudget() {
        val upstream = object : RandomReader {
            override val length = 100L
            override fun readAt(position: Long, buffer: ByteArray, offset: Int, count: Int): Int {
                buffer.fill(7, offset, offset + count)
                return count
            }
            override fun close() = Unit
        }
        val reader = MetadataReadBudget(upstream, 5)
        assertEquals(4, reader.readAt(0, ByteArray(4), 0, 4))
        assertEquals(1, reader.readAt(80, ByteArray(4), 0, 4))
        assertThrows(java.io.EOFException::class.java) { reader.readAt(1, ByteArray(4), 0, 4) }
        assertEquals(-1, reader.readAt(100, ByteArray(4), 0, 4))
    }

    @Test fun ftpFlacMetadataUsesOneSequentialStream() {
        val vendor = "fixture".encodeToByteArray()
        val items = listOf("TITLE=Fixture", "ARTIST=Artist", "ALBUM=Album", "LYRICS=[00:01]Hi")
            .map { it.encodeToByteArray() }
        val tags = java.nio.ByteBuffer.allocate(8 + vendor.size + items.sumOf { it.size + 4 })
            .order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(vendor.size).put(vendor).putInt(items.size)
        items.forEach { tags.putInt(it.size).put(it) }
        val streamInfo = java.nio.ByteBuffer.allocate(34).putLong(10, (44100L shl 44) or 88200L).array()
        val prefix = "fLaC".encodeToByteArray() + byteArrayOf(0, 0, 0, 34) + streamInfo +
            byteArrayOf(0x84.toByte(), 0, 0, tags.capacity().toByte()) + tags.array()
        var cursor = 0
        val reader = object : RandomReader {
            override val length = prefix.size.toLong()
            override fun readAt(position: Long, buffer: ByteArray, offset: Int, count: Int): Int {
                assertEquals(cursor.toLong(), position)
                val length = minOf(count, 9, prefix.size - cursor)
                prefix.copyInto(buffer, offset, cursor, cursor + length)
                cursor += length
                return length
            }
            override fun close() = Unit
        }
        val tagsRead = requireNotNull(FlacTags.read(reader) {})
        assertEquals("Artist", tagsRead.fields["ARTIST"])
        assertEquals("Album", tagsRead.fields["ALBUM"])
        assertEquals("[00:01]Hi", tagsRead.fields["LYRICS"])
        assertEquals(2000L, tagsRead.duration)
        assertEquals(44100, tagsRead.sampleRate)
    }

    @Test fun sourceStatusDistinguishesUnreadTracksFromMissingTags() {
        val pending = Track("pending", "nas", path = "/pending.flac", title = "Pending")
        val missing = pending.copy(id = "missing", path = "/missing.flac").let {
            it.copy(metadataKey = MetadataCache.revision(it))
        }
        val complete = missing.copy(artist = "Artist", album = "Album", duration = 1000, cover = "content://art")
        assertEquals("曲目信息待读取 · 1 首待读取 · 1 首缺少标签或封面",
            MetadataCache.sourceStatus(listOf(pending, missing, complete)))
        assertEquals("目录和曲目信息已缓存", MetadataCache.sourceStatus(listOf(complete)))
    }

    @Test fun lyricProgressUsesWordTimingsWhenPresent() {
        val lines = Lyrics.parse("[00:02]<00:02>Hello <00:03>world\n[00:05]Next")
        assertEquals("Hello world", lines[0].text)
        assertEquals(listOf(2000L, 3000L), lines[0].words.map { it.start })
        assertEquals(.25f, Lyrics.progress(lines[0], 5000, 2500), .001f)
        assertEquals(.75f, Lyrics.progress(lines[0], 5000, 4000), .001f)
        assertEquals(.5f, Lyrics.progress(lines[1], 7000, 6000), .001f)
    }
    @Test fun embeddedId3LyricsDecodeUtf8AndRejectTruncatedFrames() {
        val payload=byteArrayOf(3,101,110,103,0)+"[00:01]世界".toByteArray(Charsets.UTF_8)
        val frame="USLT".toByteArray()+java.nio.ByteBuffer.allocate(4).putInt(payload.size).array()+byteArrayOf(0,0)+payload
        assertEquals("[00:01]世界",EmbeddedLyrics.id3(frame,3))
        assertEquals("",EmbeddedLyrics.id3(frame.copyOf(12),3))
    }
    @Test fun embeddedFlacLyricsDecodeVorbisComments() {
        val text="LYRICS=[00:02]hello".toByteArray()
        val b=java.nio.ByteBuffer.allocate(12+text.size).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(0).putInt(1).putInt(text.size).put(text).array()
        assertEquals("[00:02]hello",EmbeddedLyrics.vorbis(b))
        assertEquals("",EmbeddedLyrics.vorbis(b.copyOf(8)))
    }

    @Test fun trackIdentitySeparatesSourcesAndPaths() {
        val previousKey = java.security.MessageDigest.getInstance("SHA-256")
            .digest("local\u0000中文/歌.mp3".encodeToByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals(previousKey, trackId("local", "中文/歌.mp3"))
        assertNotEquals(trackId("phone", "same.mp3"), trackId("nas", "same.mp3"))
        assertNotEquals(trackId("source", "a.mp3"), trackId("source", "A.mp3"))
        assertEquals(64, trackId("a", "b").length)
    }
    @Test fun lyricsKeepMultipleCuesAndFractionsAndOffset() {
        val lines = Lyrics.parse("[ar:Artist]\n[offset:100]\n[01:02.5][00:03.25]hello\n[00:99]bad\n[00:05]世界")
        assertEquals(listOf(3150L, 4900L, 62400L), lines.map { it.time })
        assertEquals(-1, Lyrics.active(lines, 3149))
        assertEquals(0, Lyrics.active(lines, 3150))
        assertEquals(2, Lyrics.active(lines, 90000))
        assertEquals(emptyList<LyricLine>(), Lyrics.parse("plain lyrics"))
    }
    @Test fun metadataHelpersDoNotConfuseSidecarsWithMusic() {
        assertTrue(isAudio("测试.FLAC"))
        assertFalse(isAudio("song.lrc"))
        assertFalse(isAudio("cover.jpg"))
    }
    @Test fun directoryRefreshReusesTagsAndInvalidatesOnlyChangedLyrics() {
        val listing = Track("song", "nas", path = "/song.flac", title = "song", fileName = "song.flac",
            size = 100, modified = 200, lyricPath = "/song.lrc", lyricRevision = "lyrics-1")
        val cached = listing.copy(title = "Tagged title", lyrics = "old lyrics", cover = "/local-art",
            metadataKey = MetadataCache.revision(listing))
        val unchanged = MetadataCache.merge(listing.copy(scan = 2), cached) { true }
        assertEquals("Tagged title", unchanged.title)
        assertEquals("/local-art", unchanged.cover)
        assertFalse(MetadataCache.needsRead(unchanged) { true })
        val changed = MetadataCache.merge(listing.copy(lyricRevision = "lyrics-2"), cached) { true }
        assertEquals("Tagged title", changed.title)
        assertEquals("", changed.lyrics)
        assertEquals(MetadataCache.key(cached), MetadataCache.key(changed))
        assertTrue(MetadataCache.needsRead(changed) { true })
    }

    @Test fun remoteReaderRequestsAccurateOffsetAndReturnsEnd() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 4-7/8").setBody("efgh"))
            server.start()
            val source = Source("s", "test", "WEBDAV", server.url("/").toString())
            val reader = HttpAccess { "" }.reader(source, "song.flac", 8)
            reader.use {
                val buffer = ByteArray(4)
                assertEquals(4, it.readAt(4, buffer, 0, 4))
                assertEquals("efgh", String(buffer))
                assertEquals(-1, it.readAt(8, buffer, 0, 4))
            }
            assertEquals("bytes=4-", server.takeRequest().getHeader("Range"))
        }
    }
    @Test fun readerRejectsServerIgnoringSeek() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("abcdefgh")); server.start()
            val source = Source("s", "test", "WEBDAV", server.url("/").toString())
            val failure = runCatching { HttpAccess { "" }.reader(source, "song", 8).use { it.readAt(4, ByteArray(4), 0, 4) } }.exceptionOrNull()
            assertNotNull(failure)
        }
    }
    @Test fun redirectsCannotSendPasswordToAnotherServer() {
        MockWebServer().use { first -> MockWebServer().use { other ->
            first.start(); other.start()
            first.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.url("/stolen")))
            val source = Source("s", "test", "NIGHTWAVE", first.url("/").toString(), "user")
            assertTrue(runCatching { HttpAccess { "secret" }.bytes(source, "song") }.isFailure)
            assertNotNull(first.takeRequest().getHeader("Authorization"))
            assertEquals(0, other.requestCount)
        } }
    }
}
