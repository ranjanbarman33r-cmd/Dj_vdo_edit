package com.djvdoedit.ui.common

import java.util.Locale

/** 83_500 -> "01:23.5" */
fun formatTime(ms: Long): String {
    val clamped = ms.coerceAtLeast(0L)
    val totalSeconds = clamped / 1000
    val tenths = (clamped % 1000) / 100
    return String.format(Locale.US, "%02d:%02d.%d", totalSeconds / 60, totalSeconds % 60, tenths)
}

/** 5_490 -> "00:05:49" (minutes:seconds:hundredths), as shown on the timeline's time pill. */
fun formatTimecode(ms: Long): String {
    val hundredths = ms.coerceAtLeast(0L) / 10
    return String.format(Locale.US, "%02d:%02d:%02d", hundredths / 6000, (hundredths / 100) % 60, hundredths % 100)
}

/** 83_500 -> "1:23" (for lists) */
fun formatDuration(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0L) / 1000
    return String.format(Locale.US, "%d:%02d", totalSeconds / 60, totalSeconds % 60)
}

/** 3_400 -> "00:03" (minutes:seconds, as on the timeline ruler) */
fun formatClock(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0L) / 1000
    return String.format(Locale.US, "%02d:%02d", totalSeconds / 60, totalSeconds % 60)
}
