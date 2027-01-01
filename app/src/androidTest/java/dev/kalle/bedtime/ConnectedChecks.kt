package dev.kalle.bedtime

import android.app.Instrumentation
import android.content.Intent
import android.os.SystemClock
import androidx.media3.common.util.UnstableApi

/** Opt in on a test device with a selected episode/book. Runs through the real app services. */
@UnstableApi
internal fun runConnectedChecks(runner: Instrumentation, source: ListeningApp, results: MutableList<String>) {
    val context = runner.targetContext
    val app = context.applicationContext as BedtimeApp
    val activity = runner.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    fun main(block: () -> Unit) {
        var result: Result<Unit>? = null
        runner.runOnMainSync { result = runCatching(block) }
        checkNotNull(result).getOrThrow()
    }
    fun await(label: String, condition: (PlaybackState) -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 50_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (app.playback.value?.state?.value?.let(condition) == true) { results += label; return }
            SystemClock.sleep(50)
        }
        error("Timed out waiting for $label. ${app.playback.value?.state?.value}")
    }
    try {
        await("Blund bound") { true }
        val engine = checkNotNull(app.playback.value)
        main { engine.playShow(source.show) }
        await("Connected to ${source.label}") { it.playing && !it.sourceTitle.isNullOrBlank() && it.listenedMs > 150 }
        main { check(engine.pauseFromMotion()) }
        await("Motion pause") { !it.playing && it.pausedForMotion }
        val elapsed = engine.state.value.listenedMs
        SystemClock.sleep(600)
        main {
            check(engine.state.value.listenedMs == elapsed)
            check(engine.resumeFromMotion())
        }
        await("Motion resume") { it.playing && it.listenedMs > elapsed }
        main {
            engine.setTimerTime(2500, timeOnly = true)
            val before = engine.state.value.timerSettings!!.minutes
            check(engine.extendOrPlay())
            check(engine.state.value.timerSettings!!.minutes == before + app.library.sleep(source.id).minuteStep)
            engine.setTimerTime(1500, timeOnly = true)
        }
        await("Sleep fade and pause") { it.pausedForSleep && it.sleepGrace && !it.playing }
        SystemClock.sleep(500)
        main { check(engine.extendOrPlay()) }
        await("Grace extension resumes ${source.label}") { it.playing && !it.sleepGrace && !it.pausedForSleep }
        main { engine.togglePlay() }
        await("Manual pause") { !it.playRequested && !it.motionEligible }
        main {
            check(!engine.extendOrPlay())
            engine.clearShow(source.id)
            check(engine.connected == null && engine.player.mediaItemCount == 0)
        }
        results += "Disconnected and returned to local playback"
    } finally {
        main { app.playback.value?.player?.pause(); activity.finish() }
    }
}
