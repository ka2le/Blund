package dev.kalle.bedtime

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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp

/** Rename replaces the title, so playback and browsing stay in their existing context. */
@Composable
fun InlineSeriesName(name: String, editing: Boolean, draft: String, onChange: (String) -> Unit,
    onRename: () -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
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
    } else Text(name, fontSize = 25.sp, modifier = modifier.clickable(
        role = Role.Button, onClickLabel = uiText("Rename series", "Byt namn på serien"), onClick = onRename), maxLines = 2, overflow = TextOverflow.Ellipsis)
}
