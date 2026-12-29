package com.lenomusic.engine

import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.TrackClassifier
import com.lenomusic.engine.model.TrackLanguage
import org.junit.Assert.assertEquals
import org.junit.Test

class TrackClassifierTest {

    @Test
    fun detectsChineseEnglishJapaneseKoreanAndInstrumental() {
        val zh = SongTrack(id = "1", name = "兰亭序", artist = "周杰伦", album = "魔杰座")
        val en = SongTrack(id = "2", name = "Love Story", artist = "Taylor Swift", album = "Fearless")
        val ja = SongTrack(id = "3", name = "夜に駆ける", artist = "YOASOBI", album = "THE BOOK")
        val ko = SongTrack(id = "4", name = "밤편지", artist = "IU", album = "Palette")
        val inst = SongTrack(id = "5", name = "晴天 (钢琴纯享版)", artist = "纯音乐", album = "轻音乐")

        assertEquals(TrackLanguage.CHINESE, TrackClassifier.detectLanguage(zh))
        assertEquals(TrackLanguage.ENGLISH, TrackClassifier.detectLanguage(en))
        assertEquals(TrackLanguage.JAPANESE, TrackClassifier.detectLanguage(ja))
        assertEquals(TrackLanguage.KOREAN, TrackClassifier.detectLanguage(ko))
        assertEquals(TrackLanguage.INSTRUMENTAL, TrackClassifier.detectLanguage(inst))
    }

    @Test
    fun groupsByAlbumAndSplitsCollabArtists() {
        val tracks = listOf(
            SongTrack(id = "1", name = "兰亭序", artist = "周杰伦", album = "魔杰座", ext = "flac", localPath = "/a/1.flac"),
            SongTrack(id = "2", name = "稻香", artist = "周杰伦", album = "魔杰座", ext = "flac", localPath = "/a/2.flac"),
            SongTrack(id = "3", name = "千里之外", artist = "周杰伦/费玉清", album = "依然范特西", ext = "flac", localPath = "/a/3.flac")
        )
        val albums = TrackClassifier.groupByAlbum(tracks)
        assertEquals(2, albums.size)
        assertEquals("魔杰座", albums[0].title)
        assertEquals(2, albums[0].tracks.size)

        val artists = TrackClassifier.groupByArtist(tracks)
        assertEquals(2, artists.size)
        assertEquals("周杰伦", artists[0].name)
        assertEquals(3, artists[0].tracks.size)
        assertEquals("费玉清", artists[1].name)
        assertEquals(1, artists[1].tracks.size)
    }

    @Test
    fun groupsByPlaylistAndKeepsStandaloneEmptyOut() {
        val tracks = listOf(
            SongTrack(id = "1", name = "Your Hand in Mine", artist = "Explosions In The Sky", playlistName = "器乐后摇", ext = "flac", sizeBytes = 100_000_000L),
            SongTrack(id = "2", name = "破晓", artist = "惘闻", playlistName = "器乐后摇", ext = "flac", sizeBytes = 120_000_000L),
            SongTrack(id = "3", name = "晴天", artist = "周杰伦", album = "叶惠美", playlistName = "", ext = "flac", sizeBytes = 50_000_000L)
        )
        val playlists = TrackClassifier.groupByPlaylist(tracks)
        assertEquals(1, playlists.size)
        assertEquals("器乐后摇", playlists[0].name)
        assertEquals(2, playlists[0].tracks.size)
        assertEquals(220_000_000L, playlists[0].totalSizeBytes)
        assertEquals(true, playlists[0].hasLossless)
    }
}
