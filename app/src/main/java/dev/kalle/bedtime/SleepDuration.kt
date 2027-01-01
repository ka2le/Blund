package dev.kalle.bedtime

/** The queue slice needed by a timer. Playback position and elapsed time stay live on each tick. */
internal class SleepDuration private constructor(
    private val tracks: List<Track>,
    private val index: Int,
    private val files: Int,
    private val stopAtSectionEnd: Boolean,
    private val durations: TrackDurations,
) {
    companion object {
        fun forTimer(previous: SleepDuration?, tracks: List<Track>, index: Int, clock: SleepClock?,
            durations: TrackDurations): SleepDuration? {
            if (clock == null || index !in tracks.indices) return null
            val settings = clock.settings
            val files = when (settings.mode) {
                SleepMode.FILES, SleepMode.FIRST, SleepMode.LAST ->
                    (settings.files - clock.completedFiles).coerceIn(0, tracks.size - index)
                else -> 0
            }
            if (previous != null && previous.tracks === tracks && previous.index == index &&
                previous.files == files && previous.stopAtSectionEnd == settings.stopAtSectionEnd &&
                previous.durations === durations) return previous
            return SleepDuration(tracks, index, files, settings.stopAtSectionEnd, durations)
        }
    }

    private val fileEnd = index + files - 1
    private val sectionEnd = if (stopAtSectionEnd)
        (index..tracks.lastIndex).first { endsSection(tracks, it) } else index - 1
    val upcoming: List<Track> = tracks.subList(index, maxOf(fileEnd, sectionEnd) + 1)

    private var revision = -1L
    private var fileTail: Long? = null
    private var sectionTail: Long? = null

    /** A +1 can increase the request while reusing exactly the same queue slice. */
    fun bookLimit(clock: SleepClock, remainingMs: Long?, currentUri: String?): Int? {
        if (clock.settings.mode != SleepMode.FILES || remainingMs == null || remainingMs <= 0) return null
        if (stopAtSectionEnd && sectionEnd < tracks.lastIndex) return null
        val requested = clock.settings.files - clock.completedFiles
        return files.takeIf { it in 1 until requested && tracks[index].uri == currentUri }
    }

    /** Sum only following files. Seeking past the current duration must never shorten the next one. */
    private fun tailThrough(end: Int): Long? {
        var total = 0L
        for (i in index + 1..end) total += durations.get(tracks[i].uri) ?: return null
        return total
    }

    fun remainingMs(clock: SleepClock, positionMs: Long): Long? {
        val settings = clock.settings
        val time = clock.remainingTimeMs
        if (upcoming.isEmpty() && settings.mode == SleepMode.MINUTES) return time
        if (revision != durations.revision) {
            fileTail = tailThrough(fileEnd)
            sectionTail = if (fileEnd == sectionEnd) fileTail else tailThrough(sectionEnd)
            revision = durations.revision
        }
        val current = if (upcoming.isEmpty()) 0L else
            ((durations.get(tracks[index].uri) ?: return null) - positionMs).coerceAtLeast(0)
        val fileLimit = if (files == 0) 0L else fileTail?.plus(current)
        val remaining = when (settings.mode) {
            SleepMode.OFF -> null
            SleepMode.MINUTES -> time
            SleepMode.FILES -> fileLimit
            SleepMode.FIRST -> fileLimit?.let { minOf(time, it) }
            SleepMode.LAST -> fileLimit?.let { maxOf(time, it) }
        }
        if (!stopAtSectionEnd) return remaining
        val section = (sectionTail ?: return null) + current
        return if (settings.mode == SleepMode.OFF) section else remaining?.let { minOf(it, section) }
    }
}
