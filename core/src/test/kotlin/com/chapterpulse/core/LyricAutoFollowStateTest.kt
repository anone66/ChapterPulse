package com.chapterpulse.core

import com.chapterpulse.core.lyrics.LyricAutoFollowState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricAutoFollowStateTest {

    @Test
    fun autoFollowsActiveLineUntilUserManuallyScrolls() {
        val initial = LyricAutoFollowState()
        assertTrue(initial.isAutoFollowEnabled)
        assertEquals(0, initial.resolveAutoScrollTarget(activeIndex = 0, lineCount = 20))
        assertEquals(0, initial.resolveAutoScrollTarget(activeIndex = 2, lineCount = 20))
        assertEquals(8, initial.resolveAutoScrollTarget(activeIndex = 10, lineCount = 20))

        // Before the first lyric line starts, auto-follow resets viewport to top.
        assertEquals(0, initial.resolveAutoScrollTarget(activeIndex = -1, lineCount = 20))
        // Empty lyrics never produce a scroll target.
        assertNull(initial.resolveAutoScrollTarget(activeIndex = 0, lineCount = 0))

        // Manual scroll pauses auto-follow so next lyric lines do not snap back.
        val paused = initial.onManualScroll(canScrollVertically = true)
        assertFalse(paused.isAutoFollowEnabled)
        assertNull(paused.resolveAutoScrollTarget(activeIndex = 11, lineCount = 20))
        assertNull(paused.resolveAutoScrollTarget(activeIndex = 12, lineCount = 20))
    }

    @Test
    fun ignoresManualScrollWhenListCannotScrollVertically() {
        val initial = LyricAutoFollowState()
        val unchanged = initial.onManualScroll(canScrollVertically = false)
        assertTrue(unchanged.isAutoFollowEnabled)
        assertEquals(initial, unchanged)
    }

    @Test
    fun recenterButtonReEnablesAutoFollowAndRequestsImmediateScroll() {
        val paused = LyricAutoFollowState().onManualScroll(canScrollVertically = true)
        val recentered = paused.onRecenterRequested()

        assertTrue(recentered.isAutoFollowEnabled)
        assertEquals(paused.recenterRequestId + 1, recentered.recenterRequestId)
        assertEquals(6, recentered.resolveAutoScrollTarget(activeIndex = 8, lineCount = 20))
    }

    @Test
    fun selectingDifferentLineReEnablesFollowWithoutImmediateStaleJump() {
        val paused = LyricAutoFollowState().onManualScroll(canScrollVertically = true)
        val afterTap = paused.onLineSelected(selectedIndex = 15, activeIndex = 5)

        assertTrue(afterTap.isAutoFollowEnabled)
        // Does not bump recenterRequestId so we don't jump back to stale activeIndex=5 before seek lands.
        assertEquals(paused.recenterRequestId, afterTap.recenterRequestId)
        // Once activeIndex updates to 15, auto-scroll resolves cleanly to line 13.
        assertEquals(13, afterTap.resolveAutoScrollTarget(activeIndex = 15, lineCount = 20))
    }

    @Test
    fun selectingAlreadyActiveLineBumpsRecenterRequestImmediately() {
        val paused = LyricAutoFollowState().onManualScroll(canScrollVertically = true)
        val afterTap = paused.onLineSelected(selectedIndex = 5, activeIndex = 5)

        assertTrue(afterTap.isAutoFollowEnabled)
        assertEquals(paused.recenterRequestId + 1, afterTap.recenterRequestId)
        assertEquals(3, afterTap.resolveAutoScrollTarget(activeIndex = 5, lineCount = 20))
    }
}
