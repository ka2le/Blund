package dev.kalle.bedtime

/** Remaining listening duration, including partially played files. Unknown audio stays unknown. */
internal fun sleepDurationMs(settings: SleepSettings, listenedMs: Long, completedFiles: Int,
    timeAdjustmentMs: Long, durations: List<Long?>, tracks: List<Track>, index: Int, positionMs: Long): Long? {
    if (index !in tracks.indices) return null
    fun through(end: Int): Long? {
        if (end < index) return 0L
        var total = 0L
        for (i in index..minOf(end, tracks.lastIndex)) {
            val duration = durations.getOrNull(i)?.takeIf { it > 0 } ?: return null
            total += if (i == index) (duration - positionMs).coerceAtLeast(0) else duration
        }
        return total
    }
    val time = (settings.minutes * 60_000L + timeAdjustmentMs - listenedMs).coerceAtLeast(0)
    val files = through(index + (settings.files - completedFiles).coerceAtLeast(0) - 1)
    val remaining = when (settings.mode) {
        SleepMode.OFF -> null
        SleepMode.MINUTES -> time
        SleepMode.FILES -> files
        SleepMode.FIRST -> files?.let { minOf(time, it) } // Do not invent an exact time while files are unknown.
        SleepMode.LAST -> files?.let { maxOf(time, it) }
    }
    if (!settings.stopAtSectionEnd) return remaining
    val end = (index..tracks.lastIndex).first { endsSection(tracks, it) }
    val section = through(end)
    return when {
        settings.mode == SleepMode.OFF -> section
        remaining != null && section != null -> minOf(remaining, section)
        else -> null
    }
}
