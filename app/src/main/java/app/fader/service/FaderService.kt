package app.fader.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.fader.FaderState
import app.fader.PanelActivity
import app.fader.R
import app.fader.fader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Keeps the process alive while Fader is on. The gain stage belongs to this process: if the
 * system reclaimed it, the earphones would jump back to full system volume. Running in the
 * foreground with a visible notification is what tells Android not to do that.
 */
class FaderService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller by lazy { fader }
    private val manager by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW).apply {
                description = getString(R.string.channel_description)
                setShowBadge(false)
            }
        )

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(controller.state.value), type)

        scope.launch {
            controller.state
                .map { NotificationContent.of(it, this@FaderService) }
                .distinctUntilChanged()
                .conflate()
                .collect {
                    manager.notify(NOTIFICATION_ID, buildNotification(controller.state.value))
                    // Android drops updates that arrive faster than a few per second.
                    delay(NOTIFY_INTERVAL_MS)
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_LOUDER -> controller.nudge(NOTIFICATION_NUDGE)
            ACTION_QUIETER -> controller.nudge(-NOTIFICATION_NUDGE)
            ACTION_TURN_OFF -> controller.setEnabled(false)
        }
        if (!controller.state.value.enabled) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_REPOST) {
            // From Android 14 on, a foreground service's notification can be swiped away and the
            // service carries on without it. Fader is turned off only from its own controls, so
            // while it is on the notification goes straight back.
            manager.notify(NOTIFICATION_ID, buildNotification(controller.state.value))
        }
        // If the process is killed anyway, come back and re-apply the saved level.
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun buildNotification(state: FaderState): Notification {
        val content = NotificationContent.of(state, this)
        val title = if (content.percent == 0) {
            getString(R.string.notif_title_silent)
        } else {
            getString(R.string.notif_title, content.percent)
        }
        val text = getString(R.string.status_active_on, content.output)
        // Tapping the notification opens the panel over the current app; the main screen is
        // one button further, in the panel. Being an activity, the panel pauses the app in front,
        // and some video apps stop playing then while on the speaker (Douyin does; on headphones
        // it plays on). The Quieter and Louder buttons below and the tile's panel leave that app
        // running.
        val open = PendingIntent.getActivity(
            this, 0, PanelActivity.intent(this), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_fader)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setDeleteIntent(action(ACTION_REPOST, 4))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(R.drawable.ic_remove, getString(R.string.notif_action_down), action(ACTION_QUIETER, 1))
            .addAction(R.drawable.ic_add, getString(R.string.notif_action_up), action(ACTION_LOUDER, 2))
            .addAction(0, getString(R.string.notif_action_off), action(ACTION_TURN_OFF, 3))
            .build()
    }

    private fun action(action: String, requestCode: Int): PendingIntent = PendingIntent.getService(
        this,
        requestCode,
        Intent(this, FaderService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Exactly what the notification shows, so it is only redrawn when that changes. */
    private data class NotificationContent(val percent: Int, val output: String) {
        companion object {
            fun of(state: FaderState, context: Context) = NotificationContent(
                percent = (state.position * 100f).roundToInt(),
                output = state.output.label(context.resources),
            )
        }
    }

    companion object {
        private const val TAG = "Fader"
        private const val CHANNEL_ID = "running"
        private const val NOTIFICATION_ID = 1
        private const val NOTIFY_INTERVAL_MS = 350L
        private const val NOTIFICATION_NUDGE = 0.05f

        private const val ACTION_LOUDER = "app.fader.action.LOUDER"
        private const val ACTION_QUIETER = "app.fader.action.QUIETER"
        private const val ACTION_TURN_OFF = "app.fader.action.TURN_OFF"
        private const val ACTION_REPOST = "app.fader.action.REPOST"

        fun start(context: Context) = start(context, null)

        /** Puts the notification up again, for when notifications have just been allowed. */
        fun repost(context: Context) = start(context, ACTION_REPOST)

        private fun start(context: Context, action: String?) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, FaderService::class.java).setAction(action))
            } catch (e: RuntimeException) {
                // Android refuses foreground starts from the background in some situations.
                // The trim still applies while the process lives; opening the app starts it properly.
                Log.w(TAG, "could not start foreground service: $e")
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FaderService::class.java))
        }
    }
}
