package app.fader

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings

/** How Fader shows that it is on, chosen in its settings. */
enum class NotificationStyle {
    /**
     * A Live Update (Android 16 and later): pinned at the top of the notification shade, with the
     * volume in the status bar. HyperOS shows it in its Super Island. Where the phone has no Live
     * Updates, or the user turned them off for Fader, it is [STANDARD].
     */
    ISLAND,

    /** An ordinary notification, sorted with the others, with a bar to tap for a level. */
    STANDARD,

    /**
     * Nothing to see; the tile and the app control Fader. Android has a running app keep a
     * notification, so Fader posts one in a category of its own, which the user turns off.
     */
    NONE;

    companion object {
        fun named(name: String?): NotificationStyle = entries.firstOrNull { it.name == name } ?: ISLAND
    }
}

/** What the phone lets each [NotificationStyle] do. It can change in the system settings at any time. */
data class NotificationSupport(
    /** The phone has Live Updates. */
    val islandAvailable: Boolean = false,
    /** The user has not turned Live Updates off for Fader. */
    val islandAllowed: Boolean = true,
    /** The notification for [NotificationStyle.NONE] does not show: its category is off, or all of Fader's are. */
    val hidden: Boolean = false,
) {
    /** The style the notification has with [chosen]: a Live Update needs the phone to have them. */
    fun shown(chosen: NotificationStyle): NotificationStyle =
        if (chosen == NotificationStyle.ISLAND && !islandAvailable) NotificationStyle.STANDARD else chosen
}

object Notifications {
    /** The notification with the level: [NotificationStyle.ISLAND] and [NotificationStyle.STANDARD]. */
    const val CHANNEL_RUNNING = "running"

    /** The notification of [NotificationStyle.NONE], there to be turned off. */
    const val CHANNEL_HIDDEN = "hidden"

    fun createChannels(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                NotificationChannel(
                    CHANNEL_RUNNING, context.getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = context.getString(R.string.channel_description)
                    setShowBadge(false)
                },
                // Android raises it to low importance the first time it carries a running app's
                // notification; from then on it stays as the user sets it.
                NotificationChannel(
                    CHANNEL_HIDDEN, context.getString(R.string.channel_hidden_name), NotificationManager.IMPORTANCE_MIN,
                ).apply {
                    description = context.getString(R.string.channel_hidden_description)
                    setShowBadge(false)
                },
            )
        )
    }

    fun support(context: Context): NotificationSupport {
        val manager = context.getSystemService(NotificationManager::class.java)
        val island = Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA
        return NotificationSupport(
            islandAvailable = island,
            islandAllowed = !island || manager.canPostPromotedNotifications(),
            hidden = !manager.areNotificationsEnabled() ||
                manager.getNotificationChannel(CHANNEL_HIDDEN)?.importance == NotificationManager.IMPORTANCE_NONE,
        )
    }

    /** Where the user lets Fader post Live Updates. */
    @SuppressLint("InlinedApi") // Only offered where Live Updates exist.
    fun openIslandSettings(context: Context) = open(
        context,
        Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
    )

    /** Where the user turns off the notification of [NotificationStyle.NONE]. */
    fun openHiddenSettings(context: Context) = open(context, hiddenSettingsIntent(context))

    fun hiddenSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL_HIDDEN)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Opens [intent], or Fader's notification settings where the phone has no such page. */
    private fun open(context: Context, intent: Intent) {
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
