package dev.kalle.bedtime

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import kotlin.math.roundToInt

@UnstableApi
@Composable
fun MotionLabDialog(lab: MotionLab, engine: PlaybackEngine, onDismiss: () -> Unit) {
    val state by lab.state.collectAsStateWithLifecycle()
    val playback by engine.state.collectAsStateWithLifecycle()
    var choosing by remember { mutableStateOf(false) }
    DisposableEffect(lab) {
        lab.setLabOpen(true)
        onDispose { if (lab.state.value.recording) lab.cancelRecording(); lab.setLabOpen(false) }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlyphButton(Glyph.Back, "Close motion lab", onClick = onDismiss)
                    Text("Motion lab", fontSize = 22.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    Text("Temporary", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Press Record, hold still for one second, then try a motion. Repeat shakes or swings 2–3 times. All recognized motions appear below.",
                        fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Sensey + directional motion detectors", fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Play/pause motion · recently detected first", fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Box {
                        OutlinedButton(onClick = { choosing = true }, enabled = !state.recording,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                            Text(state.selected.label, Modifier.weight(1f))
                            GlyphIcon(Glyph.Down, null)
                        }
                        DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                            motionChoices(state.recent).forEach { kind ->
                                DropdownMenuItem(text = { Column {
                                    Text(kind.label)
                                    Text(if (kind.library) "Sensey" else "Directional detector", fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                } }, enabled = kind in state.available,
                                    onClick = { lab.select(kind); choosing = false })
                            }
                        }
                    }
                    Text(state.selected.hint, fontSize = 14.sp)
                    Text("Motion strength", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MotionSensitivity.entries.forEach { sensitivity ->
                            FilterChip(selected = state.sensitivity == sensitivity, enabled = !state.recording,
                                onClick = { lab.sensitivity(sensitivity) }, label = { Text(sensitivity.label) },
                                modifier = Modifier.weight(1f))
                        }
                    }
                    HorizontalDivider()
                    Text(if (playback.playing) "Playing" else "Paused", fontWeight = FontWeight.Medium)
                    if (state.testing) Text(when {
                        state.recording -> "Play/pause test suspended during recording"
                        !state.sensing -> "Starting sensors…"
                        state.ready -> "Ready for ${state.selected.label.lowercase()}"
                        else -> "Ready again in 1.5 s"
                    }, color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
                    if (state.triggers > 0) Text("${state.lastAction} · ${state.triggers} triggers", fontSize = 14.sp)
                    if (state.lastMatches.isNotEmpty() && !state.recording) Text(
                        "Last seen: ${state.lastMatches.joinToString { it.kind.label }}", fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    state.notice?.let { Text(it, color = MaterialTheme.colorScheme.primary, fontSize = 14.sp) }
                    if (state.recording) {
                        Text(if (state.settling) "Hold still · 1s" else "Move now · ${state.secondsLeft}s",
                            fontSize = 22.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    state.result?.let { result ->
                        Text("Recording · ${result.hold}", fontWeight = FontWeight.Medium)
                        if (result.matches.isEmpty()) Text("No motion matched. Try a wider or quicker movement, or choose Gentle.", fontSize = 14.sp)
                        else {
                            Text("Matches · tap one to select", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            result.matches.forEach { match ->
                                Surface(color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
                                    Column(Modifier.clickable { lab.select(match.kind) }.padding(12.dp)) {
                                        Text(match.kind.label, color = MaterialTheme.colorScheme.primary)
                                        val peak = if (match.kind.rotation) "${(match.peak * 180 / Math.PI).roundToInt()}°/s"
                                            else "${(match.peak * 10).roundToInt() / 10f} m/s²"
                                        Text(if (match.kind.library) "Sensey match" else "${match.reversals} reversals · peak $peak",
                                            fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                    val missingGyro = MotionKind.SWING !in state.available
                    val missingAcceleration = MotionKind.SHAKE_SIDEWAYS !in state.available
                    if (missingGyro) Text("Gyroscope unavailable: swing, rock and twist cannot be tested.", fontSize = 12.sp)
                    if (missingAcceleration) Text("Accelerometer unavailable: straight shakes cannot be tested.", fontSize = 12.sp)
                    if (state.filteredAcceleration && !missingAcceleration) Text("Straight-shake results use an estimated gravity filter on this phone.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Testing keeps motion sensing awake with the screen locked during the media session’s foreground window (up to 10 minutes paused). It uses extra battery. Stop the test when finished.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                }
                Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    OutlinedButton(onClick = { if (state.recording) lab.cancelRecording() else lab.record() },
                        enabled = state.available.isNotEmpty(), modifier = Modifier.fillMaxWidth().height(56.dp)) {
                        Text(if (state.recording) "Cancel recording" else "Record a motion")
                    }
                    Button(onClick = { lab.setTesting(!state.testing) },
                        enabled = !state.recording && (state.testing || (playback.showId != null && state.selected in state.available)),
                        modifier = Modifier.fillMaxWidth().height(56.dp)) {
                        Text(if (state.testing) "Stop play/pause test" else "Start play/pause test")
                    }
                    if (playback.showId == null) Text("Open a book/show to test playback", fontSize = 12.sp)
                }
            }
        }
    }
}
