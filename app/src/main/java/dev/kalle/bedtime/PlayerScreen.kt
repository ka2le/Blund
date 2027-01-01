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
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi

@UnstableApi
@Composable
fun MiniPlayer(engine: PlaybackEngine, show: Show, onOpen: () -> Unit) {
    val state by engine.state.collectAsStateWithLifecycle()
    val app = ListeningApp.from(show.id)
    val track = show.tracks.find { it.uri == state.trackUri }
    if (app == null && track == null) return
    val active = if (app == null) state.playing else state.playRequested
    val title = if (app == null) track!!.title else state.sourceTitle.orEmpty()
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(Modifier.clickable(onClick = onOpen).padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(show.name, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary,
                    maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                if (title.isNotEmpty()) Text(title, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            GlyphButton(if (active) Glyph.Pause else Glyph.Play, if (active) uiText("Pause", "Pausa") else uiText("Play", "Spela upp")) {
                engine.togglePlay()
            }
            if (app == null) GlyphButton(Glyph.Next, uiText("Next episode", "Nästa avsnitt"), state.index < show.tracks.lastIndex) { engine.next() }
        }
    }
}

@UnstableApi
@Composable
fun FullPlayer(engine: PlaybackEngine, show: Show, library: Library, modifier: Modifier = Modifier,
    refreshFeedback: SnackbarHostState?,
    onDim: () -> Unit,
    onCollapse: () -> Unit, onSleep: () -> Unit, onSettings: () -> Unit,
    onRepair: (PlaybackProblem) -> Unit,
    seriesTitle: @Composable (Show, Modifier) -> Unit) {
    val state by engine.state.collectAsStateWithLifecycle()
    val app = ListeningApp.from(show.id)
    val track = show.tracks.find { it.uri == state.trackUri }
    if (app == null && track == null) return
    val active = if (app == null) state.playing else state.playRequested
    val title = if (app == null) track!!.title else state.sourceTitle.orEmpty()
    val context = androidx.compose.ui.platform.LocalContext.current
    var editingTimer by remember(show.id) { mutableStateOf(false) }
    val backgrounds by library.backgrounds.settings.collectAsStateWithLifecycle()
    val background = (backgrounds[show.id] ?: ShowBackgrounds()).forView(BackgroundView.PLAYER)
    val backgroundImage = rememberBackgroundImage(library.backgrounds, background)
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        PlayerBackgroundImage(backgroundImage, background, Modifier.matchParentSize())
        BoxWithConstraints(modifier.fillMaxSize()) {
            val preferredSize = (maxHeight * 0.33f).coerceIn(128.dp, 260.dp)
            val footerLimit = maxHeight * 0.5f
            Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp)) {
                PlayerBody(Modifier.weight(1f), preferredSize, body = {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        GlyphButton(Glyph.Down, uiText("Return to browsing", "Tillbaka till biblioteket"), onClick = onCollapse)
                        IconButton(onClick = onDim) {
                            Icon(painterResource(R.drawable.ic_blund_eye),
                                contentDescription = uiText("Dim phone screen", "Dämpa skärmens ljusstyrka"),
                                tint = MaterialTheme.colorScheme.onSurface)
                        }
                        GlyphButton(Glyph.Settings, uiText("Settings", "Inställningar"), onClick = onSettings)
                    }
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        ProvideTextStyle(MaterialTheme.typography.headlineSmall.copy(fontSize = 25.sp,
                            fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)) {
                            if (app == null) seriesTitle(show, Modifier) else {
                                ListeningIcon(app, Modifier.size(60.dp))
                                Text(app.label)
                            }
                        }
                        if (track != null && track.section.isNotBlank()) Text(track.section, fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(title, fontSize = 17.sp, color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp),
                        maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Box {
                        if (refreshFeedback != null) SnackbarHost(refreshFeedback) { data ->
                            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface) {
                                Text(data.visuals.message, Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    Button(onClick = engine::togglePlay, shape = CircleShape,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)),
                        contentPadding = PaddingValues(0.dp), colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                            contentColor = MaterialTheme.colorScheme.primary)) {
                        GlyphIcon(if (active) Glyph.Pause else Glyph.Play,
                            if (active) uiText("Pause", "Pausa") else uiText("Play", "Spela upp"), Modifier.fillMaxSize(0.4f))
                    }
                }, transport = {
                    if (app != null) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            TextButton(onClick = engine::previous) { Text("−30 s") }
                            TextButton(onClick = { app.open(context, repair = state.sourceProblem != null) }) { Text(app.openLabel) }
                            TextButton(onClick = engine::next) { Text("+30 s") }
                        }
                    } else {
                        if (state.canReturnToJump) {
                            GlyphButton(Glyph.Undo, uiText("Undo jump", "Ångra hopp")) { engine.returnToPreviousPosition() }
                        } else {
                            GlyphButton(if (state.previousRestarts) Glyph.Restart else Glyph.Previous,
                                if (state.previousRestarts) uiText("Restart episode", "Börja om avsnittet") else uiText("Previous episode", "Föregående avsnitt")) { engine.previous() }
                        }
                        GlyphButton(Glyph.Next, uiText("Next episode", "Nästa avsnitt"), state.index < show.tracks.lastIndex) { engine.next() }
                    }
                }, timeline = {
                    if (app == null || state.durationMs > 0) {
                        var seeking by remember(state.trackUri, state.sourceTitle) { mutableStateOf<Float?>(null) }
                        Slider(value = seeking ?: state.positionMs.toFloat().coerceAtMost(state.durationMs.toFloat()),
                            modifier = Modifier.systemGestureExclusion(),
                            onValueChange = { seeking = it },
                            onValueChangeFinished = { seeking?.let { engine.seek(it.toLong()) }; seeking = null },
                            valueRange = 0f..state.durationMs.toFloat().coerceAtLeast(1f), enabled = state.durationMs > 0)
                        Text(durationLabel(seeking?.toLong() ?: state.positionMs), fontSize = 12.sp)
                        Text(durationLabel(state.durationMs), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                })
                Column(horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth().heightIn(max = footerLimit)
                        .verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
                    val settings = state.timerSettings
                    val defaults = library.sleep(show.id)
                    val mode = (settings ?: defaults).mode
                    val showEndInTimer = settings == null && state.notice == PlaybackNotice.END_OF_BOOK
                    // Keep the entire timer in the original compact bottom footprint.
                    Row(Modifier.fillMaxWidth().heightIn(min = 80.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(72.dp), contentAlignment = Alignment.Center) {
                            IconButton(onClick = onSleep, modifier = Modifier.size(56.dp)) {
                                GlyphIcon(Glyph.Sleep, uiText("Sleep timer", "Insomningstimer"), Modifier.size(28.dp))
                            }
                        }
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (showEndInTimer) {
                                Text(state.message.orEmpty(), fontSize = 12.sp, lineHeight = 16.sp,
                                    textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else if (settings != null) {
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
                                    settings.combinedLimit(state.completedFiles),
                                    uiText("section end", "slut på delen").takeIf { settings.stopAtSectionEnd }).joinToString(" · ")
                                if (detail.isNotEmpty()) TimerDetail(detail, state.bookLimit)
                            }
                        }
                        Column(Modifier.widthIn(min = 72.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            val combined = mode == SleepMode.FIRST || mode == SleepMode.LAST
                            if (mode in listOf(SleepMode.MINUTES, SleepMode.FIRST, SleepMode.LAST)) {
                                TextButton(onClick = { engine.extendTimer(minutes = true) },
                                    modifier = Modifier.widthIn(min = 72.dp).heightIn(min = if (combined) 36.dp else 56.dp),
                                    contentPadding = PaddingValues(4.dp)) {
                                    Text("+${defaults.minuteStep}m", fontSize = 16.sp)
                                }
                            }
                            if (mode in listOf(SleepMode.FILES, SleepMode.FIRST, SleepMode.LAST)) {
                                TextButton(onClick = { engine.extendTimer(minutes = false) },
                                    modifier = Modifier.widthIn(min = 72.dp).heightIn(min = if (combined) 36.dp else 56.dp),
                                    contentPadding = PaddingValues(4.dp)) {
                                    GlyphIcon(Glyph.Next, uiText("Add episodes", "Lägg till avsnitt"), Modifier.size(18.dp))
                                    Text(" +${defaults.fileStep}", fontSize = 16.sp)
                                }
                            }
                        }
                    }
                    if (app != null) {
                        if (active && !state.playing) LinearProgressIndicator()
                        state.sourceProblem?.let { Text(it, textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                    }
                    if (!showEndInTimer) state.message?.let { Text(it, fontSize = 12.sp, textAlign = TextAlign.Center,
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
            active = settings, completedFiles = state.completedFiles, defaults = defaults, timerRevision = state.timerRevision, allowEpisodes = app == null,
            onTime = engine::setTimerTime, onFiles = engine::setTimerFiles,
            onRestore = engine::restoreTimerPreset, onDismiss = { editingTimer = false })
    }
}

@Composable
private fun TimerDetail(detail: String, bookLimit: Int?) {
    val style = LocalTextStyle.current.copy(fontSize = 10.sp, lineHeight = 12.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (bookLimit == null) {
        Text(detail, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        return
    }
    val full = "$detail · " + uiText("$bookLimit left", "$bookLimit kvar")
    val measurer = rememberTextMeasurer()
    BoxWithConstraints {
        // Keep the estimate and section rule intact when the extra words won't fit.
        if (measurer.measure(full, style).size.width <= constraints.maxWidth) Text(full, style = style)
        else Text(detail, Modifier.clearAndSetSemantics { contentDescription = full },
            style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Measure the text and transport before choosing the play diameter. On a
 * short display only the body scrolls, leaving the sleep shortcuts in reach. */
@Composable
private fun PlayerBody(modifier: Modifier, preferredSize: Dp, body: @Composable () -> Unit,
    transport: @Composable () -> Unit, timeline: @Composable () -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val viewport = constraints.maxHeight
        Layout(contents = listOf(body, transport, timeline),
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) { slots, bounds ->
            val (header, titles, track, feedback, play) = slots[0]
            val loose = bounds.copy(minWidth = 0)
            val top = header.measure(loose)
            val text = titles.measure(loose)
            val chapter = track.measure(loose)
            val notice = feedback.measure(loose)
            val buttons = slots[1].map { it.measure(loose) }
            val rowHeight = buttons.maxOf { it.height }
            val spacing = (bounds.maxWidth - buttons.sumOf { it.width }) / (buttons.size + 1)
            val slider = slots[2].firstOrNull()?.measure(loose)
            val times = slots[2].drop(1).map { it.measure(loose) }
            val timeHeight = times.maxOfOrNull { it.height } ?: 0
            val minimum = 80.dp.roundToPx()
            val withoutTimes = top.height + text.height + chapter.height + rowHeight + (slider?.height ?: 0)
            // The body text style leaves generous space under the 12sp digits.
            // Keep the labels below the slider if only that trailing space overflows.
            val labelBottom = times.maxOfOrNull { it[LastBaseline] + 3.sp.roundToPx() } ?: 0
            // Borrow only the margins of the two skip buttons. Long durations and
            // full-width companion controls keep the ordinary scrollable layout.
            val besideButtons = withoutTimes + minimum + labelBottom > viewport &&
                buttons.size == 2 && timeHeight <= rowHeight &&
                times.all { it.width + 4.dp.roundToPx() <= spacing }
            val below = if (besideButtons) 0 else timeHeight
            val fixed = withoutTimes + below
            val diameter = (viewport - fixed).coerceIn(minimum, preferredSize.roundToPx())
                .coerceAtMost(bounds.maxWidth)
            val button = play.measure(Constraints.fixed(diameter, diameter))
            val height = maxOf(viewport, fixed + diameter)
            val gap = (height - fixed - diameter) / 4
            val chapterY = top.height + text.height + gap
            val playY = chapterY + chapter.height + gap
            layout(bounds.maxWidth, height) {
                top.placeRelative(0, 0)
                text.placeRelative(0, top.height + gap)
                // In a tight layout the temporary confirmation borrows only the
                // non-interactive chapter line. Keep every listening target still.
                val showChapter = notice.height <= gap
                if (showChapter) chapter.placeRelative((bounds.maxWidth - chapter.width) / 2, chapterY)
                val freeTop = if (showChapter) chapterY + chapter.height else chapterY
                notice.placeRelative((bounds.maxWidth - notice.width) / 2, (freeTop + playY - notice.height) / 2)
                button.placeRelative((bounds.maxWidth - diameter) / 2, playY)
                val rowY = height - gap - rowHeight - (slider?.height ?: 0) - below
                var x = spacing
                for (control in buttons) {
                    control.placeRelative(x, rowY)
                    x += control.width + spacing
                }
                slider?.placeRelative(0, rowY + rowHeight)
                if (times.isNotEmpty()) {
                    val y = if (besideButtons) rowY + (rowHeight - timeHeight) / 2 else height - gap - timeHeight
                    times.first().placeRelative(0, y)
                    times.last().placeRelative(bounds.maxWidth - times.last().width, y)
                }
            }
        }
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
