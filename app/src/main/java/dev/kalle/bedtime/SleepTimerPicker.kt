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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlin.math.abs

private val WheelRowHeight = 40.dp

internal fun SleepMode.matchesTimePreset(seconds: Long, minutes: Int): Boolean =
    this == SleepMode.MINUTES && seconds == minutes * 60L

internal fun pickerCondition(active: SleepSettings?, completedFiles: Int, defaults: SleepSettings): String? {
    val mode = active?.mode ?: SleepMode.OFF
    active?.combinedLimit(completedFiles)?.let { return it }
    val remaining = ((active?.files ?: 0) - completedFiles).coerceAtLeast(0)
    if (mode == SleepMode.FILES && remaining != 1) return episodeCount(remaining)
    if (defaults.combinedLimit() == null) return null
    return if (mode == SleepMode.FILES) episodeCount(remaining) else mode.label
}

@Composable
fun SleepTimerPicker(remainingMs: Long, active: SleepSettings?, completedFiles: Int, defaults: SleepSettings,
    timerRevision: Long, allowEpisodes: Boolean = true,
    onTime: (Long, Boolean) -> Unit, onFiles: (Int) -> Unit, onRestore: () -> Unit, onDismiss: () -> Unit) {
    val mode = active?.mode ?: SleepMode.OFF
    val timeSelected = mode in listOf(SleepMode.MINUTES, SleepMode.FIRST, SleepMode.LAST)
    val episodeSelected = mode == SleepMode.FILES && active != null && active.files - completedFiles == 1
    // The wheels are a stable selection while the real countdown continues behind the picker.
    var pickedSeconds by remember(timerRevision) { mutableLongStateOf(
        (if (timeSelected) (remainingMs + 999) / 1000 else defaults.minutes * 60L).coerceIn(1, 43_200)) }
    var wheelReset by remember { mutableIntStateOf(0) }
    val dismiss by rememberUpdatedState(onDismiss)
    fun pick(seconds: Long, timeOnly: Boolean = false, resetWheels: Boolean = false) {
        pickedSeconds = seconds.coerceIn(1, 43_200)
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
                TimerPickerLayout(header = {
                    TimerAdjustments(defaults, saved, onStep = { direction ->
                        val base = if (timeSelected) (remainingMs + 999) / 1000 else pickedSeconds
                        pick(base + direction * defaults.minuteStep * 60, resetWheels = true)
                    }, onRestore = {
                        onRestore()
                        pickedSeconds = defaults.minutes * 60L
                        wheelReset++
                    })
                    // Distinguish the saved shortcut from the rule in effect, without shifting the wheels.
                    val current = pickerCondition(active, completedFiles, defaults)
                    if (current != null) {
                        Text("${uiText("Now", "Nu")} · $current", Modifier.fillMaxWidth().padding(top = 8.dp),
                            textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary)
                    }
                    Row(Modifier.fillMaxWidth().padding(top = if (current != null) 4.dp else 20.dp)) {
                        Text(uiText("Minutes", "Minuter"), Modifier.weight(1f), textAlign = TextAlign.Center, fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(16.dp))
                        Text(uiText("Seconds", "Sekunder"), Modifier.weight(1f), textAlign = TextAlign.Center, fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }, wheels = {
                    BoxWithConstraints(Modifier.fillMaxWidth().alpha(if (timeSelected) 1f else 0.55f),
                        contentAlignment = Alignment.Center) {
                        val padding = PaddingValues(vertical = (maxHeight - WheelRowHeight) / 2)
                        Surface(Modifier.fillMaxWidth().height(WheelRowHeight), shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)) {}
                        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                            TimerWheel((pickedSeconds / 60).toInt(), 720, uiText("Minutes", "Minuter"), wheelReset,
                                padding, Modifier.weight(1f)) { pick(it * 60L + pickedSeconds % 60) }
                            Text(":", Modifier.width(16.dp), textAlign = TextAlign.Center, fontSize = 30.sp,
                                color = MaterialTheme.colorScheme.primary)
                            TimerWheel((pickedSeconds % 60).toInt(), 59, uiText("Seconds", "Sekunder"), wheelReset,
                                padding, Modifier.weight(1f), pad = true) { pick(pickedSeconds / 60 * 60 + it) }
                        }
                    }
                }) {
                    TimerPresets(mode, pickedSeconds, episodeSelected,
                        onMinutes = { pick(it * 60L, timeOnly = true, resetWheels = true) },
                        onEpisode = if (allowEpisodes) ({ onFiles(1) }) else null)
                }
            }
        }
    }
}

@Composable
private fun TimerPickerLayout(header: @Composable () -> Unit, wheels: @Composable () -> Unit,
    presets: @Composable () -> Unit) {
    // Measure the actual wrapped labels and presets before sizing the wheels. Keep a
    // scroll fallback for windows too short even for the three-row picker.
    BoxWithConstraints(Modifier.fillMaxWidth().padding(20.dp)) {
        val viewport = constraints.maxHeight
        Layout(content = {
            Column { header() }
            wheels()
            presets()
        }, modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) { (top, middle, bottom), bounds ->
            val head = top.measure(bounds)
            val chips = bottom.measure(bounds)
            val row = WheelRowHeight.roundToPx()
            val rows = if (viewport - head.height - chips.height >= 5 * row) 5 else 3
            val picker = middle.measure(Constraints.fixed(bounds.maxWidth, rows * row))
            layout(bounds.maxWidth, head.height + picker.height + chips.height) {
                head.placeRelative(0, 0)
                picker.placeRelative(0, head.height)
                chips.placeRelative(0, head.height + picker.height)
            }
        }
    }
}

