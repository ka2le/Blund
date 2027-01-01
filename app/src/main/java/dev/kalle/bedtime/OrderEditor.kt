package dev.kalle.bedtime

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TrackLabels(track: Track) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.padding(top = 5.dp)) {
        track.labels.distinct().forEach { label ->
            Surface(shape = RoundedCornerShape(5.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
            }
        }
    }
}

/** Edits a draft: only Save mutates the library or active playback queue. */
@Composable
fun OrderEditor(show: Show, saving: Boolean, error: String?, onDismiss: () -> Unit, onSave: (List<String>?) -> Unit) {
    var draft by remember(show.id) { mutableStateOf(show.tracks) }
    var suggested by remember(show.id) { mutableStateOf(!show.manualOrder) }
    var dragging by remember { mutableStateOf<String?>(null) }
    var centerY by remember { mutableFloatStateOf(0f) }
    var beforeDrag by remember { mutableStateOf(show.tracks) }
    var beforeSuggested by remember { mutableStateOf(suggested) }
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val edge = with(density) { 64.dp.toPx() }
    val scrollStep = with(density) { 10.dp.toPx() }

    fun move(from: Int, to: Int) {
        val moved = PlaylistOrder.move(draft, from, to)
        if (moved != draft) { draft = moved; suggested = false }
    }

    fun nudge(track: Track, delta: Int) {
        val index = draft.indexOfFirst { it.uri == track.uri }
        move(index, index + delta)
    }

    fun moveUnderPointer() {
        val uri = dragging ?: return
        val info = listState.layoutInfo
        val y = centerY.coerceIn(info.viewportStartOffset.toFloat(),
            (info.viewportEndOffset - 1).coerceAtLeast(info.viewportStartOffset).toFloat())
        val target = info.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size } ?: return
        // The scrollable instructions aren't a chapter. Dragging over them means first.
        val to = draft.indexOfFirst { it.uri == target.key }.coerceAtLeast(0)
        move(draft.indexOfFirst { it.uri == uri }, to)
    }

    LaunchedEffect(dragging) {
        while (dragging != null) {
            withFrameNanos { }
            val info = listState.layoutInfo
            val amount = when {
                centerY < info.viewportStartOffset + edge -> -scrollStep
                centerY > info.viewportEndOffset - edge -> scrollStep
                else -> 0f
            }
            if (amount != 0f) listState.scrollBy(amount)
            moveUnderPointer()
        }
    }

    Dialog(onDismissRequest = { if (!saving) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            OrderEditorFrame(!saving, dragging == null && !saving, onDismiss,
                onSave = { onSave(if (suggested) null else draft.map { it.uri }) }) { stacked ->
                Text(show.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                    color = MaterialTheme.colorScheme.primary)
                val instructions: @Composable () -> Unit = {
                    Text(uiText("Hold ≡ and drag, or use the arrows. Your files stay in their original folders.", "Håll ned ≡ och dra eller använd pilarna. Filerna ligger kvar i sina ursprungliga mappar."),
                        fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                    TextButton(onClick = { draft = PlaylistOrder.suggested(show.tracks); suggested = true },
                        enabled = !saving && dragging == null) { Text(uiText("Reset to suggested order", "Återställ föreslagen ordning")) }
                }
                if (!stacked) instructions()
                if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
                LazyColumn(state = listState, modifier = Modifier.weight(1f), userScrollEnabled = dragging == null) {
                    if (stacked) item { instructions() }
                    itemsIndexed(draft, key = { _, track -> track.uri }) { index, track ->
                        val active = dragging == track.uri
                        Column(Modifier.fillMaxWidth().zIndex(if (active) 1f else 0f)
                            .graphicsLayer {
                                translationY = if (active) {
                                    val item = listState.layoutInfo.visibleItemsInfo.find { it.key == track.uri }
                                    item?.let { centerY - (it.offset + it.size / 2f) } ?: 0f
                                } else 0f
                                shadowElevation = if (active) 8.dp.toPx() else 0f
                            }.background(if (active) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface)) {
                            OrderTrackRow(index, track) {
                                Column {
                                    IconButton(onClick = { nudge(track, -1) },
                                        enabled = !saving && dragging == null && index > 0,
                                        modifier = Modifier.semantics { contentDescription = (if (AppLanguage.swedish) "Flytta upp ${track.title}" else "Move ${track.title} up") }) { Text("↑") }
                                    IconButton(onClick = { nudge(track, 1) },
                                        enabled = !saving && dragging == null && index < draft.lastIndex,
                                        modifier = Modifier.semantics { contentDescription = (if (AppLanguage.swedish) "Flytta ned ${track.title}" else "Move ${track.title} down") }) { Text("↓") }
                                }
                                Box(Modifier.size(48.dp).semantics { contentDescription = (if (AppLanguage.swedish) "Håll ned för att flytta ${track.title}" else "Hold to reorder ${track.title}") }
                                    .pointerInput(track.uri, saving) {
                                        if (!saving) detectDragGesturesAfterLongPress(
                                            onDragStart = {
                                                val item = listState.layoutInfo.visibleItemsInfo.find { it.key == track.uri }
                                                if (item != null) {
                                                    beforeDrag = draft
                                                    beforeSuggested = suggested
                                                    centerY = item.offset + item.size / 2f
                                                    dragging = track.uri
                                                }
                                            },
                                            onDrag = { change, amount ->
                                                change.consume()
                                                centerY += amount.y
                                                moveUnderPointer()
                                            },
                                            onDragEnd = { if (dragging == track.uri) dragging = null },
                                            onDragCancel = {
                                                // LazyColumn can dispose any handle, even after a successful drop.
                                                if (dragging == track.uri) {
                                                    draft = beforeDrag
                                                    suggested = beforeSuggested
                                                    dragging = null
                                                }
                                            },
                                        )
                                    }, contentAlignment = Alignment.Center) { Text("≡", fontSize = 26.sp) }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OrderTrackRow(index: Int, track: Track, controls: @Composable () -> Unit) {
    val title = "${index + 1}. ${track.title}"
    val style = LocalTextStyle.current
    val measurer = rememberTextMeasurer()
    Layout(content = {
        Text(title, overflow = TextOverflow.Ellipsis)
        TrackLabels(track)
        Row(verticalAlignment = Alignment.CenterVertically) { controls() }
    }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) { (name, tags, actions), bounds ->
        val buttons = actions.measure(bounds.copy(minWidth = 0))
        val space = bounds.copy(minWidth = 0, maxWidth = bounds.maxWidth - buttons.width)
        val labels = tags.measure(space)
        // Use the spare height beside the arrows, preserving the original two lines
        // even when large text or wrapped folder labels make the row taller.
        val original = measurer.measure(title, style, maxLines = 2, overflow = TextOverflow.Ellipsis,
            constraints = space).size.height
        val text = name.measure(space.copy(maxHeight = maxOf(original, buttons.height - labels.height)))
        val height = maxOf(buttons.height, text.height + labels.height)
        layout(bounds.maxWidth, height) {
            val top = Alignment.CenterVertically.align(text.height + labels.height, height)
            text.placeRelative(0, top)
            labels.placeRelative(0, top + text.height)
            buttons.placeRelative(space.maxWidth, Alignment.CenterVertically.align(buttons.height, height))
        }
    }
}

@Composable
private fun OrderEditorFrame(canDismiss: Boolean, canSave: Boolean, onDismiss: () -> Unit, onSave: () -> Unit,
    content: @Composable ColumnScope.(stacked: Boolean) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
        val cancel = uiText("Cancel", "Avbryt")
        val save = uiText("Save", "Spara")
        val title = uiText("Playlist order", "Spelordning")
        val measurer = rememberTextMeasurer()
        val label = MaterialTheme.typography.labelLarge
        val titleStyle = LocalTextStyle.current.copy(fontSize = 20.sp)
        val direction = LocalLayoutDirection.current
        val padding = ButtonDefaults.TextButtonContentPadding
        val horizontal = padding.calculateLeftPadding(direction) + padding.calculateRightPadding(direction)
        val density = LocalDensity.current
        fun buttonWidth(text: String) = with(density) { maxOf(ButtonDefaults.MinWidth.roundToPx(),
            measurer.measure(text, label).size.width + horizontal.roundToPx()) }
        val stacked = buttonWidth(cancel) + measurer.measure(title, titleStyle).size.width +
            buttonWidth(save) > constraints.maxWidth
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = onDismiss, enabled = canDismiss) { Text(cancel) }
                if (!stacked) Text(title, Modifier.weight(1f, fill = false), style = titleStyle)
                TextButton(onClick = onSave, enabled = canSave) { Text(save) }
            }
            if (stacked) Text(title, Modifier.fillMaxWidth(), style = titleStyle, textAlign = TextAlign.Center)
            content(stacked)
        }
    }
}
