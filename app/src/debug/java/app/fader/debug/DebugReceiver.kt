package app.fader.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.fader.audio.Backend
import app.fader.fader

/**
 * Remote control for automated checks; exists only in debug builds.
 *
 *     adb shell am broadcast -n app.fader/.debug.DebugReceiver \
 *         --ez enabled true --ef position 0.5 --ez btOnly false \
 *         --es tone on --ef toneDb -30 --ef toneHz 1000 --es backend eq
 *
 * Every extra is optional. `tone` plays a steady sine as ordinary media so the level leaving
 * the phone can be read back from `dumpsys media.audio_flinger`. `probe` + `probeDb` drive a
 * single DynamicsProcessing knob directly (see [Probe]); use it with Fader switched off.
 */
class DebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val controller = context.fader
        if (intent.hasExtra("btOnly")) controller.setBluetoothOnly(intent.getBooleanExtra("btOnly", true))
        if (intent.hasExtra("position")) controller.setPosition(intent.getFloatExtra("position", 1f))
        if (intent.hasExtra("enabled")) controller.setEnabled(intent.getBooleanExtra("enabled", false))
        when (intent.getStringExtra("backend")) {
            "eq" -> controller.restrictBackend(Backend.EQUALIZER)
            "dp" -> controller.restrictBackend(Backend.DYNAMICS)
            "auto" -> controller.restrictBackend(null)
        }

        TestTone.set(
            levelDb = if (intent.hasExtra("toneDb")) intent.getFloatExtra("toneDb", -30f) else null,
            hz = if (intent.hasExtra("toneHz")) intent.getFloatExtra("toneHz", 1000f) else null,
        )
        when (intent.getStringExtra("tone")) {
            "on" -> TestTone.start()
            "off" -> TestTone.stop()
        }

        intent.getStringExtra("probe")?.let { Probe.apply(it, intent.getFloatExtra("probeDb", 0f)) }

        Log.i("Fader", "debug: ${controller.state.value}")
    }
}
