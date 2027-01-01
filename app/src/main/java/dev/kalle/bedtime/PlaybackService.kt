package dev.kalle.bedtime

import android.app.PendingIntent
import android.content.Intent
import android.os.Process
import android.os.Bundle
import android.os.SystemClock
import androidx.compose.runtime.snapshotFlow
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.Player
import androidx.media3.common.DeviceInfo
import androidx.media3.common.ForwardingPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.io.FileDescriptor
import java.io.PrintWriter

@UnstableApi
class PlaybackService : MediaSessionService() {
    private lateinit var engine: PlaybackEngine
    private lateinit var session: MediaSession
    private lateinit var motionLab: MotionLab
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val addMinutes = SessionCommand("dev.kalle.bedtime.ADD_MINUTES", Bundle.EMPTY)
    private val addFiles = SessionCommand("dev.kalle.bedtime.ADD_FILES", Bundle.EMPTY)
    private val titleCadence = NotificationTitleCadence()

    override fun onCreate() {
        super.onCreate()
        // Media3's supported ten-minute grace period keeps a paused timer session restartable.
        // Android/OEM policy, dismissal or process death can still remove its notification.
        setForegroundServiceTimeoutMs(DEFAULT_FOREGROUND_SERVICE_TIMEOUT_MS)
        val app = application as BedtimeApp
        engine = PlaybackEngine(this, app.library)
        val openApp = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaSession.Builder(this, engine.player).setSessionActivity(openApp)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
                    MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                            .add(addMinutes).add(addFiles).build())
                        // Free System UI's previous slot for the timer; keep Next available.
                        .setAvailablePlayerCommands(MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon().apply {
                            if (session.isMediaNotificationController(controller)) {
                                remove(Player.COMMAND_SEEK_TO_PREVIOUS)
                                remove(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                            }
                        }.build()).build()

                override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo,
                    customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
                    when (customCommand.customAction) {
                        addMinutes.customAction -> engine.extendTimer(minutes = true)
                        addFiles.customAction -> engine.extendTimer(minutes = false)
                        else -> return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            }).build()
        motionLab = MotionLab(this, engine, foreground = { isPlaybackOngoing || app.nightMotionActive }, visible = { app.uiVisible },
            settings = app.motionSettings)
        app.motionLab.value = motionLab
        // Media3 installs a relative VolumeProvider only for a remote-volume session. Keep
        // playback local and switch just the session's volume handling for these few seconds.
        var base = engine.player
        var fading = SleepVolumePlayer(engine, holding = false)
        var holding = SleepVolumePlayer(engine, holding = true)
        serviceScope.launch {
            // A paused player can stay identical throughout a language preview, Save or Cancel.
            engine.state.combine(snapshotFlow { AppLanguage.swedish }) { state, _ -> state }.collect { state ->
                if (base !== engine.player) {
                    base = engine.player
                    fading = SleepVolumePlayer(engine, holding = false)
                    holding = SleepVolumePlayer(engine, holding = true)
                }
                val target = when {
                    state.sleepGrace -> holding
                    state.volumeKeysExtend -> fading
                    else -> engine.player
                }
                if (session.player !== target) session.player = target
                val showId = state.showId ?: return@collect
                val defaults = app.library.sleep(showId)
                val mode = (state.timerSettings ?: defaults).mode
                val buttons = buildList {
                    if (mode != SleepMode.FILES) add(CommandButton.Builder(CommandButton.ICON_PLUS)
                        .setDisplayName("+${defaults.minuteStep} min")
                        .setSessionCommand(addMinutes)
                        .setSlots(CommandButton.SLOT_BACK, CommandButton.SLOT_OVERFLOW).build())
                    if (engine.connected == null && mode != SleepMode.MINUTES) add(CommandButton.Builder(CommandButton.ICON_PLAYLIST_ADD)
                        .setDisplayName("+${episodeCount(defaults.fileStep)}")
                        .setSessionCommand(addFiles)
                        .setSlots(CommandButton.SLOT_BACK, CommandButton.SLOT_OVERFLOW).build())
                }
                if (session.mediaButtonPreferences != buttons) session.setMediaButtonPreferences(buttons)
                engine.connected?.let { remote ->
                    if (titleCadence.shouldUpdate(state, SystemClock.elapsedRealtime())) {
                        val name = state.sourceTitle ?: remote.source.label
                        remote.notification(timerTitle(state.timerSettings, state.listenedMs, 0, "$name.audio", state.timeAdjustmentMs))
                    }
                    return@collect
                }
                val item = engine.player.currentMediaItem ?: return@collect
                val track = app.library.shows.value.find { it.id == showId }?.tracks
                    ?.find { it.uri == item.mediaId } ?: return@collect
                val title = timerTitle(state.timerSettings, state.listenedMs, state.completedFiles, track.filename,
                    state.timeAdjustmentMs)
                // Android rebinds/animates the entire title on metadata changes. Give the filename
                // marquee 10 seconds between routine updates, even though the in-app clock ticks.
                if (!titleCadence.shouldUpdate(state, SystemClock.elapsedRealtime())) return@collect
                val metadata = item.mediaMetadata
                val hasSecondaryText = listOf(metadata.artist, metadata.albumArtist, metadata.albumTitle,
                    metadata.subtitle, metadata.description).any { !it.isNullOrEmpty() }
                if (metadata.title?.toString() != title || metadata.displayTitle?.toString() != title || hasSecondaryText) {
                    engine.player.replaceMediaItem(engine.player.currentMediaItemIndex, item.buildUpon()
                        .setMediaMetadata(metadata.buildUpon().setTitle(title).setDisplayTitle(title)
                            // Empty values also prevent embedded artist/album tags appearing as a subtitle.
                            .setArtist("").setAlbumArtist("").setAlbumTitle("")
                            .setSubtitle("").setDescription("").build()).build())
                }
            }
        }
        app.playback.value = engine
        serviceScope.launch {
            while (isActive) {
                // Start while visible or while Media3 is foreground; never schedule an illicit background start.
                if (!app.nightMotionActive && NightMotionService.wanted(app) && (app.uiVisible || isPlaybackOngoing)) {
                    try {
                        startForegroundService(Intent(this@PlaybackService, NightMotionService::class.java))
                    } catch (error: IllegalStateException) {
                        android.util.Log.w("Blund", "Night motion service could not start", error)
                    }
                }
                delay(1000)
            }
        }
    }

    // Keep lock-screen/system media controls, but reject unrelated, untrusted apps.
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        if (controllerInfo.uid == Process.myUid() || controllerInfo.isTrusted) session else null

    override fun dump(fd: FileDescriptor, writer: PrintWriter, args: Array<out String>) {
        val app = application as BedtimeApp
        val state = engine.state.value
        writer.println("playRequested=${state.playRequested} pausedForSleep=${state.pausedForSleep} pausedForMotion=${state.pausedForMotion} motionEligible=${engine.motionEligible}")
        writer.println("playerState=${engine.player.playbackState} isPlaying=${engine.player.isPlaying} " +
            "suppression=${engine.player.playbackSuppressionReason} error=${engine.player.playerError?.errorCodeName}")
        writer.println("show=${state.showId} timerActive=${state.timerActive} listenedMs=${state.listenedMs} adjustmentMs=${state.timeAdjustmentMs}")
        writer.println("track=${state.index} positionMs=${state.positionMs} queued=${engine.player.mediaItemCount}")
        writer.println("withinMotionHours=${app.motionSettings.state.value.hours.containsNow()} nightMotionActive=${app.nightMotionActive}")
        writer.println("motionSensing=${motionLab.state.value.sensing} motionWakeLock=${motionLab.holdingWakeLock}")
    }

    override fun onDestroy() {
        serviceScope.cancel()
        val app = application as BedtimeApp
        app.motionLab.value = null
        motionLab.release()
        app.playback.value = null
        session.release()
        engine.release()
        super.onDestroy()
    }
}

@UnstableApi
private class SleepVolumePlayer(private val engine: PlaybackEngine, private val holding: Boolean) :
    ForwardingPlayer(engine.player) {
    private val device = DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE).setMaxVolume(2).build()
    override fun getDeviceInfo() = device
    override fun getDeviceVolume() = 1
    override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon()
        .add(Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS).build()
    override fun isCommandAvailable(command: Int) =
        command == Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS || super.isCommandAvailable(command)
    override fun increaseDeviceVolume(flags: Int) { engine.extendFromVolumeKey() }
    override fun decreaseDeviceVolume(flags: Int) { engine.extendFromVolumeKey() }

    // Android routes hardware keys only to active sessions. During the silent hold the
    // session is waiting, while the actual decoder and listening clock remain paused.
    override fun getPlayWhenReady() = holding || super.getPlayWhenReady()
    override fun getPlaybackState() = if (holding) Player.STATE_BUFFERING else super.getPlaybackState()
}
