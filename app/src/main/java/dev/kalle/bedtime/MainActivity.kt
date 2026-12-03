package dev.kalle.bedtime

import android.content.Intent
import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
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
                BedtimeScreen(application as BedtimeApp, onDim = {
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
        Toast.makeText(this, "Could not change phone brightness", Toast.LENGTH_SHORT).show()
    }
}

@UnstableApi
@Composable
private fun BedtimeScreen(app: BedtimeApp, onDim: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val library = app.library
    val shows by library.shows.collectAsStateWithLifecycle()
    val engine by app.playback.collectAsStateWithLifecycle()
    val motionLab by app.motionLab.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var fullPlayer by rememberSaveable { mutableStateOf(library.lastShowId != null || engine?.state?.value?.showId != null) }
    val playback by (engine?.state ?: remember { kotlinx.coroutines.flow.MutableStateFlow(PlaybackState()) })
        .collectAsStateWithLifecycle()
    val playingShow = shows.find { it.id == playback.showId }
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
    var sleepFor by remember { mutableStateOf<Show?>(null) }
    var backgroundForId by rememberSaveable { mutableStateOf<String?>(null) }
    var editDefaults by remember { mutableStateOf(false) }
    var settingsError by remember { mutableStateOf<String?>(null) }
    var showMotionLab by rememberSaveable { mutableStateOf(false) }
    var showMotionSettings by rememberSaveable { mutableStateOf(false) }
    var orderFor by remember { mutableStateOf<Show?>(null) }
    var orderError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf<Show?>(null) }
    var repairForId by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = shows.find { it.id == selectedId }

    DisposableEffect(context, lifecycleOwner) {
        val connection = PlaybackConnection(context) {
            scope.launch { snackbar.showSnackbar(context.getString(
                R.string.playback_connection_error, context.getString(R.string.app_name))) }
        }
        val lifecycle = lifecycleOwner.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> connection.start()
                Lifecycle.Event.ON_STOP -> connection.stop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) connection.start()
        onDispose { lifecycle.removeObserver(observer); connection.stop() }
    }
    val beginRename: (Show) -> Unit = { show ->
        if (renameId != show.id) { renameId = show.id; renameText = renameDrafts[show.id] ?: show.name }
        renaming = true
    }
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
                        library.shows.value.find { it.id == show.id }?.let { engine?.refreshShow(it) }
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (error: Exception) { snackbar.showSnackbar(error.message ?: "Could not rename") }
                }
            }, onDone = { if (renameText.isNotBlank()) renaming = false }, modifier = modifier)
    }
    LaunchedEffect(removal) {
        val removed = removal ?: return@LaunchedEffect
        val result = snackbar.showSnackbar("Removed ${removed.show.name}", "Undo", withDismissAction = true,
            duration = SnackbarDuration.Long)
        try {
            if (result == SnackbarResult.ActionPerformed) library.undoRemoval(removed)
            else library.finishRemoval(removed)
        } catch (error: Exception) { snackbar.showSnackbar(error.message ?: "Could not restore series") }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                val count = library.addTree(uri)
                library.shows.value.forEach { engine?.refreshShow(it) }
                snackbar.showSnackbar("Added $count ${if (count == 1) "book/show" else "books/shows"}")
            } catch (error: Exception) {
                snackbar.showSnackbar(error.message ?: "Could not read that folder.")
            } finally { busy = false }
        }
    }

    val repairPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val id = repairForId
        repairForId = null
        if (uri != null && id != null) scope.launch {
            try {
                require(uri.authority == Uri.parse(id).authority &&
                    DocumentsContract.getTreeDocumentId(uri) == DocumentsContract.getDocumentId(Uri.parse(id))) {
                    "Choose the original series folder"
                }
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                shows.find { it.id == id }?.let { old -> library.refresh(old)?.let { engine?.refreshShow(it) } }
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { snackbar.showSnackbar(error.message ?: "Could not restore folder access") }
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

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        if (fullPlayer && playingShow != null && playback.trackUri != null && engine != null) {
            FullPlayer(engine!!, playingShow, library, Modifier.padding(padding),
                onDim = onDim, onRepair = repair,
                onCollapse = { fullPlayer = false },
                onSleep = { sleepFor = playingShow }, onSettings = { settingsError = null; sleepFor = playingShow },
                onBackground = { backgroundForId = playingShow.id },
                onRename = { beginRename(playingShow) }, seriesTitle = seriesTitle)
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
                    if (selected != null) GlyphButton(Glyph.Back, "Library") { selectedId = null }
                    else Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.6875.dp))) {
                        // Crop the adaptive layers to their central 72dp, matching the launcher artwork.
                        Image(painterResource(R.drawable.ic_blund_background), contentDescription = null,
                            modifier = Modifier.matchParentSize().scale(1.5f))
                        Image(painterResource(R.drawable.ic_blund_foreground),
                            contentDescription = stringResource(R.string.app_name),
                            modifier = Modifier.matchParentSize().scale(1.5f))
                    }
                    Row {
                        if (selected == null && loadError == null) GlyphButton(Glyph.Add, "Add a series", !busy) { folderPicker.launch(null) }
                        GlyphButton(Glyph.Settings, "Settings") {
                            settingsError = null
                            if (selected != null) sleepFor = selected else editDefaults = true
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
                                } }) { Text("Retry") }
                                TextButton(enabled = !busy, onClick = { confirmRebuild = true }) { Text("Rebuild…") }
                            }
                        }
                    } else if (shows.isEmpty()) {
                        Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center) {
                            Button(onClick = { folderPicker.launch(null) }, enabled = !busy) { Text("Choose a folder") }
                        }
                    } else ReorderableList(shows, key = { it.id }, listState = libraryListState,
                        modifier = Modifier.weight(1f), commitScope = library.editScope,
                        onCommit = { ordered -> library.setShowOrder(ordered.map { it.id }) }) { show, reordering ->
                            val progress = library.progress(show.id)
                            val uri = if (playback.showId == show.id) playback.trackUri else progress.uri
                            val saved = show.tracks.indexOfFirst { it.uri == uri }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).clickable(enabled = !reordering) { selectedId = show.id }
                                .padding(vertical = 18.dp)) {
                                Text(show.name, fontSize = 21.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(5.dp))
                                Text(if (saved >= 0) "${saved + 1} / ${show.tracks.size} · ${show.tracks[saved].title}"
                                    else "${show.tracks.size} files", maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            FilledIconButton(onClick = { engine?.playShow(show); fullPlayer = true },
                                enabled = !reordering && engine != null && show.tracks.isNotEmpty(),
                                modifier = Modifier.padding(start = 12.dp).size(56.dp)) {
                                GlyphIcon(Glyph.Play, "Play ${show.name}", Modifier.size(30.dp))
                            }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                    }
                } else {
                    browseState.SaveableStateProvider(selected.id) {
                        ShowContents(selected, library, engine, Modifier.weight(1f), seriesTitle = seriesTitle,
                            onPlay = { index -> engine?.playShow(selected, index); fullPlayer = true },
                            onRename = { beginRename(selected) },
                            onOrder = { orderError = null; orderFor = selected },
                            onBackground = { backgroundForId = selected.id },
                            onSleep = { sleepFor = selected }, onReset = { confirmReset = selected },
                            onRefresh = { scope.launch {
                                busy = true
                                try {
                                    library.refresh(selected)
                                    library.shows.value.find { it.id == selected.id }?.let { engine?.refreshShow(it) }
                                    snackbar.showSnackbar("Folder refreshed")
                                } catch (error: Exception) { snackbar.showSnackbar(error.message ?: "Refresh failed") }
                                finally { busy = false }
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
                                } catch (error: Exception) { snackbar.showSnackbar(error.message ?: "Could not update the library") }
                            } },
                            onShare = {
                                val listing = buildString {
                                    appendLine(selected.name)
                                    selected.tracks.forEach { appendLine((it.folders + it.filename).joinToString(" / ")) }
                                }
                                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, listing)
                                }, "Share folder names"))
                        })
                    }
                }
                playback.problem?.let { PlaybackProblemRow(it, repair) }
                if (playingShow != null) engine?.let { ready ->
                    MiniPlayer(ready, playingShow, onOpen = { fullPlayer = true })
                }
            }
        }
    }

    shows.find { it.id == backgroundForId }?.let { show ->
        BackgroundSettingsDialog(show, library.backgrounds, onDismiss = { backgroundForId = null },
            initialView = if (fullPlayer) BackgroundView.PLAYER else BackgroundView.LIST)
    }

    if (confirmRebuild) {
        AlertDialog(onDismissRequest = { if (!busy) confirmRebuild = false }, title = { Text("Rebuild library?") },
            text = { Text("Keep a copy of the unreadable index, then start an empty library. Re-add folders afterward. Names and ordering will remain in the protected copy.") },
            confirmButton = { TextButton(enabled = !busy, onClick = { scope.launch {
                busy = true
                try { library.rebuild(); confirmRebuild = false }
                catch (error: Exception) { snackbar.showSnackbar(error.message ?: "Could not protect the index") }
                finally { busy = false }
            } }) { Text("Protect copy & rebuild") } },
            dismissButton = { TextButton(enabled = !busy, onClick = { confirmRebuild = false }) { Text("Cancel") } })
    }

    orderFor?.let { show ->
        OrderEditor(show, onDismiss = { if (!busy) orderFor = null }, saving = busy, error = orderError,
            onSave = { uris -> scope.launch {
                busy = true
                orderError = null
                try {
                    library.setOrder(show.id, uris)
                    library.shows.value.find { it.id == show.id }?.let { engine?.refreshShow(it) }
                    orderFor = null
                } catch (error: Exception) {
                    orderError = error.message ?: "Could not save the order"
                } finally { busy = false }
            } })
    }

    if (editDefaults || sleepFor != null) {
        val show = sleepFor
        SeriesSettingsDialog(library, show, busy, settingsError,
            onMotion = { showMotionSettings = true },
            onBackground = show?.let { { backgroundForId = it.id } },
            onDismiss = { editDefaults = false; sleepFor = null; settingsError = null },
            onCancelTimer = if (show != null && playback.showId == show.id && playback.timerActive) ({
                engine?.cancelTimer()
                sleepFor = null
            }) else null,
            onSave = { settings, audio, copySource -> scope.launch {
                busy = true
                settingsError = null
                try {
                    applySavedSettings(library, engine, show?.id, settings, audio, copySource)
                    editDefaults = false; sleepFor = null
                } catch (error: Exception) {
                    settingsError = error.message ?: "Could not save settings"
                } finally { busy = false }
            } })
    }

    if (showMotionSettings) {
        MotionSettingsDialog(app.motionSettings, motionLab, onLab = { showMotionLab = true },
            onDismiss = { showMotionSettings = false })
    }

    if (showMotionLab && motionLab != null && engine != null) {
        MotionLabDialog(motionLab!!, engine!!, onDismiss = { showMotionLab = false })
    } else if (showMotionLab) {
        AlertDialog(onDismissRequest = { showMotionLab = false },
            title = { Text("Motion lab") },
            text = { Text("Connecting to playback…") },
            confirmButton = { TextButton(onClick = { showMotionLab = false }) { Text("Close") } })
    }

    confirmReset?.let { show ->
        AlertDialog(onDismissRequest = { confirmReset = null }, title = { Text("Start ${show.name} over?") },
            text = { Text("Reset this book/show to its first file and begin playing. Your sleep settings stay saved.") },
            confirmButton = { TextButton(onClick = {
                engine?.playShow(show, startOver = true); fullPlayer = true; confirmReset = null
            }) { Text("Start over") } },
            dismissButton = { TextButton(onClick = { confirmReset = null }) { Text("Cancel") } })
    }
}

