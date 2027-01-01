package dev.kalle.bedtime

import org.junit.Assert.assertEquals
import org.junit.Test

class SeriesHeadingTest {
    private val summer = "of the Outer Archipelago - Summer Edition"
    private val winter = "of the Outer Archipelago - Winter Edition"

    @Test fun noCollisionKeepsTheOriginalTextForNativeEllipsis() {
        assertEquals(summer, distinguishHeading(summer, emptyList()) { false })
        assertEquals(summer, distinguishHeading(summer, listOf(summer)) { false })
    }

    @Test fun collisionsKeepTheEditionInTheSecondLine() {
        assertEquals("… Summer Edition", distinguishHeading(summer, listOf(winter)) { it.length <= 18 })
        assertEquals("… Winter …", distinguishHeading(winter, listOf(summer)) { it.length <= 12 })
        assertEquals("Winter", distinguishHeading(winter, listOf(summer)) { it.length <= 7 })
        assertEquals("… 04 …", distinguishHeading("Part 04 English Edition", listOf("Part 05 English Edition")) {
            it.length <= 12
        })
    }
}
