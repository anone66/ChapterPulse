package com.chapterpulse.core.lyrics

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * 智能字幕/歌词文本编码检测器：
 * 自动识别 UTF-8 BOM、UTF-16 LE/BE、严格 UTF-8 与 GB18030 / GBK，彻底避免中文歌词乱码。
 */
object TextEncodingDecoder {

    private val GB18030: Charset = runCatching { Charset.forName("GB18030") }
        .getOrElse { Charset.forName("GBK") }

    fun decode(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""

        // 1. BOM checks
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }

        // 2. Strict UTF-8 validation
        val strictUtf8 = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        }.getOrNull()
        if (strictUtf8 != null) return strictUtf8

        // 3. Fallback to GB18030 / GBK (common in Chinese LRC/SRT files)
        return runCatching { String(bytes, GB18030) }
            .getOrElse { String(bytes, Charsets.UTF_8) }
    }
}
