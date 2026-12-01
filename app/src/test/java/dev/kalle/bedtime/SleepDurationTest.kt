package dev.kalle.bedtime

import org.junit.Assert.*
import org.junit.Test

class SleepDurationTest {
    private val tracks = listOf(Track("a", "a.mp3", listOf("CD 1")),
        Track("b", "b.mp3", listOf("CD 1")), Track("c", "c.mp3", listOf("CD 2")))
    private fun remaining(settings: SleepSettings, durations: List<Long?> = listOf(600_000L, 900_000L, 300_000L),
        index: Int = 0, position: Long = 120_000L, completed: Int = 0) =
        sleepDurationMs(settings, 60_000L, completed, 0, durations, tracks, index, position)

    @Test fun fileTimerUsesUnplayedPartAndAllSelectedEpisodes() {
        assertEquals(480_000L, remaining(SleepSettings(mode = SleepMode.FILES)))
        assertEquals(1_380_000L, remaining(SleepSettings(mode = SleepMode.FILES, files = 2)))
        assertEquals(780_000L, remaining(SleepSettings(mode = SleepMode.FILES, files = 2), index = 1, completed = 1))
        assertEquals(0L, remaining(SleepSettings(mode = SleepMode.FILES), completed = 1))
    }

    @Test fun unknownFutureDurationNeverBecomesAMisleadingPartialTotal() {
        assertNull(remaining(SleepSettings(mode = SleepMode.FILES, files = 2), listOf(600_000L, null, 300_000L)))
        assertEquals(480_000L, remaining(SleepSettings(mode = SleepMode.FILES), listOf(600_000L, null, null)))
    }

    @Test fun firstLastSectionAndQueueEndUseTheActualBoundaries() {
        assertEquals(240_000L, remaining(SleepSettings(mode = SleepMode.FIRST, minutes = 5, files = 2)))
        assertEquals(1_380_000L, remaining(SleepSettings(mode = SleepMode.LAST, minutes = 5, files = 2)))
        assertEquals(1_380_000L, remaining(SleepSettings(mode = SleepMode.OFF, stopAtSectionEnd = true)))
        assertEquals(1_380_000L, remaining(SleepSettings(mode = SleepMode.FILES, files = 3, stopAtSectionEnd = true)))
        assertEquals(1_680_000L, remaining(SleepSettings(mode = SleepMode.FILES, files = 99)))
    }
}
