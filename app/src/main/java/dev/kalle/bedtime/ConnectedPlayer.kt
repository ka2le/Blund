package dev.kalle.bedtime

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.*
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures

/**
 * Media3 facade for the current item in one signed companion. The owner sends playback
 * transitions, never audio, files, a model or the contents of a book. No audio focus here.
 */
@UnstableApi
internal class ConnectedPlayer(
    private val context: Context,
    val source: ListeningApp,
    private val manual: (Boolean) -> Unit,
    private val changed: () -> Unit,
) : SimpleBasePlayer(Looper.getMainLooper()) {
    private val main = Handler(Looper.getMainLooper())
    private var connection: ServiceConnection? = null
    private var server: Messenger? = null
    private var replies: Messenger? = null
    private var requested = false
    private var audible = false
    private var queuedPlay = false
    private var notificationTitle = source.label
    private var duration = 0L
    private var offset = 0L
    private var reportedAt = 0L
    private var speed = 1f
    // A state sent just before a sleep pause must never cancel the grace period.
    private var transportRevision = 0
    private var gain = 1f
    private var closed = false
    var title: String? = null
        private set
    var problem: String? = null
        private set

    private val commands = Player.Commands.Builder().addAll(
        Player.COMMAND_PLAY_PAUSE, Player.COMMAND_STOP, Player.COMMAND_RELEASE, Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
        Player.COMMAND_GET_TIMELINE, Player.COMMAND_GET_METADATA,
        Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD,
    ).apply {
        if (source == ListeningApp.BUDS) add(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
    }.build()

    override fun getState(): State {
        val metadata = MediaMetadata.Builder().setTitle(notificationTitle).setDisplayTitle(notificationTitle).build()
        val item = MediaItem.Builder().setMediaId(source.id).setMediaMetadata(metadata).build()
        val data = MediaItemData.Builder(source.id).setMediaItem(item).setMediaMetadata(metadata)
            .setIsSeekable(duration > 0).apply { if (duration > 0) setDurationUs(duration * 1000) }.build()
        val position = offset + if (audible) ((SystemClock.elapsedRealtime() - reportedAt) * speed).toLong() else 0
        return State.Builder().setAvailableCommands(commands).setPlaylist(listOf(data))
            .setPlayWhenReady(requested, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(if (requested && !audible) Player.STATE_BUFFERING else Player.STATE_READY)
            .setPlaybackParameters(PlaybackParameters(speed))
            .setContentPositionMs(if (duration > 0) position.coerceIn(0, duration) else 0L)
            .setSeekBackIncrementMs(30_000).setSeekForwardIncrementMs(30_000).build()
    }

    fun connect() {
        if (connection != null || closed) return
        if (!source.verified(context)) return failed()
        val intent = Intent("dev.kalle.bedtime.CONTROL_V1")
            .setClassName(source.packageId, "${source.packageId}.${source.service}")
        val link = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                if (connection !== this) return
                server = Messenger(binder)
                replies = Messenger(Handler(Looper.getMainLooper()) { message ->
                    if (connection === this && message.arg1 == transportRevision) receive(message.data)
                    true
                })
                main.removeCallbacksAndMessages(null)
                main.postDelayed({ if (connection === this) failed() }, 8_000)
                send("connect")
            }
            override fun onServiceDisconnected(name: ComponentName) { if (connection === this) failed() }
            override fun onNullBinding(name: ComponentName) = onServiceDisconnected(name)
            override fun onBindingDied(name: ComponentName) = onServiceDisconnected(name)
        }
        connection = link
        if (runCatching { context.bindService(intent, link, Context.BIND_AUTO_CREATE) }.getOrDefault(false)) {
            // Android may still be starting the owner and loading its player (including Cast).
            main.postDelayed({ if (connection === link) failed(timeout = true) }, 45_000)
        } else failed()
    }

    private fun receive(data: Bundle) {
        main.removeCallbacksAndMessages(null)
        if (queuedPlay) {
            queuedPlay = false
            if (!data.getBoolean("requested")) {
                send("play")
                return
            }
        }
        title = data.getString("title")
        problem = data.getString("problem")
        requested = data.getBoolean("requested")
        audible = data.getBoolean("playing")
        duration = data.getLong("duration")
        offset = data.getLong("position")
        speed = data.getFloat("speed", 1f)
        reportedAt = SystemClock.elapsedRealtime()
        invalidateState()
        changed()
    }

    private fun send(action: String, value: Long = 0) {
        val endpoint = server ?: return
        val message = Message.obtain().apply {
            replyTo = replies
            if (action == "play" || action == "pause") arg1 = ++transportRevision
            data = Bundle().apply {
                putString("command", action)
                putLong("value", value)
                putFloat("gain", gain)
            }
        }
        try { endpoint.send(message) } catch (_: RemoteException) { failed() }
    }

    private fun failed(timeout: Boolean = false) {
        disconnect()
        requested = false
        audible = false
        problem = if (timeout) uiText("${source.label} didn’t respond. Tap Play to retry.",
            "${source.label} svarade inte. Tryck på Spela upp för att försöka igen.") else source.unavailable
        invalidateState()
        changed()
    }

    private fun disconnect() {
        main.removeCallbacksAndMessages(null)
        connection?.let { runCatching { context.unbindService(it) } }
        connection = null
        server = null
        replies = null
        transportRevision = 0
        queuedPlay = false
        gain = 1f
    }

    fun notification(title: String) {
        if (notificationTitle == title) return
        notificationTitle = title
        invalidateState()
    }

    fun outputGain(value: Float) {
        if (server == null || gain == value) return
        gain = value
        send("gain")
    }

    fun request(play: Boolean) {
        if (closed) return
        if (play) problem = null
        if (!play) {
            if (audible) offset = currentPosition
            audible = false
            queuedPlay = false
        }
        requested = play
        if (server != null) send(if (play) "play" else "pause")
        else if (play) { queuedPlay = true; connect() }
        invalidateState()
        changed()
    }

    fun skip(deltaMs: Long) = send("skip", deltaMs)

    override fun handleSetPlayWhenReady(playWhenReady: Boolean) = Futures.immediateVoidFuture().also {
        manual(playWhenReady)
        request(playWhenReady)
    }

    override fun handleStop() = handleSetPlayWhenReady(false)

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int) =
        Futures.immediateVoidFuture().also {
            when (seekCommand) {
                Player.COMMAND_SEEK_BACK -> skip(-30_000)
                Player.COMMAND_SEEK_FORWARD -> skip(30_000)
                else -> send("seek", positionMs)
            }
        }

    override fun handleRelease() = Futures.immediateVoidFuture().also {
        closed = true
        send("close")
        disconnect()
    }
}
