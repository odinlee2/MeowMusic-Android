package com.lenomusic.engine

import com.lenomusic.engine.model.ProbeState
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.SourceId
import com.lenomusic.engine.model.TrackClassifier
import com.lenomusic.engine.sources.KuwoSource
import com.lenomusic.engine.sources.QqSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumCompletionAndParserTest {

    @Test
    fun kuwoAlbumInfoParsesTracksWithAlbumIdAndProbingState() {
        val sample = """
            {
              "code": 200,
              "data": {
                "album": "叶惠美",
                "artist": "周杰伦",
                "albumid": 1293,
                "pic": "https://img2.kuwo.cn/star/albumcover/300/a.jpg",
                "total": 2,
                "musicList": [
                  {
                    "rid": 238210,
                    "name": "以父之名",
                    "artist": "周杰伦",
                    "album": "叶惠美",
                    "albumid": 1293,
                    "duration": 342,
                    "pic": "https://img2.kuwo.cn/star/albumcover/120/a.jpg"
                  },
                  {
                    "rid": 228908,
                    "name": "晴天",
                    "artist": "周杰伦",
                    "album": "叶惠美",
                    "albumid": 1293,
                    "duration": 269
                  }
                ]
              }
            }
        """.trimIndent()

        val tracks = KuwoSource.parseAlbumInfoBody(sample, albumIdFallback = "1293")
        assertEquals(2, tracks.size)
        assertEquals("238210", tracks[0].id)
        assertEquals("以父之名", tracks[0].name)
        assertEquals("1293", tracks[0].albumId)
        assertEquals(342, tracks[0].durationSec)
        assertEquals(ProbeState.PROBING, tracks[0].probeState)
        assertTrue(tracks[0].coverUrl.contains("/500/"))
        assertTrue(tracks[1].coverUrl.contains("/500/"))
    }

    @Test
    fun qqAlbumInfoParsesTracksAndMidAndFreeSizes() {
        val sample = """
            {
              "code": 0,
              "data": {
                "name": "叶惠美",
                "mid": "000MkMni19ClKG",
                "list": [
                  {
                    "songmid": "001n4C3p1yv0FU",
                    "songname": "以父之名",
                    "albumname": "叶惠美",
                    "albummid": "000MkMni19ClKG",
                    "interval": 342,
                    "singer": [{"name": "周杰伦"}],
                    "pay": {"paydownload": 0},
                    "sizeflac": 33950377,
                    "size320": 13682683
                  },
                  {
                    "songmid": "0039MnYb0qxYhV",
                    "songname": "晴天",
                    "albumname": "叶惠美",
                    "albummid": "000MkMni19ClKG",
                    "interval": 269,
                    "singer": [{"name": "周杰伦"}],
                    "pay": {"paydownload": 1},
                    "sizeflac": 55397039
                  }
                ]
              }
            }
        """.trimIndent()

        val tracks = QqSource.parseAlbumInfoBody(sample)
        assertEquals(2, tracks.size)
        assertEquals("001n4C3p1yv0FU#F000", tracks[0].id)
        assertEquals("flac", tracks[0].ext)
        assertEquals(33950377L, tracks[0].sizeBytes)
        assertEquals("000MkMni19ClKG", tracks[0].albumId)
        assertEquals("0039MnYb0qxYhV#", tracks[1].id)
        assertEquals("", tracks[1].ext)
        assertEquals(ProbeState.PROBING, tracks[1].probeState)
    }

    @Test
    fun albumGroupingMergesPackagingEditionsButKeepsLiveSeparate() {
        val tracks = listOf(
            SongTrack(id = "1", name = "晴天", artist = "周杰伦", album = "叶惠美", source = SourceId.KUWO, ext = "flac", sizeBytes = 40_000_000),
            SongTrack(id = "2", name = "以父之名", artist = "周杰伦", album = "叶惠美 (精装版)", source = SourceId.NETEASE, ext = "flac", sizeBytes = 35_000_000),
            SongTrack(id = "3", name = "东风破", artist = "周杰伦", album = "叶惠美 (Deluxe Edition)", source = SourceId.KUGOU, ext = "mp3", sizeBytes = 10_000_000),
            SongTrack(id = "4", name = "晴天 (Live)", artist = "周杰伦", album = "叶惠美 (Live)", source = SourceId.KUWO, ext = "flac", sizeBytes = 38_000_000)
        )
        val groups = TrackClassifier.groupByAlbum(tracks)
        assertEquals(2, groups.size)
        assertEquals("叶惠美", groups[0].title)
        assertEquals(3, groups[0].tracks.size)
        assertEquals("叶惠美 (Live)", groups[1].title)
        assertEquals(1, groups[1].tracks.size)
    }
}
