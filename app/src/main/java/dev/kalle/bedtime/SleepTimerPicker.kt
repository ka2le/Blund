package dev.kalle.bedtime

import android.view.Gravity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlin.math.abs

@Composable
fun SleepTimerPicker(remainingMs: Long, mode: SleepMode, defaults: SleepSettings,
    onTime: (Long, Boolean) -> Unit, onFiles: (Int) -> Unit, onRestore: () -> Unit, onDismiss: () -> Unit) {
    val initiallyTimed = mode in listOf(SleepMode.MINUTES, SleepMode.FIRST, SleepMode.LAST)
    // The wheels are a stable selection while the real countdown continues behind the picker.
    var pickedSeconds by remember { mutableLongStateOf(
        (if (initiallyTimed) (remainingMs + 999) / 1000 else defaults.minutes * 60L).coerceIn(1, 43_200)) }
    var timeSelected by remember { mutableStateOf(initiallyTimed) }
    var episodeSelected by remember { mutableStateOf(false) }
    var wheelReset by remember { mutableIntStateOf(0) }
    val dismiss by rememberUpdatedState(onDismiss)
    fun pick(seconds: Long, timeOnly: Boolean = false, resetWheels: Boolean = false) {
        pickedSeconds = seconds.coerceIn(1, 43_200)
        timeSelected = true
        episodeSelected = false
        if (resetWheels) wheelReset++
        onTime(pickedSeconds * 1000, timeOnly)
    }
    val saved = when (defaults.mode) {
        SleepMode.FILES -> (if (AppLanguage.swedish) "${defaults.files} avsn." else "${defaults.files} ep")
        SleepMode.OFF -> if (defaults.stopAtSectionEnd) uiText("Section", "Del") else uiText("Off", "Av")
        else -> "${defaults.minutes}:00"
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val view = LocalView.current
        SideEffect { (view.parent as? DialogWindowProvider)?.window?.setGravity(Gravity.BOTTOM) }
        Box(Modifier.fillMaxWidth().pointerInput(Unit) { detectTapGestures { dismiss() } }
            .navigationBarsPadding().padding(horizontal = 16.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center) {
            Surface(Modifier.widthIn(max = 400.dp).fillMaxWidth()
                .pointerInput(Unit) { detectTapGestures {} }
                .semantics { contentDescription = uiText("Sleep timer picker", "Välj insomningstid") },
                shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
                Column(Modifier.padding(20.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            val base = if (timeSelected) (remainingMs + 999) / 1000 else pickedSeconds
                            pick(base - defaults.minuteStep * 60, resetWheels = true)
                        }, modifier = Modifier.weight(1f).height(52.dp), contentPadding = PaddingValues(4.dp)) {
                            Text("−${defaults.minuteStep}m", fontSize = 18.sp)
                        }
                        TextButton(onClick = {
                            onRestore()
                            pickedSeconds = defaults.minutes * 60L
                            timeSelected = defaults.mode in listOf(SleepMode.MINUTES, SleepMode.FIRST, SleepMode.LAST)
                            episodeSelected = defaults.mode == SleepMode.FILES && defaults.files == 1
                            wheelReset++
                        }, modifier = Modifier.weight(1.2f).height(52.dp)
                            .semantics { contentDescription = uiText("Restore saved sleep timer", "Återställ sparad insomningstimer") }, contentPadding = PaddingValues(0.dp)) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(saved, fontSize = 20.sp, lineHeight = 24.sp)
                                Text(uiText("Saved", "Sparad"), fontSize = 11.sp, lineHeight = 14.sp)
                            }
                        }
                        OutlinedButton(onClick = {
                            val base = if (timeSelected) (remainingMs + 999) / 1000 else pickedSeconds
                            pick(base + defaults.minuteStep * 60, resetWheels = true)
                        }, modifier = Modifier.weight(1f).height(52.dp), contentPadding = PaddingValues(4.dp)) {
                            Text("+${defaults.minuteStep}m", fontSize = 18.sp)
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 20.dp)) {
                        Text(uiText("Minutes", "Minuter"), Modifier.weight(1f), textAlign = TextAlign.Center, fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(16.dp))
                        Text(uiText("Seconds", "Sekunder"), Modifier.weight(1f), textAlign = TextAlign.Center, fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Box(Modifier.fillMaxWidth().height(200.dp).alpha(if (timeSelected) 1f else 0.55f),
                        contentAlignment = Alignment.Center) {
                        Surface(Modifier.fillMaxWidth().height(40.dp), shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)) {}
                        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                            TimerWheel((pickedSeconds / 60).toInt(), 720, uiText("Minutes", "Minuter"), wheelReset,
                                Modifier.weight(1f)) { pick(it * 60L + pickedSeconds % 60) }
                            Text(":", Modifier.width(16.dp), textAlign = TextAlign.Center, fontSize = 30.sp,
                                color = MaterialTheme.colorScheme.primary)
                            TimerWheel((pickedSeconds % 60).toInt(), 59, uiText("Seconds", "Sekunder"), wheelReset,
                                Modifier.weight(1f), pad = true) { pick(pickedSeconds / 60 * 60 + it) }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(10, 30).forEach { minutes ->
                            FilterChip(selected = timeSelected && pickedSeconds == minutes * 60L,
                                onClick = { pick(minutes * 60L, timeOnly = true, resetWheels = true) },
                                label = { Text("$minutes min", fontSize = 13.sp) }, modifier = Modifier.weight(1f))
                        }
                        FilterChip(selected = episodeSelected, onClick = {
                            onFiles(1)
                            timeSelected = false
                            episodeSelected = true
                        }, label = { Text(uiText("1 episode", "1 avsnitt"), fontSize = 13.sp) }, modifier = Modifier.weight(1.15f))
                    }
                }
            }
        }
    }
}

