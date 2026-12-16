package app.fader

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

/**
 * Some phones freeze apps in the background even while they run a foreground service. HyperOS
 * does, and drops what happens in the meantime: Fader then misses that the sound moved to another
 * output, so that output plays without its own level and the notification keeps showing the old
 * one. Only the user can lift this, with the app's battery setting.
 */
object BackgroundLimits {

    /** Whether the user has exempted Fader. HyperOS reports its "No restrictions" here as well. */
    fun lifted(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    /** Opens where the user can: a yes or no question on most phones, the app's battery page on HyperOS. */
    @SuppressLint("BatteryLife") // Google Play allows it only for some apps; Fader is not on it.
    fun askToLift(context: Context) {
        val request = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.fromParts("package", context.packageName, null),
        )
        try {
            context.startActivity(request)
        } catch (e: ActivityNotFoundException) {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }
}
