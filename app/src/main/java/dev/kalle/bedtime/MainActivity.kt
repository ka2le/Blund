package dev.kalle.bedtime

import android.content.Intent
import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import android.provider.DocumentsContract

private val NightColors = darkColorScheme(
    primary = Color(0xFFB8C5A5), onPrimary = Color(0xFF1C2715),
    background = Color.Black, surface = Color.Black,
    surfaceVariant = Color(0xFF22262C), onSurface = Color(0xFFE1E3DF),
    onSurfaceVariant = Color(0xFF9DA39C), outline = Color(0xFF424940),
)

@UnstableApi
class MainActivity : ComponentActivity() {
    private var incoming by mutableStateOf<ListeningApp?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incoming = ListeningApp.origin(this, intent)
    }

    private val consumedVolumePresses = mutableSetOf<Int>()

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.repeatCount == 0) {
                consumedVolumePresses.remove(keyCode)
                if ((application as BedtimeApp).playback.value?.extendFromVolumeKey() == true)
                    consumedVolumePresses.add(keyCode)
            }
            if (keyCode in consumedVolumePresses) return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        consumedVolumePresses.remove(keyCode) || super.onKeyUp(keyCode, event)

    override fun onStart() {
        super.onStart()
        (application as BedtimeApp).also { it.uiVisible = true; it.motionLab.value?.refreshEnvironment() }
    }

    override fun onStop() {
        (application as BedtimeApp).also { it.uiVisible = false; it.motionLab.value?.refreshEnvironment() }
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) incoming = ListeningApp.origin(this, intent)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent {
            var pendingDim by rememberSaveable { mutableStateOf(false) }
            val brightnessPermission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                if (pendingDim) {
                    pendingDim = false
                    if (Settings.System.canWrite(this)) dimPhone()
                }
            }
            MaterialTheme(colorScheme = NightColors) {
                BedtimeScreen(application as BedtimeApp, incoming, { incoming = null }, onDim = {
                    if (Settings.System.canWrite(this)) dimPhone()
                    else {
                        pendingDim = true
                        try {
                            brightnessPermission.launch(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                                Uri.parse("package:$packageName")))
                        } catch (_: ActivityNotFoundException) {
                            pendingDim = false
                            brightnessError()
                        }
                    }
                })
            }
        }
    }

    private fun dimPhone() {
        try {
            // Android's supported system range starts at 1. Manual mode prevents adaptive
            // brightness from raising it again; these settings also apply outside Blund.
            val brightnessSet = Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 1)
            val manualSet = brightnessSet && Settings.System.putInt(contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            if (!manualSet) brightnessError()
        } catch (_: SecurityException) {
            brightnessError()
        }
    }

    private fun brightnessError() {
        Toast.makeText(this, uiText("Could not change phone brightness", "Det gick inte att ändra skärmens ljusstyrka"), Toast.LENGTH_SHORT).show()
    }
}

private class FolderRefreshed : SnackbarVisuals {
    override val message = uiText("Folder refreshed", "Mappen har uppdaterats")
    override val actionLabel: String? = null
    override val withDismissAction = false
    override val duration = SnackbarDuration.Short
}

