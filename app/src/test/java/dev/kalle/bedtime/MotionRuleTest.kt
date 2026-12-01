package dev.kalle.bedtime

import org.junit.Assert.*
import org.junit.Test

class MotionRuleTest {
    @Test fun directionalRuleWinsOverBroadLibraryMatch() {
        val broad = MotionRule(MotionKind.LIB_SHAKE, MotionAction.NEXT)
        val precise = MotionRule(MotionKind.SHAKE_SIDEWAYS)
        assertEquals(precise, matchingMotionRule(listOf(broad, precise), listOf(
            MotionMatch(MotionKind.LIB_SHAKE, 0, 0f, 100f), MotionMatch(MotionKind.SHAKE_SIDEWAYS, 3, 8f, 5f))))
    }

    @Test fun disabledRulesAndUnrelatedMotionsAreIgnored() {
        val rule = MotionRule(MotionKind.SHAKE_SIDEWAYS, enabled = false)
        assertNull(matchingMotionRule(listOf(rule), listOf(MotionMatch(rule.motion, 3, 8f, 5f))))
        assertNull(matchingMotionRule(listOf(rule.copy(enabled = true)), listOf(MotionMatch(MotionKind.ROCK, 3, 4f, 5f))))
    }

    @Test fun strongestSpecificMotionDeterminesTheSingleAction() {
        val swing = MotionRule(MotionKind.SWING, MotionAction.NEXT)
        val shake = MotionRule(MotionKind.SHAKE_SIDEWAYS)
        assertEquals(shake, matchingMotionRule(listOf(swing, shake), listOf(
            MotionMatch(MotionKind.SWING, 3, 2f, 3f), MotionMatch(MotionKind.SHAKE_SIDEWAYS, 3, 8f, 8f))))
    }
}
