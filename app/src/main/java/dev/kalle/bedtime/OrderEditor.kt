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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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

    fun moveUnderPointer() {
        val uri = dragging ?: return
        val info = listState.layoutInfo
        val y = centerY.coerceIn(info.viewportStartOffset.toFloat(),
            (info.viewportEndOffset - 1).coerceAtLeast(info.viewportStartOffset).toFloat())
        val target = info.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size } ?: return
        move(draft.indexOfFirst { it.uri == uri }, target.index)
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
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = onDismiss, enabled = !saving) { Text(uiText("Cancel", "Avbryt")) }
                    Text(uiText("Playlist order", "Spelordning"), fontSize = 20.sp)
                    TextButton(onClick = { onSave(if (suggested) null else draft.map { it.uri }) },
                        enabled = !saving && dragging == null) { Text(uiText("Save", "Spara")) }
                }
                Text(show.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.primary)
                Text(uiText("Hold ≡ and drag, or use the arrows. Your files stay in their original folders.", "Håll ned ≡ och dra eller använd pilarna. Filerna ligger kvar i sina ursprungliga mappar."),
                    fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                TextButton(onClick = { draft = PlaylistOrder.suggested(show.tracks); suggested = true },
                    enabled = !saving && dragging == null) { Text(uiText("Reset to suggested order", "Återställ föreslagen ordning")) }
                if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
                LazyColumn(state = listState, modifier = Modifier.weight(1f), userScrollEnabled = dragging == null) {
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
                            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("${index + 1}. ${track.title}", maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    TrackLabels(track)
                                }
                                Column {
                                    IconButton(onClick = { move(index, index - 1) },
                                        enabled = !saving && dragging == null && index > 0,
                                        modifier = Modifier.semantics { contentDescription = (if (AppLanguage.swedish) "Flytta upp ${track.title}" else "Move ${track.title} up") }) { Text("↑") }
                                    IconButton(onClick = { move(index, index + 1) },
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
                                            onDragEnd = { dragging = null },
                                            onDragCancel = {
                                                draft = beforeDrag; suggested = beforeSuggested; dragging = null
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
