package dev.kalle.bedtime

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp

/** Android only supports middle ellipsis on a single line. Keep the first
 * natural line intact and preserve both ends of the second, including volume numbers. */
@Composable
internal fun SeriesHeading(name: String, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current,
    seriesNames: List<String> = emptyList()) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val width = constraints.maxWidth
        val split = remember(name, style, width, measurer) {
            val layout = measurer.measure(name, style, maxLines = 2, constraints = Constraints(maxWidth = width))
            if (layout.didOverflowHeight) layout.getLineEnd(0) else null
        }
        if (split == null) {
            Text(name, style = style, maxLines = 2)
        } else {
            val second = remember(name, seriesNames, split, style, width, measurer) {
                val prefix = name.take(split)
                val tail = name.drop(split).trimStart()
                val peers = seriesNames.asSequence().filter { it != name && it.startsWith(prefix) }
                    .map { it.drop(split).trimStart() }
                fun abbreviated(text: String): String {
                    val line = measurer.measure(text, style, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                        constraints = Constraints(maxWidth = width))
                    if (!line.isLineEllipsized(0)) return text
                    // Android lays out the ellipsis at the first omitted character.
                    // The rest of the omitted run has no advance.
                    val first = text.indices.firstOrNull { line.getBoundingBox(it).width == 0f } ?: return text
                    val end = (first until text.length).firstOrNull { line.getBoundingBox(it).width != 0f } ?: text.length
                    return text.take((first - 1).coerceAtLeast(0)) + "…" + text.drop(end)
                }
                val visible by lazy { abbreviated(tail) }
                val collisions = peers.filter { abbreviated(it) == visible }.toList()
                distinguishHeading(tail, collisions) { measurer.measure(it, style).size.width <= width }
            }
            Column(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = name }) {
                Text(name.take(split).trimEnd(), Modifier.fillMaxWidth(), style = style, maxLines = 1)
                Text(second, Modifier.fillMaxWidth(), style = style,
                    maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
        }
    }
}

/** Retain the first differing word and as much of the original ending as fits. */
internal fun distinguishHeading(tail: String, collisions: List<String>, fits: (String) -> Boolean): String {
    val difference = collisions.filter { it != tail }.minOfOrNull { it.commonPrefixWith(tail).length } ?: return tail
    val start = tail.take(difference).indexOfLast { it.isWhitespace() } + 1
    val ending = tail.drop(start)
    if (fits("… $ending")) return "… $ending"
    var result = ending.substringBefore(' ')
    for (word in ending.split(' ').drop(1)) {
        if (!fits("… $result $word …")) break
        result += " $word"
    }
    return if (fits("… $result …")) "… $result …" else result
}

/** Rename replaces the title, so playback and browsing stay in their existing context. */
@Composable
fun InlineSeriesName(name: String, editing: Boolean, draft: String, onChange: (String) -> Unit,
    onRename: () -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier, seriesNames: List<String> = emptyList()) {
    if (editing) {
        val focus = remember { FocusRequester() }
        val manager = LocalFocusManager.current
        TextField(value = draft, onValueChange = onChange, singleLine = true,
            modifier = modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = uiText("Series name", "Serienamn") },
            textStyle = LocalTextStyle.current.copy(fontSize = 25.sp),
            colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone(); manager.clearFocus() }))
        LaunchedEffect(Unit) { focus.requestFocus() }
    } else SeriesHeading(name, seriesNames = seriesNames, style = LocalTextStyle.current.copy(fontSize = 25.sp, lineHeight = 32.sp),
        modifier = modifier.clickable(
            role = Role.Button, onClickLabel = uiText("Rename series", "Byt namn på serien"), onClick = onRename))
}
