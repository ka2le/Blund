package dev.kalle.bedtime

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sqrt

/** Linked-channel, single-band dynamic range compression, before Quiet attenuation and sleep fades.
 *
 * A 40 ms RMS detector drives gain toward -18 dBFS. Strength controls the compression exponent
 * (100% is about 50:1), with up to 24 dB of upward gain. A noise gate avoids lifting digital
 * silence/very low noise, and a sample-peak limiter catches sudden transients without clipping.
 * This is causal leveling, not file analysis or a guarantee of identical perceived loudness.
 */
@UnstableApi
internal class LoudnessAudioProcessor(initialStrength: Int) : BaseAudioProcessor() {
    @Volatile private var targetStrength = initialStrength.coerceIn(0, 100) / 100.0
    private var strength = targetStrength
    private var power = 0.0
    private var gain = 1.0
    private var limiter = 1.0
    private var desiredGain = 1.0
    private var controlFramesLeft = 0
    private var detectorRate = 1.0
    private var attackRate = 1.0
    private var releaseRate = 1.0
    private var limiterReleaseRate = 1.0
    private var strengthRate = 1.0

    fun setStrength(percent: Int) { targetStrength = percent.coerceIn(0, 100) / 100.0 }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw UnhandledAudioFormatException(inputAudioFormat)
        }
        // Remain active at 0%, so a live change doesn't require rebuilding the audio track.
        return inputAudioFormat
    }

    override fun onFlush() {
        strength = targetStrength
        power = 0.0
        gain = 1.0
        limiter = 1.0
        desiredGain = 1.0
        controlFramesLeft = 0
        val rate = inputAudioFormat.sampleRate.coerceAtLeast(1).toDouble()
        fun coefficient(seconds: Double) = 1.0 - exp(-1.0 / (rate * seconds))
        detectorRate = coefficient(0.040)
        attackRate = coefficient(0.005)
        releaseRate = coefficient(0.350)
        limiterReleaseRate = coefficient(0.080)
        strengthRate = coefficient(0.020)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val output = replaceOutputBuffer(inputBuffer.remaining())
        val channels = inputAudioFormat.channelCount
        val target = targetStrength
        while (inputBuffer.hasRemaining()) {
            var framePower = 0.0
            var peak = 0.0
            val position = inputBuffer.position()
            repeat(channels) { channel ->
                val sample = inputBuffer.getShort(position + channel * 2) / 32768.0
                framePower += sample * sample
                peak = maxOf(peak, abs(sample))
            }
            power += detectorRate * (framePower / channels - power)
            strength += strengthRate * (target - strength)
            // Settle completely to allow a bit-exact bypass after toggling off.
            if (abs(target - strength) < 0.00001) strength = target
            if (controlFramesLeft-- <= 0) {
                controlFramesLeft = (inputAudioFormat.sampleRate / 200).coerceAtLeast(1) - 1
                val rms = sqrt(power)
                val noiseWeight = ((rms - NOISE_FLOOR) / (NOISE_FLOOR * 3)).coerceIn(0.0, 1.0)
                val exponent = 0.98 * strength * noiseWeight
                val maximumGain = 10.0.pow((24.0 * strength) / 20.0)
                desiredGain = (TARGET_RMS / rms.coerceAtLeast(0.000001)).pow(exponent)
                    .coerceIn(0.05, maximumGain)
            }
            gain += (if (desiredGain < gain) attackRate else releaseRate) * (desiredGain - gain)
            // Instant downward limiting uses one gain for every channel. Release is smoothed.
            val ceiling = 1.0 - 0.15 * strength
            val requiredLimiter = (ceiling / (peak * gain).coerceAtLeast(0.000001)).coerceAtMost(1.0)
            limiter = minOf(requiredLimiter, limiter + limiterReleaseRate * (1.0 - limiter))
            // Let the gain/release settle too: bypassing as soon as strength reaches zero
            // would jump in volume while recovering from a compressed loud passage.
            if (strength == 0.0 && abs(gain - 1.0) < 0.00001 && abs(limiter - 1.0) < 0.00001) {
                gain = 1.0
                limiter = 1.0
            }
            val outputGain = gain * limiter
            repeat(channels) {
                output.putShort((inputBuffer.short * outputGain).toInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
            }
        }
        output.flip()
    }

    companion object {
        private const val TARGET_RMS = 0.125892541 // -18 dBFS, before Quiet attenuation.
        private const val NOISE_FLOOR = 0.001778279 // -55 dBFS; full upward leveling above -43 dBFS.
    }
}
