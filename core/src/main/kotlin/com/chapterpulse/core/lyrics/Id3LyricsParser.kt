package com.chapterpulse.core.lyrics

import com.chapterpulse.core.model.Id3Metadata
import com.chapterpulse.core.model.LyricLine
import com.chapterpulse.core.model.LyricSource
import com.chapterpulse.core.model.ParsedLyrics
import java.io.InputStream
import java.nio.charset.Charset

/**
 * 纯 Kotlin ID3v2.3 / ID3v2.4 解析器：
 * 完整解析 `textToVideoTool` 写入的 `TIT2`/`TPE1`/`TALB`/`TRCK` 元数据，
 * 以及 `SYLT`（毫秒级同步歌词帧）与 `USLT`（内嵌 LRC 歌词文本帧）。
 */
object Id3LyricsParser {

    private const val MAX_TAG_BYTES = 16 * 1024 * 1024 // 16 MB safety guard

    fun parse(input: InputStream): Id3Metadata {
        val header = ByteArray(10)
        if (!readFully(input, header)) return Id3Metadata()
        if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) {
            return Id3Metadata()
        }

        val majorVersion = header[3].toInt() and 0xFF
        if (majorVersion != 3 && majorVersion != 4) return Id3Metadata()

        val flags = header[5].toInt() and 0xFF
        val tagSize = readSynchsafeInt(header, 6)
        if (tagSize <= 0 || tagSize > MAX_TAG_BYTES) return Id3Metadata()

        val body = ByteArray(tagSize)
        if (!readFully(input, body)) return Id3Metadata()

