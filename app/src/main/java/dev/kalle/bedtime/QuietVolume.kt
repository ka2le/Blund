package dev.kalle.bedtime

/** A percentage of the audio signal at EVERY hardware volume step, independent of OEM curves. */
internal object QuietVolume {
    const val DEFAULT_OUTPUT_PERCENT = 5
    const val MIN_OUTPUT_PERCENT = 1
    const val MAX_OUTPUT_PERCENT = 20

    fun clampPercent(percent: Int) = percent.coerceIn(MIN_OUTPUT_PERCENT, MAX_OUTPUT_PERCENT)

    fun gain(enabled: Boolean, outputPercent: Int): Float =
        if (enabled) clampPercent(outputPercent) / 100f else 1f
}
