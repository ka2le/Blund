package dev.kalle.bedtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSummaryTest {
    @Test fun sessionLimitsIgnoreListeningProgressButIncludePartialMinutes() {
        val saved = SleepSettings()
        val clock = SleepClock(saved)
        clock.advance(19_000)
        assertFalse(saved.hasAdjustedLimit(clock.settings, clock.timeAdjustmentMs))
        clock.addMinutes(15)
        assertTrue(saved.hasAdjustedLimit(clock.settings, clock.timeAdjustmentMs))
        clock.adjustTime(-15 * 60_000L)
        assertFalse(saved.hasAdjustedLimit(clock.settings, clock.timeAdjustmentMs))
        clock.adjustTime(-1_000L)
        assertEquals(saved.minutes, clock.settings.minutes)
        assertTrue(saved.hasAdjustedLimit(clock.settings, clock.timeAdjustmentMs))
        assertFalse(saved.hasAdjustedLimit(null, 0))
    }

    @Test fun sessionLimitsRespectTheSelectedMode() {
        val saved = SleepSettings(SleepMode.FILES, files = 2)
        val clock = SleepClock(saved)
        clock.completeFile()
        assertFalse(saved.hasAdjustedLimit(clock.settings, clock.timeAdjustmentMs))
        clock.addFiles(1)
        assertTrue(saved.hasAdjustedLimit(clock.settings, clock.timeAdjustmentMs))
        clock.setTimeRemaining(10_000L)
        assertTrue(saved.hasAdjustedLimit(clock.settings, clock.timeAdjustmentMs))
        clock.setFilesRemaining(1)
        assertFalse(saved.hasAdjustedLimit(clock.settings, clock.timeAdjustmentMs))
        for (mode in listOf(SleepMode.FIRST, SleepMode.LAST)) {
            val combined = saved.copy(mode = mode)
            assertTrue(combined.hasAdjustedLimit(combined.copy(files = 3), 0))
            assertTrue(combined.hasAdjustedLimit(combined, -1_000))
        }
    }

    @Test fun limitsAndSectionEnd() {
        val timer = SleepSettings()
        assertEquals("30 min", timer.summary())
        assertEquals("Off", timer.copy(mode = SleepMode.OFF).summary())
        assertEquals("Season / CD end", timer.copy(mode = SleepMode.OFF, stopAtSectionEnd = true).summary())
        assertEquals("1 episode", timer.copy(mode = SleepMode.FILES).summary())
        assertEquals("30 min or 2 episodes · first", timer.copy(mode = SleepMode.FIRST, files = 2).summary())
        assertEquals("30 min and 1 episode · last · Season / CD end",
            timer.copy(mode = SleepMode.LAST, stopAtSectionEnd = true).summary())
    }

    @Test fun quietAndLeveling() {
        assertEquals("Quiet 5%", AudioSettings().summary())
        assertEquals("Quiet off · Leveling Strong", AudioSettings(false, 10, 100).summary())
        assertEquals("Quiet 15% · Leveling 60%", AudioSettings(true, 15, 60).summary())
    }
}
