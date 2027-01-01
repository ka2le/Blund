package dev.kalle.bedtime

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope

/** Long-press anywhere on a row. Each completed move persists outside the screen's lifetime. */
@Composable
fun <T> ReorderableList(entries: List<T>, key: (T) -> String, modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(), onCommit: suspend (List<T>) -> Unit,
    commitScope: CoroutineScope,
    rowColor: Color = MaterialTheme.colorScheme.surface,
    content: @Composable (T, Boolean) -> Unit) {
    var draft by remember(entries) { mutableStateOf(entries) }
    var dragging by remember { mutableStateOf<String?>(null) }
    var centerY by remember { mutableFloatStateOf(0f) }
    var beforeDrag by remember { mutableStateOf(entries) }
    var saving by remember { mutableStateOf(false) }
    var error by remember(entries) { mutableStateOf<String?>(null) }
    val currentKey by rememberUpdatedState(key)
    val edge = with(LocalDensity.current) { 64.dp.toPx() }
    val step = with(LocalDensity.current) { 10.dp.toPx() }

    fun moveUnderPointer() {
        val id = dragging ?: return
        val info = listState.layoutInfo
        val y = centerY.coerceIn(info.viewportStartOffset.toFloat(),
            (info.viewportEndOffset - 1).coerceAtLeast(info.viewportStartOffset).toFloat())
        val target = info.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size } ?: return
        val from = draft.indexOfFirst { currentKey(it) == id }
        if (from >= 0 && from != target.index) {
            draft = draft.toMutableList().apply { add(target.index, removeAt(from)) }
        }
    }

    fun persistMove() {
        if (saving || dragging != null) return
        val changed = draft
        error = null
        if (changed == entries) return
        commitScope.launch {
            saving = true
            try {
                onCommit(changed)
            } catch (failure: Exception) {
                error = failure.message ?: uiText("Could not save the order.", "Det gick inte att spara ordningen.")
            } finally { saving = false }
        }
    }

    LaunchedEffect(dragging) {
        while (dragging != null) {
            withFrameNanos { }
            val info = listState.layoutInfo
            val amount = when {
                centerY < info.viewportStartOffset + edge -> -step
                centerY > info.viewportEndOffset - edge -> step
                else -> 0f
            }
            if (amount != 0f) listState.scrollBy(amount)
            moveUnderPointer()
        }
    }
    Column(modifier) {
        LazyColumn(state = listState, userScrollEnabled = dragging == null,
            modifier = Modifier.weight(1f).fillMaxWidth().pointerInput(entries) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { offset ->
                        if (!saving) {
                            val row = listState.layoutInfo.visibleItemsInfo.firstOrNull {
                                offset.y >= it.offset && offset.y < it.offset + it.size
                            }
                            if (row != null) {
                                beforeDrag = draft
                                centerY = row.offset + row.size / 2f
                                dragging = row.key as String
                            }
                        }
                    },
                    onDrag = { change, amount ->
                        if (dragging != null) {
                            change.consume()
                            centerY += amount.y
                            moveUnderPointer()
                        }
                    },
                    onDragEnd = {
                        if (dragging != null) {
                            dragging = null
                            persistMove()
                        }
                    },
                    onDragCancel = { if (dragging != null) draft = beforeDrag; dragging = null },
                )
            }) {
            items(draft, key = { currentKey(it) }) { entry ->
                val id = currentKey(entry)
                val active = id == dragging
                Column(Modifier.fillMaxWidth().zIndex(if (active) 1f else 0f)
                    .graphicsLayer {
                        translationY = if (active) listState.layoutInfo.visibleItemsInfo.find { it.key == id }
                            ?.let { centerY - (it.offset + it.size / 2f) } ?: 0f else 0f
                        shadowElevation = if (active) 8.dp.toPx() else 0f
                    }.background(if (active) MaterialTheme.colorScheme.surfaceVariant else rowColor)
                    .semantics {
                        customActions = listOf(-1 to uiText("Move up", "Flytta upp"), 1 to uiText("Move down", "Flytta ned")).map { (delta, label) ->
                            CustomAccessibilityAction(label) {
                                val from = draft.indexOfFirst { currentKey(it) == id }
                                val to = from + delta
                                if (saving || dragging != null || to !in draft.indices) false else {
                                    draft = draft.toMutableList().apply { add(to, removeAt(from)) }
                                    persistMove()
                                    true
                                }
                            }
                        }
                    }) { content(entry, dragging != null) }
            }
        }
        error?.let { message ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(message, Modifier.weight(1f), color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                TextButton(onClick = { persistMove() }, enabled = dragging == null) {
                    Text(uiText("Retry", "Försök igen"))
                }
            }
        }
    }
}
