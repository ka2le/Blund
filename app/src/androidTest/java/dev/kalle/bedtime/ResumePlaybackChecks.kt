package dev.kalle.bedtime

import android.app.Instrumentation
import android.content.Context
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/** Real decoding and session loss, with an injected clock instead of a 24-hour wait. */
@UnstableApi
internal fun runResumePlaybackChecks(instrumentation: Instrumentation, context: Context,
    source: File, results: MutableList<String>) {
    var engine: PlaybackEngine? = null
    var session: MediaSession? = null
    var connection: PlaybackConnection? = null
    val offset = AtomicLong(0)
    val output = AtomicInteger(0)
    var idleTransitions = 0
    var connectionErrors = 0
    var attempts = 0
    var rejectConnection = false
    val library = Library(context)
    val preset = SleepSettings(minutes = 10, fadeSeconds = 0)
    val show = Show("resume-test", "Resume test", listOf(
        Track(source.toURI().toString(), "first.wav", emptyList()),
        Track(source.toURI().toString() + "#second", "second.wav", emptyList())))
    fun main(action: () -> Unit) {
        var failure: Throwable? = null
        instrumentation.runOnMainSync { try { action() } catch (error: Throwable) { failure = error } }
        failure?.let { throw it }
    }
    fun await(label: String, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 8000
        while (SystemClock.elapsedRealtime() < end) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            SystemClock.sleep(20)
        }
        error("Timed out: $label; ${engine?.state?.value}")
    }
    try {
        main {
            library.saveSleep(show.id, preset)
            engine = PlaybackEngine(context, library) { SystemClock.elapsedRealtime() + offset.get() }
            engine!!.quietAudio.outputObserver = { output.incrementAndGet() }
            engine!!.player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_IDLE) idleTransitions++
                }
            })
            engine!!.playShow(show, index = 1)
        }
        await("initial audio") { engine!!.player.isPlaying && output.get() > 0 }
        var expectedIdle = 0
        main {
            engine!!.player.pause()
            engine!!.seek(20_000)
            expectedIdle = idleTransitions
            engine!!.togglePlay()
            check(idleTransitions == expectedIdle) { "Short pauses must keep their ready renderer" }
        }
        await("short resume") { engine!!.player.isPlaying }
        results += "Resume: short pauses keep the prepared audio renderer"

        var listened = 0L
        var pausedPosition = 0L
        main {
            engine!!.player.pause()
            listened = engine!!.state.value.listenedMs
            pausedPosition = engine!!.player.currentPosition
            offset.addAndGet(24 * 60 * 60_000L)
            expectedIdle = idleTransitions
            output.set(0)
            engine!!.togglePlay()
            check(idleTransitions == expectedIdle + 1) { "Day-old renderer was not reopened" }
        }
        await("audio after a day paused") { engine!!.player.isPlaying && output.get() > 0 }
        main {
            check(engine!!.player.currentMediaItemIndex == 1 && engine!!.player.mediaItemCount == 2)
            check(abs(engine!!.player.currentPosition - pausedPosition) < 2500)
            check(engine!!.state.value.listenedMs in listened..(listened + 2500))
            check(engine!!.state.value.timerSettings == preset && engine!!.state.value.completedFiles == 0)
            check(library.progress(show.id).uri == show.tracks[1].uri)
        }
        results += "Resume: one Play after a simulated day reopens audio at the same episode/position and preserves the unfinished timer"

        offset.addAndGet(10 * 60_000L)
        await("sleep grace") { engine!!.state.value.sleepGrace }
        offset.addAndGet(5_100)
        await("sleep expiry") { engine!!.state.value.pausedForSleep && !engine!!.state.value.sleepGrace && !engine!!.player.playWhenReady }
        main {
            pausedPosition = engine!!.player.currentPosition
            offset.addAndGet(24 * 60 * 60_000L)
            output.set(0)
            engine!!.togglePlay()
        }
        await("sleep resume after a day") { engine!!.player.isPlaying && output.get() > 0 }
        main {
            check(engine!!.state.value.timerSettings == preset)
            check(engine!!.state.value.listenedMs < 2500 && engine!!.state.value.completedFiles == 0)
            check(engine!!.state.value.message == null && !engine!!.state.value.pausedForSleep)
            check(abs(engine!!.player.currentPosition - pausedPosition) < 2500)
        }
        results += "Resume: a day after sleep expiry, one Play produces audio with the reset preset and no extra time or messages"

        val retryFile = File(context.filesDir, "resume-retry.wav")
        val retryShow = Show("retry-test", "Retry test", listOf(Track(retryFile.toURI().toString(), "retry.wav", emptyList())))
        main { engine!!.playShow(retryShow) }
        await("missing-file error") { engine!!.player.playerError != null }
        main { check(engine!!.player.playWhenReady) }
        source.copyTo(retryFile, overwrite = true)
        main { output.set(0); engine!!.togglePlay() }
        await("one-tap error retry") { engine!!.player.isPlaying && output.get() > 0 }
        main { check(engine!!.state.value.message == null); engine!!.player.pause() }
        results += "Resume: one Play retries a failed file even when playWhenReady stayed true; fresh audio clears the old error"

        main {
            session = MediaSession.Builder(context, engine!!.player).build()
            connection = PlaybackConnection(context, token = {
                attempts++
                check(!rejectConnection) { "Simulated unavailable service" }
                session!!.token
            }, onConnectionError = { connectionErrors++ })
            connection!!.start()
        }
        await("initial session connection") { connection!!.isConnected }
        main {
            session!!.release()
            session = MediaSession.Builder(context, engine!!.player).build()
        }
        await("replacement session") { connection!!.isConnected && attempts >= 2 }
        main { check(connectionErrors == 0) }
        results += "Connection: releasing the real MediaSession reconnects the visible UI to its replacement silently"

        main { connection!!.stop(); rejectConnection = true; connection!!.start() }
        await("failed attempt") { connectionErrors == 1 }
        main { rejectConnection = false }
        await("retry after connection failure") { connection!!.isConnected }
        main { check(connectionErrors == 1); connection!!.stop() }
        var stoppedAttempts = 0
        main { stoppedAttempts = attempts }
        SystemClock.sleep(1000)
        main {
            check(attempts == stoppedAttempts && !connection!!.isConnected)
            connection!!.start()
        }
        await("return to foreground") { connection!!.isConnected }
        results += "Connection: a failed bind recovers; stopped UI never reconnects in the background and reconnects on return"

        main { connection!!.stop(); rejectConnection = true; connection!!.start(); connection!!.stop() }
        main { stoppedAttempts = attempts }
        SystemClock.sleep(1000)
        main { check(attempts == stoppedAttempts && !connection!!.isConnected) }
        results += "Connection: stopping during a pending retry cancels it without a late rebind"
    } finally {
        main { connection?.stop(); session?.release(); engine?.release() }
    }
}
