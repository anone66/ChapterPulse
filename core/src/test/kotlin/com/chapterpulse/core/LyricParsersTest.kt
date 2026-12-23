package com.chapterpulse.core

import com.chapterpulse.core.lyrics.LrcParser
import com.chapterpulse.core.lyrics.LyricSyncEngine
import com.chapterpulse.core.lyrics.SrtParser
import com.chapterpulse.core.model.LyricSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.charset.Charset

class LyricParsersTest {

    @Test
    fun parsesNovelVoiceLrcWithSpeakerAndMetadata() {
        val lrc = """
            [ti:第一章 破庙]
            [ar:烽火]
            [al:雪中]
            [by:NovelVoice Studio]
            [00:01.00]雨夜，破庙的木门被人一脚踹开。
            [00:05.50]林风：谁在那里？
            [00:08.250]苏婉：是我，别紧张。
        """.trimIndent()

        val parsed = LrcParser.parse(lrc)
        assertEquals(LyricSource.EXTERNAL_LRC, parsed.source)
        assertEquals("第一章 破庙", parsed.title)
        assertEquals("烽火", parsed.artist)
        assertEquals("雪中", parsed.album)
        assertEquals(3, parsed.lines.size)

        assertEquals(1000L, parsed.lines[0].startMs)
        assertNull(parsed.lines[0].speaker)
        assertEquals("林风", parsed.lines[1].speaker)
        assertEquals("谁在那里？", parsed.lines[1].content)
        assertEquals(8250L, parsed.lines[2].startMs)

        // Sync lookup checks
        assertEquals(-1, LyricSyncEngine.findActiveLineIndex(parsed.lines, 500L))
        assertEquals(0, LyricSyncEngine.findActiveLineIndex(parsed.lines, 1000L))
        assertEquals(0, LyricSyncEngine.findActiveLineIndex(parsed.lines, 5499L))
        assertEquals(1, LyricSyncEngine.findActiveLineIndex(parsed.lines, 5500L))
        assertEquals(2, LyricSyncEngine.findActiveLineIndex(parsed.lines, 9000L))
    }

    @Test
    fun decodesGbkEncodedLrcWithoutMojibake() {
        val gbkBytes = "[00:02.00]林风：测试中文GBK编码。\n".toByteArray(Charset.forName("GBK"))
        val parsed = LrcParser.parseBytes(gbkBytes)
        assertEquals(1, parsed.lines.size)
        assertEquals("林风", parsed.lines[0].speaker)
        assertEquals("测试中文GBK编码。", parsed.lines[0].content)
    }

    @Test
    fun parsesSrtSubtitlesWithTagsAndMultiLine() {
        val srt = """
            1
            00:00:01,000 --> 00:00:04,200
            <i>雨夜，破庙的木门</i>
            被人一脚踹开。

            2
            00:00:04,500 --> 00:00:07,000
            林风：谁在那里？
        """.trimIndent()

        val parsed = SrtParser.parse(srt)
        assertEquals(LyricSource.EXTERNAL_SRT, parsed.source)
        assertEquals(2, parsed.lines.size)
        assertEquals(1000L, parsed.lines[0].startMs)
        assertEquals(4200L, parsed.lines[0].endMs)
        assertEquals("雨夜，破庙的木门 被人一脚踹开。", parsed.lines[0].text)
        assertEquals("林风", parsed.lines[1].speaker)
        assertEquals("谁在那里？", parsed.lines[1].content)
    }

    @Test
    fun doesNotMisclassifyTimeAsSpeaker() {
        val (speaker, content) = LyricSyncEngine.splitSpeaker("12:30 列车准时发车")
        assertNull(speaker)
        assertEquals("12:30 列车准时发车", content)
    }
}
