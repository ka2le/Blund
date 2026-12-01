package dev.kalle.bedtime

import androidx.media3.common.util.UnstableApi

/** One commit path shared by the settings form and playback checks. */
@UnstableApi
internal suspend fun applySavedSettings(library: Library, engine: PlaybackEngine?, showId: String?,
    settings: SleepSettings?, audio: AudioSettings, copySource: String?) {
    val before = showId?.let(library::sleep) ?: library.defaults()
    if (showId == null) {
        library.saveDefaults(requireNotNull(settings))
        library.saveDefaultAudio(audio)
        if (shouldRestartSavedTimer(before, library.defaults())) {
            engine?.state?.value?.showId?.takeUnless(library::hasCustomSleep)?.let { engine.armTimer() }
        }
    } else {
        if (copySource != null) library.backgrounds.copyFrom(copySource, showId)
        if (settings == null) library.restoreSleep(showId) else library.saveSleep(showId, settings)
        library.saveAudio(showId, audio)
        if (engine?.state?.value?.showId == showId && shouldRestartSavedTimer(before, library.sleep(showId))) engine.armTimer()
    }
    engine?.refreshAudioSettings()
}
