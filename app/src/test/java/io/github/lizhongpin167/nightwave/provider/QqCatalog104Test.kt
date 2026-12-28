package io.github.lizhongpin167.nightwave.provider

import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.provider.qq.*
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Synthetic metadata only. No HTTP client or account is needed by this test. */
class QqCatalog104Test {
    private fun catalog(reply: (String, JSONObject) -> String) = QqCatalog(
        read = { _, method, param -> JSONObject(reply(method, param)) },
        asTrack = { song ->
            song.optString("mid").takeIf { it.isNotEmpty() }?.let { id ->
                Track(id, "test", id, path = "", title = song.optString("title"))
            }
        },
        asPlaylist = { card ->
            MusicPlaylistSummary(MusicResourceId(MusicSource.QQMusic, card.optString("id")),
                card.getString("title"), card.optString("picurl"),
                creatorName = card.optString("nick"), trackCount = card.optInt("songnum"))
        }
    )

    @Test fun searchFormatsAndLastPage() = runBlocking {
        val api = catalog { method, p ->
            assertEquals("DoSearchForQQMusicMobile", method)
            assertEquals("text", p.getString("query"))
            assertEquals(2, p.getInt("page_num"))
            val body = when (p.getInt("search_type")) {
                0 -> """{"item_song":[{"mid":"s1"}]}"""
                7 -> """{"item_song":[{"mid":"s2"}]}"""
                1 -> """{"singer":[{"singerMid":"m1","singerName":"<em>N</em>"}]}"""
                2 -> """{"item_album":[{"albumMid":"a1","albumID":7,"albumName":"album","singer_list":[{"name":"N"}]}]}"""
                3 -> """{"item_songlist":[{"dissid":78,"dissname":"<em>X</em>","song_count":8}]}"""
                else -> error("Unknown search operation")
            }
            """{"meta":{"nextpage":-1,"sum":90},"body":$body}"""
        }
        suspend fun search(kind: QqKind) = api.load(kind, " text ", page = 2).also { assertFalse(it.more) }
        assertEquals("s1", search(QqKind.SONG).tracks.single().id)
        assertEquals("s2", search(QqKind.LYRIC).tracks.single().id)
        assertEquals("N", search(QqKind.ARTIST).artists.single().title)
        assertEquals("N", search(QqKind.ALBUM).albums.single().subtitle)
        val playlist = search(QqKind.PLAYLIST).playlists.single()
        assertEquals("78", playlist.id.value)
        assertEquals("X", playlist.title)
        assertEquals(8, playlist.trackCount)
    }

    @Test fun pageBoundaryUsesReceivedRowsNotAcceptedRows() = runBlocking {
        val api = catalog { _, _ ->
            """{"meta":{"sum":32},"body":{"item_song":[{"mid":"ok"},{}]}}"""
        }
        assertTrue(api.load(QqKind.SONG, "x").more)
        val last = api.load(QqKind.SONG, "x", page = 2)
        assertEquals("ok", last.tracks.single().id)
        assertFalse(last.more)
    }

    @Test fun hintsAndHotKeys() = runBlocking {
        val api = catalog { method, p ->
            when (method) {
                "GetSmartBoxResult" -> {
                    assertEquals("abc", p.getString("query"))
                    """{"items":[{"hint_hilight":"<em>abc</em>"},{"hint":"abc"},{"hint":null}]}"""
                }
                "GetHotkeyForQQMusicMobile" -> """{"vec_hotkey":[{"query":"A"},{"title":"B"}]}"""
                else -> error("Unexpected request")
            }
        }
        assertEquals(listOf("abc"), api.suggestions(" abc "))
        assertEquals(listOf("A","B"), api.suggestions(""))
        assertTrue(api.load(QqKind.SONG, " ").tracks.isEmpty())
    }

    @Test fun discoveryAndWrappers() = runBlocking {
        val api = catalog { method, p ->
            when (method) {
                "uniform_get_Dissinfo" -> {
                    assertEquals(202, p.getInt("dirid"))
                    """{"cdlist":[{"songlist":[{"Track":{"mid":"daily"}}]}]}"""
                }
                "get_radio_track" -> """{"tracks":[{"songInfo":{"mid":"radio"}}]}"""
                "get_new_song_info" -> """{"songlist":[{"mid":"new"}]}"""
                "get_new_album_info" -> {
                    assertEquals(30, p.getInt("start"))
                    """{"total":31,"albums":[{"id":5,"name":"recent","singers":[{"name":"B"}]}]}"""
                }
                "GetRecommendFeed" -> {
                    assertEquals(30, p.getInt("From"))
                    """{"HasMore":1,"List":[{"Playlist":{"basic":{"tid":42,"title":"mix",
                      "cover":{"big_url":"http://y.qq.com/p.png"},"creator":{"nick":"Z"}}}}]}"""
                }
                else -> error("Unexpected request")
            }
        }
        assertEquals("daily", api.load(QqKind.DAILY).tracks.single().remoteId)
        assertEquals("radio", api.load(QqKind.RADIO).tracks.single().remoteId)
        assertEquals("new", api.load(QqKind.NEW_SONGS).tracks.single().remoteId)
        val albums = api.load(QqKind.NEW_ALBUMS, page = 2)
        assertFalse(albums.more)
        assertEquals("B", albums.albums.single().subtitle)
        val rec = api.load(QqKind.RECOMMENDED, page = 2)
        assertTrue(rec.more)
        assertEquals("Z", rec.playlists.single().creatorName)
        assertEquals("https://y.qq.com/p.png", rec.playlists.single().artworkUrl)
    }

