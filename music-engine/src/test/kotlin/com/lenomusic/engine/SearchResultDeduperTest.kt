package com.lenomusic.engine

import com.lenomusic.engine.model.ProbeState
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.SourceId
import com.lenomusic.engine.search.SearchResultDeduper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchResultDeduperTest {

    @Test
    fun mergesCrossPlatformDuplicatesAndPicksHighestQualityLossless() {
        val qqMp3 = SongTrack(
            id = "qq1", name = "晴天", artist = "周杰伦", album = "叶惠美",
            durationSec = 269, ext = "mp3", sizeBytes = 4_300_000L,
            source = SourceId.QQ, coverUrl = "https://img/qq.jpg", probeState = ProbeState.READY
        )
        val kuwoFlac = SongTrack(
            id = "kw1", name = "晴天", artist = "周杰伦", album = "",
            durationSec = 269, ext = "flac", sizeBytes = 32_000_000L,
            source = SourceId.KUWO, coverUrl = "", probeState = ProbeState.READY
        )
        val neteaseFlacHiRes = SongTrack(
            id = "ne1", name = "晴天", artist = "周杰伦", album = "叶惠美",
            durationSec = 270, ext = "flac", sizeBytes = 68_000_000L,
            source = SourceId.NETEASE, coverUrl = "https://img/ne.jpg", probeState = ProbeState.READY
        )

        val result = SearchResultDeduper.dedupe(listOf(qqMp3, kuwoFlac, neteaseFlacHiRes))
        assertEquals(1, result.items.size)
        assertEquals(2, result.removedCount)
        assertEquals("ne1", result.items[0].primary.id)
        assertEquals(SourceId.NETEASE, result.items[0].primary.source)
        assertEquals(2, result.items[0].alternates.size)
        assertEquals("kw1", result.items[0].alternates[0].id)
    }

    @Test
    fun preservesDistinctVersionsAndDistinctArtists() {
        val studio = SongTrack(
            id = "1", name = "晴天", artist = "周杰伦", durationSec = 269,
            ext = "flac", sizeBytes = 30_000_000L, source = SourceId.QQ, probeState = ProbeState.READY
        )
        val live = SongTrack(
            id = "2", name = "晴天 (Live)", artist = "周杰伦", durationSec = 275,
            ext = "flac", sizeBytes = 31_000_000L, source = SourceId.NETEASE, probeState = ProbeState.READY
        )
        val cover = SongTrack(
            id = "3", name = "晴天", artist = "翻唱歌手", durationSec = 269,
            ext = "mp3", sizeBytes = 8_000_000L, source = SourceId.KUGOU, probeState = ProbeState.READY
        )
        val instrumental = SongTrack(
            id = "4", name = "晴天 (伴奏)", artist = "周杰伦", durationSec = 269,
            ext = "flac", sizeBytes = 29_000_000L, source = SourceId.KUWO, probeState = ProbeState.READY
        )

        val result = SearchResultDeduper.dedupe(listOf(studio, live, cover, instrumental))
        assertEquals(4, result.items.size)
        assertEquals(0, result.removedCount)
    }

    @Test
    fun prefersDownloadableTrackOverProbingAndBackfillsMissingCover() {
        val probingNoCover = SongTrack(
            id = "kg1", name = "平凡之路（电影主题曲）", artist = "朴树", album = "猎户星座",
            durationSec = 302, ext = "", sizeBytes = 0L,
            source = SourceId.KUGOU, coverUrl = "https://img/kg.jpg", probeState = ProbeState.PROBING
        )
        val readyFlacNoMeta = SongTrack(
            id = "kw2", name = "平凡之路(电影主题曲)", artist = "朴树", album = "",
            durationSec = 0, ext = "flac", sizeBytes = 35_000_000L,
            source = SourceId.KUWO, coverUrl = "", probeState = ProbeState.READY
        )

        val result = SearchResultDeduper.dedupe(listOf(probingNoCover, readyFlacNoMeta))
        assertEquals(1, result.items.size)
        assertEquals("kw2", result.items[0].primary.id)
        // Backfilled cover, album, and duration from merged alternate!
        assertEquals("https://img/kg.jpg", result.items[0].primary.coverUrl)
        assertEquals("猎户星座", result.items[0].primary.album)
        assertEquals(302, result.items[0].primary.durationSec)
    }

    @Test
    fun keepsTracksSeparateWhenDurationDiffersSignificantly() {
        val full = SongTrack(
            id = "a", name = "七里香", artist = "周杰伦", durationSec = 299,
            ext = "flac", sizeBytes = 35_000_000L, source = SourceId.QQ, probeState = ProbeState.READY
        )
        val shortCut = SongTrack(
            id = "b", name = "七里香", artist = "周杰伦", durationSec = 120,
            ext = "mp3", sizeBytes = 3_000_000L, source = SourceId.KUWO, probeState = ProbeState.READY
        )

        val result = SearchResultDeduper.dedupe(listOf(full, shortCut))
        assertEquals(2, result.items.size)
        assertTrue(result.removedCount == 0)
    }
}
