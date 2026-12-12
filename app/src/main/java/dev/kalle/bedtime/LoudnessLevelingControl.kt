package dev.kalle.bedtime

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

internal fun levelingLabel(strength: Int) = when (strength) {
    0 -> uiText("Off", "Av")
    100 -> uiText("Strong", "Kraftig")
    else -> "$strength%"
}

@Composable
internal fun LoudnessLevelingControl(strength: Int, enabled: Boolean, onStrengthChange: (Int) -> Unit) {
    Text((if (AppLanguage.swedish) "Volymutjämning: ${levelingLabel(strength)}" else "Loudness leveling: ${levelingLabel(strength)}"), style = MaterialTheme.typography.bodyLarge)
    Slider(value = strength.toFloat(), enabled = enabled, onValueChange = { onStrengthChange(it.roundToInt()) },
        valueRange = 0f..100f, steps = 9,
        modifier = Modifier.semantics { contentDescription = uiText("Loudness leveling strength", "Grad av volymutjämning") })
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(uiText("Off", "Av"), fontSize = 12.sp)
        Text(uiText("Strong", "Kraftig"), fontSize = 12.sp)
    }
}
