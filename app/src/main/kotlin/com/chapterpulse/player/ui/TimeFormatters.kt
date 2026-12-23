package com.chapterpulse.player.ui

fun formatDuration(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}

fun formatSpeed(speed: Float): String {
    val rounded = ((speed * 100f).toInt() / 100f)
    return if (rounded == rounded.toInt().toFloat()) {
        "${rounded.toInt()}.0x"
    } else {
        "${rounded}x"
    }
}
