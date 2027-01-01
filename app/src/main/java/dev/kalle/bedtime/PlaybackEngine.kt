package dev.kalle.bedtime

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException

enum class PlaybackNotice { END_OF_BOOK, TIMER_OFF }

data class PlaybackState(
    val showId: String? = null,
    val index: Int = 0,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val playing: Boolean = false,
    val timerActive: Boolean = false,
    val listenedMs: Long = 0,
    val completedFiles: Int = 0,
    val quiet: Boolean = true,
    val notice: PlaybackNotice? = null,
    val trackUri: String? = null,
    val timerSettings: SleepSettings? = null,
    val levelingStrength: Int = 0,
    val previousRestarts: Boolean = true,
    val timeAdjustmentMs: Long = 0,
    val playRequested: Boolean = false,
    val pausedForSleep: Boolean = false,
    val sleepRemainingMs: Long? = null,
    val pausedForMotion: Boolean = false,
    val canReturnToJump: Boolean = false,
    val problem: PlaybackProblem? = null,
    val volumeKeysExtend: Boolean = false,
    val sleepGrace: Boolean = false,
    val timerRevision: Long = 0,
    val sourceTitle: String? = null,
    val sourceProblem: String? = null,
    val bookLimit: Int? = null,
) {
    val message: String? get() = when (notice) {
        PlaybackNotice.END_OF_BOOK -> uiText("End of book/show", "Slut på boken eller serien")
        PlaybackNotice.TIMER_OFF -> uiText("Sleep timer off for this session", "Insomningstimern är avstängd för den här lyssningen")
        null -> null
    }
    val motionEligible: Boolean get() = trackUri != null && (playRequested || pausedForSleep || pausedForMotion)
}

