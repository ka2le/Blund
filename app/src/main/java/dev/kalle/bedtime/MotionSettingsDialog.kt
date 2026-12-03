package dev.kalle.bedtime

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi

@UnstableApi
@Composable
fun MotionSettingsDialog(store: MotionSettingsStore, lab: MotionLab?, onLab: () -> Unit, onDismiss: () -> Unit) {
    val settings by store.state.collectAsStateWithLifecycle()
    val labState by (lab?.state ?: remember { kotlinx.coroutines.flow.MutableStateFlow(MotionLabState()) })
        .collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf(false) }
    var original by remember { mutableStateOf<MotionRule?>(null) }
    val canAdd = settings.rules.size < MotionKind.entries.size
    val context = LocalContext.current

    MotionPage("Motion controls", onDismiss) {
        Row(Modifier.fillMaxWidth().padding(bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            MotionMark(Modifier.size(64.dp))
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(if (!settings.enabled) "Motion controls off" else if (lab == null) "Connecting to motion controls…"
                    else labState.availability, fontSize = 18.sp,
                    fontWeight = FontWeight.Medium)
                Text("All books & shows", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = settings.enabled, onCheckedChange = { store.update(settings.copy(enabled = it)) },
                modifier = Modifier.semantics { contentDescription = "Motion controls enabled" })
        }
        if (labState.testing) {
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Lab play/pause test is running", Modifier.weight(1f), fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.primary)
                TextButton(onClick = { lab?.setTesting(false) }) { Text("Stop test") }
            }
        }
        if (settings.rules.isEmpty()) {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("A motion. An action.", fontSize = 21.sp, fontWeight = FontWeight.Medium)
                    Text("Add your first shortcut below.", Modifier.padding(top = 6.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                }
            }
        }
        settings.rules.forEach { rule ->
            Surface(onClick = { original = rule; editing = true }, shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (settings.enabled && rule.enabled) 0.7f else 0.3f),
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                Column(Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MotionMark(Modifier.size(42.dp))
                        Text(rule.motion.label, Modifier.weight(1f).padding(start = 12.dp), fontSize = 17.sp,
                            fontWeight = FontWeight.Medium)
                        Switch(checked = rule.enabled,
                            onCheckedChange = { store.save(rule.motion, rule.copy(enabled = it)) },
                            modifier = Modifier.semantics { contentDescription = "${rule.motion.label} enabled" })
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), shape = RoundedCornerShape(12.dp)) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                GlyphIcon(actionGlyph(rule.action), null, Modifier.size(19.dp))
                                Text(rule.action.label, Modifier.padding(start = 8.dp), fontWeight = FontWeight.Medium)
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        ConfirmationMark(rule.confirmation)
                        Text(rule.confirmation.label, Modifier.padding(start = 6.dp), fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (lab != null && rule.motion !in labState.available)
                        Text("Sensor unavailable", Modifier.padding(top = 8.dp), fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.error)
                }
            }
        }
        FilledTonalButton(onClick = { original = null; editing = true }, enabled = canAdd,
            modifier = Modifier.fillMaxWidth().height(58.dp).padding(top = 2.dp)) {
            GlyphIcon(Glyph.Add, null)
            Text("Add motion", Modifier.padding(start = 10.dp))
        }
        Text("Motion strength", Modifier.padding(top = 24.dp), fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MotionSensitivity.entries.forEach { value ->
                FilterChip(selected = settings.sensitivity == value, onClick = { store.update(settings.copy(sensitivity = value)) },
                    label = { Text(value.label) }, modifier = Modifier.weight(1f))
            }
        }
        Text("Night hours", Modifier.padding(top = 20.dp), fontSize = 16.sp, fontWeight = FontWeight.Medium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(true, false).forEach { start ->
                val minute = if (start) settings.hours.start else settings.hours.end
                OutlinedButton(onClick = {
                    android.app.TimePickerDialog(context, { _, hour, minutes ->
                        val latest = store.state.value
                        store.update(latest.copy(hours = if (start) latest.hours.copy(start = hour * 60 + minutes)
                            else latest.hours.copy(end = hour * 60 + minutes)))
                    }, minute / 60, minute % 60, true).show()
                }, modifier = Modifier.weight(1f)) {
                    Text("${if (start) "From" else "Until"} ${clockTimeLabel(minute)}")
                }
            }
        }
        Text(if (settings.hours.start == settings.hours.end) "All day · all books & shows"
            else "Only these hours · all books & shows", fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Stays ready after the sleep timer pauses playback.", Modifier.padding(top = 6.dp),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider(Modifier.padding(top = 26.dp, bottom = 16.dp))
        Surface(onClick = onLab, shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
            color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(Glyph.Locate, null, Modifier.size(26.dp))
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text("Motion lab", fontWeight = FontWeight.Medium)
                    Text("Record, recognize & test play/pause", fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("›", fontSize = 28.sp)
            }
        }
    }
    if (editing) MotionRuleEditor(original, settings.rules, labState, lab,
        onDismiss = { editing = false },
        onSave = { store.save(original?.motion, it); editing = false },
        onRemove = original?.let { rule -> ({ store.remove(rule.motion); editing = false }) })
}

