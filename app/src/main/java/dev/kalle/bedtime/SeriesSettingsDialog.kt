package dev.kalle.bedtime

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle

internal data class SettingsTarget(val id: String?, val view: BackgroundView = BackgroundView.LIST,
    val expandTimer: Boolean = false) : java.io.Serializable

// Compare the session's limits with the stored rule, independent of progress and unsaved edits.
internal fun SleepSettings.hasAdjustedLimit(active: SleepSettings?, timeAdjustmentMs: Long): Boolean {
    if (active == null) return false
    if (active.mode != mode) return true
    val timeChanged = active.minutes != minutes || timeAdjustmentMs != 0L
    val filesChanged = active.files != files
    return when (mode) {
        SleepMode.OFF -> false
        SleepMode.MINUTES -> timeChanged
        SleepMode.FILES -> filesChanged
        SleepMode.FIRST, SleepMode.LAST -> timeChanged || filesChanged
    }
}

internal fun SleepSettings.summary(): String {
    val episodes = episodeCount(files)
    val limit = when (mode) {
        SleepMode.OFF -> if (stopAtSectionEnd) return uiText("Season / CD end", "Säsongs- eller cd-slut") else uiText("Off", "Av")
        SleepMode.MINUTES -> "$minutes min"
        SleepMode.FILES -> episodes
        SleepMode.FIRST -> (if (AppLanguage.swedish) "$minutes min eller $episodes · först" else "$minutes min or $episodes · first")
        SleepMode.LAST -> (if (AppLanguage.swedish) "$minutes min och $episodes · sist" else "$minutes min and $episodes · last")
    }
    return if (stopAtSectionEnd) (if (AppLanguage.swedish) "$limit · säsongs- eller cd-slut" else "$limit · Season / CD end") else limit
}

internal fun AudioSettings.summary(): String {
    val quiet = if (quietEnabled) (if (AppLanguage.swedish) "Låg volym $quietOutputPercent %" else "Quiet $quietOutputPercent%") else uiText("Quiet off", "Låg volym av")
    return if (levelingStrength == 0) quiet else (if (AppLanguage.swedish) "$quiet · utjämning ${levelingLabel(levelingStrength)}" else "$quiet · Leveling ${levelingLabel(levelingStrength)}")
}