@UnstableApi
@Composable
private fun ShowContents(show: Show, library: Library, engine: PlaybackEngine?, modifier: Modifier,
    seriesTitle: @Composable (Show, Modifier) -> Unit,
    onSleep: () -> Unit, onReset: () -> Unit, onRefresh: () -> Unit, onRemove: () -> Unit, onShare: () -> Unit,
    onOrder: () -> Unit, onRename: () -> Unit, onBackground: () -> Unit, onPlay: (Int?) -> Unit) {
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
                GlyphButton(Glyph.More, "Series options") { menu = true }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; onRename() })
                    DropdownMenuItem(text = { Text("Backgrounds") }, onClick = { menu = false; onBackground() })
                    DropdownMenuItem(text = { Text("Refresh files") }, onClick = { menu = false; onRefresh() })
                    DropdownMenuItem(text = { Text("Edit order") }, onClick = { menu = false; onOrder() })
                    DropdownMenuItem(text = { Text("Share folder names") }, onClick = { menu = false; onShare() })
                    DropdownMenuItem(text = { Text("Start over") }, enabled = engine != null,
                        onClick = { menu = false; onReset() })
                    DropdownMenuItem(text = { Text("Remove from library") }, onClick = { menu = false; onRemove() })
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlyphButton(Glyph.Sleep, "Sleep timer", onClick = onSleep)
            IconToggleButton(checked = labels, onCheckedChange = { labels = it }) {
                GlyphIcon(Glyph.Tag, "Folder labels")
            }
            GlyphButton(Glyph.Locate, "Current episode") {
                scope.launch {
                    if (show.tracks.isNotEmpty()) listState.scrollToItem(current)
                }
            }
        }
        ReorderableList(show.tracks, key = { it.uri }, listState = listState, modifier = Modifier.weight(1f), rowColor = Color.Transparent,
            commitScope = library.editScope,
            onCommit = { ordered ->
                library.setOrder(show.id, ordered.map { it.uri })
                library.shows.value.find { it.id == show.id }?.let { engine?.refreshShow(it) }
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
                Text("Resume", fontSize = 20.sp)
            }
        }
    }
}

fun durationLabel(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
        else "%d:%02d".format(seconds / 60, seconds % 60)
}
