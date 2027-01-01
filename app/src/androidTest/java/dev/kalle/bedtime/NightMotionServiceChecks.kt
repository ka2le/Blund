package dev.kalle.bedtime

import android.app.Instrumentation
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.ParcelFileDescriptor
import android.os.Build
import android.os.SystemClock
import androidx.media3.common.util.UnstableApi
import java.io.File
import java.time.LocalTime

/** Opt-in test of the actual Android services on an emulator; restores the shared preferences. */
@UnstableApi
internal fun runNightMotionServiceChecks(instrumentation: Instrumentation, source: File, results: MutableList<String>) {
    check(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish") { "Night service checks require an emulator" }
    val context = instrumentation.targetContext
    val app = context.applicationContext as BedtimeApp
    val original = app.motionSettings.state.value
    val lastShow = app.library.lastShowId
    val show = Show("night-service-check", "Night service check", listOf(
        Track(source.toURI().toString(), "first.wav", emptyList()),
        Track(source.toURI().toString() + "#second", "second.wav", emptyList())))
    val preset = SleepSettings(mode = SleepMode.FILES, files = 1, fadeSeconds = 0)
    fun main(action: () -> Unit) {
        var failure: Throwable? = null
        instrumentation.runOnMainSync { try { action() } catch (error: Throwable) { failure = error } }
        failure?.let { throw it }
    }
    fun await(label: String, condition: () -> Boolean) {
        // Cold Compose/class verification on the emulator can exceed the old eight-second limit.
        val end = SystemClock.elapsedRealtime() + 30_000
        while (SystemClock.elapsedRealtime() < end) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            SystemClock.sleep(50)
        }
        error("Timed out: $label; uiVisible=${app.uiVisible} playback=${app.playback.value?.state?.value}")
    }
    try {
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        await("playback service") { app.playback.value != null && app.uiVisible }
        main {
            app.library.saveSleep(show.id, preset)
            app.motionSettings.update(original.copy(enabled = true, hours = MotionHours(0, 0),
                rules = listOf(MotionRule(MotionKind.SHAKE_SIDEWAYS, confirmation = MotionConfirmation.NONE))))
            app.playback.value!!.playShow(show)
        }
        await("night service and sensors") { app.nightMotionActive && app.motionLab.value?.state?.value?.sensing == true }
        @Suppress("DEPRECATION")
        val service = context.getSystemService(ActivityManager::class.java).getRunningServices(100)
            .first { it.service.className == NightMotionService::class.java.name }
        check(service.foreground) { "Night service must actually be foreground" }
        results += "Night motion: Android starts the special-use foreground service with the real session and sensors"
        await("playing") { app.playback.value!!.player.isPlaying && app.playback.value!!.player.duration > 0 }
        main { app.playback.value!!.player.pause() }
        await("manual pause stops night monitoring") {
            !app.nightMotionActive && !app.motionLab.value!!.state.value.sensing && !app.motionLab.value!!.holdingWakeLock
        }
        main {
            check(!NightMotionService.wanted(app))
            check(!app.playback.value!!.extendOrPlay())
            app.playback.value!!.player.play()
        }
        await("explicit Play restores night monitoring") { app.nightMotionActive && app.motionLab.value!!.state.value.sensing }
        results += "Night motion: manual Pause stops foreground monitoring, sensors and wake lock during night hours; explicit Play restores it"
        main { check(app.playback.value!!.pauseFromMotion()) }
        context.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        await("background monitoring after motion pause") { !app.uiVisible && app.nightMotionActive &&
            app.motionLab.value!!.state.value.sensing && app.motionLab.value!!.holdingWakeLock }
        main {
            check(app.playback.value!!.state.value.pausedForMotion && NightMotionService.wanted(app))
            check(app.playback.value!!.resumeFromMotion())
        }
        await("motion resume with activity closed") { app.playback.value!!.player.isPlaying }
        results += "Night motion: a motion pause retains the real foreground service, sensors and wake lock with the activity closed, and motion Resume restores playback"
        main { app.playback.value!!.seek(app.playback.value!!.player.duration - 100) }
        await("natural file expiry") { app.playback.value!!.let {
            !it.player.playWhenReady && it.state.value.timerSettings == preset && it.player.currentMediaItemIndex == 1
        } }
        context.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        await("background monitoring after expiry") { !app.uiVisible && app.nightMotionActive &&
            app.motionLab.value!!.state.value.sensing && app.motionLab.value!!.holdingWakeLock }
        main {
            check(app.playback.value!!.state.value.pausedForSleep)
            app.playback.value!!.extendTimer(minutes = false)
            app.playback.value!!.armTimer()
            check(app.playback.value!!.state.value.pausedForSleep && NightMotionService.wanted(app))
            check(app.playback.value!!.extendOrPlay())
            check(app.playback.value!!.state.value.timerSettings == preset)
            check(app.playback.value!!.player.playWhenReady)
        }
        results += "Night motion: after real timer expiry and closing the activity, monitoring holds its wake lock and Play preserves the reset preset"
        main {
            val now = LocalTime.now().let { it.hour * 60 + it.minute }
            app.motionSettings.update(app.motionSettings.state.value.copy(hours = MotionHours((now + 5) % 1440, (now + 10) % 1440)))
        }
        await("night ends") { !app.nightMotionActive && !app.motionLab.value!!.state.value.sensing && !app.motionLab.value!!.holdingWakeLock }
        check(MotionSettingsStore(context).state.value.hours == app.motionSettings.state.value.hours)
        results += "Night motion: changing the shared hours ends the foreground service and releases sensors/wake lock, even during playback"
        main { app.motionSettings.update(app.motionSettings.state.value.copy(hours = MotionHours(0, 0))) }
        await("night begins during playback") { app.nightMotionActive && app.motionLab.value!!.state.value.sensing }
        main { app.motionSettings.update(app.motionSettings.state.value.copy(enabled = false)) }
        await("master off") { !app.nightMotionActive && !app.motionLab.value!!.state.value.sensing }
        results += "Night motion: re-entering the hours starts monitoring; the shared master switch stops it"

        val engine = app.playback.value!!
        val audio = context.getSystemService(AudioManager::class.java)
        val originalVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        fun press(key: String) {
            ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.uiAutomation.executeShellCommand("input keyevent $key")
            ).use { it.readBytes() }
        }
        main {
            app.library.saveSleep(show.id, SleepSettings(minutes = 3, minuteStep = 7))
            engine.armTimer()
            engine.seek(15_000)
            engine.setTimerTime(12_000)
        }
        await("background fade") { !app.uiVisible && engine.player.isPlaying && engine.state.value.volumeKeysExtend }
        press("KEYCODE_VOLUME_UP")
        await("background volume up extends") { !engine.state.value.volumeKeysExtend && engine.player.volume == 1f }
        main {
            check(engine.state.value.timerSettings!!.minutes in 7..8)
            check(audio.getStreamVolume(AudioManager.STREAM_MUSIC) == originalVolume)
            engine.setTimerTime(1_000)
        }
        await("background silent hold") { engine.state.value.sleepGrace }
        press("KEYCODE_VOLUME_DOWN")
        await("background volume down resumes") { engine.player.isPlaying && !engine.state.value.volumeKeysExtend }
        SystemClock.sleep(5_100)
        main {
            check(engine.player.currentPosition >= 15_000 && engine.player.volume == 1f)
            check(engine.state.value.timerSettings!!.minutes in 7..8)
            check(audio.getStreamVolume(AudioManager.STREAM_MUSIC) == originalVolume)
        }
        results += "Background volume keys extend during fade and silent hold without changing system volume or rewinding"

        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        await("foreground player") { app.uiVisible }
        main { engine.setTimerTime(10_000) }
        press("KEYCODE_VOLUME_DOWN")
        await("foreground volume down extends") { !engine.state.value.volumeKeysExtend && engine.player.volume == 1f }
        main {
            check(engine.state.value.timerSettings!!.minutes in 7..8)
            check(audio.getStreamVolume(AudioManager.STREAM_MUSIC) == originalVolume)
        }
        results += "Foreground volume key leaves media volume unchanged and extends once"

        val oldEngine = app.playback.value!!
        main { oldEngine.player.pause(); oldEngine.seek(12_000) }
        context.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        await("activity stopped") { !app.uiVisible }
        context.stopService(Intent(context, PlaybackService::class.java))
        await("idle playback service destroyed") { app.playback.value == null }
        // Reuse the existing activity from Recents, as after leaving it idle all day.
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        await("return recreates playback service") { app.uiVisible && app.playback.value?.let { it !== oldEngine } == true }
        main {
            val restored = app.playback.value!!
            // This synthetic show isn't in library.json, so select its saved identity explicitly.
            restored.playShow(show, autoPlay = false)
            check(restored.player.currentPosition == 12_000L)
            check(!restored.player.playWhenReady) { "Returning to the app must not autoplay" }
            restored.togglePlay()
        }
        await("Play after service recreation") { app.playback.value!!.player.isPlaying }
        results += "Lifecycle: background service destruction followed by return to the retained activity reconnects and resumes the saved position with one Play"
    } finally {
        main {
            app.motionSettings.update(original.copy(enabled = false))
            app.playback.value?.clearShow(show.id)
            app.library.restoreSleep(show.id)
            app.library.lastShowId = lastShow
            app.motionSettings.update(original)
            context.getSharedPreferences("bedtime", Context.MODE_PRIVATE).edit()
                .remove("${show.id}:track").remove("${show.id}:position").apply()
        }
    }
}
