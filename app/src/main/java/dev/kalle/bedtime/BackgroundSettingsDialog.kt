package dev.kalle.bedtime

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun rememberBackgroundImage(store: BackgroundStore, settings: PlayerBackground): ImageBitmap? {
    val file = remember(store, settings.image) { store.imageFile(settings) }
    val loaded by produceState<Pair<String?, ImageBitmap?>?>(null, settings.image) {
        val bitmap = withContext(Dispatchers.IO) {
            runCatching { file?.let { android.graphics.BitmapFactory.decodeFile(it.path)?.asImageBitmap() } }.getOrNull()
        }
        value = settings.image to bitmap
    }
    // Do not show the preceding show's artwork while this image is loading.
    return loaded?.takeIf { it.first == settings.image }?.second
}

@Composable
fun PlayerBackgroundImage(image: ImageBitmap?, settings: PlayerBackground, modifier: Modifier = Modifier) {
    val filter = remember(settings.singleColor, settings.color) {
        if (settings.singleColor) ColorFilter.colorMatrix(ColorMatrix(backgroundColorMatrix(settings.color))) else null
    }
    if (image != null && settings.enabled) Image(bitmap = image, contentDescription = null,
        contentScale = ContentScale.Crop, alpha = settings.opacity, colorFilter = filter, modifier = modifier)
}

@Composable
fun BackgroundSettingsDialog(show: Show, store: BackgroundStore, onDismiss: () -> Unit,
    initialView: BackgroundView = BackgroundView.PLAYER) {
    val all by store.settings.collectAsStateWithLifecycle()
    val backgrounds = all[show.id] ?: ShowBackgrounds()
    var viewName by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(initialView.name) }
    val view = BackgroundView.valueOf(viewName)
    val settings = backgrounds.stored(view)
    val effective = backgrounds.forView(view)
    val image = rememberBackgroundImage(store, effective)
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pickingView by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(BackgroundView.PLAYER.name) }
    val shared = view == BackgroundView.LIST && backgrounds.sameAsPlayer
    fun update(value: PlayerBackground) { store.update(show.id, backgrounds.withImage(view, value)) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            error = null
            try { store.importImage(show.id, uri, BackgroundView.valueOf(pickingView)) }
            catch (_: Exception) { error = "Could not open this image. Try another." }
            finally { busy = false }
        }
    }
    AlertDialog(onDismissRequest = { if (!busy) onDismiss() }, title = { Text("Backgrounds") },
        text = {
            Column {
                @Suppress("DEPRECATION")
                TabRow(selectedTabIndex = view.ordinal, containerColor = Color.Transparent) {
                    BackgroundView.entries.forEach { target ->
                        Tab(selected = view == target, enabled = !busy,
                            onClick = { viewName = target.name; error = null },
                            text = { Text(if (target == BackgroundView.PLAYER) "Player" else "List") })
                    }
                }
                Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                    BackgroundCheck("Show background", settings.enabled, !busy) { update(settings.copy(enabled = it)) }
                    if (view == BackgroundView.LIST) {
                        BackgroundCheck("Same as player", backgrounds.sameAsPlayer, !busy) {
                            store.update(show.id, backgrounds.copy(sameAsPlayer = it))
                        }
                    }
                    Box(Modifier.padding(vertical = 8.dp).height(160.dp).aspectRatio(9f / 16f)
                        .clip(RoundedCornerShape(12.dp)).background(Color.Black)) {
                        PlayerBackgroundImage(image, effective, Modifier.matchParentSize())
                        Text(show.name, modifier = Modifier.align(Alignment.TopCenter).padding(8.dp),
                            textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall, maxLines = 2)
                        if (view == BackgroundView.PLAYER) {
                            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)),
                                modifier = Modifier.size(54.dp).align(Alignment.Center)) {
                                Box(contentAlignment = Alignment.Center) {
                                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.primary) {
                                        GlyphIcon(Glyph.Play, null, Modifier.size(28.dp))
                                    }
                                }
                            }
                        } else Column(Modifier.align(Alignment.Center).fillMaxWidth().padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            show.tracks.take(3).forEach { track ->
                                Text(track.title, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                            }
                        }
                    }
                    if (shared) {
                        Text("20% fainter", color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall)
                        if (backgrounds.player.image == null) TextButton(enabled = !busy, onClick = { viewName = BackgroundView.PLAYER.name }) {
                            Text("Choose player image")
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(enabled = !busy, onClick = {
                                pickingView = view.name
                                picker.launch(arrayOf("image/*"))
                            }) { Text(if (settings.image == null) "Choose image" else "Replace image") }
                            if (settings.image != null) TextButton(enabled = !busy, onClick = {
                                store.removeImage(show.id, view); error = null
                            }) { Text("Remove") }
                        }
                        if (settings.image != null) key(view) { BackgroundAppearanceControls(settings, !busy, ::update) }
                    }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
        }, confirmButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Done") } })
}

@Composable
private fun BackgroundCheck(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = checked, enabled = enabled,
        role = androidx.compose.ui.semantics.Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Checkbox(checked = checked, enabled = enabled, onCheckedChange = null)
    }
}

@Composable
private fun BackgroundAppearanceControls(settings: PlayerBackground, enabled: Boolean, onChange: (PlayerBackground) -> Unit) {
    var hex by remember(settings.color) { mutableStateOf("%06X".format(settings.color and 0xFFFFFF)) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = !settings.singleColor, enabled = enabled, label = { Text("Original") },
            onClick = { onChange(settings.copy(singleColor = false)) })
        FilterChip(selected = settings.singleColor, enabled = enabled, label = { Text("Single color") },
            onClick = { onChange(settings.copy(singleColor = true)) })
    }
    if (settings.singleColor) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(0xFFE7C755 to "Yellow", 0xFFB8C5A5 to "Sage", 0xFFE8A570 to "Orange",
                0xFFE38D9B to "Rose", 0xFFC0A0DF to "Purple", 0xFF8CB8E8 to "Blue",
                0xFF8DCEC6 to "Teal", 0xFFFFFFFF to "White").forEach { (rgb, name) ->
                Box(Modifier.size(32.dp).clip(CircleShape).background(Color(rgb))
                    .border(if (settings.color == rgb.toInt()) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                    .clickable(enabled = enabled) { onChange(settings.copy(color = rgb.toInt())) }
                    .semantics { contentDescription = name })
            }
        }
        OutlinedTextField(value = hex, enabled = enabled, onValueChange = { input ->
            val clean = input.removePrefix("#").uppercase()
            if (clean.length <= 6 && clean.all { it in "0123456789ABCDEF" }) {
                hex = clean
                if (clean.length == 6) onChange(settings.copy(color = 0xFF000000.toInt() or clean.toInt(16)))
            }
        }, prefix = { Text("#") }, label = { Text("Color") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    }
    Text("Opacity ${(settings.opacity * 100).roundToInt()}%", modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
    Slider(value = settings.opacity, enabled = enabled, onValueChange = { onChange(settings.copy(opacity = it)) }, valueRange = 0f..1f)
}
