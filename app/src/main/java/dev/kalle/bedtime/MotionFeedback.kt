package dev.kalle.bedtime

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.media3.common.util.UnstableApi

@UnstableApi
internal class MotionFeedback(context: Context, private val engine: PlaybackEngine) {
    private val audio = context.getSystemService(AudioManager::class.java)
    @Suppress("DEPRECATION")
    private val vibrator = if (Build.VERSION.SDK_INT >= 31)
        context.getSystemService(VibratorManager::class.java).defaultVibrator
    else context.getSystemService(Vibrator::class.java)

    fun act(action: MotionAction): Boolean = runCatching {
        if (!engine.motionEligible) return false
        when (action) {
            MotionAction.EXTEND_PLAY -> if (!engine.extendOrPlay()) return false
            MotionAction.PAUSE -> if (!engine.pauseFromMotion()) return false
            MotionAction.RESUME -> if (!engine.resumeFromMotion()) return false
            MotionAction.NEXT -> engine.next()
            MotionAction.PREVIOUS -> engine.previous()
            MotionAction.VOLUME_UP, MotionAction.VOLUME_DOWN -> {
                if (audio.isVolumeFixed) return false
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                    if (action == MotionAction.VOLUME_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, 0)
            }
        }
        true
    }.getOrDefault(false)

    fun confirm(confirmation: MotionConfirmation) {
        when (confirmation) {
            MotionConfirmation.NONE -> Unit
            MotionConfirmation.MUTE -> engine.confirmationMute()
            else -> runCatching {
                val effect = when (confirmation) {
                    MotionConfirmation.DOUBLE -> VibrationEffect.createWaveform(longArrayOf(20, 65, 20), intArrayOf(70, 0, 70), -1)
                    MotionConfirmation.LONG -> VibrationEffect.createOneShot(100, 75)
                    else -> VibrationEffect.createOneShot(20, 60)
                }
                vibrator.vibrate(effect)
            }
        }
    }
}
