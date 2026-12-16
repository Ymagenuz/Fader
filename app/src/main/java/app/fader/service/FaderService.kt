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
import android.widget.RemoteViews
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

    // Android sorts notifications by their time, which a new builder sets to now. Each update
    // would then move the notification among the others, under the finger tapping its bar.
    private val postedAt = System.currentTimeMillis()

    // The same every time, so updates do not ask the system for them again.
    private val quieter by lazy { action(ACTION_QUIETER, 1) }
    private val louder by lazy { action(ACTION_LOUDER, 2) }
    private val levels by lazy { List(SEGMENTS) { setLevel(it + 1) } }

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
                    delay(NOTIFY_INTERVAL_MS)
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A tap on the notification may be what woke this process from being frozen. The change
        // it asks for has to go to the output that is playing now.
        controller.refresh()
        when (intent?.action) {
            ACTION_LOUDER -> controller.nudge(NOTIFICATION_NUDGE)
            ACTION_QUIETER -> controller.nudge(-NOTIFICATION_NUDGE)
            ACTION_SET_LEVEL -> if (intent.hasExtra(EXTRA_LEVEL)) controller.setPosition(intent.getFloatExtra(EXTRA_LEVEL, 1f))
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
        val text = getString(R.string.notif_text, content.output, content.systemVolume, content.systemVolumeMax)
        // Tapping the notification opens the panel over the current app; the main screen is
        // one button further, in the panel. Being an activity, the panel pauses the app in front,
        // and some video apps stop playing then while on the speaker (Douyin does; on headphones
        // it plays on). The level bar and the tile's panel leave that app running.
        val open = PendingIntent.getActivity(
            this, 0, PanelActivity.intent(this), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_fader)
            // The title and text stand in where the level bar is not shown, and are what
            // screen readers announce.
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(levelBar(content))
            .setContentIntent(open)
            .setDeleteIntent(action(ACTION_REPOST, 4))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setWhen(postedAt)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(R.string.notif_action_off), action(ACTION_TURN_OFF, 3))
            .build()
    }

    /**
     * − and + for small steps around a bar of [SEGMENTS] tap targets that each set the fader to
     * their share of its travel. It shows without the notification being expanded, and nothing
     * it does opens a screen.
     */
    private fun levelBar(content: NotificationContent) = RemoteViews(packageName, R.layout.notification_level).apply {
        setTextViewText(R.id.level, getString(R.string.notif_level, content.percent, content.output))
        setTextViewText(
            R.id.system_volume,
            getString(R.string.notif_system_volume, content.systemVolume, content.systemVolumeMax),
        )
        setOnClickPendingIntent(R.id.quieter, quieter)
        setOnClickPendingIntent(R.id.louder, louder)
        val lit = (content.percent * SEGMENTS + 50) / 100
        SEGMENT_IDS.forEachIndexed { i, id ->
            val step = i + 1
            setImageViewResource(id, if (step <= lit) R.drawable.notification_segment_on else R.drawable.notification_segment_off)
            setOnClickPendingIntent(id, levels[i])
            setContentDescription(id, getString(R.string.notif_level_set, step * 100 / SEGMENTS))
        }
    }

    private fun action(action: String, requestCode: Int): PendingIntent = PendingIntent.getService(
        this,
        requestCode,
        Intent(this, FaderService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun setLevel(step: Int): PendingIntent = PendingIntent.getService(
        this,
        SEGMENT_REQUEST_CODE + step,
        Intent(this, FaderService::class.java)
            .setAction(ACTION_SET_LEVEL)
            .putExtra(EXTRA_LEVEL, step.toFloat() / SEGMENTS),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Exactly what the notification shows, so it is only redrawn when that changes. */
    private data class NotificationContent(
        val percent: Int,
        val output: String,
        val systemVolume: Int,
        val systemVolumeMax: Int,
    ) {
        companion object {
            fun of(state: FaderState, context: Context) = NotificationContent(
                percent = (state.position * 100f).roundToInt(),
                output = state.output.label(context.resources),
                systemVolume = state.systemVolume,
                systemVolumeMax = state.systemVolumeMax,
            )
        }
    }

    companion object {
        private const val TAG = "Fader"
        private const val CHANNEL_ID = "running"
        private const val NOTIFICATION_ID = 1
        // Android drops a package's notification updates beyond 5 a second.
        private const val NOTIFY_INTERVAL_MS = 250L
        private const val NOTIFICATION_NUDGE = 0.05f

        private const val ACTION_LOUDER = "app.fader.action.LOUDER"
        private const val ACTION_QUIETER = "app.fader.action.QUIETER"
        private const val ACTION_TURN_OFF = "app.fader.action.TURN_OFF"
        private const val ACTION_REPOST = "app.fader.action.REPOST"
        private const val ACTION_SET_LEVEL = "app.fader.action.SET_LEVEL"
        private const val EXTRA_LEVEL = "level"

        private const val SEGMENTS = 10
        private const val SEGMENT_REQUEST_CODE = 10
        private val SEGMENT_IDS = intArrayOf(
            R.id.segment1, R.id.segment2, R.id.segment3, R.id.segment4, R.id.segment5,
            R.id.segment6, R.id.segment7, R.id.segment8, R.id.segment9, R.id.segment10,
        )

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
