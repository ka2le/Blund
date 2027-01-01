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

data class Show(val id: String, val name: String, val tracks: List<Track>, val manualOrder: Boolean = false) {
    // Each edited or rescanned show has its own immutable queue snapshot.
    internal val trackUris: Set<String> by lazy { tracks.mapTo(HashSet()) { it.uri } }
}

fun endsSection(tracks: List<Track>, index: Int): Boolean =
    index == tracks.lastIndex || tracks.getOrNull(index)?.sectionKey != tracks.getOrNull(index + 1)?.sectionKey
data class Progress(val uri: String = "", val positionMs: Long = 0)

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