@UnstableApi
class PlaybackEngine(private val context: Context, private val library: Library,
    private val elapsedRealtime: () -> Long = SystemClock::elapsedRealtime) {
    internal val quietAudio = QuietAudioProcessor(QuietVolume.gain(library.quietEnabled, library.quietOutputPercent))
    internal val levelingAudio = LoudnessAudioProcessor(library.levelingStrength)
    private val exoPlayer = ExoPlayer.Builder(context, QuietRenderersFactory(context, quietAudio, levelingAudio)).build().apply {
        // Offloaded playback skips PCM processing, including QuietAudioProcessor.
        trackSelectionParameters = trackSelectionParameters.buildUpon()
            .setAudioOffloadPreferences(AudioOffloadPreferences.Builder()
                .setAudioOffloadMode(AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED).build())
            .build()
        setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true)
        setHandleAudioBecomingNoisy(true)
        setWakeMode(C.WAKE_MODE_LOCAL)
    }
    // All app, notification and headset pauses use this same path, even if already paused.
    // Sleep and motion pauses use the underlying player to preserve their distinct resume rules.
    internal var connected: ConnectedPlayer? = null
        private set
    val player: Player get() = connected ?: localPlayer
    private val localPlayer: Player = object : ForwardingPlayer(exoPlayer) {
        override fun pause() {
            cancelPendingSleep()
            motionPaused = false
            sleepTimerFinished = false
            super.pause()
            publish()
        }
        override fun setPlayWhenReady(playWhenReady: Boolean) {
            cancelPendingSleep()
            motionPaused = false
            if (playWhenReady) prepareForPlay() else sleepTimerFinished = false
            super.setPlayWhenReady(playWhenReady)
            publish()
        }
        override fun play() {
            motionPaused = false
            prepareForPlay()
            super.play()
        }
        override fun stop() {
            cancelPendingSleep()
            motionPaused = false
            sleepTimerFinished = false
            super.setPlayWhenReady(false)
            super.stop()
            publish()
        }
    }
    private val _state = MutableStateFlow(PlaybackState(quiet = library.quietEnabled,
        levelingStrength = library.levelingStrength))
    val state = _state.asStateFlow()
    private val handler = Handler(Looper.getMainLooper())
    private var show: Show? = null
    // Replacing a clock (including restoring an identical preset) or adjusting its
    // limits invalidates a picker selection. Elapsed listening never does.
    private var timerRevision = 0L
    private var clock: SleepClock? = null
        set(value) {
            if (value !== field) timerRevision++
            field = value
        }
    private var previousTick = elapsedRealtime()
    private var previouslyPlaying = false
    private var pausedAtMs = elapsedRealtime()
    private var lastSave = 0L
    private var handlingBoundary = false
    private var reconcilingQueue = false
    private var notice: PlaybackNotice? = null
    private var problem: PlaybackProblem? = null
    private val jumpReturn = JumpReturn()
    private var refreshJob: Job? = null
    private var lastFolderCheck = 0L
    private val folderObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) { refreshCurrentFolder(delayMs = 400) }
    }
    private var timerNeedsRearm = false
    private var sleepTimerFinished = false
    private data class PendingSleep(val untilMs: Long, val rewindToMs: Long?)
    private companion object { const val SLEEP_GRACE_MS = 5_000L }
    private var pendingSleep: PendingSleep? = null
    private val sleepWakeLock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Blund:SleepGrace").apply { setReferenceCounted(false) }
    private var motionPaused = false
    private var confirmationMuteUntil = 0L
    private val durationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val trackDurations = TrackDurations()
    private var durationJob: Job? = null
    private var durationRequest: SleepDuration? = null
    val motionEligible: Boolean get() = show != null && player.mediaItemCount > 0 &&
        player.playerError == null && (player.playWhenReady || sleepTimerFinished || motionPaused)

    private val ticker = object : Runnable {
        override fun run() {
            accountTime()
            finishDueSleep()
            if (player.isPlaying && clock?.shouldStop() == true) stopForSleep()
            val audio = library.audio(show?.id)
            applyVolume(audio)
            if (elapsedRealtime() - lastSave >= 3000) saveProgress()
            publish(audio)
            if (player.playWhenReady && elapsedRealtime() - lastFolderCheck >= 30_000L) refreshCurrentFolder()
            handler.postDelayed(this, 100)
        }
    }

    init {
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (reconcilingQueue) return
                if (playWhenReady) motionPaused = false
                if (playWhenReady && timerNeedsRearm) armTimer()
                if (playWhenReady && sleepTimerFinished) {
                    sleepTimerFinished = false
                    publish()
                }
                if (!playWhenReady && reason in listOf(Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS,
                        Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY)) {
                    cancelPendingSleep()
                    sleepTimerFinished = false
                    motionPaused = false
                }
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) finishFile()
                if (!playWhenReady) saveProgress()
                publish()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (reconcilingQueue) return
                accountTime()
                previouslyPlaying = isPlaying
                if (!isPlaying) pausedAtMs = elapsedRealtime()
                else { notice = null; problem = null }
                publish()
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (reconcilingQueue) return
                if (playbackState == Player.STATE_ENDED && !handlingBoundary &&
                    !sleepTimerFinished) {
                    // The final item can end without the pause-at-item-end callback. Count it
                    // through the same completion path; keep an already-reset timer intact.
                    finishFile()
                }
                publish()
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (reconcilingQueue) return
                cancelPendingSleep()
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                    // The renderer is already playing the next file. A seek or a playlist
                    // edit never consumes a file, and a guarded stop goes through finishFile.
                    accountTime()
                    clock?.let { active ->
                        active.completeFile()
                        // The timer can be edited just as the renderer crosses the boundary.
                        if (active.shouldStop()) pauseForSleep(allowGrace = active.settings.fadeSeconds > 0)
                    }
                }
                applyVolume()
                saveProgress()
                publish()
            }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reconcilingQueue || reason != Player.DISCONTINUITY_REASON_SEEK) return
                cancelPendingSleep()
                if (notice != PlaybackNotice.END_OF_BOOK) return
                // Media3 can clamp a seek to the exact duration to the final microsecond,
                // which rounds down to durationMs - 1 in PositionInfo.
                val end = player.duration.takeIf { it > 0 } ?: oldPosition.positionMs
                if (newPosition.mediaItemIndex != oldPosition.mediaItemIndex ||
                    newPosition.positionMs < minOf(oldPosition.positionMs, end - 1)) {
                    notice = null
                    publish()
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                cancelPendingSleep()
                motionPaused = false
                sleepTimerFinished = false
                val selected = show
                val file = selected?.tracks?.find { it.uri == player.currentMediaItem?.mediaId }?.filename ?: uiText("File", "Fil")
                android.util.Log.w("BlundPlayback", "Playback failed: $file", error)
                problem = selected?.let { PlaybackProblem(it.id, (if (AppLanguage.swedish) "Det går inte att spela upp $file" else "Cannot play $file"),
                    if (error.errorCode == PlaybackException.ERROR_CODE_IO_NO_PERMISSION) PlaybackRepair.SELECT_FOLDER
                    else PlaybackRepair.RETRY) }
                notice = null
                saveProgress()
                publish()
                refreshCurrentFolder()
            }
        })
        handler.post(ticker)
        val saved = library.lastShowId
        (ListeningApp.from(saved)?.show ?: library.shows.value.find { it.id == saved })
            ?.let { playShow(it, autoPlay = false) }
    }

    fun playShow(selected: Show, index: Int? = null, startOver: Boolean = false, autoPlay: Boolean = true) {
        val app = ListeningApp.from(selected.id)
        if (app == null && selected.tracks.isEmpty()) return
        if (app != null && connected?.source == app) {
            if (autoPlay && !player.isPlaying) player.play()
            else connected?.connect()
            return
        }
        if (show?.id == selected.id && index != null && !startOver) {
            // A chapter row is a seek within this session, including when its timer is off.
            if (show != selected) refreshShow(selected, folderScanned = false)
            val target = index.coerceIn(selected.tracks.indices)
            rememberJump(target, 0)
            player.seekTo(target, 0)
            if (autoPlay) player.play() else player.pause()
            saveProgress()
            applyVolume()
            publish()
            return
        }
        if (show == selected && index == null && !startOver && player.mediaItemCount > 0) {
            if (timerNeedsRearm) armTimer()
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0, 0)
            if (autoPlay) player.play()
            return
        }
        saveProgress()
        jumpReturn.clear()
        refreshJob?.cancel()
        context.contentResolver.unregisterContentObserver(folderObserver)
        val saved = library.progress(selected.id)
        val savedIndex = selected.tracks.indexOfFirst { it.uri == saved.uri }
        val startIndex = if (startOver) 0 else index ?: savedIndex.coerceAtLeast(0)
        val position = if (startOver || index != null || savedIndex < 0) 0 else saved.positionMs
        // Clear the old queue before installing the new identity (listeners may fire synchronously).
        detachApp(pause = true)
        show = null
        player.stop()
        player.clearMediaItems()
        show = selected
        library.lastShowId = selected.id
        clock = SleepClock(library.sleep(selected.id)).takeIf { it.settings.enabled }
        timerNeedsRearm = false
        sleepTimerFinished = false
        notice = null
        problem = null
        if (app != null) {
            val remote = ConnectedPlayer(context, app, manual = {
                cancelPendingSleep()
                motionPaused = false
                sleepTimerFinished = false
            }, changed = ::sourceChanged)
            connected = remote
            previousTick = elapsedRealtime()
            previouslyPlaying = false
            if (autoPlay) remote.play() else remote.connect()
            publish()
            return
        }
        val items = selected.tracks.map { track ->
            MediaItem.Builder().setMediaId(track.uri).setUri(track.uri)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title)
                    .setArtist(selected.name).setAlbumTitle(track.folderLabel.ifBlank { selected.name }).build()).build()
        }
        player.setMediaItems(items, startIndex.coerceIn(selected.tracks.indices), position)
        applyVolume()
        player.prepare()
        player.playWhenReady = autoPlay
        if (Uri.parse(selected.id).scheme == "content") {
            runCatching { context.contentResolver.registerContentObserver(Uri.parse(selected.id), true, folderObserver) }
            refreshCurrentFolder()
        }
        publish()
    }

    private fun sourceChanged() {
        val remote = connected ?: return
        accountTime()
        if (remote.playWhenReady) {
            if (pendingSleep != null) cancelPendingSleep()
            motionPaused = false
            sleepTimerFinished = false
        }
        if (remote.problem != null) {
            motionPaused = false
            sleepTimerFinished = false
        }
        applyVolume()
        publish()
    }

    private fun detachApp(pause: Boolean) {
        val remote = connected ?: return
        clearPendingSleep()
        if (pause) remote.request(false)
        connected = null
        remote.release()
        previouslyPlaying = false
    }

    fun togglePlay() {
        // After an error/stop, playWhenReady can remain true even though no audio can run.
        if (player.playWhenReady && player.playbackState != Player.STATE_IDLE && player.playerError == null)
            player.pause() else player.play()
    }

    private fun prepareForPlay() {
        cancelPendingSleep()
        if (timerNeedsRearm) armTimer()
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0, 0)
        if (!player.isPlaying && player.playbackState == Player.STATE_READY &&
            elapsedRealtime() - pausedAtMs >= 10 * 60_000L) {
            // A day-old prepared renderer may hold stale audio resources. Reopen the retained
            // queue at its current position, preserving both the timer and the pause reason.
            exoPlayer.stop()
        }
        pausedAtMs = elapsedRealtime()
        if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) player.prepare()
    }

    /** Only a successful motion pause grants the corresponding motion resume. */
    fun pauseFromMotion(): Boolean {
        if (!motionEligible || !player.playWhenReady || player.playbackState == Player.STATE_ENDED) return false
        accountTime()
        if (clock?.shouldStop() == true) {
            stopForSleep()
            return false
        }
        sleepTimerFinished = false
        motionPaused = true
        connected?.request(false) ?: exoPlayer.pause()
        publish()
        return true
    }

    fun resumeFromMotion(): Boolean {
        if (!motionEligible || !motionPaused || player.playWhenReady || sleepTimerFinished) return false
        player.play()
        publish()
        return true
    }

    fun extendOrPlay(): Boolean {
        val selected = show ?: return false
        finishDueSleep()
        // A motion must not undo an intentional pause or start a restored, paused session.
        if (!player.playWhenReady && pendingSleep == null) {
            if (!sleepTimerFinished) return false
            togglePlay()
            return true
        }
        if (timerNeedsRearm) armTimer()
        val defaults = library.sleep(selected.id)
        val mode = clock?.settings?.mode ?: defaults.mode
        if (clock == null && mode in listOf(SleepMode.FIRST, SleepMode.LAST)) {
            accountTime()
            clock = SleepClock(defaults.copy(minutes = defaults.minuteStep, files = defaults.fileStep))
            timerNeedsRearm = false
            sleepTimerFinished = false
            notice = null
            applyVolume()
            publish()
            return true
        }
        editTimer(resumeOnExtension = true) {
            if (mode != SleepMode.FILES) it.addMinutes(defaults.minuteStep)
            if (mode in listOf(SleepMode.FILES, SleepMode.FIRST, SleepMode.LAST)) it.addFiles(defaults.fileStep)
        }
        return true
    }

    /** Both directions use the saved +minutes step, only during a live fade or its silent hold. */
    fun extendFromVolumeKey(): Boolean {
        finishDueSleep()
        if (!volumeKeysExtend()) return false
        val defaults = library.sleep(show?.id ?: return false)
        editTimer(resumeOnExtension = true) { active ->
            active.addMinutes(defaults.minuteStep)
            // An imminent FIRST episode cap would leave the player fading after adding minutes.
            if (active.settings.mode == SleepMode.FIRST && active.fadeGain(trackRemaining(), false) < 1f)
                active.addFiles(defaults.fileStep)
        }
        return true
    }

    /** This output gate is independent of system volume, Quiet, and the current sleep fade. */
    fun confirmationMute() {
        confirmationMuteUntil = elapsedRealtime() + 500
        applyVolume()
    }

    fun restartTrack() { seek(0) }
    private fun previousRestarts(): Boolean =
        player.currentPosition > 10_000L || !player.hasPreviousMediaItem()

    fun previous() {
        connected?.let { it.skip(-30_000); return }
        rememberJump(if (previousRestarts()) player.currentMediaItemIndex else player.previousMediaItemIndex, 0)
        if (previousRestarts()) player.seekTo(0)
        else player.seekToPreviousMediaItem()
        saveProgress()
        publish()
    }
    fun seek(positionMs: Long) {
        val target = positionMs.coerceIn(0, player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE)
        rememberJump(player.currentMediaItemIndex, target)
        player.seekTo(target); saveProgress(); publish()
    }
    fun next() {
        connected?.let { it.skip(30_000); return }
        if (player.hasNextMediaItem()) rememberJump(player.nextMediaItemIndex, 0)
        if (player.hasNextMediaItem()) player.seekToNextMediaItem()
        else player.pause()
        saveProgress()
        publish()
    }

    private fun rememberJump(index: Int, positionMs: Long) {
        val selected = show ?: return
        val before = player.currentMediaItem ?: return
        val after = selected.tracks.getOrNull(index) ?: return
        jumpReturn.record(JumpPosition(selected.id, before.mediaId, player.currentPosition.coerceAtLeast(0)),
            JumpPosition(selected.id, after.uri, positionMs), elapsedRealtime())
    }

    fun returnToPreviousPosition() {
        val selected = show ?: return
        val previous = jumpReturn.available(selected.id, selected.trackUris, elapsedRealtime()) ?: return
        val index = selected.tracks.indexOfFirst { it.uri == previous.uri }
        jumpReturn.clear()
        // Seeking leaves play/pause and every timer counter/reason untouched.
        player.seekTo(index, previous.positionMs)
        saveProgress(); applyVolume(); publish()
    }

    fun refreshCurrentFolder(delayMs: Long = 0) {
        val selected = show ?: return
        if (Uri.parse(selected.id).scheme != "content" || refreshJob?.isActive == true) return
        lastFolderCheck = elapsedRealtime()
        refreshJob = durationScope.launch {
            if (delayMs > 0) delay(delayMs)
            try {
                library.refresh(selected)?.let { refreshShow(it) }
            } catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) {
                android.util.Log.w("BlundPlayback", "Folder refresh failed: ${selected.name}", failure)
                if (show?.id == selected.id) {
                    val access = failure is SecurityException || failure is FolderUnavailableException || failure is java.io.FileNotFoundException
                    problem = PlaybackProblem(selected.id,
                        if (access) (if (AppLanguage.swedish) "Mappen är inte tillgänglig · ${selected.name}" else "Folder unavailable · ${selected.name}") else (if (AppLanguage.swedish) "Det gick inte att uppdatera · ${selected.name}" else "Could not refresh · ${selected.name}"),
                        if (access) PlaybackRepair.SELECT_FOLDER else PlaybackRepair.REFRESH, fromFolderScan = true)
                    publish()
                }
            }
        }
    }

    fun retryPlayback() {
        // Repair prepares the file but never starts previously interrupted audio.
        player.pause()
        exoPlayer.prepare()
        problem = null
        publish()
    }

    fun armTimer() {
        resetTimer(afterSleep = sleepTimerFinished)
    }

    private fun resetTimer(afterSleep: Boolean = false) {
        clearPendingSleep()
        clock = show?.let { SleepClock(library.sleep(it.id)).takeIf { it.settings.enabled } }
        timerNeedsRearm = false
        sleepTimerFinished = afterSleep
        notice = null
        previousTick = elapsedRealtime()
        applyVolume()
        publish()
    }

    fun cancelTimer() {
        clearPendingSleep()
        clock = null
        timerNeedsRearm = false
        notice = PlaybackNotice.TIMER_OFF
        applyVolume()
        publish()
    }
    fun extendTimer(minutes: Boolean) {
        if (connected != null && !minutes) return
        val selected = show ?: return
        val defaults = library.sleep(selected.id)
        editTimer(resumeOnExtension = true) {
            if (minutes) it.addMinutes(defaults.minuteStep) else it.addFiles(defaults.fileStep)
        }
    }
    fun adjustTimerTime(amountMs: Long) {
        if (clock != null) editTimer(resumeOnExtension = amountMs > 0) { it.adjustTime(amountMs) }
    }
    fun setTimerTime(remainingMs: Long, timeOnly: Boolean = false) = editTimer(fromPicker = true) {
        it.setTimeRemaining(remainingMs, timeOnly)
    }
    fun setTimerFiles(files: Int) = editTimer(fromPicker = true) { it.setFilesRemaining(files) }
    fun restoreTimerPreset() { resetTimer(afterSleep = sleepTimerFinished) }

    private fun editTimer(resumeOnExtension: Boolean = false, fromPicker: Boolean = false, edit: (SleepClock) -> Unit) {
        val selected = show ?: return
        finishDueSleep()
        accountTime()
        val active = clock ?: SleepClock(library.sleep(selected.id).copy(mode = SleepMode.OFF))
        edit(active)
        if (active === clock && !fromPicker) timerRevision++
        val extended = pendingSleep != null && !active.shouldStop()
        if (extended) clearPendingSleep()
        clock = active
        timerNeedsRearm = false
        notice = null
        applyVolume()
        if (extended && resumeOnExtension) player.play()
        publish()
    }
    fun refreshShow(updated: Show, folderScanned: Boolean = true) {
        if (show?.id != updated.id) return
        val repaired = folderScanned && updated.tracks.isNotEmpty() &&
            (problem?.fromFolderScan == true || problem?.repair == PlaybackRepair.SELECT_FOLDER)
        if (show == updated && !repaired) return
        val oldShow = show!!
        val currentUri = player.currentMediaItem?.mediaId
        val currentFile = oldShow.tracks.find { it.uri == currentUri }
        val surviving = updated.trackUris
        val removedCurrent = currentUri != null && currentUri !in surviving
        val oldIndex = player.currentMediaItemIndex.coerceAtLeast(0)
        val replacementUri = oldShow.tracks.drop(oldIndex + 1).firstOrNull { it.uri in surviving }?.uri
            ?: oldShow.tracks.take(oldIndex).lastOrNull { it.uri in surviving }?.uri
            ?: updated.tracks.firstOrNull()?.uri
        accountTime()
        // Remove/add/move in place. The retained current item is never reopened just because
        // an intro elsewhere was deleted; its renderer, position and timer remain intact.
        handlingBoundary = true
        reconcilingQueue = true
        try {
            if (removedCurrent) {
                cancelPendingSleep()
                exoPlayer.pause()
                pausedAtMs = elapsedRealtime()
                sleepTimerFinished = false
                motionPaused = false
            }
            show = updated
            for (index in player.mediaItemCount - 1 downTo 0) {
                if (player.getMediaItemAt(index).mediaId !in surviving) player.removeMediaItem(index)
            }
            updated.tracks.forEachIndexed { target, track ->
                val source = (target until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).mediaId == track.uri }
                if (source == null) player.addMediaItem(target, MediaItem.Builder().setMediaId(track.uri).setUri(track.uri)
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title).setArtist(updated.name).build()).build())
                else if (source != target) player.moveMediaItem(source, target)
                val item = player.getMediaItemAt(target)
                if (item.mediaMetadata.artist?.toString() != updated.name) player.replaceMediaItem(target,
                    item.buildUpon().setMediaMetadata(item.mediaMetadata.buildUpon().setArtist(updated.name).build()).build())
            }
            if (removedCurrent) {
                val replacement = updated.tracks.indexOfFirst { it.uri == replacementUri }
                if (replacement >= 0) player.seekTo(replacement, 0)
                problem = PlaybackProblem(updated.id, (if (AppLanguage.swedish) "Filen har tagits bort · ${currentFile?.filename ?: "Aktuell fil"}" else "File removed · ${currentFile?.filename ?: "Current file"}"),
                    PlaybackRepair.REFRESH, fromFolderScan = true)
                notice = null
            } else if (repaired) problem = null
        } finally {
            handlingBoundary = false
            reconcilingQueue = false
            previouslyPlaying = player.isPlaying
            previousTick = elapsedRealtime()
        }
        saveProgress()
        applyVolume()
        publish()
    }
    fun setQuiet(enabled: Boolean) {
        show?.let { library.saveAudio(it.id, library.audio(it.id).copy(quietEnabled = enabled)) }
            ?: run { library.quietEnabled = enabled }
        refreshAudioSettings()
    }
    fun setLevelingStrength(strength: Int) {
        show?.let { library.saveAudio(it.id, library.audio(it.id).copy(levelingStrength = strength)) }
            ?: run { library.levelingStrength = strength }
        refreshAudioSettings()
    }
    fun setQuietOutputPercent(percent: Int) {
        show?.let { library.saveAudio(it.id, library.audio(it.id).copy(quietOutputPercent = percent)) }
            ?: run { library.quietOutputPercent = percent }
        refreshAudioSettings()
    }
    fun refreshAudioSettings() { applyVolume(); publish() }
    fun clearShow(id: String) {
        if (show?.id == id) {
            clearPendingSleep()
            saveProgress()
            detachApp(pause = true)
            show = null
            jumpReturn.clear()
            problem = null
            refreshJob?.cancel()
            context.contentResolver.unregisterContentObserver(folderObserver)
            clock = null
            player.stop()
            player.clearMediaItems()
            publish()
        }
    }

    private fun accountTime() {
        val now = elapsedRealtime()
        if (previouslyPlaying) clock?.advance(now - previousTick)
        previousTick = now
        previouslyPlaying = player.isPlaying
    }

    private fun sectionEnds(): Boolean {
        val tracks = show?.tracks ?: return true
        val current = player.currentMediaItemIndex
        return endsSection(tracks, current)
    }

    /** A boundary guarded by pauseAtEndOfMediaItems, or the end of the whole queue. */
    private fun finishFile() {
        if (handlingBoundary) return
        handlingBoundary = true
        try {
            accountTime()
            val active = clock
            active?.completeFile()
            val stop = active?.shouldStop(sectionEnds()) == true
            val hasNext = player.hasNextMediaItem()
            if (hasNext) player.seekToNextMediaItem()
            if (stop) {
                pauseForSleep(allowGrace = hasNext && active.settings.fadeSeconds > 0)
            } else if (!hasNext) {
                clock = null
                timerNeedsRearm = true
                notice = PlaybackNotice.END_OF_BOOK
                player.pause()
            } else player.play()
            applyVolume()
            saveProgress()
            publish()
        } finally { handlingBoundary = false }
    }

    private fun stopForSleep() {
        pauseForSleep(rewind = true)
        saveProgress()
    }

    private fun pauseForSleep(rewind: Boolean = false, allowGrace: Boolean = true) {
        motionPaused = false
        sleepTimerFinished = true
        // Freeze at the last audible position. Keep the expired clock so +minutes starts at zero.
        if (allowGrace) {
            val target = if (rewind && connected == null) (player.currentPosition - 120_000L).coerceAtLeast(0) else null
            pendingSleep = PendingSleep(elapsedRealtime() + SLEEP_GRACE_MS, target)
            sleepWakeLock.acquire(SLEEP_GRACE_MS + 1_000L)
            connected?.outputGain(0f) ?: run { player.volume = 0f }
        }
        connected?.request(false) ?: exoPlayer.pause()
        if (!allowGrace) resetTimer(afterSleep = true) else publish()
    }

    private fun clearPendingSleep() {
        pendingSleep = null
        if (sleepWakeLock.isHeld) sleepWakeLock.release()
    }

    private fun cancelPendingSleep() {
        if (pendingSleep != null) resetTimer(afterSleep = sleepTimerFinished)
    }

    private fun finishDueSleep() {
        val pending = pendingSleep ?: return
        if (elapsedRealtime() < pending.untilMs) return
        clearPendingSleep()
        pending.rewindToMs?.let { player.seekTo(it) }
        resetTimer(afterSleep = true)
        saveProgress()
    }

    private fun trackRemaining(): Long? = if (player.duration > 0 && player.playbackState != Player.STATE_ENDED)
        (player.duration - player.currentPosition).coerceAtLeast(0) else null

    private fun fadeGain() = clock?.fadeGain(trackRemaining(), sectionEnds()) ?: 1f

    private fun volumeKeysExtend() = pendingSleep != null || (player.isPlaying && fadeGain() < 1f)

    private fun applyVolume(audio: AudioSettings = library.audio(show?.id)) {
        connected?.let { app ->
            // The source owns its output level. Restore it on pause, even during the grace period.
            app.outputGain(when {
                !player.playWhenReady -> 1f
                elapsedRealtime() < confirmationMuteUntil -> 0f
                else -> fadeGain()
            })
            return
        }
        // Let Media3 keep the audio output running across ordinary chapter changes.
        // Only hold the renderer before the next file when the timer could stop here.
        val hold = clock?.shouldPauseAtFileEnd(trackRemaining(), sectionEnds()) == true
        if (exoPlayer.pauseAtEndOfMediaItems != hold) exoPlayer.pauseAtEndOfMediaItems = hold
        val base = QuietVolume.gain(audio.quietEnabled, audio.quietOutputPercent)
        levelingAudio.setStrength(audio.levelingStrength)
        quietAudio.setGain(base)
        // Keep the sleep fade at the output, so it also affects already-buffered quiet samples.
        player.volume = if (pendingSleep != null || elapsedRealtime() < confirmationMuteUntil) 0f else fadeGain()
    }

    private fun saveProgress() {
        if (connected != null) return
        val selected = show ?: return
        val track = player.currentMediaItem ?: return
        library.saveProgress(selected.id, Progress(track.mediaId, player.currentPosition.coerceAtLeast(0)))
        lastSave = elapsedRealtime()
    }

    private fun publish(audio: AudioSettings = library.audio(show?.id)) {
        val selected = show
        val sleep = clock
        val index = player.currentMediaItemIndex.coerceAtLeast(0)
        val uri = player.currentMediaItem?.mediaId
        val duration = player.duration
        val position = player.currentPosition
        if (uri != null && connected == null) trackDurations.remember(uri, duration)
        val request = SleepDuration.forTimer(durationRequest, selected?.tracks.orEmpty(), index, sleep, trackDurations)
        if (request !== durationRequest) {
            durationJob?.cancel()
            durationRequest = request
            // Dispatch avoids recursively publishing before the coroutine's job is assigned.
            durationJob = if (request == null || request.upcoming.isEmpty()) null else durationScope.launch(Dispatchers.Main) {
                request.upcoming.forEach { trackDurations.read(context, it) }
                publish()
            }
        }
        val sleepRemaining = sleep?.let { request?.remainingMs(it, position) }
        _state.value = PlaybackState(selected?.id, index, position.coerceAtLeast(0), duration.coerceAtLeast(0), player.isPlaying,
            sleep != null, sleep?.listenedMs ?: 0, sleep?.completedFiles ?: 0, audio.quietEnabled, notice,
            uri, sleep?.settings, audio.levelingStrength, previousRestarts(),
            sleep?.timeAdjustmentMs ?: 0, player.playWhenReady, sleepTimerFinished, sleepRemaining, motionPaused,
            jumpReturn.available(selected?.id, selected?.trackUris.orEmpty(), elapsedRealtime()) != null, problem,
            volumeKeysExtend(), pendingSleep != null, timerRevision, connected?.title, connected?.problem,
            bookLimit = if (connected == null && problem == null && sleep != null)
                request?.bookLimit(sleep, sleepRemaining, uri) else null)
    }

    fun release() {
        clearPendingSleep()
        context.contentResolver.unregisterContentObserver(folderObserver)
        durationScope.cancel()
        handler.removeCallbacks(ticker)
        saveProgress()
        detachApp(pause = false)
        localPlayer.release()
    }
}