@Composable
internal fun SeriesSettingsDialog(library: Library, show: Show?, saving: Boolean, error: String?,
    expandTimer: Boolean, player: Show?, playing: Boolean, activeTimer: SleepSettings?, timeAdjustmentMs: Long,
    onPlayer: ((String) -> Unit)?,
    onDismiss: () -> Unit, onMotion: () -> Unit, onBackground: () -> Unit,
    onCancelTimer: (() -> Unit)?, onSave: (SleepSettings?, AudioSettings, String?, Boolean?) -> Unit) {
    val linked = ListeningApp.from(show?.id) != null
    val initial = remember { show?.let { library.sleep(it.id) } ?: library.defaults() }
    val initialAudio = remember { library.audio(show?.id) }
    var mode by rememberSaveable { mutableStateOf(initial.mode) }
    var stop by rememberSaveable { mutableStateOf(initial.stopAtSectionEnd) }
    var fade by rememberSaveable { mutableIntStateOf(initial.fadeSeconds) }
    var inherited by rememberSaveable { mutableStateOf(show != null && !library.hasCustomSleep(show.id)) }
    var quiet by rememberSaveable { mutableStateOf(initialAudio.quietEnabled) }
    var output by rememberSaveable { mutableIntStateOf(initialAudio.quietOutputPercent) }
    var leveling by rememberSaveable { mutableIntStateOf(initialAudio.levelingStrength) }
    var minutes by rememberSaveable { mutableStateOf(initial.minutes.toString()) }
    var files by rememberSaveable { mutableStateOf(initial.files.toString()) }
    var minuteStep by rememberSaveable { mutableStateOf(initial.minuteStep.toString()) }
    var fileStep by rememberSaveable { mutableStateOf(initial.fileStep.toString()) }
    var timerOpen by rememberSaveable { mutableStateOf(expandTimer) }
    var audioOpen by rememberSaveable { mutableStateOf(false) }
    var copyMenu by remember { mutableStateOf(false) }
    var copyId by rememberSaveable { mutableStateOf<String?>(null) }
    var language by rememberSaveable { mutableStateOf<Boolean?>(null) }
    // Each settings target owns its draft. Leaving the form ends its preview on every exit path.
    DisposableEffect(language) {
        AppLanguage.previewSwedish = language
        onDispose { AppLanguage.previewSwedish = null }
    }
    val shows by library.shows.collectAsStateWithLifecycle()
    val sources = shows.filter { it.id != show?.id }
    val source = sources.find { it.id == copyId }
    val useMinutes = mode != SleepMode.OFF && mode != SleepMode.FILES
    val useFiles = mode != SleepMode.OFF && mode != SleepMode.MINUTES
    val invalid = when {
        inherited -> null
        useMinutes && minutes.toIntOrNull() !in 1..720 -> uiText("Minutes must be 1–720", "Ange 1–720 minuter")
        useFiles && files.toIntOrNull() !in 1..999 -> uiText("Episodes must be 1–999", "Ange 1–999 avsnitt")
        minuteStep.toIntOrNull() !in 1..120 -> uiText("Minute increment must be 1–120", "Minutsteg måste vara 1–120")
        fileStep.toIntOrNull() !in 1..20 -> uiText("Episode increment must be 1–20", "Avsnittssteg måste vara 1–20")
        else -> null
    }
    val sleep = SleepSettings(mode, minutes.toIntOrNull()?.coerceIn(1, 720) ?: initial.minutes,
        files.toIntOrNull()?.coerceIn(1, 999) ?: initial.files, stop, fade,
        minuteStep.toIntOrNull() ?: initial.minuteStep, fileStep.toIntOrNull() ?: initial.fileStep)
    val audio = AudioSettings(quiet, output, leveling)
    val defaults = remember(AppLanguage.swedish) { library.defaults().forSource(show?.id).summary() }
    val status = if (playing) uiText("Playing", "Spelar") else uiText("Paused", "Pausad")
    val current = show != null && player?.id == show.id
    val timerHeading = when {
        show == null -> uiText("Default sleep timer", "Förvald insomningstimer")
        current && initial.hasAdjustedLimit(activeTimer, timeAdjustmentMs) -> uiText("Saved timer", "Sparad timer")
        else -> uiText("Sleep timer", "Insomningstimer")
    }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val problem = invalid ?: if (copyId != null && source == null) uiText("Copy source unavailable", "Källan går inte att kopiera") else error
    val scroll = rememberScrollState()

    Dialog(onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(modifier = Modifier.safeDrawingPadding().padding(horizontal = 12.dp, vertical = 8.dp)
            .widthIn(max = 520.dp).fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
            color = colors.surfaceVariant, contentColor = colors.onSurface) {
            Column(Modifier.padding(vertical = 8.dp)) {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) {
                    SeriesHeading(show?.name ?: uiText("Defaults for series", "Standardval för serier"),
                        modifier = Modifier.semantics { heading() }, style = type.titleLarge,
                        seriesNames = if (show == null) emptyList() else remember(shows) { shows.map { it.name } })
                    if (current) Text(status, style = type.labelLarge, color = colors.primary)
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(scroll)) {
                    if (player != null && !current && onPlayer != null) {
                        SettingsRow(if (playing) Glyph.Play else Glyph.Pause, "$status · ${player.name}",
                            !saving, action = { onPlayer(player.id) })
                        DividerLine()
                    }
                    SettingsRow(Glyph.Sleep, timerHeading,
                        !saving, if (timerOpen) null else if (inherited) (if (AppLanguage.swedish) "Standard · $defaults" else "Default · $defaults") else invalid ?: sleep.summary(),
                        expanded = timerOpen, action = { timerOpen = !timerOpen })
                    if (timerOpen) Column(Modifier.padding(horizontal = 20.dp)) {
                        if (show != null) SettingsSwitch(uiText("Use default timer", "Använd förvald timer"), inherited, !saving, value = defaults) { inherited = it }
                        if (!inherited) {
                            Column(Modifier.selectableGroup()) {
                                SleepMode.entries.filter { !linked || it == SleepMode.MINUTES || it == SleepMode.OFF }.forEach { option ->
                                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                        .selectable(mode == option, !saving, Role.RadioButton) { mode = option },
                                        verticalAlignment = Alignment.CenterVertically) {
                                        RadioButton(mode == option, onClick = null, enabled = !saving)
                                        Text(option.label, Modifier.padding(start = 14.dp), style = type.bodyMedium)
                                    }
                                }
                            }
                            if (useMinutes || useFiles) TimerFields { field ->
                                if (useMinutes) SettingNumber(minutes, { minutes = it }, uiText("Minutes", "Minuter"), 1..720, !saving, field)
                                if (useFiles) SettingNumber(files, { files = it }, uiText("Episodes", "Avsnitt"), 1..999, !saving, field)
                            }
                            if (!linked) SettingsSwitch(uiText("Stop at season / CD end", "Stoppa vid säsongs- eller cd-slut"), stop, !saving) { stop = it }
                            Text(uiText("Shortcut increments", "Steg för genvägar"), Modifier.padding(top = 8.dp), style = type.titleSmall)
                            TimerFields { field ->
                                SettingNumber(minuteStep, { minuteStep = it }, uiText("Minutes", "Minuter"), 1..120, !saving, field)
                                if (!linked) SettingNumber(fileStep, { fileStep = it }, uiText("Episodes", "Avsnitt"), 1..20, !saving, field)
                            }
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                    if (!linked) SettingsRow(Glyph.Volume, if (show == null) uiText("Audio for new series", "Ljud för nya serier") else uiText("Audio", "Ljud"),
                        !saving, if (audioOpen) null else audio.summary(), expanded = audioOpen, action = { audioOpen = !audioOpen })
                    if (!linked && audioOpen) Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                        QuietVolumeControl(quiet, output, !saving, { quiet = it }, { output = it })
                        Spacer(Modifier.height(12.dp))
                        LoudnessLevelingControl(leveling, !saving) { leveling = it }
                    }
                    if (show != null) {
                        SettingsRow(Glyph.Image, uiText("Backgrounds", "Bakgrunder"), !saving, action = onBackground)
                        if (sources.isNotEmpty()) Box {
                            SettingsRow(Glyph.Copy, source?.let { (if (AppLanguage.swedish) "Kopiera från ${it.name}" else "Copy from ${it.name}") } ?: uiText("Copy from…", "Kopiera från…"),
                                !saving, source?.let { uiText("Includes backgrounds", "Inkluderar bakgrunder") }, expanded = copyMenu,
                                action = { copyMenu = true })
                            DropdownMenu(expanded = copyMenu, onDismissRequest = { copyMenu = false }) {
                                sources.forEach { other ->
                                    DropdownMenuItem(text = { Text(other.name) }, onClick = {
                                        val preset = library.sleep(other.id).forSource(show.id)
                                        mode = preset.mode
                                        stop = preset.stopAtSectionEnd
                                        fade = preset.fadeSeconds
                                        minutes = preset.minutes.toString()
                                        files = preset.files.toString()
                                        minuteStep = preset.minuteStep.toString()
                                        fileStep = preset.fileStep.toString()
                                        val sound = library.audio(other.id)
                                        quiet = sound.quietEnabled
                                        output = sound.quietOutputPercent
                                        leveling = sound.levelingStrength
                                        inherited = false
                                        copyId = other.id
                                        copyMenu = false
                                    })
                                }
                            }
                        }
                    }
                    DividerLine()
                    SettingsRow(Glyph.Motion, uiText("Motion controls", "Rörelsestyrning"), !saving, uiText("All books & shows", "Alla böcker och serier"), action = onMotion)
                    var appOpen by rememberSaveable { mutableStateOf(false) }
                    SettingsRow(Glyph.Settings, uiText("App settings", "Appinställningar"), !saving,
                        expanded = appOpen, action = { appOpen = !appOpen })
                    if (appOpen) LanguageChoice(Modifier.padding(horizontal = 20.dp), !saving) { language = it }
                    if (onCancelTimer != null) {
                        DividerLine()
                        Text(uiText("This session", "Den här lyssningen"), Modifier.padding(horizontal = 20.dp), style = type.labelLarge,
                            color = colors.onSurfaceVariant)
                        TextButton(onClick = onCancelTimer, enabled = !saving, modifier = Modifier.padding(start = 8.dp)) {
                            Text(uiText("Cancel sleep timer", "Stäng av insomningstimern"))
                        }
                    }
                }
                if (problem != null) Text(problem, color = colors.error, style = type.bodySmall,
                    modifier = Modifier.padding(horizontal = 20.dp).heightIn(max = 64.dp)
                        .verticalScroll(rememberScrollState()).semantics { liveRegion = LiveRegionMode.Polite })
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    TextButton(onClick = onDismiss, enabled = !saving) { Text(uiText("Cancel", "Avbryt")) }
                    TextButton(enabled = invalid == null && (copyId == null || source != null) && !saving,
                        onClick = { onSave(if (inherited) null else sleep, audio, copyId, language) }) {
                        Text(if (saving) uiText("Saving…", "Sparar…") else uiText("Save", "Spara"))
                    }
                }
            }
        }
    }
}

