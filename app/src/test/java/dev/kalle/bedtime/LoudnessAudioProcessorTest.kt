package dev.kalle.bedtime

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

@UnstableApi
class LoudnessAudioProcessorTest {
    private val sampleRate = 8000

    private fun processor(strength: Int, channels: Int = 1) = LoudnessAudioProcessor(strength).apply {
        configure(AudioFormat(sampleRate, channels, C.ENCODING_PCM_16BIT))
        flush()
    }

    private fun feed(processor: LoudnessAudioProcessor, samples: ShortArray): ShortArray {
        val input = ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder())
        samples.forEach { input.putShort(it) }
        input.flip()
        processor.queueInput(input)
        assertFalse(input.hasRemaining())
        val output = processor.output
        return ShortArray(output.remaining() / 2) { output.short }
    }

    private fun process(processor: LoudnessAudioProcessor, samples: ShortArray) =
        feed(processor, samples).also { assertEquals(samples.size, it.size) }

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

    @Test fun quietEpisodeStartsNearSettledVolumeEvenAfterLeadingSilence() {
        val processor = processor(100)
        for (padding in listOf(0, sampleRate + 17)) {
            processor.flush()
            if (padding > 0) process(processor, ShortArray(padding))
            val output = process(processor, tone(1000, 2))
            val opening = rms(output.copyOfRange(0, sampleRate / 10))
            val difference = 20 * log10(opening / tailRms(output))
            assertTrue("First 100 ms differed by $difference dB", abs(difference) < 1.0)
            assertTrue("Opening overshoot", output.maxOf { abs(it.toInt()) } < tailRms(output) * 1.15)
        }
    }

    @Test fun firstWordStartsAtSettledGainAfterAnIntroAndPause() {
        val speech = tone(1000, 2)
        val intro = tone(6000).copyOf(sampleRate / 100) + ShortArray(sampleRate)
        for (prefix in listOf(intro, ShortArray(sampleRate / 2) { 100 }, ShortArray(0))) {
            val output = process(processor(100), prefix + speech).copyOfRange(prefix.size, prefix.size + speech.size)
            val settled = tailRms(output)
            for (ms in listOf(0, 10, 50, 100, 250, 490)) {
                val start = ms * sampleRate / 1000
                val difference = 20 * log10(rms(output.copyOfRange(start, start + sampleRate / 100)) / settled)
                assertTrue("After ${prefix.size} frames at $ms ms differed by $difference dB", abs(difference) < 0.25)
            }
        }
    }

    @Test fun evenVeryFaintOpeningsUseTheirMeasuredGainImmediately() {
        val output = process(processor(100), tone(150, 2))
        assertEquals(tailRms(output), rms(output.copyOf(sampleRate / 100)), 1.0)
    }

    @Test fun stereoSineStartsAtSettledLevelAcrossDecoderBuffers() {
        val rate = 44100
        val processor = LoudnessAudioProcessor(70).apply {
            configure(AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
            flush()
        }
        val input = ShortArray(rate * 2) {
            val amplitude = if (it % 2 == 0) 1100 else 700
            (amplitude * sin(2 * PI * 150 * (it / 2) / rate)).toInt().toShort()
        }
        val output = input.asList().chunked(1152 * 2).flatMap {
            feed(processor, it.toShortArray()).asList()
        }.toShortArray()
        assertEquals(input.size, output.size)
        val window = rate / 50 * 2
        val settled = rms(output.copyOfRange(output.size - window, output.size))
        for (start in 0 until rate step window) {
            val difference = 20 * log10(rms(output.copyOfRange(start, start + window)) / settled)
            assertTrue("Stereo opening at $start differed by $difference dB", abs(difference) < 0.25)
        }
    }

    @Test fun briefLoudSoundIsNotBoostedBecauseOfTrailingSilence() {
        val click = shortArrayOf(8000, -8000)
        val output = process(processor(100), click + ShortArray(sampleRate))
        assertTrue(output.all { abs(it.toInt()) <= 8000 })
    }

    @Test fun loudEpisodeIsNeverBoostedDuringStartup() {
        val processor = LoudnessAudioProcessor(100).apply {
            configure(AudioFormat(48000, 1, C.ENCODING_PCM_16BIT))
            flush()
        }
        val output = process(processor, ShortArray(4800) { 12000 })
        assertTrue(output.all { it in 0..12000 })
        assertTrue(output.last() in 4000..4500)
    }

    @Test fun endOfStreamDrainsShortStereoOpeningOnceAndFlushDiscardsAnUnfinishedOpening() {
        val processor = processor(100, 2)
        val input = ShortArray(102) { if (it % 2 == 0) 1000 else -500 }
        assertTrue(feed(processor, input).isEmpty())
        processor.queueEndOfStream()
        val output = processor.output
        assertEquals(input.size * 2, output.remaining())
        repeat(input.size / 2) {
            val left = output.short.toInt()
            val right = output.short.toInt()
            assertTrue(left in 4900..5200 && abs(left + 2 * right) <= 1)
        }
        assertTrue(processor.isEnded)
        assertFalse(processor.output.hasRemaining())
        processor.flush()
        assertTrue(feed(processor, input).isEmpty())
        processor.flush()
        val next = tone(12000, 1)
        assertArrayEquals(process(processor(100, 2), next), process(processor, next))
    }

    @Test fun offNeverBuffersEvenASingleFrame() {
        val input = shortArrayOf(800, -1000)
        assertArrayEquals(input, process(processor(0, 2), input))
    }

    @Test fun chunkBoundariesDoNotChangeAudio() {
        val input = tone(12000, 1) + ShortArray(2013) + tone(1000, 1)
        val processor = processor(100)
        val chunks = input.asList().chunked(178).flatMap {
            feed(processor, it.toShortArray()).asList()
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
