package com.chapterpulse.core.model

enum class LyricSource(val badge: String, val displayName: String) {
    EXTERNAL_LRC("LRC", "外挂 LRC 歌词"),
    EXTERNAL_SRT("SRT", "外挂 SRT 字幕"),
    EMBEDDED_SYLT("SYLT", "MP3 内嵌同步歌词"),
    EMBEDDED_USLT("ID3", "MP3 内嵌歌词"),
    NONE("", "暂无歌词"),
}

data class LyricLine(
    val startMs: Long,
    val endMs: Long? = null,
    val text: String,
    val speaker: String? = null,
    val content: String = text,
)

data class ParsedLyrics(
    val lines: List<LyricLine>,
    val source: LyricSource,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val offsetMs: Long = 0L,
) {
    val isEmpty: Boolean get() = lines.isEmpty()
}

data class Id3Metadata(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val trackNumber: Int? = null,
    val embeddedLyrics: ParsedLyrics? = null,
)
