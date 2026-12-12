package dev.kalle.bedtime

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsSummaryTest {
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
