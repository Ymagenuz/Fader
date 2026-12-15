package app.fader.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.fader.EqSettings
import app.fader.audio.Backend
import app.fader.audio.Eq
import app.fader.audio.GainEffects
import app.fader.fader
import java.util.Locale

/**
 * Remote control for automated checks; exists only in debug builds.
 *
 *     adb shell am broadcast -n app.fader/.debug.DebugReceiver \
 *         --ez enabled true --ef position 0.5 \
 *         --ez eq true --es eqGains 0,0,6,0,0,0,0,0,0,0 --ef curveAt 125 \
 *         --es tone on --ef toneDb -30 --ef toneHz 1000 --es backend eq --ef frameMs 20
 *
 * Every extra is optional, and settings apply to the output media is playing on. `eqGains`
 * takes one dB value per band, 31 Hz to 16 kHz. `curveAt` puts in the broadcast's result data
 * the level the equalizer should leave at that frequency, headroom included, for comparing
 * with a measurement. `tone` plays a steady sine as ordinary media so the level leaving the
 * phone can be read back from `dumpsys media.audio_flinger`. `probe` + `probeDb` drive a
 * single DynamicsProcessing knob directly (see [Probe]); use it with Fader switched off.
 * `frameMs` sets DynamicsProcessing's frame duration with the equalizer, and `faderFrameMs`
 * without it, for the next time the stage opens; send `backend auto` with it to reopen at once.
 */
class DebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val controller = context.fader
        if (intent.hasExtra("position")) controller.setPosition(intent.getFloatExtra("position", 1f))
        if (intent.hasExtra("eq") || intent.hasExtra("eqGains")) {
            val current = controller.state.value.eq
            val gains = intent.getStringExtra("eqGains")
                ?.split(',')
                ?.map { it.trim().toFloat() }
                ?: current.gains
            controller.setEq(EqSettings(enabled = intent.getBooleanExtra("eq", current.enabled), gains = gains))
        }
        if (intent.hasExtra("enabled")) controller.setEnabled(intent.getBooleanExtra("enabled", false))
        if (intent.hasExtra("frameMs")) {
            // Takes effect when the stage is opened again, which "backend" forces.
            GainEffects.frameDurationMs = intent.getFloatExtra("frameMs", GainEffects.frameDurationMs)
        }
        if (intent.hasExtra("faderFrameMs")) {
            GainEffects.faderFrameDurationMs = intent.getFloatExtra("faderFrameMs", GainEffects.faderFrameDurationMs)
        }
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

        if (intent.hasExtra("curveAt")) {
            val eq = controller.state.value.eq
            val hz = intent.getFloatExtra("curveAt", 1000f)
            val db = if (eq.enabled) Eq.targets(eq.gains, floatArrayOf(hz))[0] else 0f
            resultData = String.format(Locale.ROOT, "%.2f", db)
        }

        Log.i("Fader", "debug: ${controller.state.value}")
    }
}
