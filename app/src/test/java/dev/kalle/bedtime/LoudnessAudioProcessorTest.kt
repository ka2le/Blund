package dev.kalle.bedtime

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

@UnstableApi
class LoudnessAudioProcessorTest {
    private val sampleRate = 8000

    private fun processor(strength: Int, channels: Int = 1) = LoudnessAudioProcessor(strength).apply {
        configure(AudioFormat(sampleRate, channels, C.ENCODING_PCM_16BIT))
        flush()
    }

    private fun process(processor: LoudnessAudioProcessor, samples: ShortArray): ShortArray {
        val input = ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder())
        samples.forEach { input.putShort(it) }
        input.flip()
        processor.queueInput(input)
        assertFalse(input.hasRemaining())
        val output = processor.output
        assertEquals(samples.size * 2, output.remaining())
        return ShortArray(samples.size) { output.short }
    }

    private fun tone(peak: Int, seconds: Int = 4) =
        ShortArray(sampleRate * seconds) { (if (it % 16 < 8) peak else -peak).toShort() }

    private fun rms(samples: ShortArray) = sqrt(samples.sumOf { it.toDouble() * it } / samples.size)
    private fun tailRms(samples: ShortArray) = rms(samples.takeLast(sampleRate).toShortArray())

    @Test fun offIsBitExactForAllPcm16Values() {
        val input = ShortArray(65536) { (it + Short.MIN_VALUE).toShort() }
        assertArrayEquals(input, process(processor(0), input))
    }

    @Test fun strongBringsQuietAndLoudSpeechWithinTwoDecibels() {
        val processor = processor(100)
        val quiet = tailRms(process(processor, tone(1000)))
        val loud = tailRms(process(processor, tone(24000)))
        val difference = 20 * log10(loud / quiet)
        assertTrue("24x input contrast should become <2 dB; was $difference dB", abs(difference) < 2.0)
        assertTrue("Quiet passages should be lifted", quiet > 3000)
        assertTrue("Loud passages should be reduced", loud < 6000)
    }

    @Test fun increasingStrengthProgressivelyReducesDynamicRange() {
        val differences = listOf(0, 30, 60, 100).map { strength ->
            val processor = processor(strength)
            val quiet = tailRms(process(processor, tone(1000)))
            val loud = tailRms(process(processor, tone(24000)))
            20 * log10(loud / quiet)
        }
        differences.zipWithNext().forEach { (previous, next) -> assertTrue("$differences", next < previous) }
    }

    @Test fun transientAfterQuietSpeechIsLimitedOnItsVeryFirstFrame() {
        val processor = processor(100)
        process(processor, tone(1000))
        val transients = shortArrayOf(32767, -32768, 32767, -32768)
        val output = process(processor, transients)
        assertTrue(output.all { abs(it.toInt()) <= 27853 }) // 0.85 full scale.
        assertTrue(output.any { abs(it.toInt()) > 1000 })
    }

    @Test fun digitalSilenceAndVeryLowNoiseAreNotLifted() {
        val processor = processor(100)
        assertArrayEquals(ShortArray(sampleRate), process(processor, ShortArray(sampleRate)))
        val noise = tone(10)
        assertArrayEquals(noise, process(processor, noise))
    }

    @Test fun upwardGainIsBoundedEvenForVeryQuietInput() {
        val output = process(processor(100), tone(250))
        assertTrue(output.all { abs(it.toInt()) <= 250 * 16 })
    }

    @Test fun linkedStereoGainPreservesBalanceAndLimitsTheLoudestChannel() {
        val processor = processor(100, 2)
        val stereo = ShortArray(sampleRate * 4 * 2) { if (it % 2 == 0) 12000 else -3000 }
        val output = process(processor, stereo)
        output.asList().chunked(2).forEach { frame ->
            assertTrue(abs(frame[0].toInt() + 4 * frame[1].toInt()) <= 4)
        }
        val transient = process(processor, shortArrayOf(32767, -8192))
        assertTrue(abs(transient[0].toInt()) <= 27853)
    }

    @Test fun liveEnableAndDisableSettleWithoutReconfiguration() {
        val processor = processor(0)
        assertTrue(processor.isActive)
        assertArrayEquals(tone(1000), process(processor, tone(1000)))
        processor.setStrength(100)
        assertTrue(tailRms(process(processor, tone(1000))) > 3000)
        processor.setStrength(0)
        assertEquals(1000.0, tailRms(process(processor, tone(1000))), 0.0)
    }

    @Test fun disablingDuringLoudAudioRecoversSmoothlyWithoutABypassJump() {
        val processor = processor(100)
        process(processor, tone(24000))
        processor.setStrength(0)
        val output = process(processor, tone(24000, 5))
        output.asList().zipWithNext().forEach { (previous, next) ->
            assertTrue("Unexpected volume jump", abs(abs(next.toInt()) - abs(previous.toInt())) < 30)
        }
        assertEquals(24000, abs(output.last().toInt()))
    }

    @Test fun flushClearsPreviousTrackGainAndLimiterHistory() {
        val processor = processor(100)
        process(processor, tone(1000))
        process(processor, shortArrayOf(32767))
        processor.flush()
        val input = tone(12000, 1)
        assertArrayEquals(process(processor(100), input), process(processor, input))
    }

    @Test fun chunkBoundariesDoNotChangeAudio() {
        val input = tone(12000, 1) + tone(1000, 1)
        val processor = processor(100)
        val chunks = input.asList().chunked(178).flatMap {
            process(processor, it.toShortArray()).asList()
        }.toShortArray()
        assertArrayEquals(process(processor(100), input), chunks)
    }

    @Test fun quietAttenuationRemainsAfterLeveling() {
        val leveled = process(processor(100), tone(1000))
        val quiet = QuietAudioProcessor(0.05f).apply {
            configure(AudioFormat(sampleRate, 1, C.ENCODING_PCM_16BIT)); flush()
        }
        val input = ByteBuffer.allocateDirect(leveled.size * 2).order(ByteOrder.nativeOrder())
        leveled.forEach { input.putShort(it) }; input.flip()
        quiet.queueInput(input)
        val output = quiet.output
        val attenuated = ShortArray(leveled.size) { output.short }
        assertEquals(0.05, tailRms(attenuated) / tailRms(leveled), 0.001)
    }

    @Test fun clampsInvalidStrengthAndRejectsUnsupportedFormats() {
        val input = tone(12000, 1)
        assertArrayEquals(input, process(processor(-10), input))
        assertArrayEquals(process(processor(100), input), process(processor(200), input))
        try {
            LoudnessAudioProcessor(100).configure(AudioFormat(sampleRate, 1, C.ENCODING_PCM_FLOAT))
            fail("Expected unsupported float format")
        } catch (_: UnhandledAudioFormatException) { }
    }
}
