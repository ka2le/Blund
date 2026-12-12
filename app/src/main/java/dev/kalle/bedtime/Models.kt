package dev.kalle.bedtime

data class Track(val uri: String, val filename: String, val folders: List<String>) {
    private val english by lazy { NameRecognition.read(filename, folders, swedish = false) }
    private val swedish by lazy { NameRecognition.read(filename, folders, swedish = true) }
    val recognition: RecognizedName get() = if (AppLanguage.swedish) swedish else english
    val title: String get() = recognition.title
    val folderLabel: String get() = folders.joinToString(" / ")
    // Grouping is a playback rule. Only the displayed season label is localized.
    val sectionKey: String get() = recognition.season?.let { "Season $it" } ?: folders.firstOrNull().orEmpty()
    val section: String get() = recognition.season?.let { if (AppLanguage.swedish) "Säsong $it" else "Season $it" } ?: folders.firstOrNull().orEmpty()
    val labels: List<String> get() = listOfNotNull(recognition.season?.let { (if (AppLanguage.swedish) "Säsong $it" else "Season $it") }) + folders
}

data class Show(val id: String, val name: String, val tracks: List<Track>, val manualOrder: Boolean = false)

fun endsSection(tracks: List<Track>, index: Int): Boolean =
    index == tracks.lastIndex || tracks.getOrNull(index)?.sectionKey != tracks.getOrNull(index + 1)?.sectionKey
data class Progress(val uri: String = "", val positionMs: Long = 0)
enum class SleepMode(private val labelEn: String) {
    OFF("Off"), MINUTES("Minutes"), FILES("Episodes"), FIRST("Whichever comes first"), LAST("Whichever comes last");

    val label: String get() = enumText(labelEn)
}

data class SleepSettings(
    val mode: SleepMode = SleepMode.MINUTES,
    val minutes: Int = 30,
    val files: Int = 1,
    val stopAtSectionEnd: Boolean = false,
    val fadeSeconds: Int = 8,
    val minuteStep: Int = 15,
    val fileStep: Int = 1,
) {
    val enabled: Boolean get() = mode != SleepMode.OFF || stopAtSectionEnd
}

/** Numeric runs are compared without integer conversion (including arbitrarily long numbers). */
object NaturalOrder : Comparator<String> {
    private val tokens = Regex("\\d+|\\D+")
    override fun compare(a: String, b: String): Int {
        val left = tokens.findAll(a.lowercase()).map { it.value }.toList()
        val right = tokens.findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(left.size, right.size)) {
            val x = left[i]
            val y = right[i]
            val result = if (x.first().isDigit() && y.first().isDigit()) {
                val nx = x.trimStart('0').ifEmpty { "0" }
                val ny = y.trimStart('0').ifEmpty { "0" }
                nx.length.compareTo(ny.length).takeIf { it != 0 } ?: nx.compareTo(ny)
            } else x.compareTo(y)
            if (result != 0) return result
        }
        return left.size.compareTo(right.size).takeIf { it != 0 } ?: a.compareTo(b)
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
        settings = settings.copy(
            mode = if (usesFiles) settings.mode else SleepMode.FILES,
            files = ((if (usesFiles) settings.files else completedFiles) + amount).coerceIn(1, 999))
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
