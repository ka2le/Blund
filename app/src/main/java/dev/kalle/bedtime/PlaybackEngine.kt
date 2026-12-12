package dev.kalle.bedtime

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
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
    val message: String? = null,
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
) {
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
        // Decide whether to continue BEFORE audio from the next file is rendered.
        pauseAtEndOfMediaItems = true
    }
    // All app, notification and headset pauses use this same path, even if already paused.
    // Sleep and motion pauses use the underlying player to preserve their distinct resume rules.
    val player: Player = object : ForwardingPlayer(exoPlayer) {
        override fun pause() {
            motionPaused = false
            sleepTimerFinished = false
            super.pause()
            publish()
        }
        override fun setPlayWhenReady(playWhenReady: Boolean) {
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
    private var clock: SleepClock? = null
    private var previousTick = elapsedRealtime()
    private var previouslyPlaying = false
    private var pausedAtMs = elapsedRealtime()
    private var lastSave = 0L
    private var handlingBoundary = false
    private var reconcilingQueue = false
    private var message: String? = null
    private var problem: PlaybackProblem? = null
    private val jumpReturn = JumpReturn()
    private var refreshJob: Job? = null
    private var lastFolderCheck = 0L
    private val folderObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) { refreshCurrentFolder(delayMs = 400) }
    }
    private var timerNeedsRearm = false
    private var sleepTimerFinished = false
    private var motionPaused = false
    private var confirmationMuteUntil = 0L
    private val durationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val trackDurations = TrackDurations(context)
    private var durationJob: Job? = null
    private var durationRequest: List<Track> = emptyList()
    val motionEligible: Boolean get() = show != null && player.mediaItemCount > 0 &&
        player.playerError == null && (player.playWhenReady || sleepTimerFinished || motionPaused)

    private val ticker = object : Runnable {
        override fun run() {
            accountTime()
            if (player.isPlaying && clock?.shouldStop() == true) stopForSleep()
            applyVolume()
            if (elapsedRealtime() - lastSave >= 3000) saveProgress()
            publish()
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
                else { message = null; problem = null }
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
                applyVolume()
                saveProgress()
                publish()
            }
            override fun onPlayerError(error: PlaybackException) {
                motionPaused = false
                sleepTimerFinished = false
                val selected = show
                val file = selected?.tracks?.find { it.uri == player.currentMediaItem?.mediaId }?.filename ?: uiText("File", "Fil")
                android.util.Log.w("BlundPlayback", "Playback failed: $file", error)
                problem = selected?.let { PlaybackProblem(it.id, (if (AppLanguage.swedish) "Det går inte att spela upp $file" else "Cannot play $file"),
                    if (error.errorCode == PlaybackException.ERROR_CODE_IO_NO_PERMISSION) PlaybackRepair.SELECT_FOLDER
                    else PlaybackRepair.RETRY) }
                message = null
                saveProgress()
                publish()
                refreshCurrentFolder()
            }
        })
        handler.post(ticker)
        library.shows.value.find { it.id == library.lastShowId }?.let { playShow(it, autoPlay = false) }
    }

    fun playShow(selected: Show, index: Int? = null, startOver: Boolean = false, autoPlay: Boolean = true) {
        if (selected.tracks.isEmpty()) return
        val jumpOrigin = if (show?.id == selected.id && index != null && !startOver)
            player.currentMediaItem?.let { JumpPosition(selected.id, it.mediaId, player.currentPosition.coerceAtLeast(0)) }
            else null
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
        show = null
        player.stop()
        player.clearMediaItems()
        show = selected
        library.lastShowId = selected.id
        clock = SleepClock(library.sleep(selected.id)).takeIf { it.settings.enabled }
        timerNeedsRearm = false
        sleepTimerFinished = false
        message = null
        problem = null
        val items = selected.tracks.map { track ->
            MediaItem.Builder().setMediaId(track.uri).setUri(track.uri)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title)
                    .setArtist(selected.name).setAlbumTitle(track.folderLabel.ifBlank { selected.name }).build()).build()
        }
        player.setMediaItems(items, startIndex.coerceIn(selected.tracks.indices), position)
        applyVolume()
        player.prepare()
        player.playWhenReady = autoPlay
        jumpOrigin?.let { before ->
            jumpReturn.record(before, JumpPosition(selected.id, selected.tracks[startIndex.coerceIn(selected.tracks.indices)].uri, position), elapsedRealtime())
        }
        if (Uri.parse(selected.id).scheme == "content") {
            runCatching { context.contentResolver.registerContentObserver(Uri.parse(selected.id), true, folderObserver) }
            refreshCurrentFolder()
        }
        publish()
    }

    fun togglePlay() {
        // After an error/stop, playWhenReady can remain true even though no audio can run.
        if (player.playWhenReady && player.playbackState != Player.STATE_IDLE && player.playerError == null)
            player.pause() else player.play()
    }

    private fun prepareForPlay() {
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
        exoPlayer.pause()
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
        // A motion must not undo an intentional pause or start a restored, paused session.
        if (!player.playWhenReady) {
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
            message = null
            applyVolume()
            publish()
            return true
        }
        if (mode != SleepMode.FILES) extendTimer(minutes = true)
        if (mode == SleepMode.FILES || mode == SleepMode.FIRST || mode == SleepMode.LAST) extendTimer(minutes = false)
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
        val previous = jumpReturn.available(selected.id, selected.tracks.map { it.uri }.toSet(), elapsedRealtime()) ?: return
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
        clock = show?.let { SleepClock(library.sleep(it.id)).takeIf { it.settings.enabled } }
        timerNeedsRearm = false
        sleepTimerFinished = afterSleep
        message = null
        previousTick = elapsedRealtime()
        applyVolume()
        publish()
    }

    fun cancelTimer() { clock = null; timerNeedsRearm = false; message = uiText("Sleep timer off for this session", "Insomningstimern är avstängd för den här lyssningen"); applyVolume(); publish() }
    fun extendTimer(minutes: Boolean) {
        val selected = show ?: return
        accountTime()
        val defaults = library.sleep(selected.id)
        val active = clock ?: SleepClock(defaults.copy(mode = SleepMode.OFF))
        if (minutes) active.addMinutes(defaults.minuteStep) else active.addFiles(defaults.fileStep)
        clock = active
        timerNeedsRearm = false
        message = null
        applyVolume()
        publish()
    }
    fun adjustTimerTime(amountMs: Long) {
        val active = clock ?: return
        accountTime()
        active.adjustTime(amountMs)
        message = null
        applyVolume()
        publish()
    }
    fun setTimerTime(remainingMs: Long, timeOnly: Boolean = false) = editTimer {
        it.setTimeRemaining(remainingMs, timeOnly)
    }
    fun setTimerFiles(files: Int) = editTimer { it.setFilesRemaining(files) }
    fun restoreTimerPreset() { resetTimer(afterSleep = sleepTimerFinished) }

    private fun editTimer(edit: (SleepClock) -> Unit) {
        val selected = show ?: return
        accountTime()
        val active = clock ?: SleepClock(library.sleep(selected.id).copy(mode = SleepMode.OFF))
        edit(active)
        clock = active
        timerNeedsRearm = false
        message = null
        applyVolume()
        publish()
    }
    fun refreshShow(updated: Show) {
        if (show?.id != updated.id) return
        if (show == updated && problem == null) return
        val oldShow = show!!
        val currentUri = player.currentMediaItem?.mediaId
        val currentFile = oldShow.tracks.find { it.uri == currentUri }
        val surviving = updated.tracks.map { it.uri }.toSet()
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
                problem = PlaybackProblem(updated.id, (if (AppLanguage.swedish) "Filen har tagits bort · ${currentFile?.filename ?: "Aktuell fil"}" else "File removed · ${currentFile?.filename ?: "Current file"}"), PlaybackRepair.REFRESH)
                message = null
            } else if (problem?.fromFolderScan == true || problem?.repair == PlaybackRepair.SELECT_FOLDER) problem = null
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
            saveProgress()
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

    private fun finishFile() {
        if (handlingBoundary) return
        handlingBoundary = true
        try {
            accountTime()
            clock?.completeFile()
            val stop = clock?.shouldStop(sectionEnds()) == true
            val hasNext = player.hasNextMediaItem()
            if (hasNext) player.seekToNextMediaItem()
            if (stop) {
                pauseForSleep()
            } else if (!hasNext) {
                clock = null
                timerNeedsRearm = true
                message = uiText("End of book/show", "Slut på boken eller serien")
                player.pause()
            } else player.play()
            applyVolume()
            saveProgress()
            publish()
        } finally { handlingBoundary = false }
    }

    private fun stopForSleep() {
        pauseForSleep(rewind = true)
        // Keep the prepared queue. The preset is ready immediately, with zero
        // elapsed time/files; ordinary pause/resume still preserves an unfinished countdown.
        saveProgress()
    }

    private fun pauseForSleep(rewind: Boolean = false) {
        motionPaused = false
        sleepTimerFinished = true
        exoPlayer.pause()
        // Only a timed stop rewinds; natural file/section endings retain their boundary.
        if (rewind) player.seekTo((player.currentPosition - 2 * 60_000L).coerceAtLeast(0))
        resetTimer(afterSleep = true)
    }

    private fun applyVolume() {
        val audio = library.audio(show?.id)
        val base = QuietVolume.gain(audio.quietEnabled, audio.quietOutputPercent)
        levelingAudio.setStrength(audio.levelingStrength)
        // An ended queue has no upcoming audio boundary. Its old zero remaining duration must
        // not fade a newly reset file/section timer back to silence while waiting for Play.
        val remaining = if (player.duration > 0 && player.playbackState != Player.STATE_ENDED)
            (player.duration - player.currentPosition).coerceAtLeast(0) else null
        val sleep = clock
        val fade = sleep?.remainingMs(remaining, sectionEnds())?.let { until ->
            if (sleep.settings.fadeSeconds == 0) 1f
            else (until.toFloat() / (sleep.settings.fadeSeconds * 1000)).coerceIn(0f, 1f)
        } ?: 1f
        quietAudio.setGain(base)
        // Keep the sleep fade at the output, so it also affects already-buffered quiet samples.
        player.volume = if (elapsedRealtime() < confirmationMuteUntil) 0f else fade
    }

    private fun saveProgress() {
        val selected = show ?: return
        val track = player.currentMediaItem ?: return
        library.saveProgress(selected.id, Progress(track.mediaId, player.currentPosition.coerceAtLeast(0)))
        lastSave = elapsedRealtime()
    }

    private fun publish() {
        val selected = show
        val sleep = clock
        val index = player.currentMediaItemIndex.coerceAtLeast(0)
        player.currentMediaItem?.let { trackDurations.remember(it.mediaId, player.duration) }
        val upcoming = if (selected != null && sleep != null) {
            val needsFiles = sleep.settings.mode in listOf(SleepMode.FILES, SleepMode.FIRST, SleepMode.LAST)
            val fileEnd = if (needsFiles) index + (sleep.settings.files - sleep.completedFiles).coerceAtLeast(1) - 1 else index
            val sectionEnd = if (sleep.settings.stopAtSectionEnd) (index..selected.tracks.lastIndex)
                .firstOrNull { endsSection(selected.tracks, it) } ?: index else index
            if (needsFiles || sleep.settings.stopAtSectionEnd) selected.tracks.drop(index)
                .take((maxOf(fileEnd, sectionEnd) - index + 1).coerceAtLeast(0)) else emptyList()
        } else emptyList()
        if (upcoming != durationRequest) {
            durationJob?.cancel()
            durationRequest = upcoming
            // Dispatch avoids recursively publishing before the coroutine's job is assigned.
            durationJob = durationScope.launch(Dispatchers.Main) {
                upcoming.forEach { trackDurations.read(it) }
                publish()
            }
        }
        val sleepRemaining = if (selected != null && sleep != null) sleepDurationMs(sleep.settings,
            sleep.listenedMs, sleep.completedFiles, sleep.timeAdjustmentMs,
            selected.tracks.map { trackDurations.get(it.uri) }, selected.tracks, index, player.currentPosition) else null
        _state.value = PlaybackState(show?.id, player.currentMediaItemIndex.coerceAtLeast(0),
            player.currentPosition.coerceAtLeast(0), player.duration.coerceAtLeast(0), player.isPlaying,
            clock != null, clock?.listenedMs ?: 0, clock?.completedFiles ?: 0, library.audio(show?.id).quietEnabled, message,
            player.currentMediaItem?.mediaId, clock?.settings, library.audio(show?.id).levelingStrength, previousRestarts(),
            clock?.timeAdjustmentMs ?: 0, player.playWhenReady, sleepTimerFinished, sleepRemaining, motionPaused,
            jumpReturn.available(show?.id, show?.tracks?.map { it.uri }?.toSet().orEmpty(), elapsedRealtime()) != null, problem)
    }

    fun release() {
        context.contentResolver.unregisterContentObserver(folderObserver)
        durationScope.cancel()
        handler.removeCallbacks(ticker)
        saveProgress()
        player.release()
    }
}