@UnstableApi
@Composable
private fun BedtimeScreen(app: BedtimeApp, incoming: ListeningApp?, consumed: () -> Unit, onDim: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val library = app.library
    val folders by library.shows.collectAsStateWithLifecycle()
    fun availableApps() = ListeningApp.entries.filter { it.verified(context) || it.id == library.lastShowId }
    var sources by remember { mutableStateOf(availableApps()) }
    var orderRevision by remember { mutableIntStateOf(0) }
    val shows = remember(folders, sources, orderRevision) { library.withListeningApps(folders, sources) }
    val engine by app.playback.collectAsStateWithLifecycle()
    val motionLab by app.motionLab.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val canRestore = remember(shows, engine) {
        val savedId = library.lastShowId
        shows.any { it.id == savedId && (it.tracks.isNotEmpty() || ListeningApp.from(it.id) != null) }
    }
    var fullPlayer by rememberSaveable {
        mutableStateOf(engine?.state?.value?.showId != null || canRestore)
    }
    // Collect the bound engine's initial value directly. A placeholder flow can
    // otherwise expose an actionable library frame before the restored player.
    val playback = engine?.state?.collectAsStateWithLifecycle()?.value ?: PlaybackState()
    val playingShow = shows.find { it.id == playback.showId }
    val showingPlayer = fullPlayer && playingShow != null && playback.trackUri != null && engine != null
    val awaitingPlayback = fullPlayer && engine == null && canRestore
    var renameId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameText by rememberSaveable { mutableStateOf("") }
    var renameDrafts by rememberSaveable { mutableStateOf(hashMapOf<String, String>()) }
    val renameJobs = remember { mutableMapOf<String, kotlinx.coroutines.Job>() }
    var renaming by rememberSaveable { mutableStateOf(false) }
    val browseState = rememberSaveableStateHolder()
    val libraryListState = rememberLazyListState()
    val loadError by library.loadFailure.collectAsStateWithLifecycle()
    val removal by library.removal.collectAsStateWithLifecycle()
    var confirmRebuild by rememberSaveable { mutableStateOf(false) }
    var settingsTarget by rememberSaveable { mutableStateOf<SettingsTarget?>(null) }
    var backgroundTarget by rememberSaveable { mutableStateOf<SettingsTarget?>(null) }
    var showMotionLab by rememberSaveable { mutableStateOf(false) }
    var showMotionSettings by rememberSaveable { mutableStateOf(false) }
    var orderFor by remember { mutableStateOf<Show?>(null) }
    var orderError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var importError by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmReset by remember { mutableStateOf<Show?>(null) }
    var repairForId by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = shows.find { it.id == selectedId }
    val selectedApp = ListeningApp.from(selectedId)
    LaunchedEffect(engine, incoming) {
        val target = incoming ?: return@LaunchedEffect
        val ready = engine ?: return@LaunchedEffect
        sources = availableApps()
        settingsTarget = null
        backgroundTarget = null
        showMotionLab = false
        showMotionSettings = false
        selectedId = target.id
        fullPlayer = true
        ready.playShow(target.show, autoPlay = false)
        consumed()
    }

    DisposableEffect(context, lifecycleOwner) {
        val connection = PlaybackConnection(context) {
            if (app.playback.value == null) fullPlayer = false
            scope.launch { snackbar.showSnackbar(context.getString(
                if (AppLanguage.swedish) R.string.playback_connection_error_sv else R.string.playback_connection_error, context.getString(R.string.app_name))) }
        }
        val lifecycle = lifecycleOwner.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> { sources = availableApps(); connection.start() }
                Lifecycle.Event.ON_STOP -> connection.stop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) connection.start()
        onDispose { lifecycle.removeObserver(observer); connection.stop() }
    }
    LaunchedEffect(awaitingPlayback) {
        if (awaitingPlayback) {
            delay(5_000)
            if (app.playback.value == null) fullPlayer = false
        }
    }
    LaunchedEffect(selectedId, fullPlayer, if (fullPlayer) playingShow?.id else null) {
        if (renaming && renameText == shows.find { it.id == renameId }?.name) renaming = false
    }
    val beginRename: (Show) -> Unit = { show ->
        if (renameId != show.id) { renameId = show.id; renameText = renameDrafts[show.id] ?: show.name }
        renaming = true
    }
    val seriesNames = remember(shows) { shows.map { it.name } }
    val seriesTitle: @Composable (Show, Modifier) -> Unit = { show, modifier ->
        InlineSeriesName(show.name, renaming && renameId == show.id, renameText,
            onChange = { text ->
                renameText = text
                renameDrafts = HashMap(renameDrafts).apply { put(show.id, text) }
                // Each series owns its pending write, which survives player/browsing navigation.
                renameJobs[show.id]?.cancel()
                if (text.isNotBlank()) renameJobs[show.id] = library.editScope.launch {
                    delay(250)
                    try {
                        library.rename(show.id, text)
                        library.shows.value.find { it.id == show.id }?.let { engine?.refreshShow(it, folderScanned = false) }
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (error: Exception) { snackbar.showSnackbar(error.message ?: uiText("Could not rename", "Det gick inte att byta namn")) }
                }
            }, onRename = { beginRename(show) },
            onDone = { if (renameText.isNotBlank()) renaming = false }, modifier = modifier, seriesNames = seriesNames)
    }
    LaunchedEffect(removal) {
        val removed = removal ?: return@LaunchedEffect
        val result = snackbar.showSnackbar((if (AppLanguage.swedish) "Tog bort ${removed.show.name}" else "Removed ${removed.show.name}"), uiText("Undo", "Ångra"), withDismissAction = true,
            duration = SnackbarDuration.Long)
        try {
            if (result == SnackbarResult.ActionPerformed) library.undoRemoval(removed)
            else library.finishRemoval(removed)
        } catch (error: Exception) { snackbar.showSnackbar(error.message ?: uiText("Could not restore series", "Det gick inte att återställa serien")) }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            importError = null
            val result = try {
                try {
                    library.addTree(uri).also { engine?.refreshShow(it.show) }
                } finally { busy = false }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                val reason = error.message ?: uiText("Could not read that folder.", "Det gick inte att läsa mappen.")
                if (shows.isEmpty()) importError = reason else snackbar.showSnackbar(reason)
                return@launch
            }
            if (!result.added) {
                snackbar.showSnackbar(FolderRefreshed())
                return@launch
            }
            val book = result.show
            val message = uiText("Added ${book.name}", "Lade till ${book.name}")
            // Wait for the new row to be laid out before offering to scroll.
            withFrameNanos { }
            val layout = libraryListState.layoutInfo
            val offscreen = library.shows.value.size + sources.size > 1 &&
                layout.visibleItemsInfo.none { it.key == book.id && it.offset + it.size <= layout.viewportEndOffset }
            val action = if (offscreen) uiText("Show", "Visa") else null
            if (snackbar.showSnackbar(message, action, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) {
                val index = library.withListeningApps(library.shows.value, sources).indexOfFirst { it.id == book.id }
                if (index >= 0) {
                    selectedId = null
                    fullPlayer = false
                    libraryListState.scrollToItem(index)
                }
            }
        }
    }

    val repairPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val id = repairForId
        repairForId = null
        if (uri != null && id != null) scope.launch {
            try {
                require(uri.authority == Uri.parse(id).authority &&
                    DocumentsContract.getTreeDocumentId(uri) == DocumentsContract.getDocumentId(Uri.parse(id))) {
                    uiText("Choose the original series folder", "Välj seriens ursprungliga mapp")
                }
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                shows.find { it.id == id }?.let { old -> library.refresh(old)?.let { engine?.refreshShow(it) } }
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { snackbar.showSnackbar(error.message ?: uiText("Could not restore folder access", "Det gick inte att återställa åtkomsten till mappen")) }
        }
    }
    val repair: (PlaybackProblem) -> Unit = { issue ->
        when (issue.repair) {
            PlaybackRepair.SELECT_FOLDER -> { repairForId = issue.showId; repairPicker.launch(Uri.parse(issue.showId)) }
            PlaybackRepair.REFRESH -> engine?.refreshCurrentFolder()
            PlaybackRepair.RETRY -> engine?.retryPlayback()
        }
    }
    LaunchedEffect(library, engine, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                library.shows.value.forEach { existing ->
                    if (Uri.parse(existing.id).scheme == "content") {
                        try { library.refresh(existing)?.let { engine?.refreshShow(it) } }
                        catch (cancel: CancellationException) { throw cancel }
                        catch (_: Exception) {
                            // A failed/partial scan retains every saved file. The active player
                            // owns its contextual error; other series stay quiet while browsing.
                            if (engine?.state?.value?.showId == existing.id) engine?.refreshCurrentFolder()
                        }
                    }
                }
                delay(30_000)
            }
        }
    }

    BackHandler(fullPlayer || selectedId != null) {
        if (fullPlayer) { fullPlayer = false }
        else selectedId = null
    }

    val refreshFeedback = snackbar.takeIf { it.currentSnackbarData?.visuals is FolderRefreshed }
    Scaffold(snackbarHost = { if (showingPlayer && refreshFeedback == null) SnackbarHost(snackbar) }) { padding ->
        if (awaitingPlayback) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        } else if (showingPlayer) {
            FullPlayer(engine!!, playingShow, library, Modifier.padding(padding), refreshFeedback = refreshFeedback,
                onDim = onDim, onRepair = repair,
                onCollapse = { fullPlayer = false },
                onSleep = { settingsTarget = SettingsTarget(playingShow.id, BackgroundView.PLAYER, true) },
                onSettings = { settingsTarget = SettingsTarget(playingShow.id, BackgroundView.PLAYER) },
                seriesTitle = seriesTitle)
        } else Box(Modifier.fillMaxSize()) {
            if (selected != null) {
                val backgrounds by library.backgrounds.settings.collectAsStateWithLifecycle()
                val background = (backgrounds[selected.id] ?: ShowBackgrounds()).forView(BackgroundView.LIST)
                val image = rememberBackgroundImage(library.backgrounds, background)
                PlayerBackgroundImage(image, background, Modifier.matchParentSize())
            }
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp)) {
                Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    if (selected != null) GlyphButton(Glyph.Back, uiText("Library", "Bibliotek")) { selectedId = null }
                    else Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.6875.dp))) {
                        // Crop the adaptive layers to their central 72dp, matching the launcher artwork.
                        Image(painterResource(R.drawable.ic_blund_background), contentDescription = null,
                            modifier = Modifier.matchParentSize().scale(1.5f))
                        Image(painterResource(R.drawable.ic_blund_foreground),
                            contentDescription = stringResource(R.string.app_name),
                            modifier = Modifier.matchParentSize().scale(1.5f))
                    }
                    Row {
                        if (selected == null && loadError == null) GlyphButton(Glyph.Add, uiText("Add a series", "Lägg till en serie"), !busy) { folderPicker.launch(null) }
                        GlyphButton(Glyph.Settings, uiText("Settings", "Inställningar")) {
                            settingsTarget = SettingsTarget(selected?.id)
                        }
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (selected == null) {
                    if (loadError != null) {
                        Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center) {
                            Text(loadError!!)
                            Row {
                                TextButton(enabled = !busy, onClick = { scope.launch {
                                    busy = true
                                    try { library.retryLoad() } finally { busy = false }
                                } }) { Text(uiText("Retry", "Försök igen")) }
                                TextButton(enabled = !busy, onClick = { confirmRebuild = true }) { Text(uiText("Rebuild…", "Bygg om…")) }
                            }
                        }
                    } else if (shows.isEmpty()) {
                        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.Center) {
                            importError?.let {
                                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 8.dp))
                            }
                            Button(onClick = { folderPicker.launch(null) }, enabled = !busy) { Text(uiText("Choose a folder", "Välj en mapp")) }
                        }
                    } else ReorderableList(shows, key = { it.id }, listState = libraryListState,
                        modifier = Modifier.weight(1f), commitScope = library.editScope,
                        onCommit = { ordered -> library.orderLibrary(ordered); orderRevision++ }) { show, reordering ->
                            val source = ListeningApp.from(show.id)
                            val progress = library.progress(show.id)
                            val uri = if (playback.showId == show.id) playback.trackUri else progress.uri
                            val saved = show.tracks.indexOfFirst { it.uri == uri }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Row(Modifier.weight(1f).clickable(enabled = !reordering) { selectedId = show.id }
                                    .padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (source != null) ListeningIcon(source, Modifier.padding(end = 14.dp).size(44.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(show.name, fontSize = 21.sp, fontWeight = FontWeight.Medium)
                                        val detail = when {
                                            source != null -> playback.sourceTitle.takeIf { playback.showId == show.id }
                                            saved >= 0 -> "${saved + 1} / ${show.tracks.size} · ${show.tracks[saved].title}"
                                            else -> fileCount(show.tracks.size)
                                        }
                                        if (detail != null) {
                                            Spacer(Modifier.height(5.dp))
                                            Text(detail, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                                FilledIconButton(onClick = { engine?.playShow(show); fullPlayer = true },
                                    enabled = !reordering && engine != null && (source != null || show.tracks.isNotEmpty()),
                                    modifier = Modifier.padding(start = 12.dp).size(56.dp)) {
                                    GlyphIcon(Glyph.Play, (if (AppLanguage.swedish) "Spela upp ${show.name}" else "Play ${show.name}"), Modifier.size(30.dp))
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                    }
                } else if (selectedApp != null) {
                    ListeningContents(selectedApp, playback, engine != null,
                        onSleep = { settingsTarget = SettingsTarget(selected.id, expandTimer = true) },
                        onPlay = { engine?.playShow(selected); fullPlayer = true })
                } else {
                    browseState.SaveableStateProvider(selected.id) {
                        ShowContents(selected, library, engine, Modifier.weight(1f), seriesTitle = seriesTitle,
                            onPlay = { index -> engine?.playShow(selected, index); fullPlayer = true },
                            onOrder = { orderError = null; orderFor = selected },
                            onSleep = { settingsTarget = SettingsTarget(selected.id, expandTimer = true) }, onReset = { confirmReset = selected },
                            onRefresh = { scope.launch {
                                busy = true
                                val failure = try {
                                    library.refresh(selected)
                                    library.shows.value.find { it.id == selected.id }?.let { engine?.refreshShow(it) }
                                    null
                                } catch (cancel: CancellationException) { throw cancel }
                                catch (error: Exception) { error.message ?: uiText("Refresh failed", "Uppdateringen misslyckades") }
                                finally { busy = false }
                                if (failure == null) snackbar.showSnackbar(FolderRefreshed()) else snackbar.showSnackbar(failure)
                            } },
                            onRemove = { scope.launch {
                                try {
                                    if (renameId == selected.id && renameText.isNotBlank()) {
                                        renameJobs[selected.id]?.cancel()
                                        library.rename(selected.id, renameText)
                                    }
                                    engine?.clearShow(selected.id)
                                    library.remove(selected.id)
                                    selectedId = null
                                } catch (error: Exception) { snackbar.showSnackbar(error.message ?: uiText("Could not update the library", "Det gick inte att uppdatera biblioteket")) }
                            } },
                            onShare = {
                                val listing = buildString {
                                    appendLine(selected.name)
                                    selected.tracks.forEach { appendLine((it.folders + it.filename).joinToString(" / ")) }
                                }
                                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, listing)
                                }, uiText("Share folder names", "Dela mappnamn")))
                        })
                    }
                }
                playback.problem?.let { PlaybackProblemRow(it, repair) }
                SnackbarHost(snackbar, Modifier.fillMaxWidth())
                if (playingShow != null) engine?.let { ready ->
                    MiniPlayer(ready, playingShow, onOpen = { fullPlayer = true })
                }
            }
        }
    }

    if (confirmRebuild) {
        AlertDialog(onDismissRequest = { if (!busy) confirmRebuild = false }, title = { Text(uiText("Rebuild library?", "Bygga om biblioteket?")) },
            text = { Text(uiText("Keep a copy of the unreadable index, then start an empty library. Re-add folders afterward. Names and ordering will remain in the protected copy.", "En kopia av det oläsbara registret sparas innan ett tomt bibliotek skapas. Lägg till mapparna igen efteråt. Namn och ordning finns kvar i den skyddade kopian.")) },
            confirmButton = { TextButton(enabled = !busy, onClick = { scope.launch {
                busy = true
                try { library.rebuild(); confirmRebuild = false }
                catch (error: Exception) { snackbar.showSnackbar(error.message ?: uiText("Could not protect the index", "Det gick inte att skydda registret")) }
                finally { busy = false }
            } }) { Text(uiText("Protect copy & rebuild", "Skydda kopian och bygg om")) } },
            dismissButton = { TextButton(enabled = !busy, onClick = { confirmRebuild = false }) { Text(uiText("Cancel", "Avbryt")) } })
    }

    orderFor?.let { show ->
        OrderEditor(show, onDismiss = { if (!busy) orderFor = null }, saving = busy, error = orderError,
            onSave = { uris -> scope.launch {
                busy = true
                orderError = null
                try {
                    library.setOrder(show.id, uris)
                    library.shows.value.find { it.id == show.id }?.let { engine?.refreshShow(it, folderScanned = false) }
                    orderFor = null
                } catch (error: Exception) {
                    orderError = error.message ?: uiText("Could not save the order", "Det gick inte att spara ordningen")
                } finally { busy = false }
            } })
    }

    settingsTarget?.let { origin ->
        // The player can change while a form is open. Capture its id only at entry.
        var shortcut by rememberSaveable { mutableStateOf<SettingsTarget?>(null) }
        val target = shortcut ?: origin
        val show = shows.find { it.id == target.id }
        val drafts = rememberSaveableStateHolder()
        val close: () -> Unit = {
            if (shortcut != null) {
                drafts.removeState(target)
                shortcut = null
            } else settingsTarget = null
        }
        if (target.id != null && show == null) {
            LaunchedEffect(target) { close() }
        } else drafts.SaveableStateProvider(target) {
            var error by rememberSaveable { mutableStateOf<String?>(null) }
            val current = show != null && playback.showId == show.id
            SeriesSettingsDialog(library, show, busy, error, target.expandTimer,
                player = playingShow, playing = playback.playing,
                activeTimer = playback.timerSettings, timeAdjustmentMs = playback.timeAdjustmentMs,
                onPlayer = if (shortcut == null) ({ id -> shortcut = SettingsTarget(id, BackgroundView.PLAYER) }) else null,
                onMotion = { showMotionSettings = true },
                onBackground = { backgroundTarget = target },
                onDismiss = close,
                onCancelTimer = if (current && playback.timerActive) ({
                    if (engine?.state?.value?.showId == target.id) engine?.cancelTimer()
                    close()
                }) else null,
                onSave = { settings, audio, copySource, language -> scope.launch {
                    busy = true
                    error = null
                    try {
                        applySavedSettings(library, engine, target.id, settings, audio, copySource)
                        language?.let { AppLanguage.select(context, it) }
                        close()
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (failure: Exception) {
                        error = failure.message ?: uiText("Could not save settings", "Det gick inte att spara inställningarna")
                    } finally { busy = false }
                } })
        }
    }

    backgroundTarget?.let { target ->
        shows.find { it.id == target.id }?.let { show ->
            BackgroundSettingsDialog(show, library.backgrounds, onDismiss = { backgroundTarget = null },
                initialView = target.view, seriesNames = seriesNames)
        }
    }

    if (showMotionSettings) {
        MotionSettingsDialog(app.motionSettings, motionLab, onLab = { showMotionLab = true },
            onDismiss = { showMotionSettings = false })
    }

    if (showMotionLab && motionLab != null && engine != null) {
        MotionLabDialog(motionLab!!, engine!!, onDismiss = { showMotionLab = false })
    } else if (showMotionLab) {
        AlertDialog(onDismissRequest = { showMotionLab = false },
            title = { Text(uiText("Motion lab", "Rörelselabb")) },
            text = { Text(uiText("Connecting to playback…", "Ansluter till spelaren…")) },
            confirmButton = { TextButton(onClick = { showMotionLab = false }) { Text(uiText("Close", "Stäng")) } })
    }

    confirmReset?.let { show ->
        AlertDialog(onDismissRequest = { confirmReset = null }, title = { Text((if (AppLanguage.swedish) "Börja om med ${show.name}?" else "Start ${show.name} over?")) },
            text = { Text(uiText("Reset this book/show to its first file and begin playing. Your sleep settings stay saved.", "Börja spela boken eller serien från den första filen. Inställningarna för insomningstimern sparas.")) },
            confirmButton = { TextButton(onClick = {
                engine?.playShow(show, startOver = true); fullPlayer = true; confirmReset = null
            }) { Text(uiText("Start over", "Börja om")) } },
            dismissButton = { TextButton(onClick = { confirmReset = null }) { Text(uiText("Cancel", "Avbryt")) } })
    }
}

