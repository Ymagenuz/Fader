package app.fader.debug

import android.media.audiofx.DynamicsProcessing
import android.util.Log

/**
 * Applies a gain through one specific knob of DynamicsProcessing, bypassing the app's engine,
 * so each knob's real behaviour on a device can be measured on its own. Turn Fader off first:
 * two handles on the output mix share one effect instance.
 */
internal object Probe {
    private const val TAG = "Fader"
    private const val FULL_BAND_HZ = 24_000f

    private var fx: DynamicsProcessing? = null
    private var mode: String? = null

    @Synchronized
    fun apply(newMode: String, db: Float) {
        if (newMode == "off") {
            close()
            return
        }
        try {
            if (mode != newMode) {
                close()
                fx = open(newMode)
                mode = newMode
            }
            val effect = fx ?: return
            when (newMode) {
                "input", "input_eq" -> effect.setInputGainAllChannelsTo(db)
                "preeq" -> effect.setPreEqBandAllChannelsTo(0, DynamicsProcessing.EqBand(true, FULL_BAND_HZ, db))
                "posteq" -> effect.setPostEqBandAllChannelsTo(0, DynamicsProcessing.EqBand(true, FULL_BAND_HZ, db))
                "mbc" -> effect.setMbcBandAllChannelsTo(0, flatMbcBand(db))
                "limiter" -> effect.setLimiterAllChannelsTo(flatLimiter(db))
            }
            effect.enabled = true
            Log.i(TAG, "probe $newMode = $db dB (channels ${effect.channelCount})")
        } catch (t: Throwable) {
            Log.w(TAG, "probe $newMode failed: $t")
            close()
        }
    }

    private fun open(newMode: String): DynamicsProcessing {
        val preEq = newMode == "preeq" || newMode == "input_eq"
        val postEq = newMode == "posteq"
        val mbc = newMode == "mbc"
        val limiter = newMode == "limiter"
        val config = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_TIME_RESOLUTION, 2,
            preEq, if (preEq) 1 else 0,
            mbc, if (mbc) 1 else 0,
            postEq, if (postEq) 1 else 0,
            limiter,
        ).build()
        val effect = DynamicsProcessing(2000, 0, config)
        // Start every stage from a neutral setting so only the probed knob moves the level.
        if (preEq) effect.setPreEqBandAllChannelsTo(0, DynamicsProcessing.EqBand(true, FULL_BAND_HZ, 0f))
        if (postEq) effect.setPostEqBandAllChannelsTo(0, DynamicsProcessing.EqBand(true, FULL_BAND_HZ, 0f))
        if (mbc) effect.setMbcBandAllChannelsTo(0, flatMbcBand(0f))
        if (limiter) effect.setLimiterAllChannelsTo(flatLimiter(0f))
        return effect
    }

    // Ratio 1 and no gate: the compressor passes the signal straight through, leaving only post-gain.
    private fun flatMbcBand(postGainDb: Float) = DynamicsProcessing.MbcBand(
        true, FULL_BAND_HZ, 3f, 80f, 1f, 0f, 0f, -140f, 1f, 0f, postGainDb,
    )

    private fun flatLimiter(postGainDb: Float) = DynamicsProcessing.Limiter(
        true, true, 0, 1f, 60f, 1f, 0f, postGainDb,
    )

    private fun close() {
        try {
            fx?.release()
        } catch (_: Throwable) {
        }
        fx = null
        mode = null
    }
}
