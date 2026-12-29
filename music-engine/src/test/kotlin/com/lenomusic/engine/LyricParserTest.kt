package com.lenomusic.engine

import com.lenomusic.engine.lyric.LyricParser
import com.lenomusic.engine.model.LyricGapStage
import com.lenomusic.engine.model.LyricMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricParserTest {

    @Test
    fun mergeNeteaseTranslationAlignsTimestamps() {
        val orig = "[00:10.00]Hello world\n[00:15.50]Second line"
        val trans = "[00:10.00]你好世界\n[00:15.50]第二行"
        val merged = LyricParser.composeLrc(orig, trans, LyricMode.BOTH)
        val doc = LyricParser.parse(merged)

        assertEquals(2, doc.lines.size)
        assertTrue(doc.hasTranslation)
        assertEquals("Hello world", doc.lines[0].text)
        assertEquals("你好世界", doc.lines[0].translation)
        assertEquals("Second line", doc.lines[1].text)
        assertEquals("第二行", doc.lines[1].translation)
    }

    @Test
    fun parseKuwoLrcxExtractsWordsAndTranslation() {
        val lrcx = """
            [00:05.00]<0,300>故<300,300>事<600,400>的小黄花
            [00:05.00]<0,0>Little yellow flower of the story
            [00:18.00]<0,500>从出生那年就飘着
        """.trimIndent()
        val doc = LyricParser.parse(rawText = "", rawLrcx = lrcx)
        assertTrue(doc.hasWordTiming)
        assertTrue(doc.hasTranslation)
        assertEquals(2, doc.lines.size)
        assertEquals("故事的小黄花", doc.lines[0].text)
        assertEquals("Little yellow flower of the story", doc.lines[0].translation)
        assertEquals(3, doc.lines[0].words.size)
        assertEquals("故", doc.lines[0].words[0].text)
        assertEquals(5_000L, doc.lines[0].words[0].startMs)
        assertEquals(5_300L, doc.lines[0].words[1].startMs)

        // Clean LRC strips <...> tags
        val clean = LyricParser.stripAngleTagsText(lrcx)
        assertTrue(!clean.contains("<0,300>"))
        assertTrue(clean.contains("[00:05.00]故事的小黄花"))
    }

    @Test
    fun detectIntroAndInterludeStages() {
        val doc = LyricParser.parse("[00:05.00]第一句\n[00:20.00]第二句")
        assertEquals(LyricGapStage.INTRO, LyricParser.detectGapStage(doc.lines, 1_000L))
        assertEquals(LyricGapStage.NONE, LyricParser.detectGapStage(doc.lines, 4_000L))
        assertEquals(LyricGapStage.NONE, LyricParser.detectGapStage(doc.lines, 6_000L))
        assertEquals(LyricGapStage.INTERLUDE, LyricParser.detectGapStage(doc.lines, 10_000L))
        assertEquals(LyricGapStage.NONE, LyricParser.detectGapStage(doc.lines, 16_000L))
    }
}
