package dev.kalle.bedtime

import org.junit.Assert.assertEquals
import org.junit.Test

class TimerTitleTest {
    @Test fun pickerOnlyAddsAnEpisodeCountWhenTheHighlightCannotShowIt() {
        val saved = SleepSettings()
        val episodes = SleepSettings(mode = SleepMode.FILES, files = 4)
        assertEquals(null, pickerCondition(saved, 0, saved))
        assertEquals(null, pickerCondition(episodes, 3, saved))
        assertEquals("2 episodes", pickerCondition(episodes, 2, saved))
        assertEquals("3 episodes", pickerCondition(episodes, 1, episodes.copy(files = 1)))
        assertEquals("0 episodes", pickerCondition(episodes, 4, saved))
        val combined = episodes.copy(mode = SleepMode.FIRST)
        assertEquals("2 ep · first", pickerCondition(combined, 2, saved))
        assertEquals("1 episode", pickerCondition(episodes, 3, combined))
    }

    @Test fun onlyASingleTimeLimitMatchesTheTimeChip() {
        for (mode in listOf(SleepMode.FIRST, SleepMode.LAST)) {
            val clock = SleepClock(SleepSettings(mode, minutes = 37, files = 1))
            clock.setTimeRemaining(1_800_000L)
            assertEquals(false, clock.settings.mode.matchesTimePreset(clock.remainingTimeMs / 1000, 30))
            assertEquals(mode, clock.settings.mode)
            clock.setTimeRemaining(1_800_000L, timeOnly = true)
            assertEquals(true, clock.settings.mode.matchesTimePreset(clock.remainingTimeMs / 1000, 30))
            assertEquals(false, clock.settings.mode.matchesTimePreset(clock.remainingTimeMs / 1000, 10))
        }
    }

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
        assertEquals("0:30 · 1 ep · first - Chapter 1", timerTitle(settings, 30_000, 1, "Chapter 1.mp3"))
        assertEquals("0:30 · 1 ep · last - Chapter 1", timerTitle(settings.copy(mode = SleepMode.LAST,
            stopAtSectionEnd = false), 30_000, 1, "Chapter 1.mp3"))
        assertEquals("Chapter 1", timerTitle(settings.copy(mode = SleepMode.OFF), 0, 0, "Chapter 1.mp3"))
        assertEquals("Harry.Potter.Chapter.1", timerTitle(null, 0, 0, "Harry.Potter.Chapter.1.mp3"))
    }

    @Test fun extendingEpisodesUpdatesTheCombinedTitleEvenWhilePaused() {
        val clock = SleepClock(SleepSettings(SleepMode.LAST, minutes = 30, files = 1))
        clock.completeFile()
        fun title() = timerTitle(clock.settings, 0, clock.completedFiles, "Night.mp3")
        assertEquals("30:00 · 0 ep · last - Night", title())
        clock.addFiles(2)
        assertEquals("30:00 · 2 ep · last - Night", title())
        assertEquals("2 episodes", episodeCount(2))
        try {
            AppLanguage.restore("sv")
            assertEquals("30:00 · 2 avsn. · sist - Night", title())
            assertEquals("2 avsnitt", episodeCount(2))
        } finally { AppLanguage.restore(null) }
    }
}
