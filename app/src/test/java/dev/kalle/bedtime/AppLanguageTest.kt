package dev.kalle.bedtime

import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class AppLanguageTest {
    @Test fun englishByDefaultAndLiveSwitchWithoutChangingContent() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("sv-SE"))
            AppLanguage.restore(null)
            assertFalse(AppLanguage.swedish)
            AppLanguage.restore("unsupported")
            assertFalse(AppLanguage.swedish)
            val track = Track("track", "S02E03 - Winter.mp3", listOf("Archive"))
            val userTitle = Track("user", "My Season.mp3", emptyList())
            val sleep = SleepSettings(SleepMode.FILES, files = 2)
            assertEquals("Episode 3 · Winter", track.title)
            AppLanguage.restore("sv")
            assertEquals("Avsnitt 3 · Winter", track.title)
            assertEquals("My Season", userTitle.title)
            assertEquals("Säsong 2", track.section)
            assertEquals("2 avsnitt", sleep.summary())
            assertEquals("Skaka", MotionKind.LIB_SHAKE.label)
            assertEquals("FILES", sleep.mode.name)
            AppLanguage.restore("en")
            assertEquals("Episode 3 · Winter", track.title)
            assertEquals("2 episodes", sleep.summary())
        } finally {
            AppLanguage.restore(null)
            Locale.setDefault(original)
        }
    }
}
