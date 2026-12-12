package dev.kalle.bedtime

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class BedtimeApp : Application() {
    lateinit var library: Library
        private set
    val playback = MutableStateFlow<PlaybackEngine?>(null)
    val motionLab = MutableStateFlow<MotionLab?>(null)
    var uiVisible = false
    var nightMotionActive = false
    lateinit var motionSettings: MotionSettingsStore
        private set
    override fun onCreate() {
        super.onCreate()
        AppLanguage.load(this)
        library = Library(this)
        motionSettings = MotionSettingsStore(this)
    }
}

class Library(private val context: Context,
    private val scanFolder: (Uri, String) -> Show = { uri, name -> FolderScanner(context).scan(uri, name) }) {
    // Local writes must finish even when the composable that initiated them leaves the screen.
    val editScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val backgrounds = BackgroundStore(context)
    private val prefs = context.getSharedPreferences("bedtime", Context.MODE_PRIVATE)
    private val file = AtomicFile(File(context.filesDir, "library.json"))
    private val mutex = Mutex()
    private val _shows = MutableStateFlow<List<Show>>(emptyList())
    val shows = _shows.asStateFlow()
    private val _loadError = MutableStateFlow<String?>(null)
    val loadFailure = _loadError.asStateFlow()
    val loadError: String? get() = _loadError.value
    data class Removal(val show: Show, val index: Int, val progress: Progress, val wasLastShow: Boolean)
    private val _removal = MutableStateFlow<Removal?>(null)
    val removal = _removal.asStateFlow()

    init { readLibrary() }

    private fun readLibrary() {
        if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) {
            runCatching {
                val json = file.openRead().bufferedReader().use { JSONArray(it.readText()) }
                _shows.value = (0 until json.length()).map { index ->
                    val s = json.getJSONObject(index)
                    val tracks = s.getJSONArray("tracks")
                    Show(s.getString("id"), s.getString("name"), (0 until tracks.length()).map { t ->
                        val track = tracks.getJSONObject(t)
                        val path = track.getJSONArray("folders")
                        Track(track.getString("uri"), track.getString("filename"),
                            (0 until path.length()).map { path.getString(it) })
                    }, s.optBoolean("manualOrder", false))
                }
                _loadError.value = null
            }.onFailure { _loadError.value = uiText("The saved library could not be read. Your original index is protected.", "Det gick inte att läsa det sparade biblioteket. Det ursprungliga registret är skyddat.") }
        }
    }

    suspend fun retryLoad() = withContext(Dispatchers.IO) { mutex.withLock { readLibrary() } }

    /** A separate recovery transaction: never overwrite the only copy of an unreadable index. */
    suspend fun rebuild(): File = withContext(Dispatchers.IO) {
        mutex.withLock {
            check(loadError != null) { uiText("The library can be read. Retry before rebuilding.", "Biblioteket går att läsa. Försök igen innan du bygger om det.") }
            val backup = File(context.filesDir, "library-unreadable-${java.util.UUID.randomUUID()}.json")
            try {
                file.openRead().use { source -> backup.outputStream().use { target ->
                    source.copyTo(target); target.flush(); target.fd.sync()
                } }
            } catch (error: Exception) { backup.delete(); throw error }
            val previousError = loadError
            _loadError.value = null
            try { persist(emptyList()); _shows.value = emptyList() }
            catch (error: Exception) { _loadError.value = previousError; throw error }
            backup
        }
    }

    fun progress(id: String): Progress = Progress(
        prefs.getString("$id:track", "").orEmpty(), prefs.getLong("$id:position", 0))

    fun saveProgress(id: String, progress: Progress) {
        prefs.edit().putString("$id:track", progress.uri)
            .putLong("$id:position", progress.positionMs).apply()
    }

    var lastShowId: String?
        get() = prefs.getString("last-show", null)
        set(value) { prefs.edit().putString("last-show", value).apply() }

    fun defaults(): SleepSettings = readSleep(prefs.getString("default-sleep", null))
    fun sleep(id: String): SleepSettings = prefs.getString("$id:sleep", null)?.let(::readSleep) ?: defaults()
    fun hasCustomSleep(id: String): Boolean = prefs.contains("$id:sleep")
    fun saveSleep(id: String, settings: SleepSettings) {
        prefs.edit().putString("$id:sleep", sleepJson(settings).toString()).apply()
    }
    fun saveDefaults(settings: SleepSettings) {
        prefs.edit().putString("default-sleep", sleepJson(settings).toString()).apply()
    }
    fun restoreSleep(id: String) { prefs.edit().remove("$id:sleep").apply() }
    // The old app-wide values remain the migration fallback and defaults for new series.
    fun audio(id: String?): AudioSettings {
        val raw = id?.let { prefs.getString("$it:audio", null) }
        return runCatching {
            val json = JSONObject(raw ?: return AudioSettings(quietEnabled, quietOutputPercent, levelingStrength))
            AudioSettings(json.optBoolean("quiet", quietEnabled),
                QuietVolume.clampPercent(json.optInt("output", quietOutputPercent)),
                json.optInt("leveling", levelingStrength).coerceIn(0, 100))
        }.getOrElse { AudioSettings(quietEnabled, quietOutputPercent, levelingStrength) }
    }

    fun saveAudio(id: String, settings: AudioSettings) {
        prefs.edit().putString("$id:audio", JSONObject().put("quiet", settings.quietEnabled)
            .put("output", QuietVolume.clampPercent(settings.quietOutputPercent))
            .put("leveling", settings.levelingStrength.coerceIn(0, 100)).toString()).apply()
    }

    fun saveDefaultAudio(settings: AudioSettings) {
        // Snapshot existing series before changing the defaults, preserving their sound.
        shows.value.filterNot { prefs.contains("${it.id}:audio") }.forEach { saveAudio(it.id, audio(it.id)) }
        quietEnabled = settings.quietEnabled
        quietOutputPercent = settings.quietOutputPercent
        levelingStrength = settings.levelingStrength
    }
    var quietEnabled: Boolean
        get() = prefs.getBoolean("quiet-enabled", true)
        set(value) { prefs.edit().putBoolean("quiet-enabled", value).apply() }
    var quietOutputPercent: Int
        get() = QuietVolume.clampPercent(prefs.getInt("quiet-output-percent", QuietVolume.DEFAULT_OUTPUT_PERCENT))
        set(value) { prefs.edit().putInt("quiet-output-percent", QuietVolume.clampPercent(value)).apply() }
    var levelingStrength: Int
        get() = prefs.getInt("leveling-strength", 0).coerceIn(0, 100)
        set(value) { prefs.edit().putInt("leveling-strength", value.coerceIn(0, 100)).apply() }

    suspend fun addTree(tree: Uri): Int = withContext(Dispatchers.IO) {
        mutex.withLock {
            check(loadError == null) { uiText("Retry reading the saved library or choose Rebuild first.", "Försök läsa det sparade biblioteket igen eller välj Bygg om först.") }
            val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val scanner = FolderScanner(context)
            val scanned = scanner.scan(root, scanner.name(root))
            require(scanned.tracks.isNotEmpty()) { uiText("No MP3 files found. Select a folder containing this book/show's audio.", "Inga MP3-filer hittades. Välj en mapp med ljudfiler för boken eller serien.") }
            val previous = _shows.value.find { it.id == scanned.id }
            val newShows = listOf(if (previous == null) scanned else scanned.copy(
                name = previous.name, tracks = PlaylistOrder.reconcile(previous, scanned.tracks), manualOrder = previous.manualOrder))
            // Updating a folder keeps its slot; new books/shows go at the end.
            val merged = _shows.value.map { old -> newShows.find { it.id == old.id } ?: old } +
                newShows.filter { added -> _shows.value.none { it.id == added.id } }
            persist(merged)
            _shows.value = merged
            newShows.size
        }
    }

    suspend fun refresh(show: Show): Show? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val previous = _shows.value.find { it.id == show.id } ?: return@withLock null
            val scanned = scanFolder(Uri.parse(previous.id), previous.name)
            val updated = scanned.copy(tracks = PlaylistOrder.reconcile(previous, scanned.tracks), manualOrder = previous.manualOrder)
            if (updated == previous) return@withLock previous
            val shows = _shows.value.map { if (it.id == show.id) updated else it }
            persist(shows)
            _shows.value = shows
            updated
        }
    }

    suspend fun rename(id: String, name: String) = withContext(Dispatchers.IO) {
        val clean = name.trim()
        require(clean.isNotEmpty()) { uiText("Enter a name.", "Ange ett namn.") }
        mutex.withLock {
            val updated = _shows.value.map { if (it.id == id) it.copy(name = clean) else it }
            persist(updated)
            _shows.value = updated
        }
    }

    suspend fun remove(id: String): Removal = withContext(Dispatchers.IO) {
        mutex.withLock {
            val index = _shows.value.indexOfFirst { it.id == id }
            require(index >= 0) { uiText("This series is no longer in the library.", "Serien finns inte längre i biblioteket.") }
            val removed = Removal(_shows.value[index], index, progress(id), lastShowId == id)
            val shows = _shows.value.filterNot { it.id == id }
            persist(shows)
            _removal.value?.let { if (shows.none { show -> show.id == it.show.id }) backgrounds.removeShow(it.show.id) }
            _shows.value = shows
            if (lastShowId == id) lastShowId = null
            _removal.value = removed
            removed
        }
    }

    suspend fun undoRemoval(removed: Removal) = withContext(Dispatchers.IO) {
        mutex.withLock {
            check(_removal.value === removed) { uiText("This removal can no longer be undone.", "Det går inte längre att ångra borttagningen.") }
            check(_shows.value.none { it.id == removed.show.id }) { uiText("This folder was already added again.", "Mappen har redan lagts till igen.") }
            val restored = _shows.value.toMutableList().apply { add(removed.index.coerceAtMost(size), removed.show) }
            persist(restored)
            saveProgress(removed.show.id, removed.progress)
            if (removed.wasLastShow && lastShowId == null) lastShowId = removed.show.id
            _shows.value = restored
            _removal.value = null
        }
    }

    suspend fun finishRemoval(removed: Removal) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (_removal.value === removed) {
                if (_shows.value.none { it.id == removed.show.id }) backgrounds.removeShow(removed.show.id)
                _removal.value = null
            }
        }
    }

    suspend fun setShowOrder(ids: List<String>) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val available = _shows.value.associateBy { it.id }
            require(ids.size == available.size && ids.toSet() == available.keys) {
                uiText("The library changed. Reopen it and try again.", "Biblioteket har ändrats. Öppna det igen och försök på nytt.")
            }
            val updated = ids.map { available.getValue(it) }
            persist(updated)
            _shows.value = updated
        }
    }

    suspend fun setOrder(id: String, uris: List<String>?) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val show = _shows.value.find { it.id == id } ?: error(uiText("This book/show is no longer in the library.", "Boken eller serien finns inte längre i biblioteket."))
            val byUri = show.tracks.associateBy { it.uri }
            val ordered = if (uris == null) PlaylistOrder.suggested(show.tracks) else {
                require(uris.size == show.tracks.size && uris.toSet() == byUri.keys) {
                    uiText("The file list changed. Reopen Order and try again.", "Fillistan har ändrats. Öppna Ändra ordning och försök igen.")
                }
                uris.map { byUri.getValue(it) }
            }
            val updated = show.copy(tracks = ordered, manualOrder = uris != null)
            val shows = _shows.value.map { if (it.id == id) updated else it }
            persist(shows)
            _shows.value = shows
        }
    }

    private fun persist(shows: List<Show>) {
        check(loadError == null) { uiText("The unreadable library is protected. Retry or choose Rebuild first.", "Biblioteket kunde inte läsas och är skyddat. Försök igen eller välj Bygg om först.") }
        val json = JSONArray()
        shows.forEach { show ->
            val tracks = JSONArray()
            show.tracks.forEach { track -> tracks.put(JSONObject().put("uri", track.uri)
                .put("filename", track.filename).put("folders", JSONArray(track.folders))) }
            json.put(JSONObject().put("id", show.id).put("name", show.name).put("tracks", tracks)
                .put("manualOrder", show.manualOrder))
        }
        val stream = file.startWrite()
        try {
            stream.write(json.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }

    private fun readSleep(raw: String?): SleepSettings = runCatching {
        val s = JSONObject(raw ?: return SleepSettings())
        SleepSettings(SleepMode.valueOf(s.getString("mode")), s.getInt("minutes").coerceIn(1, 720),
            s.getInt("files").coerceIn(1, 999), s.optBoolean("section"), s.optInt("fade", 8).coerceIn(0, 30),
            s.optInt("minuteStep", 15).coerceIn(1, 120), s.optInt("fileStep", 1).coerceIn(1, 20))
    }.getOrDefault(SleepSettings())

    private fun sleepJson(s: SleepSettings) = JSONObject().put("mode", s.mode.name)
        .put("minutes", s.minutes).put("files", s.files).put("section", s.stopAtSectionEnd).put("fade", s.fadeSeconds)
        .put("minuteStep", s.minuteStep).put("fileStep", s.fileStep)
}

private data class Document(val uri: Uri, val name: String, val directory: Boolean)
class FolderUnavailableException(message: String) : IllegalStateException(message)

private class FolderScanner(private val context: Context) {
    private val resolver = context.contentResolver
    fun name(uri: Uri): String = resolver.query(uri,
        arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
        if (!it.moveToFirst()) throw FolderUnavailableException(uiText("Folder is unavailable. Please select it again.", "Mappen är inte tillgänglig. Välj den igen."))
        it.getString(0)
    } ?: throw FolderUnavailableException(uiText("Folder is unavailable. Please select it again.", "Mappen är inte tillgänglig. Välj den igen."))

    fun children(uri: Uri): List<Document> {
        val childUri = DocumentsContract.buildChildDocumentsUriUsingTree(uri, DocumentsContract.getDocumentId(uri))
        val result = mutableListOf<Document>()
        resolver.query(childUri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE),
            null, null, null)?.use { cursor ->
            check(!cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING, false)) { uiText("Folder is still loading. Try again.", "Mappen läses fortfarande in. Försök igen.") }
            while (cursor.moveToNext()) {
                result += Document(DocumentsContract.buildDocumentUriUsingTree(uri, cursor.getString(0)),
                    cursor.getString(1), cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR)
            }
        } ?: error(uiText("Cannot read this folder. Re-select it to restore access.", "Det går inte att läsa mappen. Välj den igen för att ge åtkomst."))
        return result.sortedWith { a, b -> NaturalOrder.compare(a.name, b.name) }
    }

    fun scan(uri: Uri, name: String): Show {
        // Some providers return an empty children cursor for a missing/unmounted root.
        // Verify the root independently before interpreting an empty listing as deletion.
        this.name(uri)
        val tracks = mutableListOf<Track>()
        val visited = mutableSetOf<String>()
        fun walk(folder: Uri, path: List<String>) {
            check(path.size < 64) { uiText("This folder structure is too deeply nested.", "Mappen har för många nivåer av undermappar.") }
            if (!visited.add(folder.toString())) return
            children(folder).forEach { child ->
                if (child.directory) walk(child.uri, path + child.name)
                else if (child.name.endsWith(".mp3", ignoreCase = true)) {
                    tracks += Track(child.uri.toString(), child.name, path)
                }
            }
        }
        walk(uri, emptyList())
        this.name(uri)
        return Show(uri.toString(), name, PlaylistOrder.suggested(tracks))
    }
}
