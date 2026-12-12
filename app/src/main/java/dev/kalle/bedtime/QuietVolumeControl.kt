package dev.kalle.bedtime

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlin.math.roundToInt

@Composable
internal fun QuietVolumeControl(
    quiet: Boolean,
    outputPercent: Int,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onOutputPercentChange: (Int) -> Unit,
) {
    SettingsSwitch(if (quiet) (if (AppLanguage.swedish) "Låg volym: $outputPercent %" else "Quiet volume: $outputPercent%") else uiText("Quiet volume", "Låg volym"), quiet, enabled, change = onEnabledChange)
    if (!quiet) return
    Slider(
        enabled = enabled,
        value = outputPercent.toFloat(),
        onValueChange = { onOutputPercentChange(it.roundToInt()) },
        valueRange = QuietVolume.MIN_OUTPUT_PERCENT.toFloat()..QuietVolume.MAX_OUTPUT_PERCENT.toFloat(),
        steps = QuietVolume.MAX_OUTPUT_PERCENT - QuietVolume.MIN_OUTPUT_PERCENT - 1,
        modifier = Modifier.semantics { contentDescription = uiText("Quiet output percentage", "Låg volym i procent") },
    )
}
