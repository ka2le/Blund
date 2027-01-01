package dev.kalle.bedtime

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap

@Composable
internal fun ListeningIcon(app: ListeningApp, modifier: Modifier) {
    val context = LocalContext.current
    val icon = remember(app) {
        runCatching { context.packageManager.getApplicationIcon(app.packageId).toBitmap(384, 384).asImageBitmap() }.getOrNull()
    }
    if (icon != null) Image(icon, null, modifier)
}

@Composable
internal fun ColumnScope.ListeningContents(app: ListeningApp, playback: PlaybackState, ready: Boolean,
    onSleep: () -> Unit, onPlay: () -> Unit) {
    val context = LocalContext.current
    val current = playback.showId == app.id
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(app.label, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
        GlyphButton(Glyph.Sleep, uiText("Sleep timer", "Insomningstimer"), onClick = onSleep)
    }
    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.clickable(role = Role.Button) { app.open(context) }.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            ListeningIcon(app, Modifier.size(152.dp))
            Text(app.openLabel, color = MaterialTheme.colorScheme.primary, fontSize = 20.sp,
                modifier = Modifier.padding(top = 12.dp))
        }
        if (current) playback.sourceTitle?.let {
            Text(it, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Button(onClick = onPlay, enabled = ready,
        modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 8.dp).widthIn(min = 200.dp).heightIn(min = 72.dp)) {
        GlyphIcon(Glyph.Play, null, Modifier.size(36.dp))
        Spacer(Modifier.width(12.dp))
        Text(playActionLabel(current && playback.playRequested, current && playback.sourceTitle != null), fontSize = 20.sp)
    }
}
