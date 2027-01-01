package dev.kalle.bedtime

import android.app.Instrumentation
import android.content.Context
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicLong

@UnstableApi
internal fun runWorkflowPlaybackChecks(instrumentation: Instrumentation, context: Context,
    source: File, results: MutableList<String>) {
    val tracks = listOf("intro", "episode", "next").map {
        Track(source.toURI().toString() + "#$it", "$it.mp3", emptyList())
    }
    val original = Show("workflow-check", "Workflow", tracks, manualOrder = true)
    var scan = original
    var failScan = false
    val jsonTracks = JSONArray()
    tracks.forEach { jsonTracks.put(JSONObject().put("uri", it.uri).put("filename", it.filename).put("folders", JSONArray())) }
    File(context.filesDir, "library.json").writeText(JSONArray().put(JSONObject()
        .put("id", original.id).put("name", original.name).put("manualOrder", true).put("tracks", jsonTracks)).toString())
    val library = Library(context) { _, name -> if (failScan) throw SecurityException("fixture grant unavailable") else scan.copy(name = name) }
    val offset = AtomicLong(0)
    var engine: PlaybackEngine? = null
    var idleTransitions = 0
    fun main(action: () -> Unit) {
        var failure: Throwable? = null
        instrumentation.runOnMainSync { try { action() } catch (error: Throwable) { failure = error } }
        failure?.let { throw it }
    }
    fun await(label: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 12_000
        while (SystemClock.elapsedRealtime() < deadline) {
            var done = false
            main { done = condition() }
            if (done) return
            SystemClock.sleep(20)
        }
        error("Timed out: $label")
    }
    try {
        main {
            library.lastShowId = null
            library.saveSleep(original.id, SleepSettings(minutes = 10, fadeSeconds = 0))
            engine = PlaybackEngine(context, library) { SystemClock.elapsedRealtime() + offset.get() }
            engine!!.player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) { if (playbackState == Player.STATE_IDLE) idleTransitions++ }
            })
            engine!!.playShow(original, 1)
        }
        await("playing fixture") { engine!!.player.isPlaying }
        main {
            offset.addAndGet(20_000)
            engine!!.player.pause()
            val before = engine!!.state.value
            runBlocking { applySavedSettings(library, engine, original.id, library.sleep(original.id), AudioSettings(true, 3, 50), null) }
            val after = engine!!.state.value
            check(after.listenedMs == before.listenedMs && after.completedFiles == before.completedFiles)
            check(after.timerSettings == before.timerSettings && !after.playRequested)
            check(library.audio(original.id) == AudioSettings(true, 3, 50))
        }
        results += "Workflow: audio-only settings Save retains elapsed timer counters, pause state and saved audio"
        main {
            engine!!.seek(40_000)
            check(engine!!.state.value.canReturnToJump)
            val timer = engine!!.state.value.listenedMs
            engine!!.returnToPreviousPosition()
            check(engine!!.player.currentPosition < 3_000 && !engine!!.state.value.canReturnToJump)
            check(!engine!!.player.playWhenReady && engine!!.state.value.listenedMs == timer)
            engine!!.seek(40_000)
            offset.addAndGet(6_001)
        }
        await("jump return expires") { !engine!!.state.value.canReturnToJump }
        main {
            engine!!.next()
            check(engine!!.state.value.canReturnToJump)
            engine!!.returnToPreviousPosition()
            check(engine!!.player.currentMediaItem?.mediaId == tracks[1].uri && engine!!.player.currentPosition == 40_000L)
            engine!!.player.play()
        }
        results += "Workflow: large seek/file jump can return once without playing or changing timer; offer expires after six seconds"
        await("playing before deleted intro") { engine!!.player.isPlaying }
        val idleBefore = idleTransitions
        scan = original.copy(tracks = tracks.drop(1))
        val refreshed = runBlocking { library.refresh(original) }!!
        main {
            val position = engine!!.player.currentPosition
            val timer = engine!!.state.value
            engine!!.refreshShow(refreshed)
            check(engine!!.player.currentMediaItem?.mediaId == tracks[1].uri)
            check(engine!!.player.currentPosition >= position && engine!!.player.playWhenReady)
            check(engine!!.state.value.listenedMs >= timer.listenedMs && engine!!.state.value.timerSettings == timer.timerSettings)
            check(engine!!.state.value.problem == null && idleTransitions == idleBefore)
            check(engine!!.player.mediaItemCount == 2 && library.shows.value.single().manualOrder)
        }
        results += "Workflow: deleting nonplaying intro reconciles in place with no idle renderer, message, position loss or timer reset"
        failScan = true
        check(runCatching { runBlocking { library.refresh(refreshed) } }.isFailure)
        check(library.shows.value.single() == refreshed)
        check(Library(context).shows.value.single() == refreshed)
        results += "Workflow: failed folder scan leaves persisted library and file order unchanged"
        failScan = false
        var renameState: PlaybackState? = null
        main { renameState = engine!!.state.value }
        runBlocking { library.rename(original.id, "Renamed workflow") }
        val afterRename = runBlocking { library.refresh(original) }!!
        check(afterRename.name == "Renamed workflow")
        main {
            engine!!.refreshShow(afterRename)
            check(engine!!.state.value.timerSettings == renameState!!.timerSettings)
            check(engine!!.state.value.listenedMs >= renameState!!.listenedMs)
            check(engine!!.state.value.playRequested == renameState!!.playRequested)
            check(engine!!.state.value.trackUri == renameState!!.trackUri)
        }
        results += "Workflow: a background scan started from an older snapshot preserves a newer series name"
        scan = refreshed.copy(tracks = listOf(tracks[2]))
        val currentRemoved = runBlocking { library.refresh(refreshed) }!!
        main {
            val timer = engine!!.state.value
            engine!!.refreshShow(currentRemoved)
            check(!engine!!.player.playWhenReady && engine!!.player.currentMediaItem?.mediaId == tracks[2].uri)
            check(engine!!.state.value.problem?.text?.contains("episode.mp3") == true)
            check(engine!!.state.value.timerSettings == timer.timerSettings && engine!!.state.value.listenedMs >= timer.listenedMs)
            check(!engine!!.state.value.canReturnToJump)
        }
        results += "Workflow: current-file removal pauses with named repair and preserves timer"
        main {
            engine!!.refreshShow(currentRemoved.copy(name = "Local edit"), folderScanned = false)
            check(engine!!.state.value.problem?.repair == PlaybackRepair.REFRESH)
        }
        scan = refreshed
        val restored = runBlocking { library.refresh(currentRemoved) }!!
        main {
            engine!!.refreshShow(restored)
            check(engine!!.state.value.problem == null && !engine!!.player.playWhenReady)
            check(engine!!.player.currentMediaItem?.mediaId == tracks[2].uri)
        }
        results += "Workflow: a repaired scan clears the removal warning and stays paused on the replacement"
        scan = currentRemoved.copy(tracks = emptyList())
        val empty = runBlocking { library.refresh(currentRemoved) }!!
        main {
            engine!!.refreshShow(empty)
            check(engine!!.player.mediaItemCount == 0 && !engine!!.player.playWhenReady)
            check(engine!!.state.value.showId == original.id && engine!!.state.value.problem?.text?.contains("next.mp3") == true)
            engine!!.refreshShow(empty)
            check(engine!!.state.value.problem?.repair == PlaybackRepair.REFRESH)
            engine!!.refreshShow(restored)
            check(engine!!.state.value.problem == null && !engine!!.player.playWhenReady)
            engine!!.playShow(original.copy(id = "other-workflow"), autoPlay = false)
            check(!engine!!.state.value.canReturnToJump)
        }
        results += "Workflow: an empty valid folder retains its series/error, and return cannot target a removed/cross-series file"
        val missing = File(context.filesDir, "workflow-repair.wav")
        val broken = Show("workflow-repair", "Repair", listOf(Track(missing.toURI().toString(), "repair.wav", emptyList())))
        main {
            engine!!.playShow(broken)
        }
        await("playback failure") { engine!!.player.playerError != null }
        missing.writeBytes(source.readBytes())
        main {
            engine!!.refreshShow(broken)
            check(engine!!.state.value.problem?.text?.contains("repair.wav") == true)
            engine!!.retryPlayback()
        }
        await("repaired file ready") { engine!!.player.playbackState == Player.STATE_READY }
        main { check(!engine!!.player.playWhenReady) }
        results += "Workflow: error names the affected file and Retry prepares repaired audio without autoplay"
        val savedTimer = SleepSettings(SleepMode.FIRST, minutes = 12, files = 1, fadeSeconds = 0)
        main {
            library.saveSleep(original.id, savedTimer)
            engine!!.playShow(original, 0, autoPlay = false)
            engine!!.setTimerTime(600_000, timeOnly = true)
            val before = engine!!.state.value
            engine!!.playShow(original, 1)
            check(engine!!.player.playWhenReady && engine!!.state.value.index == 1)
            check(engine!!.state.value.timerRevision == before.timerRevision)
            engine!!.returnToPreviousPosition()
            check(engine!!.state.value.index == 0 && engine!!.state.value.timerSettings == before.timerSettings)
            engine!!.playShow(original, 1)
            engine!!.seek(59_400)
        }
        await("time-only override crosses the one-episode boundary") {
            engine!!.state.value.index == 2 && engine!!.player.isPlaying
        }
        main {
            check(engine!!.state.value.completedFiles == 1)
            engine!!.player.pause()
            engine!!.setTimerTime(7_000)
            val before = engine!!.state.value
            engine!!.playShow(original, 0)
            val after = engine!!.state.value
            check(after.completedFiles == 1 && after.listenedMs >= before.listenedMs)
            check(after.timerRevision == before.timerRevision && after.timeAdjustmentMs == before.timeAdjustmentMs)
        }
        await("playing with seven seconds remaining") { engine!!.player.isPlaying }
        offset.addAndGet(8_000)
        await("row selection retains short deadline") { engine!!.state.value.pausedForSleep }
        main {
            engine!!.playShow(original, 1)
            check(engine!!.state.value.timerSettings == savedTimer)
            engine!!.cancelTimer()
            engine!!.playShow(original, 2)
            check(!engine!!.state.value.timerActive)
            engine!!.returnToPreviousPosition()
            check(engine!!.state.value.index == 1 && !engine!!.state.value.timerActive)
            engine!!.playShow(original, startOver = true, autoPlay = false)
            check(engine!!.state.value.index == 0 && engine!!.state.value.timerSettings == savedTimer)
            engine!!.cancelTimer()
            val other = original.copy(id = "other-workflow")
            engine!!.playShow(other, 1, autoPlay = false)
            check(engine!!.state.value.timerSettings == library.sleep(other.id).takeIf { it.enabled })
            engine!!.playShow(original, 1)
            check(engine!!.state.value.timerSettings == savedTimer)
        }
        results += "Workflow: rows and Undo retain session limits, counters and Off; restart and series changes load saved timers"
        await("playing before library removal") { engine!!.player.isPlaying }
        main { engine!!.clearShow(original.id) }
        val removal = runBlocking { library.remove(original.id) }
        runBlocking { library.undoRemoval(removal) }
        main { check(!engine!!.player.playWhenReady && engine!!.player.mediaItemCount == 0) }
        results += "Workflow: Undo after removing the playing series restores membership without loading or starting audio"
    } finally { main { engine?.release() } }
}
