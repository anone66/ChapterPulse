package com.chapterpulse.core.lyrics

import com.chapterpulse.core.model.LyricLine
import com.chapterpulse.core.model.LyricSource
import com.chapterpulse.core.model.ParsedLyrics

object LrcParser {

    private val TIMESTAMP_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?\]""")
    private val META_TAG_REGEX = Regex("""^\[(ti|ar|al|by|offset):(.*)\]$""", RegexOption.IGNORE_CASE)

    fun parseBytes(bytes: ByteArray, source: LyricSource = LyricSource.EXTERNAL_LRC): ParsedLyrics {
        return parse(TextEncodingDecoder.decode(bytes), source)
    }

    fun parse(rawText: String, source: LyricSource = LyricSource.EXTERNAL_LRC): ParsedLyrics {
        if (rawText.isBlank()) {
            return ParsedLyrics(lines = emptyList(), source = LyricSource.NONE)
        }

        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var offsetMs = 0L

        val rawEntries = mutableListOf<Pair<Long, String>>()

        rawText.lineSequence().forEach { originalLine ->
            val line = originalLine.trim().removePrefix("\uFEFF")
            if (line.isEmpty()) return@forEach

            val timestamps = TIMESTAMP_REGEX.findAll(line).toList()
            if (timestamps.isEmpty()) {
                val metaMatch = META_TAG_REGEX.matchEntire(line)
                if (metaMatch != null) {
                    val key = metaMatch.groupValues[1].lowercase()
                    val value = metaMatch.groupValues[2].trim()
                    when (key) {
                        "ti" -> if (value.isNotEmpty()) title = value
                        "ar" -> if (value.isNotEmpty()) artist = value
                        "al" -> if (value.isNotEmpty()) album = value
                        "offset" -> offsetMs = value.toLongOrNull() ?: 0L
                    }
                }
                return@forEach
            }

            val contentText = line.replace(TIMESTAMP_REGEX, "").trim()
            if (contentText.isEmpty()) return@forEach

            for (match in timestamps) {
                val minutes = match.groupValues[1].toLongOrNull() ?: continue
                val seconds = match.groupValues[2].toLongOrNull() ?: continue
                val fracRaw = match.groupValues.getOrNull(3).orEmpty()
                val millis = when (fracRaw.length) {
                    0 -> 0L
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    else -> fracRaw.take(3).toLongOrNull() ?: 0L
                }
                val startMs = (minutes * 60_000L + seconds * 1_000L + millis - offsetMs).coerceAtLeast(0L)
                rawEntries.add(startMs to contentText)
            }
        }

        if (rawEntries.isEmpty()) {
            return ParsedLyrics(
                lines = emptyList(),
                source = LyricSource.NONE,
                title = title,
                artist = artist,
                album = album,
                offsetMs = offsetMs,
            )
        }

        val sorted = rawEntries.sortedBy { it.first }
        val lines = sorted.mapIndexed { index, (startMs, text) ->
            val nextStart = sorted.getOrNull(index + 1)?.first
            val (speaker, content) = LyricSyncEngine.splitSpeaker(text)
            LyricLine(
                startMs = startMs,
                endMs = nextStart?.takeIf { it > startMs },
                text = text,
                speaker = speaker,
                content = content,
            )
        }

        return ParsedLyrics(
            lines = lines,
            source = source,
            title = title,
            artist = artist,
            album = album,
            offsetMs = offsetMs,
        )
    }
}