    @Test fun chartsAreUniqueAndExcludeVideo() = runBlocking {
        val api = catalog { method, p ->
            when (method) {
                "GetAll" -> """{"group":[{"toplist":[{"topId":3,"title":"A"},{"topId":201,"title":"MV"}]},
                                 {"toplist":[{"topId":3,"title":"A"}]}]}"""
                "GetDetail" -> {
                    assertEquals(3, p.getInt("topId"))
                    assertEquals(30, p.getInt("offset"))
                    """{"data":{"totalNum":54,"topId":3,"title":"A"},"songInfoList":[{"mid":"x"}]}"""
                }
                else -> error("Unexpected request")
            }
        }
        val rank = api.load(QqKind.RANKS).ranks.single()
        val detail = api.load(QqKind.RANK, id = rank.id, page = 2)
        assertEquals("A", detail.header?.title)
        assertEquals("x", detail.tracks.single().remoteId)
        assertTrue(detail.more)
    }

    @Test fun artistIdentityAndRelatedViews() = runBlocking {
        val api = catalog { method, p ->
            when (method) {
                "GetSingerDetail" -> {
                    assertEquals("m", p.getJSONArray("singer_mids").getString(0))
                    """{"singer_list":[{"basic_info":{"name":"N","singer_mid":"m"},"ex_info":{"desc":"Info"}}]}"""
                }
                "GetSingerSongList" -> {
                    assertEquals(1, p.getInt("order"))
                    """{"songList":[{"songInfo":{"mid":"s1"}}],"totalNum":3}"""
                }
                "GetAlbumList" -> """{"albumList":[{"albumID":4,"albumMid":"x","albumName":"A"}],"total":1}"""
                "GetSimilarSingerList" -> """{"singerlist":[{"singerMid":"m2","singerName":"N2"}]}"""
                else -> error("Unexpected request")
            }
        }
        val artist = api.load(QqKind.ARTIST, id = "m")
        assertTrue(artist.more)
        assertEquals("Info", artist.header?.subtitle)
        assertEquals("s1", artist.tracks.single().id)
        assertEquals("x", api.load(QqKind.ARTIST_ALBUMS, id = "m").albums.single().id)
        assertEquals("m2", api.load(QqKind.SIMILAR, id = "m").artists.single().id)
    }

    @Test fun albumIdCasingAndMultipleArtists() = runBlocking {
        val api = catalog { method, p ->
            when (method) {
                "GetAlbumDetail" -> {
                    assertEquals("a", p.getString("albumMId"))
                    """{"basicInfo":{"albumName":"A","albumID":8,"albumMid":"a","publishDate":"2026"},
                         "singer":{"singerList":[{"mid":"artist1","name":"N"},{"mid":"artist2","name":"N"}]}}"""
                }
                "GetAlbumSongList" -> {
                    assertEquals("a", p.getString("albumMid"))
                    assertEquals(2, p.getInt("order"))
                    """{"songList":[{"songInfo":{"mid":"s1"}}],"totalNum":1}"""
                }
                else -> error("Unexpected request")
            }
        }
        val detail = api.load(QqKind.ALBUM, id = "a")
        assertEquals(8L, detail.header!!.numericId)
        assertEquals(listOf("artist1","artist2"), detail.artists.map { it.id })
        assertEquals("s1", detail.tracks.single().id)
        assertFalse(detail.more)
    }

    @Test fun additionalPagesDoNotReloadHeader() = runBlocking {
        val api = catalog { method, p ->
            assertEquals("GetAlbumSongList", method)
            assertEquals(123, p.getInt("albumId"))
            assertEquals(30, p.getInt("begin"))
            """{"songList":[{"mid":"s31"}],"totalNum":31}"""
        }
        val page = api.load(QqKind.ALBUM, id = "123", page = 2)
        assertEquals("s31", page.tracks.single().id)
        assertFalse(page.more)
    }

    @Test fun headerFailureStillAllowsPlayback() = runBlocking {
        val api = catalog { method, _ ->
            if (method == "GetAlbumDetail") throw IOException("offline")
            """{"songList":[{"mid":"one"}]}"""
        }
        val page = api.load(QqKind.ALBUM, id = "1")
        assertNull(page.header)
        assertEquals("one", page.tracks.single().id)
    }

    @Test fun cancellationIsNotTransformedIntoAnEmptyLibrary() {
        val api = catalog { _, _ -> throw CancellationException("Dismissed") }
        assertThrows(CancellationException::class.java) { runBlocking { api.load(QqKind.ARTIST, id = "abc") } }
    }

    @Test fun libraryFieldsShareCardMapping() {
        val artist = qqArtistCard(JSONObject("""{"MID":"as","Name":"A","AvatarUrl":"https://y.qq.com/1"}"""))
        assertEquals("as", artist!!.id)
        assertEquals("https://y.qq.com/1", artist.cover)
        val card = qqAlbumCard(JSONObject("""{"id":20,"mid":"al","name":"Title","v_singer":[{"name":"Artist"}]}"""))
        assertEquals("al", card!!.id)
        assertEquals(20L, card.numericId)
        assertEquals("Artist", card.subtitle)
        assertNull(qqAlbumCard(JSONObject("""{"name":"No id"}""")))
        assertNull(qqArtistCard(JSONObject("""{"MID":"../","Name":"C"}""")))
    }
}
