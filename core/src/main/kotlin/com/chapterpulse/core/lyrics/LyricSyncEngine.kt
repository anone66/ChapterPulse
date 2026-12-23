package com.chapterpulse.core.lyrics

import com.chapterpulse.core.model.LyricLine

object LyricSyncEngine {

    private val INVALID_SPEAKER_CHARS = setOf('，', '。', '！', '？', '、', ',', '.', '!', '?', '；', ';', '“', '”', '"')

    /**
     * Split dialogue speaker prefix produced by textToVideoTool (e.g. `林风：谁在那里？`).
     * Avoids misclassifying narrative sentences that contain a colon mid-sentence.
     */
    fun splitSpeaker(text: String): Pair<String?, String> {
        val trimmed = text.trim()
        val fullWidthIdx = trimmed.indexOf('：')
        val asciiIdx = trimmed.indexOf(':')
        val colonIdx = when {
            fullWidthIdx in 1..12 -> fullWidthIdx
            asciiIdx in 1..12 -> asciiIdx
            else -> return null to trimmed
        }

        val candidate = trimmed.substring(0, colonIdx).trim()
        val body = trimmed.substring(colonIdx + 1).trim()
        if (candidate.isEmpty() || body.isEmpty()) return null to trimmed
        if (candidate.any { it in INVALID_SPEAKER_CHARS }) return null to trimmed
        // Avoid treating timestamps like `12:30` as a speaker
        if (candidate.all { it.isDigit() }) return null to trimmed

        return candidate to body
    }

    /**
     * Binary search for the active lyric line at [positionMs] with optional [userOffsetMs].
     * Positive [userOffsetMs] advances lyrics earlier; negative delays lyrics.
     * Returns -1 if [lines] is empty or playback hasn't reached the first line yet.
     */
    fun findActiveLineIndex(
        lines: List<LyricLine>,
        positionMs: Long,
        userOffsetMs: Long = 0L,
    ): Int {
        if (lines.isEmpty()) return -1
        val effectivePos = (positionMs + userOffsetMs).coerceAtLeast(0L)
        if (effectivePos < lines.first().startMs) return -1

        var low = 0
        var high = lines.lastIndex
        var result = 0
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].startMs <= effectivePos) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }
}
