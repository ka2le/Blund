package dev.kalle.bedtime

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@Composable
internal fun QuietVolumeControl(
    enabled: Boolean,
    outputPercent: Int,
    onEnabledChange: (Boolean) -> Unit,
    onOutputPercentChange: (Int) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Quiet volume", Modifier.weight(1f))
        Switch(checked = enabled, onCheckedChange = onEnabledChange,
            modifier = Modifier.semantics { contentDescription = "Quiet volume" })
    }
    Text("Quiet output: $outputPercent%", fontSize = 13.sp)
    Slider(
        value = outputPercent.toFloat(),
        onValueChange = { onOutputPercentChange(it.roundToInt()) },
        valueRange = QuietVolume.MIN_OUTPUT_PERCENT.toFloat()..QuietVolume.MAX_OUTPUT_PERCENT.toFloat(),
        steps = QuietVolume.MAX_OUTPUT_PERCENT - QuietVolume.MIN_OUTPUT_PERCENT - 1,
        enabled = enabled,
        modifier = Modifier.semantics { contentDescription = "Quiet output percentage" },
    )
}
