package com.lenomusic.engine

import com.lenomusic.engine.dedupe.CompletedTrackRecord
import com.lenomusic.engine.dedupe.DedupeHit
import com.lenomusic.engine.dedupe.DownloadDeduper
import com.lenomusic.engine.library.AudioQualityRank
import com.lenomusic.engine.library.LibraryAudioItem
import com.lenomusic.engine.library.LibraryMaintenanceEngine
import com.lenomusic.engine.matching.MatchTier
import com.lenomusic.engine.matching.TrackMatchScorer
import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.SourceId
import com.lenomusic.engine.playlist.MatchCandidate
import com.lenomusic.engine.playlist.PlaylistLinkFetcher
import com.lenomusic.engine.playlist.PlaylistListParser
import com.lenomusic.engine.playlist.PlaylistMatcher
import com.lenomusic.engine.template.NameTemplateEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Port of LenoMusic `test/test_import.leno` & `test/test_trial_clip.leno`:
 * Verifies playlist link/file parsing, match scoring, deduplication, templates, library grouping/recycle, and trial clips.
 */
class PlaylistImportAndLibraryTest {

    @Test
    fun playlistLinkIdentificationAndUrlExtraction() {
        val share = "分享歌单 https://music.163.com/#/playlist?id=123456789 （来自网易云）"
        assertEquals(listOf("https://music.163.com/#/playlist?id=123456789"), PlaylistLinkFetcher.extractUrls(share))

        val ne = PlaylistLinkFetcher.identify("https://music.163.com/#/playlist?id=123456789")
        assertEquals("netease", ne.platform)
        assertEquals("123456789", ne.playlistId)

        val qq = PlaylistLinkFetcher.identify("https://y.qq.com/n/ryqq/playlist/987654321")
        assertEquals("qq", qq.platform)
        assertEquals("987654321", qq.playlistId)

        val kg = PlaylistLinkFetcher.identify("https://www.kugou.com/yy/special/single/555666.html")
        assertEquals("kugou", kg.platform)
        assertEquals("555666", kg.playlistId)

        val kw = PlaylistLinkFetcher.identify("https://www.kuwo.cn/playlist_detail/111222")
        assertEquals("kuwo", kw.platform)
        assertTrue(kw.error.isNotEmpty())
    }

    @Test
    fun playlistListParserHandlesCsvM3uTxtAndFences() {
        val csvWithFence = """
            ```csv
            歌名,歌手,专辑,时长(秒),平台
            晴天,周杰伦,叶惠美,269,网易云
            夜曲,周杰伦,十一月的萧邦,3:46,QQ音乐
            ```
        """.trimIndent()
        val csvRows = PlaylistListParser.parseText(csvWithFence, "list.csv")
        assertEquals(2, csvRows.size)
        assertEquals("晴天", csvRows[0].title)
        assertEquals("netease", csvRows[0].platform)
        assertEquals(226, csvRows[1].durationSec)
        assertEquals("qq", csvRows[1].platform)

        val m3u = """
            #EXTM3U
            #PLAYLIST:我的最爱
            #EXTINF:269,周杰伦 - 晴天
            #EXTALB:叶惠美
            晴天.flac
        """.trimIndent()
        val m3uRows = PlaylistListParser.parseText(m3u)
        assertEquals(1, m3uRows.size)
        assertEquals("晴天", m3uRows[0].title)
        assertEquals("周杰伦", m3uRows[0].artist)
        assertEquals("叶惠美", m3uRows[0].album)
        assertEquals("我的最爱", m3uRows[0].playlistName)

        val txt = """
            # comment
            晴天 - 周杰伦 | 叶惠美 | 269 | 晴天.flac
            后来 - 刘若英
        """.trimIndent()
        val txtRows = PlaylistListParser.parseText(txt)
        assertEquals(2, txtRows.size)
        assertEquals("刘若英", txtRows[1].artist)
    }

    @Test
    fun matchScorerRespectsWordBoundariesAndVersionMismatchCap() {
        // Word boundaries: "Discover" should NOT trigger "cover", "Alive" should NOT trigger "live"
        assertTrue(TrackMatchScorer.versionTags("Song (Discover)").isEmpty())
        assertTrue(TrackMatchScorer.versionTags("Stay (Alive)").isEmpty())
        assertEquals(listOf("live"), TrackMatchScorer.versionTags("晴天 (Live)"))
        assertEquals("晴天", TrackMatchScorer.coreTitle("晴天 (Live)"))

        val exactScore = TrackMatchScorer.score("晴天", "周杰伦", "叶惠美", 269, "晴天", "周杰伦", "叶惠美", 269)
        assertEquals(100, exactScore)
        assertEquals(MatchTier.HIGH, TrackMatchScorer.tier(exactScore, hasArtist = true, isTie = false))

        // Studio vs Live must be capped <= 69 (never auto-checked)
        val liveMismatch = TrackMatchScorer.score("晴天", "周杰伦", "", 269, "晴天 (Live)", "周杰伦", "", 270)
        assertTrue(liveMismatch <= 69)

        // Missing artist caps tier to <= 69 (LOW)
        assertEquals(MatchTier.LOW, TrackMatchScorer.tier(90, hasArtist = false, isTie = false))

        // Cross-source same song is NOT an ambiguous tie
        val c1 = MatchCandidate(95, SongTrack(id = "1", name = "晴天", artist = "周杰伦", ext = "flac", source = SourceId.QQ))
        val c2 = MatchCandidate(95, SongTrack(id = "2", name = "晴天", artist = "周杰伦", ext = "mp3", source = SourceId.NETEASE))
        assertFalse(PlaylistMatcher.isTie(listOf(c1, c2)))
    }

