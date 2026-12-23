package com.chapterpulse.player.data

import com.chapterpulse.core.model.AudioEffectConfig
import com.chapterpulse.core.model.PlayMode
import com.chapterpulse.core.model.SortOrder

enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色"),
}

data class AudioTrack(
    val id: String,
    val uriString: String,
    val fileName: String,
    val title: String,
    val bookTitle: String,
    val author: String,
    val trackNumber: Int? = null,
    val durationMs: Long = 0L,
    val lrcUriString: String? = null,
    val srtUriString: String? = null,
    val hasEmbeddedLyrics: Boolean = false,
    val folderPath: String = "",
) {
    val lyricBadge: String
        get() = when {
            lrcUriString != null -> "LRC"
            srtUriString != null -> "SRT"
            hasEmbeddedLyrics -> "ID3"
            else -> ""
        }

    val hasAnyLyrics: Boolean
        get() = lrcUriString != null || srtUriString != null || hasEmbeddedLyrics
}

data class BookGroup(
    val title: String,
    val author: String,
    val tracks: List<AudioTrack>,
) {
    val totalDurationMs: Long get() = tracks.sumOf { it.durationMs.coerceAtLeast(0L) }
    val lyricTrackCount: Int get() = tracks.count { it.hasAnyLyrics }
}

data class SavedPlaybackProgress(
    val trackUri: String,
    val positionMs: Long,
    val bookTitle: String,
    val trackTitle: String,
)

data class UserPreferences(
    val folderUris: Set<String> = emptySet(),
    val playMode: PlayMode = PlayMode.SEQUENTIAL,
    val sortOrder: SortOrder = SortOrder.CHAPTER_ASC,
    val playbackSpeed: Float = 1.0f,
    val audioEffectConfig: AudioEffectConfig = AudioEffectConfig(),
    val sleepFinishCurrentChapter: Boolean = true,
    val lyricFontScale: Float = 1.0f,
    val lyricOffsetMs: Long = 0L,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val lastProgress: SavedPlaybackProgress? = null,
    val autoCheckUpdates: Boolean = true,
    val lastUpdateCheckMs: Long = 0L,
    val ignoredVersionTag: String = "",
)
