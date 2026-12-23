package com.chapterpulse.core.timer

import com.chapterpulse.core.model.SleepTimerMode
import com.chapterpulse.core.model.SleepTimerState

sealed interface SleepTimerAction {
    data object None : SleepTimerAction
    data class FadeVolume(val volumeMultiplier: Float) : SleepTimerAction
    data object PauseNow : SleepTimerAction
    data object EnteredWaitForChapterEnd : SleepTimerAction
}

/**
 * 定时关闭核心状态机：
 * - 支持倒计时关闭与「仅播完当前章节」；
 * - 默认开启「等待当前章节播放完毕」：倒计时归零时不中断当前朗读，自动进入等待状态，
 *   待当前章节自然播放完毕后触发暂停；
 * - 若关闭该选项，则在最后 3 秒线性淡出音量后自动暂停。
 */
class SleepTimerController(
    private val fadeOutDurationMs: Long = 3_000L,
) {
    var state: SleepTimerState = SleepTimerState()
        private set

    fun startCountdown(durationMs: Long, finishCurrentChapter: Boolean = state.finishCurrentChapter): SleepTimerState {
        val clamped = durationMs.coerceAtLeast(1_000L)
        state = SleepTimerState(
            mode = SleepTimerMode.COUNTDOWN,
            remainingMs = clamped,
            totalDurationMs = clamped,
            finishCurrentChapter = finishCurrentChapter,
        )
        return state
    }

    fun startAfterCurrentChapter(): SleepTimerState {
        state = SleepTimerState(
            mode = SleepTimerMode.AFTER_CURRENT_CHAPTER,
            remainingMs = 0L,
            totalDurationMs = 0L,
            finishCurrentChapter = true,
        )
        return state
    }

    fun setFinishCurrentChapter(enabled: Boolean): SleepTimerState {
        state = state.copy(finishCurrentChapter = enabled)
        return state
    }

    fun cancel(): SleepTimerState {
        state = SleepTimerState(
            mode = SleepTimerMode.OFF,
            remainingMs = 0L,
            totalDurationMs = 0L,
            finishCurrentChapter = state.finishCurrentChapter,
        )
        return state
    }

    fun onTick(elapsedMs: Long): SleepTimerAction {
        if (state.mode != SleepTimerMode.COUNTDOWN || elapsedMs <= 0L) {
            return SleepTimerAction.None
        }

        val nextRemaining = (state.remainingMs - elapsedMs).coerceAtLeast(0L)
        if (nextRemaining == 0L) {
            return if (state.finishCurrentChapter) {
                state = state.copy(
                    mode = SleepTimerMode.WAIT_FOR_CHAPTER_END,
                    remainingMs = 0L,
                )
                SleepTimerAction.EnteredWaitForChapterEnd
            } else {
                cancel()
                SleepTimerAction.PauseNow
            }
        }

        state = state.copy(remainingMs = nextRemaining)
        if (!state.finishCurrentChapter && fadeOutDurationMs > 0L && nextRemaining <= fadeOutDurationMs) {
            val multiplier = (nextRemaining.toFloat() / fadeOutDurationMs.toFloat()).coerceIn(0.05f, 1f)
            return SleepTimerAction.FadeVolume(multiplier)
        }
        return SleepTimerAction.None
    }

    /**
     * Called when the current chapter finishes playing naturally.
     * Returns `true` if playback should pause now (and resets the timer).
     */
    fun onTrackCompleted(): Boolean {
        return when (state.mode) {
            SleepTimerMode.WAIT_FOR_CHAPTER_END,
            SleepTimerMode.AFTER_CURRENT_CHAPTER,
            -> {
                cancel()
                true
            }
            else -> false
        }
    }
}
