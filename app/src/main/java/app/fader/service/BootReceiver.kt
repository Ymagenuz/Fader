package app.fader.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.fader.fader

/** Brings Fader back after a reboot or an app update if it was on before. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                if (context.fader.state.value.enabled) FaderService.start(context)
        }
    }
}
