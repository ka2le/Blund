package dev.kalle.bedtime

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

/** Reduces the actual PCM samples before Android's mixer and device-specific audio effects. */
@UnstableApi
internal class QuietAudioProcessor(initialGain: Float) : BaseAudioProcessor() {
    // The service writes on the main thread; queueInput reads on the playback thread.
    @Volatile private var targetGain = validGain(initialGain)
    private var currentGain = targetGain
    private var rampTarget = targetGain
    private var rampStep = 0f
    private var rampFramesLeft = 0

    // Optional instrumentation hook; no copies or sample analysis during ordinary playback.
    @Volatile internal var outputObserver: ((ByteBuffer) -> Unit)? = null

    fun setGain(gain: Float) { targetGain = validGain(gain) }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw UnhandledAudioFormatException(inputAudioFormat)
        }
        // Stay in the pipeline at unity gain so toggling Quiet during playback takes effect.
        return inputAudioFormat
    }

    override fun onFlush() {
        currentGain = targetGain
        rampTarget = currentGain
        rampFramesLeft = 0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val target = targetGain
        if (target != rampTarget) {
            rampTarget = target
            rampFramesLeft = (inputAudioFormat.sampleRate / 100).coerceAtLeast(1)
            rampStep = (target - currentGain) / rampFramesLeft
        }
        val output = replaceOutputBuffer(inputBuffer.remaining())
        if (rampFramesLeft == 0 && currentGain == 1f && inputBuffer.order() == output.order()) {
            output.put(inputBuffer)
        } else while (inputBuffer.hasRemaining()) {
            if (rampFramesLeft > 0) {
                currentGain += rampStep
                if (--rampFramesLeft == 0) currentGain = rampTarget
            }
            // One gain per frame keeps left/right channels identical during the 10 ms ramp.
            repeat(inputAudioFormat.channelCount) {
                output.putShort((inputBuffer.short * currentGain).toInt().toShort())
            }
        }
        output.flip()
        outputObserver?.invoke(output.asReadOnlyBuffer().order(output.order()))
    }

    private fun validGain(gain: Float) = if (gain.isFinite()) gain.coerceIn(0f, 1f) else 0f
}