        return parseTagBody(majorVersion, flags, body)
    }

    fun parse(bytes: ByteArray): Id3Metadata {
        if (bytes.size < 10) return Id3Metadata()
        if (bytes[0] != 'I'.code.toByte() || bytes[1] != 'D'.code.toByte() || bytes[2] != '3'.code.toByte()) {
            return Id3Metadata()
        }
        val majorVersion = bytes[3].toInt() and 0xFF
        if (majorVersion != 3 && majorVersion != 4) return Id3Metadata()
        val flags = bytes[5].toInt() and 0xFF
        val tagSize = readSynchsafeInt(bytes, 6)
        if (tagSize <= 0 || 10 + tagSize > bytes.size) return Id3Metadata()
        val body = bytes.copyOfRange(10, 10 + tagSize)
        return parseTagBody(majorVersion, flags, body)
    }

    private fun parseTagBody(majorVersion: Int, headerFlags: Int, rawBody: ByteArray): Id3Metadata {
        val tagUnsync = (headerFlags and 0x80) != 0
        val hasExtHeader = (headerFlags and 0x40) != 0

        val body = if (tagUnsync && majorVersion == 3) removeUnsync(rawBody) else rawBody
        var offset = 0

        if (hasExtHeader && body.size >= 4) {
            val extSize = if (majorVersion == 4) {
                readSynchsafeInt(body, 0)
            } else {
                readBigEndianInt(body, 0) + 4
            }
            if (extSize in 4..body.size) {
                offset += extSize
            }
        }

        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var trackNumber: Int? = null
        var syltLyrics: ParsedLyrics? = null
        var usltLyrics: ParsedLyrics? = null

        while (offset + 10 <= body.size) {
            // Padding reached
            if (body[offset] == 0.toByte()) break

            val frameId = String(body, offset, 4, Charsets.ISO_8859_1)
            if (!frameId.all { it in 'A'..'Z' || it in '0'..'9' }) break

            val frameSize = if (majorVersion == 4) {
                readSynchsafeInt(body, offset + 4)
            } else {
                readBigEndianInt(body, offset + 4)
            }
            val frameFlagsLow = body[offset + 9].toInt() and 0xFF
            offset += 10

            if (frameSize <= 0 || offset + frameSize > body.size) break

            var payload = body.copyOfRange(offset, offset + frameSize)
            offset += frameSize

            if (majorVersion == 4) {
                val frameUnsync = (frameFlagsLow and 0x02) != 0
                val hasDataLength = (frameFlagsLow and 0x01) != 0
                if (frameUnsync) {
                    payload = removeUnsync(payload)
                }
                if (hasDataLength && payload.size >= 4) {
                    payload = payload.copyOfRange(4, payload.size)
                }
            }

            when (frameId) {
                "TIT2" -> decodeTextFrame(payload)?.takeIf { it.isNotEmpty() }?.let { title = it }
                "TPE1" -> decodeTextFrame(payload)?.takeIf { it.isNotEmpty() }?.let { artist = it }
                "TALB" -> decodeTextFrame(payload)?.takeIf { it.isNotEmpty() }?.let { album = it }
                "TRCK" -> decodeTextFrame(payload)?.substringBefore('/')?.trim()?.toIntOrNull()?.let { trackNumber = it }
                "SYLT" -> if (syltLyrics == null) {
                    parseSyltFrame(payload)?.takeIf { !it.isEmpty }?.let { syltLyrics = it }
                }
                "USLT" -> if (usltLyrics == null) {
                    parseUsltFrame(payload)?.takeIf { !it.isEmpty }?.let { usltLyrics = it }
                }
            }
        }

        val embedded = syltLyrics ?: usltLyrics
        return Id3Metadata(
            title = title,
            artist = artist,
            album = album,
            trackNumber = trackNumber,
            embeddedLyrics = embedded?.copy(
                title = embedded.title ?: title,
                artist = embedded.artist ?: artist,
                album = embedded.album ?: album,
            ),
        )
    }

    private fun decodeTextFrame(payload: ByteArray): String? {
        if (payload.isEmpty()) return null
        val encoding = payload[0].toInt() and 0xFF
        val decoded = decodeString(payload, 1, payload.size, encoding)
        return decoded.trim('\u0000', ' ', '\t', '\r', '\n')
    }

    /**
     * SYLT layout:
     * [0] encoding (0..3)
     * [1..3] language (3 bytes)
     * [4] timestamp format (1 = MPEG frames, 2 = milliseconds)
     * [5] content type
     * [6..] null-terminated content descriptor
     * Repeated: null-terminated text + 4-byte big-endian timestamp
     */
    private fun parseSyltFrame(payload: ByteArray): ParsedLyrics? {
        if (payload.size < 8) return null
        val encoding = payload[0].toInt() and 0xFF
        val timestampFormat = payload[4].toInt() and 0xFF
        // Only millisecond timestamps (format == 2) are reliable without frame-rate table
        if (timestampFormat != 2) return null

        val termLen = terminatorLength(encoding)
        var pos = 6
        val descEnd = findTerminator(payload, pos, termLen)
        if (descEnd < 0) return null
        pos = descEnd + termLen

        val entries = mutableListOf<Pair<Long, String>>()
        while (pos < payload.size) {
            val textEnd = findTerminator(payload, pos, termLen)
            if (textEnd < 0 || textEnd + termLen + 4 > payload.size) break
            val rawText = decodeString(payload, pos, textEnd, encoding)
                .replace("\r\n", " ")
                .replace('\n', ' ')
                .trim()
            val tsPos = textEnd + termLen
            val timestampMs = readUnsignedBigEndianInt(payload, tsPos)
            if (rawText.isNotEmpty()) {
                entries.add(timestampMs to rawText)
            }
            pos = tsPos + 4
        }

        if (entries.isEmpty()) return null
        val sorted = entries.sortedBy { it.first }
        val lines = sorted.mapIndexed { idx, (startMs, text) ->
            val nextStart = sorted.getOrNull(idx + 1)?.first
            val (speaker, content) = LyricSyncEngine.splitSpeaker(text)
            LyricLine(
                startMs = startMs,
                endMs = nextStart?.takeIf { it > startMs },
                text = text,
                speaker = speaker,
                content = content,
            )
        }
        return ParsedLyrics(lines = lines, source = LyricSource.EMBEDDED_SYLT)
    }

    /**
     * USLT layout:
     * [0] encoding (0..3)
     * [1..3] language (3 bytes)
     * [4..] null-terminated content descriptor + lyrics text
     */
    private fun parseUsltFrame(payload: ByteArray): ParsedLyrics? {
        if (payload.size < 6) return null
        val encoding = payload[0].toInt() and 0xFF
        val termLen = terminatorLength(encoding)
        val descEnd = findTerminator(payload, 4, termLen)
        if (descEnd < 0) return null
        val textStart = descEnd + termLen
        if (textStart >= payload.size) return null

        val lyricsText = decodeString(payload, textStart, payload.size, encoding).trim('\u0000')
        if (lyricsText.isBlank()) return null

        // If USLT contains LRC timestamps (as written by textToVideoTool), parse as timed lyrics
        val parsedLrc = LrcParser.parse(lyricsText, source = LyricSource.EMBEDDED_USLT)
        if (!parsedLrc.isEmpty) {
            return parsedLrc
        }

        // Otherwise expose plain static lines so user can still read full text
        val plainLines = lyricsText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { line ->
                val (speaker, content) = LyricSyncEngine.splitSpeaker(line)
                LyricLine(startMs = 0L, endMs = null, text = line, speaker = speaker, content = content)
            }
            .toList()
        if (plainLines.isEmpty()) return null
        return ParsedLyrics(lines = plainLines, source = LyricSource.EMBEDDED_USLT)
    }

    private fun terminatorLength(encoding: Int): Int = if (encoding == 1 || encoding == 2) 2 else 1

    private fun findTerminator(data: ByteArray, start: Int, termLen: Int): Int {
        if (termLen == 1) {
            for (i in start until data.size) {
                if (data[i] == 0.toByte()) return i
            }
            return -1
        }
        var i = start
        while (i + 1 < data.size) {
            if (data[i] == 0.toByte() && data[i + 1] == 0.toByte()) return i
            i += 2
        }
        return -1
    }

    private fun decodeString(data: ByteArray, start: Int, end: Int, encoding: Int): String {
        if (start >= end) return ""
        val len = end - start
        return when (encoding) {
            0 -> String(data, start, len, Charsets.ISO_8859_1)
            1 -> decodeUtf16WithBom(data, start, len)
            2 -> String(data, start, len, Charsets.UTF_16BE)
            3 -> String(data, start, len, Charsets.UTF_8)
            else -> TextEncodingDecoder.decode(data.copyOfRange(start, end))
        }
    }

    private fun decodeUtf16WithBom(data: ByteArray, start: Int, len: Int): String {
        if (len >= 2) {
            val b0 = data[start].toInt() and 0xFF
            val b1 = data[start + 1].toInt() and 0xFF
            if (b0 == 0xFF && b1 == 0xFE) {
                return String(data, start + 2, len - 2, Charsets.UTF_16LE)
            }
            if (b0 == 0xFE && b1 == 0xFF) {
                return String(data, start + 2, len - 2, Charsets.UTF_16BE)
            }
        }
        return String(data, start, len, Charset.forName("UTF-16"))
    }

    private fun removeUnsync(data: ByteArray): ByteArray {
        val out = ByteArray(data.size)
        var outIdx = 0
        var i = 0
        while (i < data.size) {
            out[outIdx++] = data[i]
            if ((data[i].toInt() and 0xFF) == 0xFF && i + 1 < data.size && data[i + 1] == 0.toByte()) {
                i += 2
            } else {
                i++
            }
        }
        return out.copyOf(outIdx)
    }

    private fun readSynchsafeInt(data: ByteArray, offset: Int): Int {
        return ((data[offset].toInt() and 0x7F) shl 21) or
            ((data[offset + 1].toInt() and 0x7F) shl 14) or
            ((data[offset + 2].toInt() and 0x7F) shl 7) or
            (data[offset + 3].toInt() and 0x7F)
    }

    private fun readBigEndianInt(data: ByteArray, offset: Int): Int {
        return ((data[offset].toInt() and 0xFF) shl 24) or
            ((data[offset + 1].toInt() and 0xFF) shl 16) or
            ((data[offset + 2].toInt() and 0xFF) shl 8) or
            (data[offset + 3].toInt() and 0xFF)
    }

    private fun readUnsignedBigEndianInt(data: ByteArray, offset: Int): Long {
        return ((data[offset].toLong() and 0xFFL) shl 24) or
            ((data[offset + 1].toLong() and 0xFFL) shl 16) or
            ((data[offset + 2].toLong() and 0xFFL) shl 8) or
            (data[offset + 3].toLong() and 0xFFL)
    }

    private fun readFully(input: InputStream, buffer: ByteArray): Boolean {
        var total = 0
        while (total < buffer.size) {
            val read = input.read(buffer, total, buffer.size - total)
            if (read < 0) return false
            total += read
        }
        return true
    }
}
