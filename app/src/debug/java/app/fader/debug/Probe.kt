package app.fader.debug

import android.media.audiofx.DynamicsProcessing
import android.util.Log
import kotlin.math.pow

/**
 * Applies a gain through one specific knob of DynamicsProcessing, bypassing the app's engine,
 * so each configuration's real behaviour on a device can be measured on its own. Turn Fader
 * off first: two handles on the output mix share one effect instance.
 *
 * A mode is `<stages>:<knob>[:<variant>]`.
 *
 * Stages, any of: `e` pre-EQ, `m` multiband compressor, `p` post-EQ, `l` limiter (all set
 * neutral), or `-` for none. `e`, `m` and `p` may be followed by a band count, for that many
 * bands spread evenly on a log scale from 20 Hz to 20 kHz; one band otherwise.
 *
 * Knob: `input` or `limiter`; `preeq`, `posteq`, `mbcpre` or `mbcpost`, which set every band of
 * their stage one by one, or with a band number after them (`preeq4`) that band alone;
 * `preeqall` and `posteqall`, which send the whole EQ stage at once; `preeqcfg`, which builds the
 * pre-EQ gain into the configuration the effect is created with, recreating it on every change.
 *
 * Variant: `t` favour time resolution or `f` favour frequency resolution, which may be followed by
 * the preferred frame duration in ms (`f30`); the platform picks the block size from it.
 */
internal object Probe {
    private const val TAG = "Fader"
    private const val FULL_BAND_HZ = 20_000f

    private var fx: DynamicsProcessing? = null
    private var mode: String? = null
    private var preEqBands = 1
    private var mbcBands = 1
    private var postEqBands = 1

    private val KNOB = Regex("([a-z]+?)([0-9]*)")

    @Synchronized
    fun apply(newMode: String, db: Float) {
        if (newMode == "off") {
            close()
            return
        }
        try {
            val parts = newMode.split(':')
            val stages = parts[0]
            val variantSpec = parts.getOrElse(2) { "t" }
            val variant = if (variantSpec.startsWith("f")) {
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION
            } else {
                DynamicsProcessing.VARIANT_FAVOR_TIME_RESOLUTION
            }
            val frameMs = variantSpec.drop(1).toFloatOrNull()
            val match = KNOB.matchEntire(parts.getOrElse(1) { "" }) ?: error("bad knob in $newMode")
            val knob = match.groupValues[1]
            val only = match.groupValues[2].toIntOrNull()
            if (mode != newMode || knob == "preeqcfg") {
                close()
                fx = open(stages, variant, frameMs, preEqDb = if (knob == "preeqcfg") db else 0f)
                mode = newMode
            }
            val effect = fx ?: return
            fun bands(count: Int) = only?.let { listOf(it) } ?: (0 until count).toList()
            when (knob) {
                "input" -> effect.setInputGainAllChannelsTo(db)
                "limiter" -> effect.setLimiterAllChannelsTo(limiter(db))
                "preeq" -> for (b in bands(preEqBands)) effect.setPreEqBandAllChannelsTo(b, eqBand(b, preEqBands, db))
                "posteq" -> for (b in bands(postEqBands)) effect.setPostEqBandAllChannelsTo(b, eqBand(b, postEqBands, db))
                "mbcpre" -> for (b in bands(mbcBands)) effect.setMbcBandAllChannelsTo(b, mbcBand(b, mbcBands, preGainDb = db))
                "mbcpost" -> for (b in bands(mbcBands)) effect.setMbcBandAllChannelsTo(b, mbcBand(b, mbcBands, postGainDb = db))
                "preeqall" -> effect.setPreEqAllChannelsTo(eq(preEqBands, db))
                "posteqall" -> effect.setPostEqAllChannelsTo(eq(postEqBands, db))
                "preeqcfg" -> Unit
                else -> error("unknown knob $knob")
            }
            effect.enabled = true
            Log.i(TAG, "probe $newMode = $db dB (channels ${effect.channelCount})")
        } catch (t: Throwable) {
            Log.w(TAG, "probe $newMode failed: $t")
            close()
        }
    }

    private fun open(stages: String, variant: Int, frameMs: Float?, preEqDb: Float): DynamicsProcessing {
        fun count(stage: Char) = Regex("$stage([0-9]*)").find(stages)?.groupValues?.get(1)?.toIntOrNull() ?: 1
        val preEq = 'e' in stages
        val mbc = 'm' in stages
        val postEq = 'p' in stages
        val limiter = 'l' in stages
        preEqBands = count('e')
        mbcBands = count('m')
        postEqBands = count('p')
        val builder = DynamicsProcessing.Config.Builder(
            variant, 2,
            preEq, if (preEq) preEqBands else 0,
            mbc, if (mbc) mbcBands else 0,
            postEq, if (postEq) postEqBands else 0,
            limiter,
        )
        if (frameMs != null) builder.setPreferredFrameDuration(frameMs)
        // Start every stage from a neutral setting so only the probed knob moves the level.
        if (preEq) builder.setPreEqAllChannelsTo(eq(preEqBands, preEqDb))
        if (mbc) {
            builder.setMbcAllChannelsTo(
                DynamicsProcessing.Mbc(true, true, mbcBands).apply {
                    for (b in 0 until mbcBands) setBand(b, mbcBand(b, mbcBands))
                }
            )
        }
        if (postEq) builder.setPostEqAllChannelsTo(eq(postEqBands, 0f))
        if (limiter) builder.setLimiterAllChannelsTo(limiter(0f))
        return DynamicsProcessing(2000, 0, builder.build())
    }

    /** Upper edge of band [band] of [count]: evenly spread on a log scale, the last at 20 kHz. */
    private fun edge(band: Int, count: Int) = if (count == 1) FULL_BAND_HZ else 20f * 1000f.pow((band + 1f) / count)

    private fun eqBand(band: Int, count: Int, gainDb: Float) =
        DynamicsProcessing.EqBand(true, edge(band, count), gainDb)

    private fun eq(count: Int, gainDb: Float) = DynamicsProcessing.Eq(true, true, count).apply {
        for (b in 0 until count) setBand(b, eqBand(b, count, gainDb))
    }

    // Ratio 1 and no gate: the compressor passes the signal straight through, leaving only its gains.
    private fun mbcBand(band: Int, count: Int, preGainDb: Float = 0f, postGainDb: Float = 0f) =
        DynamicsProcessing.MbcBand(true, edge(band, count), 3f, 80f, 1f, 0f, 0f, -140f, 1f, preGainDb, postGainDb)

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
