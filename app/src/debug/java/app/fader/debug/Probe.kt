package app.fader.debug

import android.media.audiofx.DynamicsProcessing
import android.util.Log

/**
 * Applies a gain through one specific knob of DynamicsProcessing, bypassing the app's engine,
 * so each configuration's real behaviour on a device can be measured on its own. Turn Fader
 * off first: two handles on the output mix share one effect instance.
 *
 * A mode is `<stages>:<knob>`.
 * Stages, any of: `e` pre-EQ, `m` multiband compressor, `p` post-EQ, `l` limiter (all set
 * neutral), or `-` for none.
 * Knob: `input`, `preeq`, `posteq`, `mbcpre`, `mbcpost`, `limiter`.
 */
internal object Probe {
    private const val TAG = "Fader"
    private const val FULL_BAND_HZ = 20_000f

    private var fx: DynamicsProcessing? = null
    private var mode: String? = null

    @Synchronized
    fun apply(newMode: String, db: Float) {
        if (newMode == "off") {
            close()
            return
        }
        try {
            val stages = newMode.substringBefore(':')
            val knob = newMode.substringAfter(':')
            if (mode != newMode) {
                close()
                fx = open(stages)
                mode = newMode
            }
            val effect = fx ?: return
            when (knob) {
                "input" -> effect.setInputGainAllChannelsTo(db)
                "preeq" -> effect.setPreEqBandAllChannelsTo(0, eqBand(db))
                "posteq" -> effect.setPostEqBandAllChannelsTo(0, eqBand(db))
                "mbcpre" -> effect.setMbcBandAllChannelsTo(0, mbcBand(preGainDb = db))
                "mbcpost" -> effect.setMbcBandAllChannelsTo(0, mbcBand(postGainDb = db))
                "limiter" -> effect.setLimiterAllChannelsTo(limiter(db))
                else -> error("unknown knob $knob")
            }
            effect.enabled = true
            Log.i(TAG, "probe $newMode = $db dB (channels ${effect.channelCount})")
        } catch (t: Throwable) {
            Log.w(TAG, "probe $newMode failed: $t")
            close()
        }
    }

    private fun open(stages: String): DynamicsProcessing {
        val preEq = 'e' in stages
        val mbc = 'm' in stages
        val postEq = 'p' in stages
        val limiter = 'l' in stages
        val config = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_TIME_RESOLUTION, 2,
            preEq, if (preEq) 1 else 0,
            mbc, if (mbc) 1 else 0,
            postEq, if (postEq) 1 else 0,
            limiter,
        ).build()
        val effect = DynamicsProcessing(2000, 0, config)
        // Start every stage from a neutral setting so only the probed knob moves the level.
        if (preEq) effect.setPreEqBandAllChannelsTo(0, eqBand(0f))
        if (mbc) effect.setMbcBandAllChannelsTo(0, mbcBand())
        if (postEq) effect.setPostEqBandAllChannelsTo(0, eqBand(0f))
        if (limiter) effect.setLimiterAllChannelsTo(limiter(0f))
        return effect
    }

    private fun eqBand(gainDb: Float) = DynamicsProcessing.EqBand(true, FULL_BAND_HZ, gainDb)

    // Ratio 1 and no gate: the compressor passes the signal straight through, leaving only its gains.
    private fun mbcBand(preGainDb: Float = 0f, postGainDb: Float = 0f) = DynamicsProcessing.MbcBand(
        true, FULL_BAND_HZ, 3f, 80f, 1f, 0f, 0f, -140f, 1f, preGainDb, postGainDb,
    )

    private fun limiter(postGainDb: Float) = DynamicsProcessing.Limiter(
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