    @Test
    fun deduperDetectsExactCoreAndFuzzyDuplicates() {
        val index = DownloadDeduper.buildIndex(
            records = listOf(
                CompletedTrackRecord("晴天", "周杰伦", "qq", "0039MnYb0qxYhV", "/fake/1.flac"),
                CompletedTrackRecord("平凡之路（电影主题曲）", "朴树", "netease", "28815250", "/fake/2.flac")
            ),
            verifyFileExists = false
        )
        assertEquals(DedupeHit.EXACT, DownloadDeduper.checkHit(index, "晴天", "周杰伦", "qq", "0039MnYb0qxYhV"))
        assertEquals(DedupeHit.SAME, DownloadDeduper.checkHit(index, "晴天", "周杰伦", "kuwo", "999"))
        // Live version is NOT a duplicate of studio version
        assertEquals(DedupeHit.NONE, DownloadDeduper.checkHit(index, "晴天 (Live)", "周杰伦", "kuwo", "888"))
        // Different artist cover is NOT a duplicate
        assertEquals(DedupeHit.NONE, DownloadDeduper.checkHit(index, "晴天", "翻唱歌手", "kuwo", "777"))
        // Fuzzy similarity >= 85
        assertEquals(DedupeHit.SAME, DownloadDeduper.checkHit(index, "平凡之路(电影主题曲)", "朴树", "kuwo", "666"))
    }

    @Test
    fun nameTemplateValidatesRendersAndSanitizesReservedNames() {
        assertEquals("", NameTemplateEngine.validate("{track:02} {title} - {artist} [{quality}]"))
        assertTrue(NameTemplateEngine.validate("{unknown}").isNotEmpty())
        assertTrue(NameTemplateEngine.validate("{title").isNotEmpty())

        val ctx = mapOf(
            "title" to "晴天",
            "artist" to "周杰伦",
            "album" to "叶惠美",
            "quality" to "",
            "track" to "3"
        )
        assertEquals("03 晴天 - 周杰伦", NameTemplateEngine.renderFileName("{track:02} {title} - {artist} [{quality}]", ctx, "fallback"))
        assertEquals("周杰伦/叶惠美", NameTemplateEngine.renderSubdir("{artist}/{album}", ctx))
        assertEquals("_CON", NameTemplateEngine.sanitize("CON"))
        assertEquals("abc", NameTemplateEngine.sanitize("abc..."))
    }

    @Test
    fun libraryMaintenanceGroupsDuplicatesRecyclesAndChecksHealth() {
        val tmpDir = kotlin.io.path.createTempDirectory("lib_maint_test").toFile()
        try {
            val f1 = File(tmpDir, "晴天 - 周杰伦.flac").apply { writeBytes(ByteArray(40_000_000 / 1000)) }
            val f2 = File(tmpDir, "晴天 - 周杰伦.mp3").apply { writeBytes(ByteArray(4_000_000 / 1000)) }
            val items = listOf(
                LibraryAudioItem(f1.absolutePath, "晴天", "周杰伦", "叶惠美", "flac", 30_000_000L, 269, 44_100, AudioQualityRank.LOSSLESS),
                LibraryAudioItem(f2.absolutePath, "晴天", "周杰伦", "叶惠美", "mp3", 4_300_000L, 269, 44_100, AudioQualityRank.LOW)
            )
            val marked = LibraryMaintenanceEngine.groupAndMarkKeeps(items)
            val groups = LibraryMaintenanceEngine.extractDuplicateGroups(marked)
            assertEquals(1, groups.size)
            assertEquals(f1.absolutePath, groups[0].keepItem?.path)
            assertEquals(1, groups[0].removableItems.size)
            assertEquals(f2.absolutePath, groups[0].removableItems[0].path)

            val recycled = LibraryMaintenanceEngine.moveToRecycle(tmpDir, f2)
            assertNotNull(recycled)
            assertTrue(recycled!!.exists())
            assertFalse(f2.exists())
            assertTrue(recycled.absolutePath.contains(".recycle"))

            val issues = LibraryMaintenanceEngine.runHealthCheck(marked)
            assertTrue(issues.any { it.issue == "重复文件" })
            assertTrue(issues.any { it.issue == "音质偏低" })
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun trialClipDetectionMatchesLenoMusicThresholds() {
        // 240s song with only 500KB mp3 -> trial clip (< 240 * 5500 = 1,320,000)
        assertTrue(FormatUtils.isTrialClip(240, 500_000L, "mp3"))
        // 240s song with 3.8MB mp3 -> full song
        assertFalse(FormatUtils.isTrialClip(240, 3_800_000L, "mp3"))
        // 240s song with 2MB flac -> trial clip (< 240 * 20000 = 4,800,000)
        assertTrue(FormatUtils.isTrialClip(240, 2_000_000L, "flac"))
        // 240s song with 28MB flac -> full song
        assertFalse(FormatUtils.isTrialClip(240, 28_000_000L, "flac"))
        // Unknown duration (0) -> never false positive
        assertFalse(FormatUtils.isTrialClip(0, 500_000L, "mp3"))
    }
}
