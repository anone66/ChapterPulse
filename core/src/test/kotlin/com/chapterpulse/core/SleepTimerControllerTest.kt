package com.chapterpulse.core

import com.chapterpulse.core.audio.SoundEffectPresets
import com.chapterpulse.core.model.SleepTimerMode
import com.chapterpulse.core.timer.SleepTimerAction
import com.chapterpulse.core.timer.SleepTimerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepTimerControllerTest {

    @Test
    fun waitsForCurrentChapterEndWhenOptionEnabled() {
        val controller = SleepTimerController()
        controller.startCountdown(durationMs = 5_000L, finishCurrentChapter = true)

        assertEquals(SleepTimerAction.None, controller.onTick(3_000L))
        assertEquals(2_000L, controller.state.remainingMs)
        assertFalse(controller.onTrackCompleted())

        // Countdown hits 0 -> wait for chapter end rather than cutting off abruptly
        val action = controller.onTick(2_000L)
        assertEquals(SleepTimerAction.EnteredWaitForChapterEnd, action)
        assertEquals(SleepTimerMode.WAIT_FOR_CHAPTER_END, controller.state.mode)

        // When chapter completes -> pause and reset timer
        assertTrue(controller.onTrackCompleted())
        assertEquals(SleepTimerMode.OFF, controller.state.mode)
    }

    @Test
    fun fadesOutAndPausesImmediatelyWhenFinishChapterDisabled() {
        val controller = SleepTimerController(fadeOutDurationMs = 3_000L)
        controller.startCountdown(durationMs = 5_000L, finishCurrentChapter = false)

        assertEquals(SleepTimerAction.None, controller.onTick(1_000L)) // 4s left
        val fadeAction = controller.onTick(2_500L) // 1.5s left
        assertTrue(fadeAction is SleepTimerAction.FadeVolume)
        assertEquals(0.5f, (fadeAction as SleepTimerAction.FadeVolume).volumeMultiplier, 0.01f)

        val pauseAction = controller.onTick(1_500L) // 0s left
        assertEquals(SleepTimerAction.PauseNow, pauseAction)
        assertEquals(SleepTimerMode.OFF, controller.state.mode)
    }

    @Test
    fun afterCurrentChapterStopsAtFirstTrackCompletion() {
        val controller = SleepTimerController()
        controller.startAfterCurrentChapter()
        assertEquals(SleepTimerMode.AFTER_CURRENT_CHAPTER, controller.state.mode)
        assertTrue(controller.onTrackCompleted())
        assertEquals(SleepTimerMode.OFF, controller.state.mode)
    }

    @Test
    fun mapsCanonicalEqBandsToArbitraryDeviceBands() {
        val preset = SoundEffectPresets.findById("vocal_clear")!!
        val mapped = SoundEffectPresets.mapCanonicalBandsToDeviceBands(
            canonicalLevelsMb = preset.bandLevelsMb,
            deviceCenterFreqsHz = listOf(60, 230, 910, 3600, 14000),
            minLevelMb = -1500,
            maxLevelMb = 1500,
        )
        assertEquals(preset.bandLevelsMb.map { it.toShort() }, mapped)

        val mapped7 = SoundEffectPresets.mapCanonicalBandsToDeviceBands(
            canonicalLevelsMb = preset.bandLevelsMb,
            deviceCenterFreqsHz = listOf(60, 150, 400, 1000, 2400, 6000, 15000),
            minLevelMb = -1200,
            maxLevelMb = 1200,
        )
        assertEquals(7, mapped7.size)
        assertTrue(mapped7.all { it in -1200..1200 })
    }
}
