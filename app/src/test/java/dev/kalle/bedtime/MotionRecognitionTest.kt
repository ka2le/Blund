package dev.kalle.bedtime

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class MotionRecognitionTest {
    @Test fun faceDownNeedsContinuousSteadySamplesInsideTwentyDegrees() {
        val gate = SteadyFaceDown()
        val down = MotionVector(0f, 0f, -9.81f)
        val inside = MotionVector(3.19f, 0f, -9.28f) // 19 degrees
        val outside = MotionVector(3.51f, 0f, -9.16f) // 21 degrees, still in Sensey's Z range
        for (t in 0L..500 step 20) assertFalse(gate.sample(t, outside))
        for (t in 520L..760 step 20) assertFalse(gate.sample(t, inside))
        assertTrue(gate.sample(770, inside))
        assertFalse(gate.sample(790, down)) // Moving within the cone restarts the hold.
        for (t in 810L..1010 step 20) assertFalse(gate.sample(t, down))
        gate.interrupt()
        assertFalse(gate.sample(1050, down))
        assertFalse(gate.sample(1400, down)) // Missing readings do not count as stillness.
        for (t in 1420L..1900 step 20) assertFalse(gate.sample(t, MotionVector(0f, 9.81f, -9.5f)))
    }

    @Test fun dropdownPutsLatestMatchesFirstAndRetainsUnseenMotions() {
        val first = recentMotions(listOf(MotionKind.LIB_SHAKE, MotionKind.SWING), emptyList())
        val next = recentMotions(listOf(MotionKind.LIB_FACE_DOWN, MotionKind.SWING), first)
        val choices = motionChoices(next)
        assertEquals(listOf(MotionKind.LIB_FACE_DOWN, MotionKind.SWING, MotionKind.LIB_SHAKE), choices.take(3))
        assertEquals(MotionKind.entries.toSet(), choices.toSet())
        assertEquals(MotionKind.entries.size, choices.size)
    }
    private fun oscillate(window: MotionWindow, kind: MotionKind, amplitude: Float = if (kind.rotation) 3f else 8f,
        durationMs: Int = 1600) {
        for (ms in 0..durationMs step 20) {
            val v = amplitude * sin(ms / 1000.0 * 2 * PI * 2).toFloat()
            val axes = FloatArray(3).also { it[kind.axis] = v }
            window.add(ms.toLong(), MotionVector(axes[0], axes[1], axes[2]), kind.rotation)
        }
    }

    @Test fun eachAxisDistinguishesItsRepeatedMotion() {
        MotionKind.entries.filterNot { it.library }.forEach { kind ->
            val window = MotionWindow()
            oscillate(window, kind)
            val matches = window.matches(1600, MotionSensitivity.NORMAL)
            assertEquals(kind.label, listOf(kind), matches.map { it.kind })
            assertTrue(matches.single().reversals >= 2)
        }
    }

    @Test fun pivotAndTranslationCanBothBeReported() {
        val window = MotionWindow()
        oscillate(window, MotionKind.SWING)
        oscillate(window, MotionKind.SHAKE_SIDEWAYS)
        assertEquals(setOf(MotionKind.SWING, MotionKind.SHAKE_SIDEWAYS),
            window.matches(1600, MotionSensitivity.NORMAL).map { it.kind }.toSet())
    }

    @Test fun aSingleTurnOrPickupDoesNotMatch() {
        val window = MotionWindow()
        for (ms in 0..1600 step 20) {
            val moving = ms in 200..600
            window.add(ms.toLong(), MotionVector(0f, 0f, if (moving) 4f else 0f), angular = true)
            window.add(ms.toLong(), MotionVector(0f, if (moving) 10f else 0f, 0f), angular = false)
        }
        assertTrue(window.matches(1600, MotionSensitivity.NORMAL).isEmpty())
    }

    @Test fun oneOutAndReturnNeedsAnotherReversal() {
        val window = MotionWindow()
        oscillate(window, MotionKind.SWING, durationMs = 500)
        assertTrue(window.matches(500, MotionSensitivity.NORMAL).isEmpty())
    }

    @Test fun spikesAndFastVibrationDoNotCountAsStrokes() {
        val window = MotionWindow()
        for (ms in 0..1600 step 20) {
            window.add(ms.toLong(), MotionVector(0f, 0f, if (ms % 40 == 0) 30f else -30f), angular = true)
        }
        assertTrue(window.matches(1600, MotionSensitivity.NORMAL).isEmpty())
    }

    @Test fun gentleRecognizesWeakerMovements() {
        val window = MotionWindow()
        oscillate(window, MotionKind.SWING, amplitude = 1.2f)
        assertTrue(window.matches(1600, MotionSensitivity.NORMAL).isEmpty())
        assertEquals(MotionKind.SWING, window.matches(1600, MotionSensitivity.GENTLE).single().kind)
    }

    @Test fun staleAndInterruptedSamplesDoNotMatch() {
        val window = MotionWindow()
        oscillate(window, MotionKind.SWING)
        assertTrue(window.matches(5000, MotionSensitivity.NORMAL).isEmpty())
        window.add(5000, MotionVector(0f, 0f, -5f), angular = true)
        assertTrue(window.matches(5000, MotionSensitivity.NORMAL).isEmpty())
    }

    @Test fun tinyNoiseAndInvalidNumbersAreIgnored() {
        val window = MotionWindow()
        oscillate(window, MotionKind.SWING, amplitude = 0.1f)
        window.add(1620, MotionVector(Float.NaN, 0f, Float.POSITIVE_INFINITY), angular = true)
        assertTrue(window.matches(1620, MotionSensitivity.GENTLE).isEmpty())
    }

    @Test fun staticGravityHasNoStartupShakeAndResetsAcrossGaps() {
        val filter = MotionGravityFilter()
        for (ms in 0..1000 step 20) assertEquals(0f, filter.add(ms.toLong(), MotionVector(0f, 0f, 9.81f)).magnitude, 0.001f)
        assertEquals(0f, filter.add(5000, MotionVector(9.81f, 0f, 0f)).magnitude, 0.001f)
        assertEquals("Held on its side", motionHold(filter.gravity))
        filter.reset()
        assertNull(filter.gravity)
    }

    @Test fun holdDescriptionsFollowThePhysicalPhone() {
        assertEquals("Screen facing up", motionHold(MotionVector(0f, 0f, 9.81f)))
        assertEquals("Screen facing down", motionHold(MotionVector(0f, 0f, -9.81f)))
        assertEquals("Camera end up", motionHold(MotionVector(0f, 9.81f, 0f)))
        assertEquals("Camera end down", motionHold(MotionVector(0f, -9.81f, 0f)))
    }

    @Test fun repeatedMotionCanTriggerAtExactlyOnePointFiveSeconds() {
        val latch = MotionLatch()
        latch.reset(0)
        assertFalse(latch.take(0, true))
        assertFalse(latch.advance(0))
        assertTrue(latch.advance(1000))
        assertTrue(latch.take(1500, true))
        assertFalse(latch.take(1600, true))
        assertFalse(latch.advance(2999))
        assertFalse(latch.take(2999, true))
        assertTrue(latch.advance(3000))
        assertTrue(latch.take(3000, true))
        assertFalse(latch.advance(4499))
        assertTrue(latch.advance(4500))
        assertTrue(latch.take(4500, true))
    }

    @Test fun rearmingDoesNotRequireMovementToStop() {
        val latch = MotionLatch()
        latch.reset(0)
        latch.advance(1000)
        assertTrue(latch.take(1500, true))
        assertFalse(latch.advance(1600))
        assertTrue(latch.advance(3000))
        assertFalse(latch.take(3000, false))
        assertTrue(latch.armed)
    }

    @Test fun clearingTheWindowPreventsOldMatchesOnRearm() {
        val window = MotionWindow()
        oscillate(window, MotionKind.SWING)
        assertFalse(window.matches(1600, MotionSensitivity.NORMAL).isEmpty())
        window.clear()
        assertTrue(window.matches(1700, MotionSensitivity.NORMAL).isEmpty())
    }

    @Test fun stoppedMotionDoesNotFireAgainFromOldSamples() {
        val window = MotionWindow()
        oscillate(window, MotionKind.SWING)
        assertTrue(window.matches(1600, MotionSensitivity.NORMAL).isNotEmpty())
        for (ms in 1620..1900 step 20) window.add(ms.toLong(), MotionVector(0f, 0f, 0f), angular = true)
        assertTrue(window.matches(1900, MotionSensitivity.NORMAL).isEmpty())
    }
}
