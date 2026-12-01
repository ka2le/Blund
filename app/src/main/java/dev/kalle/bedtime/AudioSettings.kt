package dev.kalle.bedtime

data class AudioSettings(
    val quietEnabled: Boolean = true,
    val quietOutputPercent: Int = QuietVolume.DEFAULT_OUTPUT_PERCENT,
    val levelingStrength: Int = 0,
)
