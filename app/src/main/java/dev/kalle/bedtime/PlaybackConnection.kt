package dev.kalle.bedtime

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

/** The visible UI owns a renewable binding, never a permanently disconnected controller. */
@UnstableApi
internal class PlaybackConnection(
    private val context: Context,
    private val token: () -> SessionToken = {
        SessionToken(context, ComponentName(context, PlaybackService::class.java))
    },
    private val onConnectionError: () -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var future: ListenableFuture<MediaController>? = null
    private var generation = 0
    private var started = false
    private var reportedError = false
    private var retryDelayMs = 250L
    internal val isConnected: Boolean get() = future?.let {
        it.isDone && !it.isCancelled && runCatching { it.get().isConnected }.getOrDefault(false)
    } ?: false

    fun start() {
        if (started) return
        started = true
        reportedError = false
        retryDelayMs = 250L
        connect()
    }

    fun stop() {
        started = false
        handler.removeCallbacksAndMessages(null)
        releaseConnection()
    }

    private fun releaseConnection() {
        // Invalidate callbacks BEFORE release, which itself calls onDisconnected.
        generation++
        val previous = future
        future = null
        previous?.let(MediaController::releaseFuture)
    }

    private fun connect() {
        if (!started || future != null) return
        val attempt = ++generation
        try {
            val connection = MediaController.Builder(context, token())
                .setListener(object : MediaController.Listener {
                    override fun onDisconnected(controller: MediaController) {
                        if (attempt == generation) retry()
                    }
                }).buildAsync()
            future = connection
            connection.addListener({
                if (attempt != generation || !started) return@addListener
                runCatching { connection.get() }.onSuccess {
                    retryDelayMs = 250L
                    reportedError = false
                }.onFailure { connectionFailed(it) }
            }, context.mainExecutor)
        } catch (error: Exception) {
            connectionFailed(error)
        }
    }

    private fun connectionFailed(error: Throwable) {
        android.util.Log.w("Blund", "Playback connection failed; retrying while visible", error)
        if (!reportedError) {
            reportedError = true
            onConnectionError()
        }
        retry()
    }

    private fun retry() {
        releaseConnection()
        if (!started) return
        handler.postDelayed({ connect() }, retryDelayMs)
        retryDelayMs = (retryDelayMs * 2).coerceAtMost(5000L)
    }
}