@Composable
private fun MotionPage(title: String, onDismiss: () -> Unit, bottom: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlyphButton(Glyph.Back, "Back from $title", onClick = onDismiss)
                    Text(title, fontSize = 22.sp, fontWeight = FontWeight.Medium)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 20.dp),
                    content = content)
                bottom?.invoke()
            }
        }
    }
}

@UnstableApi
@Composable
private fun MotionRuleEditor(original: MotionRule?, rules: List<MotionRule>, labState: MotionLabState, lab: MotionLab?,
    onDismiss: () -> Unit, onSave: (MotionRule) -> Unit, onRemove: (() -> Unit)?) {
    val used = rules.filterNot { it.motion == original?.motion }.map { it.motion }.toSet()
    val initial = original ?: MotionRule(MotionKind.SHAKE_SIDEWAYS.takeIf { it !in used }
        ?: motionChoices(labState.recent).first { it !in used })
    var motion by remember { mutableStateOf(initial.motion) }
    var action by remember { mutableStateOf(initial.action) }
    var confirmation by remember { mutableStateOf(initial.confirmation) }
    var choosingMotion by remember { mutableStateOf(false) }
    var choosingConfirmation by remember { mutableStateOf(false) }
    MotionPage(if (original == null) "Add motion" else "Edit motion", onDismiss, bottom = {
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            Button(onClick = { onSave(MotionRule(motion, action, confirmation, original?.enabled ?: true)) },
                modifier = Modifier.fillMaxWidth().height(56.dp)) { Text(if (original == null) "Add motion" else "Save motion") }
            if (onRemove != null) TextButton(onClick = onRemove, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("Remove motion", color = MaterialTheme.colorScheme.error)
            }
        }
    }) {
        Surface(onClick = { choosingMotion = true }, shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)) {
            Column(Modifier.fillMaxWidth().padding(22.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MotionMark(Modifier.size(60.dp))
                    Column(Modifier.weight(1f).padding(start = 16.dp)) {
                        Text("WHEN I DO", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                        Text(motion.label, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                    }
                    GlyphIcon(Glyph.Down, "Choose motion")
                }
                Text(motion.hint, Modifier.padding(top = 14.dp), fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text("DO THIS", Modifier.padding(top = 26.dp, bottom = 10.dp), fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        ActionTile(MotionAction.EXTEND_PLAY, action == MotionAction.EXTEND_PLAY, Modifier.fillMaxWidth()) { action = MotionAction.EXTEND_PLAY }
        MotionAction.entries.drop(1).chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(top = 10.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { option -> ActionTile(option, action == option, Modifier.weight(1f).fillMaxHeight()) { action = option } }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 24.dp))
        Text("CONFIRM WITH", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                OutlinedButton(onClick = { choosingConfirmation = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    ConfirmationMark(confirmation)
                    Text(confirmation.label, Modifier.weight(1f).padding(horizontal = 10.dp))
                    GlyphIcon(Glyph.Down, null, Modifier.size(18.dp))
                }
                DropdownMenu(expanded = choosingConfirmation, onDismissRequest = { choosingConfirmation = false }) {
                    MotionConfirmation.entries.forEach { option ->
                        DropdownMenuItem(text = { Row(verticalAlignment = Alignment.CenterVertically) {
                            ConfirmationMark(option); Text(option.label, Modifier.padding(start = 12.dp))
                        } }, onClick = { confirmation = option; choosingConfirmation = false })
                    }
                }
            }
            IconButton(onClick = { lab?.previewConfirmation(confirmation) }, enabled = lab != null && confirmation != MotionConfirmation.NONE,
                modifier = Modifier.padding(start = 8.dp)) { GlyphIcon(Glyph.Play, "Preview confirmation") }
        }
    }
    if (choosingMotion) AlertDialog(onDismissRequest = { choosingMotion = false }, title = { Text("Choose motion") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                motionChoices(labState.recent).forEach { option ->
                    val available = option !in used && (lab == null || option in labState.available)
                    Row(Modifier.fillMaxWidth().clickable(enabled = available) { motion = option; choosingMotion = false }
                        .padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(option.label, color = if (available) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(when { option in used -> "Already added"
                                !available -> "Sensor unavailable"
                                option.library -> "Sensey"
                                else -> "Directional motion" }, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (option == motion) Text("✓", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = { choosingMotion = false }) { Text("Close") } })
}

private fun actionGlyph(action: MotionAction) = when (action) {
    MotionAction.EXTEND_PLAY -> Glyph.Sleep
    MotionAction.PAUSE -> Glyph.Pause
    MotionAction.RESUME -> Glyph.Play
    MotionAction.NEXT -> Glyph.Next
    MotionAction.PREVIOUS -> Glyph.Previous
    else -> Glyph.Volume
}

@Composable
private fun ActionTile(action: MotionAction, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(18.dp),
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))) {
        Column(Modifier.padding(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(actionGlyph(action), null, Modifier.size(24.dp))
                Spacer(Modifier.weight(1f))
                if (selected) Text("✓", color = MaterialTheme.colorScheme.primary)
            }
            Text(action.label, Modifier.padding(top = 10.dp), fontWeight = FontWeight.Medium)
            if (action in listOf(MotionAction.EXTEND_PLAY, MotionAction.RESUME))
                Text(action.detail, Modifier.padding(top = 4.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun MotionMark(modifier: Modifier) {
    val color = MaterialTheme.colorScheme.primary
    Canvas(modifier) {
        val w = size.width; val h = size.height
        drawRoundRect(color.copy(alpha = 0.1f), cornerRadius = CornerRadius(w * 0.25f))
        drawRoundRect(color, Offset(w * 0.35f, h * 0.2f), Size(w * 0.3f, h * 0.6f), CornerRadius(w * 0.05f), style = Stroke(w * 0.025f))
        drawLine(color, Offset(w * 0.46f, h * 0.72f), Offset(w * 0.54f, h * 0.72f), w * 0.025f)
        drawLine(color, Offset(w * 0.12f, h * 0.5f), Offset(w * 0.27f, h * 0.5f), w * 0.025f)
        drawLine(color, Offset(w * 0.12f, h * 0.5f), Offset(w * 0.19f, h * 0.43f), w * 0.025f)
        drawLine(color, Offset(w * 0.12f, h * 0.5f), Offset(w * 0.19f, h * 0.57f), w * 0.025f)
        drawLine(color, Offset(w * 0.73f, h * 0.5f), Offset(w * 0.88f, h * 0.5f), w * 0.025f)
        drawLine(color, Offset(w * 0.88f, h * 0.5f), Offset(w * 0.81f, h * 0.43f), w * 0.025f)
        drawLine(color, Offset(w * 0.88f, h * 0.5f), Offset(w * 0.81f, h * 0.57f), w * 0.025f)
    }
}

@Composable
private fun ConfirmationMark(value: MotionConfirmation) {
    val color = MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(25.dp, 18.dp)) {
        val y = size.height / 2
        if (value == MotionConfirmation.NONE || value == MotionConfirmation.MUTE) {
            drawLine(color, Offset(1f, y), Offset(size.width - 1f, y), 2f)
            if (value == MotionConfirmation.MUTE) {
                drawLine(color, Offset(size.width * 0.4f, y - 7f), Offset(size.width * 0.4f, y + 7f), 3f)
                drawLine(color, Offset(size.width * 0.65f, y - 7f), Offset(size.width * 0.65f, y + 7f), 3f)
            }
        } else {
            val count = if (value == MotionConfirmation.DOUBLE) 2 else 1
            repeat(count) { index ->
                val x = size.width * (index + 1) / (count + 1)
                drawRoundRect(color, Offset(x - 3f, y - if (value == MotionConfirmation.LONG) 11f else 7f),
                    Size(if (value == MotionConfirmation.LONG) 9f else 6f, if (value == MotionConfirmation.LONG) 22f else 14f), CornerRadius(3f))
            }
        }
    }
}