@Composable
private fun DividerLine() {
    HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        color = MaterialTheme.colorScheme.outline)
}

@Composable
internal fun SettingsRow(icon: Glyph, label: String, enabled: Boolean, value: String? = null,
    expanded: Boolean? = null, inset: Dp = 20.dp, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
        .semantics { if (expanded != null) stateDescription = if (expanded) uiText("Expanded", "Utfälld") else uiText("Collapsed", "Hopfälld") }
        .clickable(enabled, role = Role.Button, onClick = action)
        .padding(horizontal = inset, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.primary) {
            GlyphIcon(icon, null)
        }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            if (value != null) Text(value, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        GlyphIcon(if (expanded == null) Glyph.Back else Glyph.Down, null,
            Modifier.size(20.dp).rotate(if (expanded == false) 0f else 180f))
    }
}

@Composable
internal fun settingsSwitchColors() = SwitchDefaults.colors(
    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
    uncheckedBorderColor = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
internal fun SettingsSwitch(label: String, checked: Boolean, enabled: Boolean,
    modifier: Modifier = Modifier, value: String? = null,
    change: (Boolean) -> Unit) {
    Row(modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, enabled, Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp, top = 4.dp, bottom = 4.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            if (value != null) Text(value, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled, colors = settingsSwitchColors())
    }
}

@Composable
private fun TimerFields(fields: @Composable (Modifier) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        // Keep paired limits and shortcut increments readable at larger font scales.
        val fieldWidth = with(LocalDensity.current) { 112.sp.toDp() }
        if (maxWidth < fieldWidth * 2 + 8.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { fields(Modifier) }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { fields(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun SettingNumber(value: String, onChange: (String) -> Unit, label: String,
    range: IntRange, enabled: Boolean, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label) },
        isError = value.toIntOrNull() !in range,
        supportingText = if (focused) ({ Text("${range.first}–${range.last}") }) else null,
        singleLine = true, enabled = enabled, modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
}
