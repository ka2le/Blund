package dev.kalle.bedtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

/** Keeps the existing queue and motion sensors available after Media3's paused foreground timeout. */
@UnstableApi
class NightMotionService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var controller: ListenableFuture<MediaController>? = null
    private var displayedHours: MotionHours? = null
    private val app get() = application as BedtimeApp
    private val checkHours = object : Runnable {
        override fun run() {
            if (!wanted(app)) { stopSelf(); return }
            if (displayedHours != app.motionSettings.state.value.hours) showNotification()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, uiText("Night motion", "Rörelsestyrning nattetid"), NotificationManager.IMPORTANCE_LOW)
            .apply { setSound(null, null); enableVibration(false); setShowBadge(false) })
        showNotification()
        app.nightMotionActive = true
        // An in-process controller retains PlaybackService and its paused queue past the media timeout.
        val connection = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java)))
            .buildAsync()
        controller = connection
        connection.addListener({
            runCatching { connection.get() }.onFailure {
                android.util.Log.w("Blund", "Night motion could not retain the media session", it)
                stopSelf()
            }
        }, mainExecutor)
        app.motionLab.value?.refreshEnvironment()
        handler.post(checkHours)
    }

    private fun showNotification() {
        val hours = app.motionSettings.state.value.hours
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_blund_eye).setContentTitle(uiText("Night motion", "Rörelsestyrning nattetid"))
            .setContentText(if (hours.start == hours.end) uiText("All day", "Hela dygnet") else "${clockTimeLabel(hours.start)}–${clockTimeLabel(hours.end)}")
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(ID, notification)
        displayedHours = hours
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        controller?.let(MediaController::releaseFuture)
        app.nightMotionActive = false
        app.motionLab.value?.refreshEnvironment()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "night-motion"
        private const val ID = 2208
        internal fun wanted(app: BedtimeApp): Boolean = app.motionSettings.state.value.let {
            it.enabled && it.rules.any { rule -> rule.enabled } && it.hours.containsNow() &&
                app.playback.value?.motionEligible == true
        }
    }
}
