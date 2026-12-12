package dev.kalle.bedtime

/** Compact system title. Use the original filename, never already-rewritten player metadata. */
fun timerTitle(settings: SleepSettings?, listenedMs: Long, completedFiles: Int, filename: String,
    timeAdjustmentMs: Long = 0): String {
    val name = filename.substringBeforeLast('.').ifBlank { filename }
    if (settings == null) return name
    val seconds = ((settings.minutes * 60_000L + timeAdjustmentMs - listenedMs).coerceAtLeast(0) + 999) / 1000
    val time = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
    val count = (settings.files - completedFiles).coerceAtLeast(0)
    val prefix = when (settings.mode) {
        SleepMode.OFF -> null
        SleepMode.MINUTES, SleepMode.FIRST, SleepMode.LAST -> time
        SleepMode.FILES -> (if (AppLanguage.swedish) "$count avsnitt" else "$count ${if (count == 1) "episode" else "episodes"}")
    }
    return listOfNotNull(prefix, name).joinToString(" - ")
}
