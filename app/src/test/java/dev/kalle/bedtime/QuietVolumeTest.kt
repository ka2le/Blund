package dev.kalle.bedtime

import org.junit.Assert.*
import org.junit.Test

class QuietVolumeTest {
    @Test fun defaultQuietOutputIsFivePercentOfNormalSignal() {
        assertEquals(0.05f, QuietVolume.gain(true, QuietVolume.DEFAULT_OUTPUT_PERCENT), 0f)
    }

    @Test fun turningQuietOffRestoresNormalOutputRegardlessOfSavedStrength() {
        for (percent in 1..20) assertEquals(1f, QuietVolume.gain(false, percent), 0f)
    }

    @Test fun quieterPercentagesGiveSmallerSignals() {
        for (percent in 1..20) assertEquals(percent / 100f, QuietVolume.gain(true, percent), 0f)
    }

    @Test fun invalidSavedPercentagesStayWithinTheAdjustableRange() {
        assertEquals(0.01f, QuietVolume.gain(true, Int.MIN_VALUE), 0f)
        assertEquals(0.2f, QuietVolume.gain(true, Int.MAX_VALUE), 0f)
    }

    @Test fun everyHardwareLevelAndTheDifferenceBetweenLevelsAreScaledByTheSamePercentage() {
        // Representative uneven hardware amplitudes, including silence and full scale.
        val normal = listOf(0f, 0.003f, 0.006f, 0.012f, 0.025f, 0.06f, 0.15f, 0.4f, 1f)
        val gain = QuietVolume.gain(true, 5)
        for (index in 1 until normal.size) {
            assertEquals(0.05f, normal[index] * gain / normal[index], 0.000001f)
            val normalIncrement = normal[index] - normal[index - 1]
            val quietIncrement = normal[index] * gain - normal[index - 1] * gain
            assertEquals(normalIncrement * 0.05f, quietIncrement, 0.000001f)
        }
        assertEquals(0f, normal.first() * gain, 0f)
    }
}
