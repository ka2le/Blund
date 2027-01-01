package dev.kalle.bedtime

import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryLabelsTest {
    @Test fun actionsDistinguishFirstPlayResumeAndAnAlreadyPlayingBook() {
        assertEquals("Play", playActionLabel(playing = false, hasBookmark = false))
        assertEquals("Resume", playActionLabel(playing = false, hasBookmark = true))
        assertEquals("Open player", playActionLabel(playing = true, hasBookmark = true))
        assertEquals("Open player", playActionLabel(playing = true, hasBookmark = false))
    }

    @Test fun fileCountsUseTheSelectedLanguage() {
        assertEquals("1 file", fileCount(1))
        assertEquals("2 files", fileCount(2))
        assertEquals("0 files", fileCount(0))
        try {
            AppLanguage.restore("sv")
            assertEquals("1 fil", fileCount(1))
            assertEquals("2 filer", fileCount(2))
        } finally { AppLanguage.restore(null) }
    }
}