@UnstableApi
@Composable
private fun ShowContents(show: Show, library: Library, engine: PlaybackEngine?, modifier: Modifier,
    seriesTitle: @Composable (Show, Modifier) -> Unit,
    onSleep: () -> Unit, onReset: () -> Unit, onRefresh: () -> Unit, onRemove: () -> Unit, onShare: () -> Unit,
    onOrder: () -> Unit, onPlay: (Int?) -> Unit) {
    val playback by (engine?.state ?: remember { kotlinx.coroutines.flow.MutableStateFlow(PlaybackState()) })
        .collectAsStateWithLifecycle()
    val saved = library.progress(show.id)
    val currentUri = if (playback.showId == show.id) playback.trackUri else saved.uri
    val current = show.tracks.indexOfFirst { it.uri == currentUri }.coerceAtLeast(0)
    var labels by rememberSaveable(show.id) { mutableStateOf(true) }
    var menu by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var positioned by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(show.id) {
        if (!positioned && show.tracks.isNotEmpty()) { listState.scrollToItem(current); positioned = true }
    }
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            seriesTitle(show, Modifier.weight(1f).padding(vertical = 8.dp))
            Box {
                GlyphButton(Glyph.More, uiText("Series options", "Seriealternativ")) { menu = true }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(uiText("Refresh files", "Uppdatera filer")) }, onClick = { menu = false; onRefresh() })
                    if (show.tracks.size > 1 || show.manualOrder) {
                        DropdownMenuItem(text = { Text(uiText("Edit order", "Ändra ordning")) }, onClick = { menu = false; onOrder() })
                    }
                    DropdownMenuItem(text = { Text(uiText("Share folder names", "Dela mappnamn")) }, onClick = { menu = false; onShare() })
                    DropdownMenuItem(text = { Text(uiText("Start over", "Börja om")) }, enabled = engine != null,
                        onClick = { menu = false; onReset() })
                    DropdownMenuItem(text = { Text(uiText("Remove from library", "Ta bort från biblioteket")) }, onClick = { menu = false; onRemove() })
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlyphButton(Glyph.Sleep, uiText("Sleep timer", "Insomningstimer"), onClick = onSleep)
            IconToggleButton(checked = labels, onCheckedChange = { labels = it }) {
                GlyphIcon(Glyph.Tag, uiText("Folder labels", "Mappnamn"))
            }
            GlyphButton(Glyph.Locate, uiText("Current episode", "Aktuellt avsnitt")) {
                scope.launch {
                    if (show.tracks.isNotEmpty()) listState.scrollToItem(current)
                }
            }
        }
        ReorderableList(show.tracks, key = { it.uri }, listState = listState, modifier = Modifier.weight(1f), rowColor = Color.Transparent,
            commitScope = library.editScope,
            onCommit = { ordered ->
                library.setOrder(show.id, ordered.map { it.uri })
                library.shows.value.find { it.id == show.id }?.let { engine?.refreshShow(it, folderScanned = false) }
            }) { track, reordering ->
                val isCurrent = track.uri == show.tracks.getOrNull(current)?.uri
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(if (isCurrent) MaterialTheme.colorScheme.primary.copy(alpha = 0.13f) else Color.Transparent)
                    .clickable(enabled = engine != null && !reordering) { onPlay(show.tracks.indexOf(track)) }
                    .padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.padding(end = 10.dp).width(4.dp).height(36.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (isCurrent) MaterialTheme.colorScheme.primary else Color.Transparent))
                    Column(Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(track.title,
                        color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        fontWeight = if (isCurrent) FontWeight.Medium else FontWeight.Normal)
                    if (labels) TrackLabels(track)
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp), horizontalArrangement = Arrangement.Center) {
            Button(onClick = { onPlay(null) }, enabled = engine != null && show.tracks.isNotEmpty(),
                modifier = Modifier.widthIn(min = 200.dp).height(72.dp)) {
                GlyphIcon(Glyph.Play, null, Modifier.size(36.dp))
                Spacer(Modifier.width(12.dp))
                Text(playActionLabel(playback.playing && playback.showId == show.id, currentUri in show.trackUris),
                    fontSize = 20.sp)
            }
        }
    }
}

internal fun fileCount(count: Int) = if (count == 1) uiText("1 file", "1 fil") else uiText("$count files", "$count filer")

internal fun playActionLabel(playing: Boolean, hasBookmark: Boolean) = when {
    playing -> uiText("Open player", "Öppna spelaren")
    hasBookmark -> uiText("Resume", "Fortsätt")
    else -> uiText("Play", "Spela upp")
}

fun durationLabel(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
        else "%d:%02d".format(seconds / 60, seconds % 60)
}
