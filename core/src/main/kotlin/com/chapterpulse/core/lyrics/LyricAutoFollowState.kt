package com.chapterpulse.core.lyrics

/**
 * Pure state machine for synced lyric auto-scrolling vs. manual browsing:
 * - Auto-follow starts enabled for each track.
 * - Any manual vertical scroll by the user (when the list is scrollable) pauses auto-follow
 *   so advancing to the next lyric line never snaps the viewport back while reading.
 * - Tapping "回到当前句" immediately re-enables auto-follow and bumps [recenterRequestId]
 *   so the UI smoothly scrolls back to the active line.
 * - Tapping a lyric line re-enables auto-follow; if the tapped line differs from the currently
 *   active line, [recenterRequestId] is not bumped immediately so the list doesn't briefly jump
 *   back to the stale active line before the seek position takes effect.
 */
data class LyricAutoFollowState(
    val isAutoFollowEnabled: Boolean = true,
    val recenterRequestId: Int = 0,
) {
    fun onManualScroll(canScrollVertically: Boolean): LyricAutoFollowState {
        if (!canScrollVertically || !isAutoFollowEnabled) return this
        return copy(isAutoFollowEnabled = false)
    }

    fun onRecenterRequested(): LyricAutoFollowState {
        return copy(
            isAutoFollowEnabled = true,
            recenterRequestId = recenterRequestId + 1,
        )
    }

    fun onLineSelected(selectedIndex: Int, activeIndex: Int): LyricAutoFollowState {
        val shouldScrollNow = selectedIndex == activeIndex
        return copy(
            isAutoFollowEnabled = true,
            recenterRequestId = if (shouldScrollNow) recenterRequestId + 1 else recenterRequestId,
        )
    }

    fun resolveAutoScrollTarget(activeIndex: Int, lineCount: Int): Int? {
        if (!isAutoFollowEnabled || lineCount <= 0) return null
        return if (activeIndex in 0 until lineCount) {
            (activeIndex - 2).coerceAtLeast(0)
        } else {
            0
        }
    }
}
