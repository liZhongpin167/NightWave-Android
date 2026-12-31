package io.github.lizhongpin167.nightwave.provider.kugou

import io.github.lizhongpin167.nightwave.provider.MusicSource
import io.github.lizhongpin167.nightwave.ui.ListeningMode
import org.junit.Assert.*
import org.junit.Test

class KugouCatalogTest {
    private val query = KgQuery(KgKind.SONG, "demo & 阳光 + 1")
    private val sample = """{"filename":"Artist - Example - Live","hash":"0123456789ABCDEF0123456789ABCDEF","album_id":"19","album_audio_id":777,"duration":300}"""
    private fun data(row: String) = """{"status":1,"data":{"info":[$row],"total":40}}"""

    @Test fun selectableAndIsolatedFromOtherPlayers() {
        assertEquals(MusicSource.KUGOU, MusicSource.restore(ListeningMode.ONLINE, "kugou"))
        assertTrue(MusicSource.KUGOU.usesLibraryPlayer)
        assertEquals(MusicSource.LOCAL, MusicSource.restore(ListeningMode.LOCAL, "kugou"))
    }

    @Test fun encodedTermsAndValidatedPagination() {
        val url = query.url(2)
        assertEquals("mobileservice.kugou.com", url.host)
        assertEquals(query.term, url.queryParameter("keyword"))
        assertEquals("2", url.queryParameter("page"))
        assertThrows(IllegalArgumentException::class.java) { query.url(0) }
        assertThrows(IllegalArgumentException::class.java) { KgQuery(KgKind.CHART) }
        assertThrows(IllegalArgumentException::class.java) { KgQuery(KgKind.ALBUM, collection = -2) }
    }

    @Test fun songMetadataIsNotAStream() {
        val song = parseKgPage(query, 1, data(sample)).rows.single()
        assertEquals("Artist", song.subtitle)
        assertEquals("Example - Live", song.title)
        assertEquals("kugou:song:777", song.key)
        assertEquals("0123456789ABCDEF0123456789ABCDEF", song.hash)
        assertEquals(300, song.duration)
        val bad = sample.replace("0123456789ABCDEF0123456789ABCDEF","?redirect=example")
        assertNull(parseKgPage(query,1,data(bad)).rows.single().hash)
    }

    @Test fun flatArtistResultsHaveNoFabricatedNextPage() {
        val artist = parseKgPage(KgQuery(KgKind.ARTIST,"test"),1,
            """{"status":1,"data":[{"singerid":32,"singername":"<em>Artist</em>"}]}""")
        assertFalse(artist.more)
        assertEquals("Artist", artist.rows.single().title)
        assertEquals("32", artist.rows.single().children!!.url(1).queryParameter("singerid"))
    }

    @Test fun collectionsOpenSongListsAndKeepTheirOwnIds() {
        for (kind in listOf(KgKind.PLAYLIST, KgKind.ALBUM)) {
            val row = """{"${kind.path}name":"List","${kind.path}id":44,"songcount":1,"imgurl":"http://imge.kugou.com/{size}/cover.jpg"}"""
            val card = parseKgPage(KgQuery(kind, "test"), 1, data(row)).rows.single()
            assertEquals("https://imge.kugou.com/500/cover.jpg", card.artwork)
            assertEquals(1,card.size)
            assertEquals("44",card.children!!.url(1).queryParameter(kind.path + "id"))
            assertEquals("kugou:song:777", parseKgPage(card.children!!,1,data(sample)).rows.single().key)
        }
    }

    @Test fun failureAndEmptyAreDifferent() {
        assertTrue(parseKgPage(query,1,data("")).rows.isEmpty())
        for (bad in listOf("{}", "not json", data("{}"), """{"status":0,"data":[]}"""))
            assertThrows(KgUnavailable::class.java) { parseKgPage(query,1,bad) }
    }

    @Test fun repeatedCursorStopsButPlaylistDuplicatesSurvive() {
        val page = parseKgPage(query,1,data(List(20){sample}.joinToString(",")))
        assertTrue(page.more)
        val start = KgListing().merge(page,1,100)
        val next = start.merge(page,2,200)
        assertFalse(next.more)
        assertEquals(20,next.rows.size)
        assertEquals(100L,next.updated)
    }