@Composable
private fun TimerWheel(value: Int, maximum: Int, label: String, reset: Int,
    modifier: Modifier = Modifier, pad: Boolean = false, onSelect: (Int) -> Unit) {
    val list = rememberLazyListState(initialFirstVisibleItemIndex = value)
    val select by rememberUpdatedState(onSelect)
    var syncing by remember { mutableStateOf(false) }
    var lastReset by remember { mutableIntStateOf(-1) }
    LaunchedEffect(value, reset, list.isScrollInProgress) {
        if (reset != lastReset || !list.isScrollInProgress) {
            if (reset != lastReset || list.firstVisibleItemIndex != value || list.firstVisibleItemScrollOffset != 0) {
                syncing = true
                try { list.scrollToItem(value) } finally { syncing = false }
            }
            lastReset = reset
        }
    }
    LaunchedEffect(list) {
        snapshotFlow {
            if (!list.isScrollInProgress || syncing) null else {
                val layout = list.layoutInfo
                val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
                layout.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - center) }?.index
            }
        }.filterNotNull().distinctUntilChanged().collect { select(it) }
    }
    LazyColumn(modifier.height(200.dp).semantics {
        contentDescription = (if (AppLanguage.swedish) "Insomningstimer, hjul för ${label.lowercase()}" else "Sleep timer ${label.lowercase()} wheel")
        stateDescription = value.toString()
        customActions = listOf(
            CustomAccessibilityAction((if (AppLanguage.swedish) "Öka ${label.lowercase()}" else "Increase ${label.lowercase()}")) { select((value + 1).coerceAtMost(maximum)); true },
            CustomAccessibilityAction((if (AppLanguage.swedish) "Minska ${label.lowercase()}" else "Decrease ${label.lowercase()}")) { select((value - 1).coerceAtLeast(0)); true })
    }, state = list, contentPadding = PaddingValues(vertical = 80.dp),
        flingBehavior = rememberSnapFlingBehavior(list, snapPosition = SnapPosition.Center)) {
        items(maximum + 1, key = { it }) { number ->
            Box(Modifier.fillMaxWidth().height(40.dp).clickable { select(number) }, contentAlignment = Alignment.Center) {
                Text(if (pad) number.toString().padStart(2, '0') else number.toString(),
                    fontSize = if (number == value) 30.sp else 22.sp, lineHeight = 36.sp,
                    fontWeight = if (number == value) FontWeight.Medium else FontWeight.Normal,
                    color = if (number == value) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f))
            }
        }
    }
}
