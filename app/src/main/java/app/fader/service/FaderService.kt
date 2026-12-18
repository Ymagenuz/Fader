package app.fader.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.fader.EquivalentVolume
import app.fader.EquivalentVolumes
import app.fader.FaderState
import app.fader.NotificationStyle
import app.fader.Notifications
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
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Keeps the process alive while Fader is on. The gain stage belongs to this process: if the
 * system reclaimed it, the earphones would jump back to full system volume. Running in the
 * foreground with a notification is what tells Android not to do that. The notification takes
 * the style chosen in the settings, see [NotificationStyle].
 */
class FaderService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller by lazy { fader }
    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    private val volumes by lazy { EquivalentVolumes(getSystemService(AudioManager::class.java)) }

    // Android sorts notifications by their time, which a new builder sets to now. Each update
    // would then move the notification among the others, under the finger tapping its bar.
    private val postedAt = System.currentTimeMillis()

    // The same every time, so updates do not ask the system for them again.
    private val quieter by lazy { action(ACTION_QUIETER, 1) }
    private val louder by lazy { action(ACTION_LOUDER, 2) }
    private val turnOff by lazy { action(ACTION_TURN_OFF, 3) }
    private val levels by lazy { List(SEGMENTS) { setLevel(it + 1) } }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(controller.state.value), type)

        scope.launch {
            controller.state
                .map { NotificationContent.of(it, this@FaderService, volumes) }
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
        val content = NotificationContent.of(state, this, volumes)
        if (content.style == NotificationStyle.NONE) return hiddenNotification()
        // The headline is where it plays and how loud, put as a system volume step: the fader's
        // percentage on its own was taken for the volume. Below it, what that comes from.
        val title = when (val v = content.equivalent) {
            EquivalentVolume.Silent -> getString(R.string.notif_headline_silent, content.output)
            is EquivalentVolume.Step -> getString(R.string.notif_headline, content.output, stepText(v))
            EquivalentVolume.BelowFirstStep -> getString(R.string.notif_headline_under, content.output)
            EquivalentVolume.Unknown -> content.output
        }
        val text = getString(R.string.notif_text, content.percent, content.systemVolume, content.systemVolumeMax)
        // Tapping the notification opens the panel over the current app; the main screen is
        // one button further, in the panel. Being an activity, the panel pauses the app in front,
        // and some video apps stop playing then while on the speaker (Douyin does; on headphones
        // it plays on). The level bar and the tile's panel leave that app running.
        val open = PendingIntent.getActivity(
            this, 0, PanelActivity.intent(this), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (content.style == NotificationStyle.ISLAND &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && manager.canPostPromotedNotifications()
        ) {
            return liveUpdate(content, title, text, open)
        }
        return NotificationCompat.Builder(this, Notifications.CHANNEL_RUNNING)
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
            .addAction(0, getString(R.string.notif_action_off), turnOff)
            .build()
    }

    /**
     * The notification as a Live Update, which phones pin at the top of the notification shade
     * and show in the status bar; HyperOS sorts every other notification by time, newest first.
     * A Live Update may not have a layout of its own, so the level is a plain progress bar and
     * the tap targets become buttons.
     */
    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    @SuppressLint("InlinedApi") // The extra's name is copied in; versions before it ignore it.
    private fun liveUpdate(content: NotificationContent, title: String, text: String, open: PendingIntent) =
        Notification.Builder(this, Notifications.CHANNEL_RUNNING)
            .setSmallIcon(R.drawable.ic_stat_fader)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(volumeBar(content))
            // Beside the icon in the status bar.
            .setShortCriticalText(
                when (val v = content.equivalent) {
                    EquivalentVolume.Silent -> "0"
                    is EquivalentVolume.Step -> stepText(v)
                    EquivalentVolume.BelowFirstStep -> "<1"
                    EquivalentVolume.Unknown -> getString(R.string.notif_percent, content.percent)
                }
            )
            // The same as setRequestPromotedOngoing, which only arrived in Android 16's second update.
            .addExtras(Bundle().apply { putBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING, true) })
            .setContentIntent(open)
            .setDeleteIntent(action(ACTION_REPOST, 4))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setWhen(postedAt)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(button(R.drawable.ic_remove, R.string.notif_button_down, quieter))
            .addAction(button(R.drawable.ic_add, R.string.notif_button_up, louder))
            .build()

    /**
     * With no notification chosen. Android has a running app keep one, so this one is in a
     * category of its own for the user to turn off, and Fader keeps running without it. Until
     * then it says so, and a tap on it opens that category. It carries nothing that changes, so it
     * is never redrawn, and swiped away it stays away.
     */
    private fun hiddenNotification(): Notification {
        val text = getString(R.string.notif_hidden_text)
        return NotificationCompat.Builder(this, Notifications.CHANNEL_HIDDEN)
            .setSmallIcon(R.drawable.ic_stat_fader)
            .setContentTitle(getString(R.string.notif_hidden_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 5, Notifications.hiddenSettingsIntent(this),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )
            .setOngoing(true)
            .setWhen(postedAt)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    /**
     * The fader as a health bar: the whole bar, gray, is the system volume, the loudest the fader
     * can play; the amber from its start is the fader's share of it, the percentage of the line
     * below the headline. Each 5% step moves it the same distance. Android draws a progress bar
     * thick up to its progress and thin after it, so the progress is at the end, and the colours
     * split it.
     */
    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    private fun volumeBar(content: NotificationContent): Notification.ProgressStyle {
        val share = content.percent.coerceIn(0, BAR_FULL)
        val segments = listOf(
            share to getColor(R.color.icon_accent),
            BAR_FULL - share to BAR_GRAY,
        ).filter { it.first > 0 }.map { (length, color) -> Notification.ProgressStyle.Segment(length).setColor(color) }
        return Notification.ProgressStyle()
            .setProgressSegments(segments)
            .setProgress(BAR_FULL)
    }

    /** A whole step as it is, one between two steps with a decimal. */
    private fun stepText(step: EquivalentVolume.Step): String =
        if (step.exact) step.value.roundToInt().toString() else String.format(Locale.getDefault(), "%.1f", step.value)

    private fun button(icon: Int, label: Int, intent: PendingIntent) =
        Notification.Action.Builder(
            if (icon != 0) Icon.createWithResource(this, icon) else null,
            getString(label),
            intent,
        ).build()

    /**
     * One line, where it plays, the system volume and the fader, over − and + for small steps
     * around a bar of [SEGMENTS] tap targets that each set the fader to their share of its
     * travel. It shows without the notification being expanded, and nothing it does opens a
     * screen.
     */
    private fun levelBar(content: NotificationContent) =
        RemoteViews(packageName, R.layout.notification_level).apply {
            setTextViewText(R.id.output, content.output)
            setTextViewText(
                R.id.numbers,
                getString(R.string.notif_standard_numbers, content.systemVolume, content.systemVolumeMax, content.percent),
            )
            setOnClickPendingIntent(R.id.quieter, quieter)
            setOnClickPendingIntent(R.id.louder, louder)
            val lit = (content.percent * SEGMENTS + 50) / 100
            SEGMENT_IDS.forEachIndexed { i, id ->
                val step = i + 1
                setImageViewResource(
                    id, if (step <= lit) R.drawable.notification_segment_on else R.drawable.notification_segment_off,
                )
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
        val style: NotificationStyle,
        val percent: Int,
        val output: String,
        /** In the phone's own volume steps, as Fader's main screen shows it too. */
        val systemVolume: Int,
        val systemVolumeMax: Int,
        val equivalent: EquivalentVolume,
    ) {
        companion object {
            /** The notification with no notification chosen, the same whatever happens. */
            private val HIDDEN = NotificationContent(NotificationStyle.NONE, 0, "", 0, 0, EquivalentVolume.Unknown)

            fun of(state: FaderState, context: Context, volumes: EquivalentVolumes): NotificationContent {
                if (state.notificationStyle == NotificationStyle.NONE) return HIDDEN
                // Where the phone's effect cannot go as low as the fader, it stops at its floor.
                val gainDb = if (state.engine.engaged) max(state.gainDb, state.engine.floorDb) else state.gainDb
                return NotificationContent(
                    style = state.notificationStyle,
                    percent = (state.position * 100f).roundToInt(),
                    output = state.output.label(context.resources),
                    systemVolume = state.systemVolume,
                    systemVolumeMax = state.systemVolumeMax,
                    equivalent = if (state.position <= 0f) {
                        EquivalentVolume.Silent
                    } else {
                        volumes.of(state.output, state.systemVolume, state.systemVolumeMax, gainDb)
                    },
                )
            }
        }
    }

    companion object {
        private const val TAG = "Fader"
        private const val NOTIFICATION_ID = 1
        // Android drops a package's notification updates beyond 5 a second.
        private const val NOTIFY_INTERVAL_MS = 250L
        private const val NOTIFICATION_NUDGE = 0.05f
        private const val BAR_FULL = 100
        private const val BAR_GRAY = 0xFF8E96B0.toInt()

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
