package com.chapterpulse.core.model

enum class SleepTimerMode {
    OFF,
    COUNTDOWN,
    WAIT_FOR_CHAPTER_END,
    AFTER_CURRENT_CHAPTER,
}

data class SleepTimerState(
    val mode: SleepTimerMode = SleepTimerMode.OFF,
    val remainingMs: Long = 0L,
    val totalDurationMs: Long = 0L,
    val finishCurrentChapter: Boolean = true,
) {
    val isActive: Boolean get() = mode != SleepTimerMode.OFF

    fun formatCompactBadge(): String = when (mode) {
        SleepTimerMode.OFF -> ""
        SleepTimerMode.AFTER_CURRENT_CHAPTER -> "本章结束"
        SleepTimerMode.WAIT_FOR_CHAPTER_END -> "等本章播完"
        SleepTimerMode.COUNTDOWN -> {
            val totalSeconds = ((remainingMs + 999L) / 1000L).coerceAtLeast(0L)
            val minutes = totalSeconds / 60
            val seconds = totalSeconds % 60
            "%02d:%02d".format(minutes, seconds)
        }
    }
}

data class SleepTimerPreset(
    val id: String,
    val label: String,
    val durationMinutes: Int? = null,
    val isEndOfChapter: Boolean = false,
) {
    companion object {
        val DEFAULT_PRESETS: List<SleepTimerPreset> = listOf(
            SleepTimerPreset("15m", "15 分钟", durationMinutes = 15),
            SleepTimerPreset("30m", "30 分钟", durationMinutes = 30),
            SleepTimerPreset("45m", "45 分钟", durationMinutes = 45),
            SleepTimerPreset("60m", "60 分钟", durationMinutes = 60),
            SleepTimerPreset("90m", "90 分钟", durationMinutes = 90),
            SleepTimerPreset("chapter_end", "播完本章", isEndOfChapter = true),
        )
    }
}
