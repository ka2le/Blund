package dev.kalle.bedtime

enum class SleepMode(private val labelEn: String) {
    OFF("Off"), MINUTES("Minutes"), FILES("Episodes"), FIRST("Whichever comes first"), LAST("Whichever comes last");

    val label: String get() = enumText(labelEn)
}

data class SleepSettings(
    val mode: SleepMode = SleepMode.MINUTES,
    val minutes: Int = 30,
    val files: Int = 1,
    val stopAtSectionEnd: Boolean = false,
    val fadeSeconds: Int = DEFAULT_FADE_SECONDS,
    val minuteStep: Int = 15,
    val fileStep: Int = 1,
) {
    val enabled: Boolean get() = mode != SleepMode.OFF || stopAtSectionEnd

    companion object {
        const val DEFAULT_FADE_SECONDS = 15
        // The old fixed default was written into every saved series, even without a fade editor.
        fun savedFadeSeconds(seconds: Int) = if (seconds == 8) DEFAULT_FADE_SECONDS else seconds.coerceIn(0, 30)
    }
}

/** One listening session. Pauses do not consume time; only natural endings count as files. */
class SleepClock(settings: SleepSettings) {
    var settings = settings
        private set
    var listenedMs = 0L
        private set
    var completedFiles = 0
        private set
    var timeAdjustmentMs = 0L
        private set
    private val deadlineMs: Long get() = settings.minutes * 60_000L + timeAdjustmentMs
    val remainingTimeMs: Long get() = (deadlineMs - listenedMs).coerceAtLeast(0)

    fun advance(ms: Long) { listenedMs += ms.coerceAtLeast(0) }
    fun completeFile() { completedFiles++ }
    // Extend an existing dimension; selecting the other shortcut switches a single-limit timer.
    // Combined first/last timers retain their mode and the untouched limit.
    fun addMinutes(amount: Int) {
        val usesTime = settings.mode in listOf(SleepMode.MINUTES, SleepMode.FIRST, SleepMode.LAST)
        if (usesTime) adjustTime(amount * 60_000L)
        else {
            settings = settings.copy(mode = SleepMode.MINUTES)
            setRemainingTime(amount * 60_000L)
        }
    }
    fun addFiles(amount: Int) {
        val usesFiles = settings.mode in listOf(SleepMode.FILES, SleepMode.FIRST, SleepMode.LAST)
        // LAST can keep playing after the original file target has passed.
        val remaining = if (usesFiles) (settings.files - completedFiles).coerceAtLeast(0) else 0
        settings = settings.copy(
            mode = if (usesFiles) settings.mode else SleepMode.FILES,
            files = completedFiles + (remaining + amount).coerceIn(1, 999))
    }
    /** Session-only editing, with second precision and no change to elapsed listening or file counts. */
    fun adjustTime(amountMs: Long) {
        if (settings.mode !in listOf(SleepMode.MINUTES, SleepMode.FIRST, SleepMode.LAST)) return
        setRemainingTime(remainingTimeMs + amountMs.coerceIn(-43_200_000L, 43_200_000L))
    }
    fun setTimeRemaining(remainingMs: Long, timeOnly: Boolean = false) {
        val usesTime = settings.mode in listOf(SleepMode.MINUTES, SleepMode.FIRST, SleepMode.LAST)
        if (timeOnly || !usesTime) settings = settings.copy(mode = SleepMode.MINUTES)
        setRemainingTime(remainingMs)
    }
    fun setFilesRemaining(files: Int) {
        settings = settings.copy(mode = SleepMode.FILES, files = completedFiles + files.coerceIn(1, 999))
    }
    private fun setRemainingTime(remainingMs: Long) {
        val deadline = listenedMs + remainingMs.coerceIn(1000L, 43_200_000L)
        val wholeMinutes = ((deadline + 59_999L) / 60_000L).toInt()
        settings = settings.copy(minutes = wholeMinutes)
        timeAdjustmentMs = deadline - wholeMinutes * 60_000L
    }
    fun shouldStop(sectionEnded: Boolean = false): Boolean {
        if (settings.stopAtSectionEnd && sectionEnded) return true
        val time = listenedMs >= deadlineMs
        val files = completedFiles >= settings.files
        return when (settings.mode) {
            SleepMode.OFF -> false
            SleepMode.MINUTES -> time
            SleepMode.FILES -> files
            SleepMode.FIRST -> time || files
            SleepMode.LAST -> time && files
        }
    }

    /** An unknown duration can still be the last allowed file or section. */
    fun shouldPauseAtFileEnd(trackRemainingMs: Long?, sectionEndsAfterTrack: Boolean): Boolean {
        val untilEnd = trackRemainingMs ?: 0L
        val untilStop = remainingMs(untilEnd, sectionEndsAfterTrack) ?: return false
        return untilStop <= untilEnd
    }

    fun fadeGain(trackRemainingMs: Long?, sectionEndsAfterTrack: Boolean): Float {
        if (settings.fadeSeconds <= 0) return 1f
        val until = remainingMs(trackRemainingMs, sectionEndsAfterTrack) ?: return 1f
        return (until / (settings.fadeSeconds * 1000f)).coerceIn(0f, 1f)
    }

    /** Predict the upcoming stop so the fade precedes the boundary instead of spilling into the next file. */
    fun remainingMs(trackRemainingMs: Long?, sectionEndsAfterTrack: Boolean): Long? {
        val time = remainingTimeMs
        val files = when {
            completedFiles >= settings.files -> 0L
            completedFiles + 1 == settings.files -> trackRemainingMs
            else -> null
        }
        val remaining = when (settings.mode) {
            SleepMode.OFF -> null
            SleepMode.MINUTES -> time
            SleepMode.FILES -> files
            SleepMode.FIRST -> files?.let { minOf(time, it) } ?: time
            SleepMode.LAST -> files?.let { maxOf(time, it) }
        }
        return if (settings.stopAtSectionEnd && sectionEndsAfterTrack && trackRemainingMs != null) {
            remaining?.let { minOf(it, trackRemainingMs) } ?: trackRemainingMs
        } else remaining
    }
}
