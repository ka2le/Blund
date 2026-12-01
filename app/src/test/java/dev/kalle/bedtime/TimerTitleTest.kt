package dev.kalle.bedtime

import org.junit.Assert.assertEquals
import org.junit.Test

class TimerTitleTest {
    @Test fun secondsEditedInPlayerAreAlsoUsedByNotification() {
        assertEquals("29:37 - Chapter 1", timerTitle(SleepSettings(minutes = 30),
            1000, 0, "Chapter 1.mp3", timeAdjustmentMs = -22_000))
    }
    @Test fun timeCountsListeningAndRoundsUpToAvoidEarlyZero() {
        val settings = SleepSettings(minutes = 30)
        assertEquals("29:59 - Harry Potter Chapter 1", timerTitle(settings, 1001, 0, "Harry Potter Chapter 1.mp3"))
        assertEquals("0:01 - Chapter 1", timerTitle(settings, 1_799_999, 0, "Chapter 1.mp3"))
        assertEquals("0:00 - Chapter 1", timerTitle(settings, 1_900_000, 0, "Chapter 1.mp3"))
    }

    @Test fun fileLimitsShowCountsRatherThanInventingDurations() {
        val settings = SleepSettings(mode = SleepMode.FILES, files = 3)
        assertEquals("2 episodes - Episode 3", timerTitle(settings, 90_000, 1, "Episode 3.mp3"))
        assertEquals("1 episode - Episode 3", timerTitle(settings, 90_000, 2, "Episode 3.mp3"))
        assertEquals("0 episodes - Episode 3", timerTitle(settings, 90_000, 4, "Episode 3.mp3"))
    }

    @Test fun combinedTimersStayCompactAndInactiveTimersShowOnlyTheFilename() {
        val settings = SleepSettings(mode = SleepMode.FIRST, minutes = 1, files = 2, stopAtSectionEnd = true)
        assertEquals("0:30 - Chapter 1", timerTitle(settings, 30_000, 1, "Chapter 1.mp3"))
        assertEquals("0:30 - Chapter 1", timerTitle(settings.copy(mode = SleepMode.LAST,
            stopAtSectionEnd = false), 30_000, 1, "Chapter 1.mp3"))
        assertEquals("Chapter 1", timerTitle(settings.copy(mode = SleepMode.OFF), 0, 0, "Chapter 1.mp3"))
        assertEquals("Harry.Potter.Chapter.1", timerTitle(null, 0, 0, "Harry.Potter.Chapter.1.mp3"))
    }
}