@Composable
private fun TimerAdjustments(defaults: SleepSettings, saved: String, onStep: (Int) -> Unit, onRestore: () -> Unit) {
    @Composable fun Step(direction: Int) {
        OutlinedButton(onClick = { onStep(direction) }, modifier = Modifier.heightIn(min = 52.dp),
            contentPadding = PaddingValues(4.dp)) {
            Text((if (direction < 0) "−" else "+") + "${defaults.minuteStep}m", fontSize = 18.sp)
        }
    }
    Layout(content = {
        Step(-1)
        TextButton(onClick = onRestore, modifier = Modifier.heightIn(min = 52.dp)
            .semantics { contentDescription = uiText("Restore saved sleep timer", "Återställ sparad insomningstimer") },
            contentPadding = PaddingValues(0.dp)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(saved, fontSize = 20.sp, lineHeight = 24.sp)
                defaults.combinedLimit()?.let {
                    Text(it, fontSize = 12.sp, lineHeight = 14.sp, textAlign = TextAlign.Center)
                }
                Text(uiText("Saved", "Sparad"), fontSize = 11.sp, lineHeight = 14.sp)
            }
        }
        Step(1)
    }, modifier = Modifier.fillMaxWidth()) { (minus, restore, plus), bounds ->
        val width = bounds.maxWidth
        val gap = 8.dp.roundToPx()
        val side = ((width - 2 * gap) / 3.2f).toInt()
        val middle = width - 2 * (side + gap)
        val stack = restore.maxIntrinsicWidth(Constraints.Infinity) > middle ||
            maxOf(minus.maxIntrinsicWidth(Constraints.Infinity), plus.maxIntrinsicWidth(Constraints.Infinity)) > side
        val stepWidth = if (stack) (width - gap) / 2 else side
        val left = minus.measure(Constraints.fixedWidth(stepWidth))
        val right = plus.measure(Constraints.fixedWidth(stepWidth))
        val center = restore.measure(Constraints.fixedWidth(if (stack) width else middle))
        val rowHeight = maxOf(left.height, right.height, if (stack) 0 else center.height)
        val top = if (stack) center.height + gap else 0
        layout(width, top + rowHeight) {
            left.placeRelative(0, top + (rowHeight - left.height) / 2)
            right.placeRelative(width - right.width, top + (rowHeight - right.height) / 2)
            center.placeRelative((width - center.width) / 2, if (stack) 0 else (rowHeight - center.height) / 2)
        }
    }
}

@Composable
private fun TimerPresets(mode: SleepMode, seconds: Long, episodeSelected: Boolean,
    onMinutes: (Int) -> Unit, onEpisode: (() -> Unit)?) {
    val full = episodeCount(1)
    val short = uiText("1 ep", "1 avsn.")
    val style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp)
    val measure = rememberTextMeasurer()
    val density = LocalDensity.current
    // FilterChip reserves 16 dp on either side of a label without icons.
    fun chipWidth(text: String) = with(density) { measure.measure(text, style).size.width.toDp() + 32.dp }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        val unit = (maxWidth - 16.dp) / 3.15f
        val episodeWidth = unit * 1.15f
        val stack = chipWidth("30 min") > unit || chipWidth(short) > episodeWidth
        val compact = !stack && chipWidth(full.substringAfter(' ')) > episodeWidth
        @Composable fun Episode(modifier: Modifier) {
            if (onEpisode == null) return
            FilterChip(selected = episodeSelected, onClick = onEpisode, modifier = modifier, label = {
                if (compact) Text(short, Modifier.clearAndSetSemantics { contentDescription = full }, style = style)
                else Text(full, style = style)
            })
        }
        Column {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(10, 30).forEach { minutes ->
                    FilterChip(selected = mode.matchesTimePreset(seconds, minutes), onClick = { onMinutes(minutes) },
                        label = { Text("$minutes min", style = style) }, modifier = Modifier.weight(1f))
                }
                if (!stack) Episode(Modifier.weight(1.15f))
            }
            if (stack) Episode(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun TimerWheel(value: Int, maximum: Int, label: String, reset: Int,
    padding: PaddingValues, modifier: Modifier = Modifier, pad: Boolean = false, onSelect: (Int) -> Unit) {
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
        }.distinctUntilChanged().filterNotNull().collect { select(it) }
    }
    LazyColumn(modifier.fillMaxHeight().semantics {
        contentDescription = (if (AppLanguage.swedish) "Insomningstimer, hjul för ${label.lowercase()}" else "Sleep timer ${label.lowercase()} wheel")
        stateDescription = value.toString()
        customActions = listOf(
            CustomAccessibilityAction((if (AppLanguage.swedish) "Öka ${label.lowercase()}" else "Increase ${label.lowercase()}")) { select((value + 1).coerceAtMost(maximum)); true },
            CustomAccessibilityAction((if (AppLanguage.swedish) "Minska ${label.lowercase()}" else "Decrease ${label.lowercase()}")) { select((value - 1).coerceAtLeast(0)); true })
    }, state = list, contentPadding = padding,
        flingBehavior = rememberSnapFlingBehavior(list, snapPosition = SnapPosition.Center)) {
        items(maximum + 1, key = { it }) { number ->
            Box(Modifier.fillMaxWidth().height(WheelRowHeight).clickable { select(number) }, contentAlignment = Alignment.Center) {
                Text(if (pad) number.toString().padStart(2, '0') else number.toString(),
                    fontSize = if (number == value) 30.sp else 22.sp, lineHeight = 36.sp,
                    fontWeight = if (number == value) FontWeight.Medium else FontWeight.Normal,
                    color = if (number == value) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f))
            }
        }
    }
}
