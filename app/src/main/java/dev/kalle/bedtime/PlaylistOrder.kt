package dev.kalle.bedtime

/** One generic folder-guided suggestion for every book/show; never modifies the files. */
object PlaylistOrder {
    fun suggested(tracks: List<Track>): List<Track> = tracks.sortedWith { a, b ->
        val left = a.folders + a.filename
        val right = b.folders + b.filename
        var result = 0
        for (i in 0 until minOf(left.size, right.size)) {
            result = NaturalOrder.compare(left[i], right[i])
            if (result != 0) break
        }
        if (result != 0) result else left.size.compareTo(right.size)
    }

    /** Keep surviving files in the user's order; use newly scanned metadata and append new files. */
    fun reconcile(previous: Show, scanned: List<Track>): List<Track> {
        if (!previous.manualOrder) return suggested(scanned)
        val available = scanned.associateBy { it.uri }.toMutableMap()
        val retained = previous.tracks.mapNotNull { available.remove(it.uri) }
        return retained + suggested(available.values.toList())
    }

    fun move(tracks: List<Track>, from: Int, to: Int): List<Track> {
        if (from !in tracks.indices || to !in tracks.indices || from == to) return tracks
        return tracks.toMutableList().apply { add(to, removeAt(from)) }
    }
}

data class RecognizedName(val title: String, val season: Int? = null, val episode: Int? = null)

/** Conservative, reusable patterns. No series names or series-specific folder definitions. */
object NameRecognition {
    private val chapter = Regex("^CH(?:APTER)?[ ._-]*(\\d{1,4})(?=$|[ ._-])(.*)$", RegexOption.IGNORE_CASE)
    private val explicitEpisode = Regex("(?:^|[ ._-])S(\\d{1,2})[ ._-]*E(\\d{1,3})(?=$|[ ._-])(.*)$", RegexOption.IGNORE_CASE)
    private val explicitSeason = Regex("^(?:season|säsong|s)[ ._-]*(\\d{1,2})$", RegexOption.IGNORE_CASE)
    private val groupedSeason = Regex("^.+?\\s+(\\d{1,2})\\s+(\\d{1,3})\\s*[-–]\\s*(\\d{1,3})$")
    private val compactEpisode = Regex("(?:^|[ ._-])(\\d{3,4})$")

    fun read(filename: String, folders: List<String>, swedish: Boolean = AppLanguage.swedish): RecognizedName {
        val stem = filename.substringBeforeLast('.').replace('_', ' ')
        chapter.matchEntire(stem)?.let {
            return RecognizedName(withSuffix((if (swedish) "Kapitel ${it.groupValues[1].toInt()}" else "Chapter ${it.groupValues[1].toInt()}"), it.groupValues[2]))
        }
        explicitEpisode.find(stem)?.let {
            val season = it.groupValues[1].toInt()
            val episode = it.groupValues[2].toInt()
            return RecognizedName(withSuffix((if (swedish) "Avsnitt $episode" else "Episode $episode"), it.groupValues[3]), season, episode)
        }
        val group = folders.asReversed().firstNotNullOfOrNull { groupedSeason.matchEntire(it) }
        val season = folders.firstNotNullOfOrNull { explicitSeason.matchEntire(it)?.groupValues?.get(1)?.toInt() }
            ?: group?.groupValues?.get(1)?.toInt()
        // A bare number such as 304 is ambiguous. Interpret it only with matching folder evidence.
        val compact = compactEpisode.find(stem)?.groupValues?.get(1)?.toInt()
        if (season != null && compact != null && compact / 100 == season) {
            val episode = compact % 100
            val matchesRange = group == null || (group.groupValues[1].toInt() == season &&
                episode in group.groupValues[2].toInt()..group.groupValues[3].toInt())
            if (episode > 0 && matchesRange) return RecognizedName((if (swedish) "Avsnitt $episode" else "Episode $episode"), season, episode)
        }
        return RecognizedName(stem, season)
    }

    private fun withSuffix(prefix: String, suffix: String): String {
        val cleaned = suffix.trim(' ', '.', '-', '_')
        return if (cleaned.isBlank()) prefix else "$prefix · $cleaned"
    }
}
