package com.chapterpulse.core.lyrics

import com.chapterpulse.core.model.LyricLine
import com.chapterpulse.core.model.LyricSource
import com.chapterpulse.core.model.ParsedLyrics

object SrtParser {

    private val TIME_RANGE_REGEX = Regex(
        """(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})""",
    )
    private val HTML_TAG_REGEX = Regex("""<[^>]+>|\{\\[^}]+\}""")

    fun parseBytes(bytes: ByteArray): ParsedLyrics {
        return parse(TextEncodingDecoder.decode(bytes))
    }

    fun parse(rawText: String): ParsedLyrics {
        if (rawText.isBlank()) {
            return ParsedLyrics(lines = emptyList(), source = LyricSource.NONE)
        }

        val normalized = rawText
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace('\r', '\n')

        val lines = mutableListOf<LyricLine>()
        val rawLines = normalized.split('\n')
        var idx = 0

        while (idx < rawLines.size) {
            val current = rawLines[idx].trim()
            val timeMatch = TIME_RANGE_REGEX.find(current)
            if (timeMatch == null) {
                idx++
                continue
            }

            val startMs = parseTimestamp(
                timeMatch.groupValues[1],
                timeMatch.groupValues[2],
                timeMatch.groupValues[3],
                timeMatch.groupValues[4],
            )
            val endMs = parseTimestamp(
                timeMatch.groupValues[5],
                timeMatch.groupValues[6],
                timeMatch.groupValues[7],
                timeMatch.groupValues[8],
            )

            idx++
            val textParts = mutableListOf<String>()
            while (idx < rawLines.size && rawLines[idx].isNotBlank()) {
                val cleaned = rawLines[idx].replace(HTML_TAG_REGEX, "").trim()
                if (cleaned.isNotEmpty()) {
                    textParts.add(cleaned)
                }
                idx++
            }

            val combined = textParts.joinToString(" ").trim()
            if (combined.isNotEmpty()) {
                val (speaker, content) = LyricSyncEngine.splitSpeaker(combined)
                lines.add(
                    LyricLine(
                        startMs = startMs,
                        endMs = endMs.coerceAtLeast(startMs),
                        text = combined,
                        speaker = speaker,
                        content = content,
                    ),
                )
            }
        }

        val sorted = lines.sortedBy { it.startMs }
        return ParsedLyrics(
            lines = sorted,
            source = if (sorted.isEmpty()) LyricSource.NONE else LyricSource.EXTERNAL_SRT,
        )
    }

    private fun parseTimestamp(h: String, m: String, s: String, msRaw: String): Long {
        val hours = h.toLongOrNull() ?: 0L
        val minutes = m.toLongOrNull() ?: 0L
        val seconds = s.toLongOrNull() ?: 0L
        val millis = when (msRaw.length) {
            1 -> (msRaw.toLongOrNull() ?: 0L) * 100L
            2 -> (msRaw.toLongOrNull() ?: 0L) * 10L
            else -> msRaw.take(3).toLongOrNull() ?: 0L
        }
        return hours * 3_600_000L + minutes * 60_000L + seconds * 1_000L + millis
    }
}
