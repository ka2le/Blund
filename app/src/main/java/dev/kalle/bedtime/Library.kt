package dev.kalle.bedtime

import android.app.Application
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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

    init {
        readLibrary()
        // A killed process cannot deliver the pending Undo dismissal. Only revisit
        // that specific removal, never sweep arbitrary grants from an older index.
        if (loadError == null && prefs.contains("pending-removal")) editScope.launch(Dispatchers.IO) {
            mutex.withLock {
                if (_removal.value == null) prefs.getString("pending-removal", null)?.let(::discardRemovedShow)
            }
        }
    }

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
    fun sleep(id: String): SleepSettings = (prefs.getString("$id:sleep", null)?.let(::readSleep) ?: defaults()).forSource(id)

    internal fun withListeningApps(folders: List<Show>, apps: List<ListeningApp>): List<Show> {
        val result = folders.toMutableList()
        apps.sortedBy { prefs.getInt("order:${it.id}", Int.MAX_VALUE) }.forEach { app ->
            val index = prefs.getInt("order:${app.id}", result.size).coerceIn(0, result.size)
            result.add(index, app.show)
        }
        return result
    }

    suspend fun orderLibrary(items: List<Show>) {
        setShowOrder(items.filter { ListeningApp.from(it.id) == null }.map { it.id })
        prefs.edit().apply {
            items.forEachIndexed { index, item ->
                if (ListeningApp.from(item.id) != null) putInt("order:${item.id}", index)
            }
        }.apply()
    }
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

    data class ImportResult(val show: Show, val added: Boolean)

    suspend fun addTree(tree: Uri): ImportResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            check(loadError == null) { uiText("Retry reading the saved library or choose Rebuild first.", "Försök läsa det sparade biblioteket igen eller välj Bygg om först.") }
            val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            // Scan with the picker's temporary permission. Empty or unreadable
            // selections never need a persisted grant.
            val scanned = scanFolder(root, FolderScanner(context).name(root))
            require(scanned.tracks.isNotEmpty()) {
                uiText("No MP3 files in ${scanned.name}", "Inga mp3-filer i ${scanned.name}")
            }
            val previous = _shows.value.find { it.id == scanned.id }
            val show = if (previous == null) scanned else scanned.copy(
                name = previous.name, tracks = PlaylistOrder.reconcile(previous, scanned.tracks), manualOrder = previous.manualOrder)
            val merged = if (previous == null) _shows.value + show
                else _shows.value.map { if (it.id == show.id) show else it }
            val resolver = context.contentResolver
            val alreadyHeld = resolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission }
            if (!alreadyHeld) resolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try {
                persist(merged)
            } catch (failure: Exception) {
                if (!alreadyHeld) releaseUnusedTree(tree)
                throw failure
            }
            _shows.value = merged
            if (_removal.value?.show?.id == show.id) clearRemoval()
            ImportResult(show, added = previous == null)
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
            _removal.value?.let { discardRemovedShow(it.show.id) }
            _shows.value = shows
            if (lastShowId == id) lastShowId = null
            prefs.edit().putString("pending-removal", id).apply()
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
            clearRemoval()
        }
    }

    suspend fun finishRemoval(removed: Removal) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (_removal.value === removed) {
                discardRemovedShow(removed.show.id)
            }
        }
    }

    private fun clearRemoval() {
        prefs.edit().remove("pending-removal").apply()
        _removal.value = null
    }

    private fun discardRemovedShow(id: String) {
        _removal.value = null
        if (_shows.value.none { it.id == id }) {
            backgrounds.removeShow(id)
            treeOf(id)?.let(::releaseUnusedTree)
        }
        prefs.edit().remove("pending-removal").apply()
    }

    private fun treeOf(value: String): Uri? {
        val uri = Uri.parse(value)
        if (uri.scheme != "content" || !DocumentsContract.isTreeUri(uri)) return null
        return DocumentsContract.buildTreeDocumentUri(uri.authority ?: return null, DocumentsContract.getTreeDocumentId(uri))
    }

    // The tree encoded in each SAF document URI identifies its grant, even when
    // the same file is indexed under a separately granted child folder.
    private fun releaseUnusedTree(tree: Uri) {
        fun Show.usesTree() = treeOf(id) == tree || tracks.any { treeOf(it.uri) == tree }
        if (loadError != null || _shows.value.any { it.usesTree() } || _removal.value?.show?.usesTree() == true) return
        try {
            context.contentResolver.releasePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Access may already have been revoked outside the app.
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
            s.getInt("files").coerceIn(1, 999), s.optBoolean("section"),
            SleepSettings.savedFadeSeconds(s.optInt("fade", SleepSettings.DEFAULT_FADE_SECONDS)),
            s.optInt("minuteStep", 15).coerceIn(1, 120), s.optInt("fileStep", 1).coerceIn(1, 20))
    }.getOrDefault(SleepSettings())

    private fun sleepJson(s: SleepSettings) = JSONObject().put("mode", s.mode.name)
        .put("minutes", s.minutes).put("files", s.files).put("section", s.stopAtSectionEnd).put("fade", s.fadeSeconds)
        .put("minuteStep", s.minuteStep).put("fileStep", s.fileStep)
}

private data class Document(val uri: Uri, val name: String, val directory: Boolean)
class FolderUnavailableException(message: String) : IllegalStateException(message)

internal class FolderScanner(private val query: (Uri, Array<String>) -> Cursor?) {
    constructor(context: Context) : this({ uri, columns -> context.contentResolver.query(uri, columns, null, null, null) })

    private fun Cursor.requireComplete() {
        val status = extras
        val error = status.getCharSequence(DocumentsContract.EXTRA_ERROR)
        check(error.isNullOrEmpty()) { error.toString() }
        check(!status.getBoolean(DocumentsContract.EXTRA_LOADING, false)) { uiText("Folder is still loading. Try again.", "Mappen läses fortfarande in. Försök igen.") }
    }

    fun name(uri: Uri): String = query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME))?.use {
        it.requireComplete()
        if (!it.moveToFirst()) throw FolderUnavailableException(uiText("Folder is unavailable. Please select it again.", "Mappen är inte tillgänglig. Välj den igen."))
        it.getString(0)
    } ?: throw FolderUnavailableException(uiText("Folder is unavailable. Please select it again.", "Mappen är inte tillgänglig. Välj den igen."))

    private fun children(uri: Uri): List<Document> {
        val childUri = DocumentsContract.buildChildDocumentsUriUsingTree(uri, DocumentsContract.getDocumentId(uri))
        val result = mutableListOf<Document>()
        query(childUri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE))?.use { cursor ->
            cursor.requireComplete()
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
