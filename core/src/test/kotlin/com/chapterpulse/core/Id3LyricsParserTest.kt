package com.chapterpulse.core

import com.chapterpulse.core.lyrics.Id3LyricsParser
import com.chapterpulse.core.model.LyricSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class Id3LyricsParserTest {

    @Test
    fun parsesId3v23WithUtf16MetadataSyltAndUslt() {
        val frames = ByteArrayOutputStream()
        frames.write(buildV23Frame("TIT2", utf16TextPayload("第1章 初入江湖")))
        frames.write(buildV23Frame("TALB", utf16TextPayload("剑来")))
        frames.write(buildV23Frame("TPE1", utf16TextPayload("烽火戏诸侯")))
        frames.write(buildV23Frame("TRCK", byteArrayOf(0x00) + "1/120".toByteArray(Charsets.ISO_8859_1)))
        frames.write(
            buildV23Frame(
                "SYLT",
                buildSyltUtf16Payload(
                    listOf(
                        1200L to "微风拂过青石板。",
                        4500L to "陈平安：请留步。",
                    ),
                ),
            ),
        )

        val frameBytes = frames.toByteArray()
        val tag = ByteArrayOutputStream()
        tag.write("ID3".toByteArray(Charsets.ISO_8859_1))
        tag.write(byteArrayOf(3, 0, 0)) // ID3v2.3.0
        tag.write(encodeSynchsafe(frameBytes.size))
        tag.write(frameBytes)

        val meta = Id3LyricsParser.parse(tag.toByteArray())
        assertEquals("第1章 初入江湖", meta.title)
        assertEquals("剑来", meta.album)
        assertEquals("烽火戏诸侯", meta.artist)
        assertEquals(1, meta.trackNumber)
        assertNotNull(meta.embeddedLyrics)
        assertEquals(LyricSource.EMBEDDED_SYLT, meta.embeddedLyrics!!.source)
        assertEquals(2, meta.embeddedLyrics!!.lines.size)
        assertEquals(1200L, meta.embeddedLyrics!!.lines[0].startMs)
        assertEquals("陈平安", meta.embeddedLyrics!!.lines[1].speaker)
        assertEquals("请留步。", meta.embeddedLyrics!!.lines[1].content)
    }

    @Test
    fun parsesUsltContainingEmbeddedLrc() {
        val lrcBody = "[00:03.00]旁白：天色渐暗。\n[00:06.50]林风：快走！\n"
        val usltPayload = ByteArrayOutputStream().apply {
            write(3) // UTF-8
            write("zho".toByteArray(Charsets.ISO_8859_1))
            write(0) // empty description terminator
            write(lrcBody.toByteArray(Charsets.UTF_8))
        }.toByteArray()

        val frame = buildV23Frame("USLT", usltPayload)
        val tag = ByteArrayOutputStream().apply {
            write("ID3".toByteArray(Charsets.ISO_8859_1))
            write(byteArrayOf(3, 0, 0))
            write(encodeSynchsafe(frame.size))
            write(frame)
        }.toByteArray()

        val meta = Id3LyricsParser.parse(tag)
        assertNotNull(meta.embeddedLyrics)
        assertEquals(LyricSource.EMBEDDED_USLT, meta.embeddedLyrics!!.source)
        assertEquals(2, meta.embeddedLyrics!!.lines.size)
        assertEquals(3000L, meta.embeddedLyrics!!.lines[0].startMs)
        assertEquals("林风", meta.embeddedLyrics!!.lines[1].speaker)
    }

    @Test
    fun parsesRealSampleMp3FromTextToVideoToolIfAvailable() {
        val sample = File("/home/nonoone/workFile/tempCode/tools/textToVideoTool/data/projects/prj_e030f46827/exports/001_第1章 正文.mp3")
        if (!sample.isFile) return
        sample.inputStream().use { stream ->
            val meta = Id3LyricsParser.parse(stream)
            assertEquals("第1章 正文", meta.title)
        }
    }

    private fun utf16TextPayload(text: String): ByteArray {
        return ByteArrayOutputStream().apply {
            write(1) // UTF-16 with BOM
            write(byteArrayOf(0xFF.toByte(), 0xFE.toByte()))
            write(text.toByteArray(Charsets.UTF_16LE))
        }.toByteArray()
    }

    private fun buildSyltUtf16Payload(entries: List<Pair<Long, String>>): ByteArray {
        return ByteArrayOutputStream().apply {
            write(1) // UTF-16 with BOM
            write("zho".toByteArray(Charsets.ISO_8859_1))
            write(2) // milliseconds
            write(1) // lyrics
            // description with BOM + null terminator
            write(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x00))
            for ((ms, text) in entries) {
                write(byteArrayOf(0xFF.toByte(), 0xFE.toByte()))
                write(text.toByteArray(Charsets.UTF_16LE))
                write(byteArrayOf(0x00, 0x00))
                write(encodeBigEndian32(ms.toInt()))
            }
        }.toByteArray()
    }

    private fun buildV23Frame(id: String, payload: ByteArray): ByteArray {
        return ByteArrayOutputStream().apply {
            write(id.toByteArray(Charsets.ISO_8859_1))
            write(encodeBigEndian32(payload.size))
            write(byteArrayOf(0, 0))
            write(payload)
        }.toByteArray()
    }

    private fun encodeBigEndian32(value: Int): ByteArray = byteArrayOf(
        ((value ushr 24) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        (value and 0xFF).toByte(),
    )

    private fun encodeSynchsafe(value: Int): ByteArray = byteArrayOf(
        ((value ushr 21) and 0x7F).toByte(),
        ((value ushr 14) and 0x7F).toByte(),
        ((value ushr 7) and 0x7F).toByte(),
        (value and 0x7F).toByte(),
    )
}
