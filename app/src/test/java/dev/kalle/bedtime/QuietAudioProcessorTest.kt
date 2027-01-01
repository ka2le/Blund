package dev.kalle.bedtime

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

@UnstableApi
class QuietAudioProcessorTest {
    private fun processor(gain: Float, channels: Int = 1) = QuietAudioProcessor(gain).apply {
        configure(AudioFormat(1000, channels, C.ENCODING_PCM_16BIT))
        flush()
    }

    private fun process(processor: QuietAudioProcessor, vararg samples: Int): ShortArray {
        val input = ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder())
        samples.forEach { input.putShort(it.toShort()) }
        input.flip()
        processor.queueInput(input)
        assertFalse("The whole input must be consumed", input.hasRemaining())
        val output = processor.output
        assertEquals(samples.size * 2, output.remaining())
        return ShortArray(samples.size) { output.short }
    }

    @Test fun reducesActualSampleAmplitudeAndRmsByTwentyDecibels() {
        val source = intArrayOf(0, 10000, 20000, 10000, 0, -10000, -20000, -10000)
        val output = process(processor(0.1f), *source)
        assertArrayEquals(shortArrayOf(0, 1000, 2000, 1000, 0, -1000, -2000, -1000), output)
        val rmsRatio = sqrt(output.sumOf { it.toDouble() * it } / source.sumOf { it.toDouble() * it })
        assertEquals(0.1, rmsRatio, 0.000001)
    }

    @Test fun unityPreservesEveryPcm16ValueWithoutClipping() {
        val source = IntArray(65536) { it + Short.MIN_VALUE }
        assertArrayEquals(ShortArray(source.size) { source[it].toShort() }, process(processor(1f), *source))
    }

    @Test fun returningToUnityCompletesTheRampAndObservesOnlyRemainingBytes() {
        val processor = processor(0f)
        processor.setGain(1f)
        val ramp = process(processor, *IntArray(10) { 10000 })
        assertTrue(ramp.first().toInt() in 1..9999)
        assertEquals(10000, ramp.last().toInt())
        val input = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder())
        input.putShort(42).putShort(Short.MIN_VALUE).putShort(Short.MAX_VALUE).putShort(99)
        input.position(2).limit(6)
        var observed = false
        processor.outputObserver = {
            assertTrue(it.isReadOnly)
            assertEquals(4, it.remaining())
            assertEquals(Short.MIN_VALUE, it.short)
            assertEquals(Short.MAX_VALUE, it.short)
            observed = true
        }
        processor.queueInput(input)
        assertTrue(observed)
        assertEquals(6, input.position())
        assertEquals(4, processor.output.remaining())
    }

    @Test fun muteProducesDigitalSilence() {
        assertArrayEquals(ShortArray(5), process(processor(0f), -32768, -1000, 0, 1000, 32767))
    }

    @Test fun liveToggleWorksWithoutReconfiguringAndRampsBothChannelsTogether() {
        val processor = processor(1f, channels = 2)
        assertTrue(processor.isActive)
        processor.setGain(0.1f)
        val ramp = process(processor, *IntArray(20) { 10000 })
        for (frame in 0 until 10) {
            assertEquals(ramp[frame * 2], ramp[frame * 2 + 1])
            if (frame > 0) assertTrue(ramp[frame * 2] < ramp[(frame - 1) * 2])
        }
        assertEquals(1000, ramp.last().toInt())
        processor.setGain(1f)
        val restored = process(processor, *IntArray(20) { 10000 })
        assertEquals(10000, restored.last().toInt())
        assertTrue(processor.isActive)
    }

    @Test fun volumeRampContinuesAcrossInputBuffers() {
        val processor = processor(1f)
        processor.setGain(0.1f)
        process(processor, *IntArray(4) { 10000 })
        val next = process(processor, *IntArray(6) { 10000 })
        assertEquals(1000, next.last().toInt())
    }

    @Test fun seekAndTrackChangesStartWithTheCurrentQuietGain() {
        val processor = processor(1f)
        processor.setGain(0.1f)
        processor.flush()
        assertArrayEquals(shortArrayOf(1000), process(processor, 10000))
        processor.reset()
        processor.configure(AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()
        assertArrayEquals(shortArrayOf(1000, -1000), process(processor, 10000, -10000))
    }

    @Test fun endOfStreamDrainsNormally() {
        val processor = processor(0.1f)
        process(processor, 10000)
        processor.queueEndOfStream()
        assertTrue(processor.isEnded)
    }

    @Test fun invalidGainCannotAmplifyOrCorruptSamples() {
        assertArrayEquals(shortArrayOf(10000), process(processor(2f), 10000))
        assertArrayEquals(shortArrayOf(0), process(processor(Float.NaN), 10000))
    }

    @Test(expected = UnhandledAudioFormatException::class)
    fun unexpectedFormatFailsInsteadOfPlayingUnattenuated() {
        QuietAudioProcessor(0.1f).configure(AudioFormat(48000, 2, C.ENCODING_PCM_FLOAT))
    }
}
