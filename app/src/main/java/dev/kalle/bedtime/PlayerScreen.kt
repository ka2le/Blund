package dev.kalle.bedtime

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi

@UnstableApi
@Composable
fun MiniPlayer(engine: PlaybackEngine, show: Show, onOpen: () -> Unit) {
    val state by engine.state.collectAsStateWithLifecycle()
    val track = show.tracks.find { it.uri == state.trackUri } ?: return
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(Modifier.clickable(onClick = onOpen).padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(show.name, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.title, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            GlyphButton(if (state.playing) Glyph.Pause else Glyph.Play, if (state.playing) uiText("Pause", "Pausa") else uiText("Play", "Spela upp")) {
                engine.togglePlay()
            }
            GlyphButton(Glyph.Next, uiText("Next episode", "Nästa avsnitt"), state.index < show.tracks.lastIndex) { engine.next() }
        }
    }
}

@UnstableApi
@Composable
fun FullPlayer(engine: PlaybackEngine, show: Show, library: Library, modifier: Modifier = Modifier,
    onDim: () -> Unit,
    onCollapse: () -> Unit, onSleep: () -> Unit, onSettings: () -> Unit,
    onRepair: (PlaybackProblem) -> Unit,
    seriesTitle: @Composable (Show, Modifier) -> Unit) {
    val state by engine.state.collectAsStateWithLifecycle()
    val track = show.tracks.find { it.uri == state.trackUri } ?: return
    var editingTimer by remember(show.id) { mutableStateOf(false) }
    val backgrounds by library.backgrounds.settings.collectAsStateWithLifecycle()
    val background = (backgrounds[show.id] ?: ShowBackgrounds()).forView(BackgroundView.PLAYER)
    val backgroundImage = rememberBackgroundImage(library.backgrounds, background)
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        PlayerBackgroundImage(backgroundImage, background, Modifier.matchParentSize())
        BoxWithConstraints(modifier.fillMaxSize()) {
            val buttonSize = (maxHeight * 0.33f).coerceIn(128.dp, 260.dp)
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
                .padding(horizontal = 24.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    GlyphButton(Glyph.Down, uiText("Return to browsing", "Tillbaka till biblioteket"), onClick = onCollapse)
                    IconButton(onClick = onDim) {
                        Icon(painterResource(R.drawable.ic_blund_eye),
                            contentDescription = uiText("Dim phone screen", "Dämpa skärmens ljusstyrka"),
                            tint = MaterialTheme.colorScheme.onSurface)
                    }
                    GlyphButton(Glyph.Settings, uiText("Settings", "Inställningar"), onClick = onSettings)
                }
                Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    ProvideTextStyle(MaterialTheme.typography.headlineSmall.copy(fontSize = 25.sp,
                        fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)) {
                        seriesTitle(show, Modifier)
                    }
                    if (track.section.isNotBlank()) Text(track.section, fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.title, fontSize = 17.sp, color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp),
                        maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                Button(onClick = engine::togglePlay, shape = CircleShape, modifier = Modifier.size(buttonSize),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)),
                    contentPadding = PaddingValues(0.dp), colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        contentColor = MaterialTheme.colorScheme.primary)) {
                    GlyphIcon(if (state.playing) Glyph.Pause else Glyph.Play,
                        if (state.playing) uiText("Pause", "Pausa") else uiText("Play", "Spela upp"), Modifier.size(buttonSize * 0.40f))
                }
                Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                        if (state.canReturnToJump) {
                            GlyphButton(Glyph.Undo, uiText("Undo jump", "Ångra hopp")) { engine.returnToPreviousPosition() }
                        } else {
                            GlyphButton(if (state.previousRestarts) Glyph.Restart else Glyph.Previous,
                                if (state.previousRestarts) uiText("Restart episode", "Börja om avsnittet") else uiText("Previous episode", "Föregående avsnitt")) { engine.previous() }
                        }
                        GlyphButton(Glyph.Next, uiText("Next episode", "Nästa avsnitt"), state.index < show.tracks.lastIndex) { engine.next() }
                    }
                    var seeking by remember(state.trackUri) { mutableStateOf<Float?>(null) }
                    Slider(value = seeking ?: state.positionMs.toFloat().coerceAtMost(state.durationMs.toFloat()),
                        onValueChange = { seeking = it },
                        onValueChangeFinished = { seeking?.let { engine.seek(it.toLong()) }; seeking = null },
                        valueRange = 0f..state.durationMs.toFloat().coerceAtLeast(1f), enabled = state.durationMs > 0)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(durationLabel(seeking?.toLong() ?: state.positionMs), fontSize = 12.sp)
                        Text(durationLabel(state.durationMs), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    val settings = state.timerSettings
                    val defaults = library.sleep(show.id)
                    val mode = (settings ?: defaults).mode
                    // Keep the entire timer in the original compact bottom footprint.
                    Row(Modifier.fillMaxWidth().height(80.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(72.dp), contentAlignment = Alignment.Center) {
                            IconButton(onClick = onSleep, modifier = Modifier.size(56.dp)) {
                                GlyphIcon(Glyph.Sleep, uiText("Sleep timer", "Insomningstimer"), Modifier.size(28.dp))
                            }
                        }
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (settings != null) {
                                val hasTime = mode in listOf(SleepMode.MINUTES, SleepMode.FIRST, SleepMode.LAST)
                                if (hasTime) SleepTimerReadout(
                                    remainingMs = (settings.minutes * 60_000L + state.timeAdjustmentMs - state.listenedMs).coerceAtLeast(0),
                                    onClick = { editingTimer = true })
                                else if (state.sleepRemainingMs != null) SleepTimerReadout(
                                    remainingMs = state.sleepRemainingMs!!,
                                    label = if (mode == SleepMode.FILES)
                                        (if (AppLanguage.swedish) "${(settings.files - state.completedFiles).coerceAtLeast(0)} avsn." else "${(settings.files - state.completedFiles).coerceAtLeast(0)} ep") else null,
                                    onClick = { editingTimer = true })
                                else if (mode == SleepMode.FILES) Text(
                                    (if (AppLanguage.swedish) "${(settings.files - state.completedFiles).coerceAtLeast(0)} avsn." else "${(settings.files - state.completedFiles).coerceAtLeast(0)} ep"),
                                    modifier = Modifier.clickable(onClickLabel = uiText("Adjust sleep timer", "Justera insomningstimern")) { editingTimer = true },
                                    fontSize = 24.sp, color = MaterialTheme.colorScheme.primary)
                                val detail = listOfNotNull(
                                    state.sleepRemainingMs?.let { durationLabel(it + 999) }.takeIf { mode == SleepMode.FILES },
                                    (if (AppLanguage.swedish) "${(settings.files - state.completedFiles).coerceAtLeast(0)} avsn." else "${(settings.files - state.completedFiles).coerceAtLeast(0)} ep").takeIf {
                                        mode == SleepMode.FIRST || mode == SleepMode.LAST },
                                    uiText("first", "först").takeIf { mode == SleepMode.FIRST },
                                    uiText("last", "sist").takeIf { mode == SleepMode.LAST },
                                    uiText("section end", "slut på delen").takeIf { settings.stopAtSectionEnd }).joinToString(" · ")
                                if (detail.isNotEmpty()) Text(detail, fontSize = 10.sp, lineHeight = 12.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Column(Modifier.width(72.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            val combined = mode == SleepMode.FIRST || mode == SleepMode.LAST
                            if (mode in listOf(SleepMode.MINUTES, SleepMode.FIRST, SleepMode.LAST)) {
                                TextButton(onClick = { engine.extendTimer(minutes = true) },
                                    modifier = Modifier.fillMaxWidth().height(if (combined) 36.dp else 56.dp),
                                    contentPadding = PaddingValues(4.dp)) {
                                    Text("+${defaults.minuteStep}m", fontSize = 16.sp)
                                }
                            }
                            if (mode in listOf(SleepMode.FILES, SleepMode.FIRST, SleepMode.LAST)) {
                                TextButton(onClick = { engine.extendTimer(minutes = false) },
                                    modifier = Modifier.fillMaxWidth().height(if (combined) 36.dp else 56.dp),
                                    contentPadding = PaddingValues(4.dp)) {
                                    GlyphIcon(Glyph.Next, uiText("Add episodes", "Lägg till avsnitt"), Modifier.size(18.dp))
                                    Text(" +${defaults.fileStep}", fontSize = 16.sp)
                                }
                            }
                        }
                    }
                    state.message?.let { Text(it, fontSize = 12.sp, textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp)) }
                    state.problem?.let { problem ->
                        key(problem) {
                            val reveal = remember { BringIntoViewRequester() }
                            var placed by remember { mutableStateOf(false) }
                            // Reveal a new failure once; later playback ticks and manual
                            // scrolling must not pull the listener back to the error.
                            LaunchedEffect(placed) {
                                if (placed) reveal.bringIntoView()
                            }
                            PlaybackProblemRow(problem, onRepair,
                                Modifier.bringIntoViewRequester(reveal)
                                    .onGloballyPositioned { placed = true })
                        }
                    }
                }
            }
        }
    }
    if (editingTimer) {
        val defaults = library.sleep(show.id)
        val settings = state.timerSettings
        SleepTimerPicker(remainingMs = settings?.let {
            (it.minutes * 60_000L + state.timeAdjustmentMs - state.listenedMs).coerceAtLeast(0)
        } ?: defaults.minutes * 60_000L,
            mode = settings?.mode ?: SleepMode.OFF, defaults = defaults,
            onTime = engine::setTimerTime, onFiles = engine::setTimerFiles,
            onRestore = engine::restoreTimerPreset, onDismiss = { editingTimer = false })
    }
}

@Composable
internal fun PlaybackProblemRow(problem: PlaybackProblem, onRepair: (PlaybackProblem) -> Unit,
    modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(problem.text, Modifier.weight(1f), fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
        TextButton(onClick = { onRepair(problem) }) {
            Text(when (problem.repair) {
                PlaybackRepair.REFRESH -> uiText("Refresh files", "Uppdatera filer")
                PlaybackRepair.SELECT_FOLDER -> uiText("Select folder", "Välj mapp")
                PlaybackRepair.RETRY -> uiText("Retry", "Försök igen")
            })
        }
    }
}
