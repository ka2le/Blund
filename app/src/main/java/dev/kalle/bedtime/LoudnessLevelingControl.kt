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
    0 -> "Off"
    100 -> "Strong"
    else -> "$strength%"
}

@Composable
internal fun LoudnessLevelingControl(strength: Int, onStrengthChange: (Int) -> Unit) {
    Text("Loudness leveling: ${levelingLabel(strength)}")
    Slider(value = strength.toFloat(), onValueChange = { onStrengthChange(it.roundToInt()) },
        valueRange = 0f..100f, steps = 9,
        modifier = Modifier.semantics { contentDescription = "Loudness leveling strength" })
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("Off", fontSize = 12.sp)
        Text("Strong", fontSize = 12.sp)
    }
}
