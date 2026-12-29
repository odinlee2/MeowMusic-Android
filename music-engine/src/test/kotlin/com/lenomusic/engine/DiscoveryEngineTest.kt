package com.lenomusic.engine

import com.lenomusic.engine.discovery.DiscoveryEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryEngineTest {

    @Test
    fun parseSimiSongsExtractsTitleArtistAlbumAndDuration() {
        val sample = """
            {
              "code": 200,
              "songs": [
                {
                  "id": 27867140,
                  "name": "Your Hand in Mine",
                  "duration": 496000,
                  "artists": [{"name": "Explosions In The Sky"}],
                  "album": {"name": "The Earth Is Not a Cold Dead Place"}
                }
              ]
            }
        """.trimIndent()
        val items = DiscoveryEngine.parseSimiSongsBody(sample)
        assertEquals(1, items.size)
        assertEquals("27867140", items[0].platformId)
        assertEquals("Your Hand in Mine", items[0].title)
        assertEquals("Explosions In The Sky", items[0].artist)
        assertEquals(496, items[0].durationSec)
    }

    @Test
    fun parsePlaylistCardsHandlesBothCategoryAndSearchSchemas() {
        val catSample = """
            {
              "code": 200,
              "playlists": [
                {
                  "id": 18490405491,
                  "name": "沉溺瑞典后摇",
                  "coverImgUrl": "https://p1.music.126.net/abc.jpg",
                  "trackCount": 64,
                  "playCount": 128500,
                  "creator": {"nickname": "后摇电台"},
                  "tags": ["后摇", "器乐"]
                }
              ]
            }
        """.trimIndent()
        val cards = DiscoveryEngine.parsePlaylistCards(catSample, defaultReason = "推荐")
        assertEquals(1, cards.size)
        assertEquals("18490405491", cards[0].id)
        assertEquals("沉溺瑞典后摇", cards[0].name)
        assertEquals(64, cards[0].trackCount)
        assertEquals("12.9万", cards[0].playCountText)
        assertTrue(cards[0].coverUrl.contains("param=400y400"))
        assertEquals("https://music.163.com/#/playlist?id=18490405491", cards[0].shareUrl)
    }
}
