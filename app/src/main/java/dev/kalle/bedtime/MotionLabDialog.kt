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
                    GlyphButton(Glyph.Back, uiText("Close motion lab", "Stäng rörelselabbet"), onClick = onDismiss)
                    Text(uiText("Motion lab", "Rörelselabb"), fontSize = 22.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    Text(uiText("Temporary", "Tillfällig"), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(uiText("Press Record, hold still for one second, then try a motion. Repeat shakes or swings 2–3 times. All recognized motions appear below.", "Tryck på Spela in, håll stilla i en sekund och gör sedan en rörelse. Upprepa skakningar eller svep 2–3 gånger. Alla identifierade rörelser visas nedan."),
                        fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(uiText("Sensey + directional motion detectors", "Sensey och riktningskänsliga rörelsedetektorer"), fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(uiText("Play/pause motion · recently detected first", "Spela upp/pausa · senast upptäckta rörelse först"), fontSize = 13.sp,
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
                                    Text(if (kind.library) "Sensey" else uiText("Directional detector", "Riktningsdetektor"), fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                } }, enabled = kind in state.available,
                                    onClick = { lab.select(kind); choosing = false })
                            }
                        }
                    }
                    Text(state.selected.hint, fontSize = 14.sp)
                    Text(uiText("Motion strength", "Rörelsestyrka"), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MotionSensitivity.entries.forEach { sensitivity ->
                            FilterChip(selected = state.sensitivity == sensitivity, enabled = !state.recording,
                                onClick = { lab.sensitivity(sensitivity) }, label = { Text(sensitivity.label) },
                                modifier = Modifier.weight(1f))
                        }
                    }
                    HorizontalDivider()
                    Text(if (playback.playing) uiText("Playing", "Spelar") else uiText("Paused", "Pausad"), fontWeight = FontWeight.Medium)
                    if (state.testing) Text(when {
                        state.recording -> uiText("Play/pause test suspended during recording", "Testet av uppspelning och paus är pausat under inspelning")
                        !state.sensing -> uiText("Starting sensors…", "Startar sensorer…")
                        state.ready -> (if (AppLanguage.swedish) "Redo för ${state.selected.label.lowercase()}" else "Ready for ${state.selected.label.lowercase()}")
                        else -> uiText("Ready again in 1.5 s", "Redo igen om 1,5 s")
                    }, color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
                    if (state.triggers > 0) Text((if (AppLanguage.swedish) "${state.lastAction} · antal aktiveringar: ${state.triggers}" else "${state.lastAction} · ${state.triggers} triggers"), fontSize = 14.sp)
                    if (state.lastMatches.isNotEmpty() && !state.recording) Text(
                        (if (AppLanguage.swedish) "Senast upptäckt: ${state.lastMatches.joinToString { it.kind.label }}" else "Last seen: ${state.lastMatches.joinToString { it.kind.label }}"), fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    state.notice?.let { Text(it, color = MaterialTheme.colorScheme.primary, fontSize = 14.sp) }
                    if (state.recording) {
                        Text(if (state.settling) uiText("Hold still · 1s", "Håll stilla · 1 s") else (if (AppLanguage.swedish) "Rör telefonen nu · ${state.secondsLeft} s" else "Move now · ${state.secondsLeft}s"),
                            fontSize = 22.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    state.result?.let { result ->
                        Text((if (AppLanguage.swedish) "Inspelning · ${result.hold}" else "Recording · ${result.hold}"), fontWeight = FontWeight.Medium)
                        if (result.matches.isEmpty()) Text(uiText("No motion matched. Try a wider or quicker movement, or choose Gentle.", "Ingen rörelse kändes igen. Prova en större eller snabbare rörelse eller välj Lätt."), fontSize = 14.sp)
                        else {
                            Text(uiText("Matches · tap one to select", "Träffar · tryck för att välja"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            result.matches.forEach { match ->
                                Surface(color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
                                    Column(Modifier.clickable { lab.select(match.kind) }.padding(12.dp)) {
                                        Text(match.kind.label, color = MaterialTheme.colorScheme.primary)
                                        val peak = if (match.kind.rotation) "${(match.peak * 180 / Math.PI).roundToInt()}°/s"
                                            else "${(match.peak * 10).roundToInt() / 10f} m/s²"
                                        Text(if (match.kind.library) uiText("Sensey match", "Träff i Sensey") else (if (AppLanguage.swedish) "${match.reversals} riktningsbyten · toppvärde $peak" else "${match.reversals} reversals · peak $peak"),
                                            fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                    val missingGyro = MotionKind.SWING !in state.available
                    val missingAcceleration = MotionKind.SHAKE_SIDEWAYS !in state.available
                    if (missingGyro) Text(uiText("Gyroscope unavailable: swing, rock and twist cannot be tested.", "Gyroskop saknas. Svep, vickningar och vridningar kan inte testas."), fontSize = 12.sp)
                    if (missingAcceleration) Text(uiText("Accelerometer unavailable: straight shakes cannot be tested.", "Accelerometer saknas. Raka skakningar kan inte testas."), fontSize = 12.sp)
                    if (state.filteredAcceleration && !missingAcceleration) Text(uiText("Straight-shake results use an estimated gravity filter on this phone.", "På den här telefonen uppskattas tyngdkraften för att filtrera raka skakningar."),
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(uiText("Testing keeps motion sensing awake with the screen locked during the media session’s foreground window (up to 10 minutes paused). It uses extra battery. Stop the test when finished.", "Under testet är rörelsesensorerna aktiva även med låst skärm så länge mediesessionen är i förgrunden (upp till 10 minuter vid paus). Det drar extra batteri. Stoppa testet när du är klar."),
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                }
                Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    OutlinedButton(onClick = { if (state.recording) lab.cancelRecording() else lab.record() },
                        enabled = state.available.isNotEmpty(), modifier = Modifier.fillMaxWidth().height(56.dp)) {
                        Text(if (state.recording) uiText("Cancel recording", "Avbryt inspelning") else uiText("Record a motion", "Spela in en rörelse"))
                    }
                    Button(onClick = { lab.setTesting(!state.testing) },
                        enabled = !state.recording && (state.testing || (playback.showId != null && state.selected in state.available)),
                        modifier = Modifier.fillMaxWidth().height(56.dp)) {
                        Text(if (state.testing) uiText("Stop play/pause test", "Stoppa test av uppspelning och paus") else uiText("Start play/pause test", "Testa uppspelning och paus"))
                    }
                    if (playback.showId == null) Text(uiText("Open a book/show to test playback", "Öppna en bok eller serie för att testa uppspelningen"), fontSize = 12.sp)
                }
            }
        }
    }
}