    @Test fun profileIsLimitedToTheDesktopHome() {
        val raw = """{"name":" Test ","avatar":"https://imgessl.kugou.com/kugouicon/150/demo.jpg"}"""
        assertEquals(KgWebProfile("Test","https://imgessl.kugou.com/kugouicon/150/demo.jpg"),
            kgHeaderProfile(KG_HOME,raw))
        for (other in listOf(KG_HOME+"song/", "https://www.kugou.com.example.net/", "http://www.kugou.com/"))
            assertNull(kgHeaderProfile(other,raw))
        for (bad in listOf("false", "null", "{}", """{"name":" "}""", """{"name":123}"""))
            assertNull(kgHeaderProfile(KG_HOME,bad))
    }

    @Test fun avatarNeverFollowsThirdPartyOrSignedLinks() {
        for (image in listOf("https://outside.example/kugouicon/a.jpg", "file:///a",
            "https://imge.kugou.com/kugouicon/a.jpg?private=yes", "https://imge.kugou.com/a.jpg")) {
            assertEquals(KgWebProfile("Name", null), kgHeaderProfile(KG_HOME, """{"name":"Name","avatar":"$image"}"""))
        }
    }

    @Test fun trackVipIsSeparateFromPurchasesAndHighQuality() {
        fun badge(fields: String) = parseKgPage(query,1,data(sample.dropLast(1)+","+fields+"}")).rows.single().vip
        for (field in listOf("\"privilege\":8","\"privilege\":10","\"pay_type\":1","\"pay_type\":3","\"PayType\":\"3\""))
            assertTrue(field,badge(field))
        for (field in listOf("\"pay_type\":2","\"privilege\":0","\"pay_type\":-1","\"pay_type_sq\":3","\"feetype\":1"))
            assertFalse(field,badge(field))
    }

    @Test fun loginRequiresOfficialQrOriginAndPath() {
        val base = "https://h5.kugou.com/apps/loginQRCode/html/index.html?qrcode=sample"
        assertTrue(kgScanTarget(base))
        assertFalse(kgScanTarget(base.replace("https:", "http:")))
        assertFalse(kgScanTarget(base.replace("h5.kugou.com", "h5.kugou.com.example.org")))
        assertFalse(kgScanTarget(base.replace("sample","")))
        assertFalse(kgScanTarget(base.replace("index.html", "other.html")))
    }

    @Test fun nativeDetailsKeepAlbumAndRecordingIdsSeparate() {
        val item = parseKgPage(query, 1, data(sample)).rows.single()
        val song = requireNotNull(item.details("owner"))
        assertEquals("owner", song.track.identity.accountId)
        assertEquals("42", item.copy(albumId = "42").details("owner")!!.albumId)
        assertEquals("777", song.track.opaqueData["catalogId"])
        assertEquals(300000L, song.durationMs)
        assertNull(item.copy(hash = "invalid").details("owner"))
    }

    @Test fun desktopAgentDropsPhoneMarkersButKeepsEngineVersion() {
        val ua = kgDesktopAgent("Mozilla/5.0 (Linux; Android 15; wv) Version/4.0 Chrome/130.0.0.1 Mobile Safari/537.36")
        assertTrue(ua.contains("Chrome/130.0.0.1"))
        assertFalse(listOf("Mobile", "Android", "wv").any { ua.contains(it) })
        assertEquals(ua, kgDesktopAgent(ua))
    }

    @Test fun offsiteAndInsecureDestinationsRejected() {
        assertEquals("www.kugou.com",kgWebHost(KG_HOME))
        for (bad in listOf("ftp://www.kugou.com","https://kugou.com.example.net","https://www.kugou.com:444",
            "https://x@example.com","https://x@www.kugou.com","javascript:alert(1)","http://www.kugou.com"))
            assertNull(kgWebHost(bad))
        val card = parseKgPage(query,1,data(sample.dropLast(1)+""","imgurl":"https://files.example.com/c.jpg"}"""))
        assertTrue(card.rows.single().artwork.isBlank())
    }
}
