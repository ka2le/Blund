package dev.kalle.bedtime

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
internal fun SeriesSettingsDialog(library: Library, show: Show?, saving: Boolean, error: String?,
    onDismiss: () -> Unit, onMotion: () -> Unit, onBackground: (() -> Unit)?,
    onCancelTimer: (() -> Unit)?, onSave: (SleepSettings?, AudioSettings, String?) -> Unit) {
    val initial = remember { show?.let { library.sleep(it.id) } ?: library.defaults() }
    var sleep by remember { mutableStateOf(initial) }
    var inherited by remember { mutableStateOf(show != null && !library.hasCustomSleep(show.id)) }
    var audio by remember { mutableStateOf(library.audio(show?.id)) }
    var minutes by remember { mutableStateOf(sleep.minutes.toString()) }
    var files by remember { mutableStateOf(sleep.files.toString()) }
    var minuteStep by remember { mutableStateOf(sleep.minuteStep.toString()) }
    var fileStep by remember { mutableStateOf(sleep.fileStep.toString()) }
    var copyMenu by remember { mutableStateOf(false) }
    var copySource by remember { mutableStateOf<Show?>(null) }
    val shows by library.shows.collectAsStateWithLifecycle()
    val sources = shows.filter { it.id != show?.id }
    val useMinutes = sleep.mode in listOf(SleepMode.MINUTES, SleepMode.FIRST, SleepMode.LAST)
    val useFiles = sleep.mode in listOf(SleepMode.FILES, SleepMode.FIRST, SleepMode.LAST)
    val valid = inherited || ((!useMinutes || minutes.toIntOrNull() in 1..720) &&
        (!useFiles || files.toIntOrNull() in 1..999) &&
        minuteStep.toIntOrNull() in 1..120 && fileStep.toIntOrNull() in 1..20)
    AlertDialog(onDismissRequest = { if (!saving) onDismiss() }, title = { Text("Settings", fontSize = 20.sp) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(12.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Shared", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = onMotion, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                            GlyphIcon(Glyph.Settings, null, Modifier.size(22.dp))
                            Text("Motion controls", Modifier.weight(1f).padding(horizontal = 12.dp))
                            Text("›", fontSize = 24.sp)
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 16.dp))
                Text(show?.name ?: "Defaults for series", color = MaterialTheme.colorScheme.primary)
                if (show != null) {
                    Box {
                        TextButton(onClick = { copyMenu = true }, enabled = !saving && sources.isNotEmpty()) {
                            Text(copySource?.let { "Copy from ${it.name}" } ?: "Copy from…")
                        }
                        DropdownMenu(expanded = copyMenu, onDismissRequest = { copyMenu = false }) {
                            sources.forEach { source ->
                                DropdownMenuItem(text = { Text(source.name) }, onClick = {
                                    sleep = library.sleep(source.id)
                                    minutes = sleep.minutes.toString(); files = sleep.files.toString()
                                    minuteStep = sleep.minuteStep.toString(); fileStep = sleep.fileStep.toString()
                                    audio = library.audio(source.id)
                                    inherited = false; copySource = source; copyMenu = false
                                })
                            }
                        }
                    }
                    if (copySource != null) Text("Includes backgrounds", fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(12.dp))
                QuietVolumeControl(audio.quietEnabled, audio.quietOutputPercent,
                    onEnabledChange = { audio = audio.copy(quietEnabled = it) },
                    onOutputPercentChange = { audio = audio.copy(quietOutputPercent = it) })
                Spacer(Modifier.height(12.dp))
                LoudnessLevelingControl(audio.levelingStrength) { audio = audio.copy(levelingStrength = it) }
                if (onBackground != null) TextButton(onClick = onBackground, enabled = !saving) { Text("Backgrounds") }
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                if (show != null) Row(Modifier.fillMaxWidth().clickable(enabled = !saving) { inherited = !inherited },
                    verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = inherited, onCheckedChange = { inherited = it }, enabled = !saving)
                    Text("Use default timer", fontSize = 13.sp)
                } else Text("Default sleep timer", fontSize = 13.sp)
                if (!inherited) {
                    SleepMode.entries.forEach { option ->
                        Row(Modifier.fillMaxWidth().clickable(enabled = !saving) { sleep = sleep.copy(mode = option) },
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = sleep.mode == option,
                                onClick = { sleep = sleep.copy(mode = option) }, enabled = !saving)
                            Text(option.label, fontSize = 13.sp)
                        }
                    }
                    if (useMinutes) SettingNumber(minutes, { minutes = it }, "Minutes (1–720)", !saving)
                    if (useFiles) SettingNumber(files, { files = it }, "Episodes (1–999)", !saving)
                    Row(Modifier.fillMaxWidth().clickable(enabled = !saving) {
                        sleep = sleep.copy(stopAtSectionEnd = !sleep.stopAtSectionEnd)
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = sleep.stopAtSectionEnd,
                            onCheckedChange = { sleep = sleep.copy(stopAtSectionEnd = it) }, enabled = !saving)
                        Text("Stop at season / CD end", fontSize = 13.sp)
                    }
                    Text("Shortcut increments", Modifier.padding(vertical = 12.dp), fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SettingNumber(minuteStep, { minuteStep = it }, "Minutes", !saving, Modifier.weight(1f))
                        SettingNumber(fileStep, { fileStep = it }, "Episodes", !saving, Modifier.weight(1f))
                    }
                }
                if (onCancelTimer != null) TextButton(onClick = onCancelTimer, enabled = !saving) { Text("Cancel sleep timer") }
                if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(enabled = valid && !saving, onClick = {
            onSave(if (inherited) null else sleep.copy(
                minutes = minutes.toIntOrNull()?.coerceIn(1, 720) ?: initial.minutes,
                files = files.toIntOrNull()?.coerceIn(1, 999) ?: initial.files,
                minuteStep = minuteStep.toInt(), fileStep = fileStep.toInt()), audio, copySource?.id)
        }) { Text(if (saving) "Saving…" else "Save") } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") } })
}

@Composable
private fun SettingNumber(value: String, onChange: (String) -> Unit, label: String,
    enabled: Boolean, modifier: Modifier = Modifier) {
    OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label) },
        singleLine = true, enabled = enabled, modifier = modifier,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
}
