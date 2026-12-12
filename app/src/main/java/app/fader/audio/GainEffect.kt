package app.fader.audio

import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.util.Log
import kotlin.math.roundToInt

/** A system-wide gain stage sitting on the device's output mix. */
internal interface GainEffect {
    val name: String

    /** Quietest gain this effect can apply; requests below it are clamped. */
    val floorDb: Float

    fun setGainDb(db: Float)
    fun setEnabled(on: Boolean)

    /** False once another app has taken the effect over or the audio server dropped it. */
    fun isHealthy(): Boolean
    fun release()
}

enum class Backend { DYNAMICS, EQUALIZER }

internal object GainEffects {
    private const val TAG = "Fader"

    /** Session 0 is the output mix: an effect there processes everything headed to the earphones. */
    const val OUTPUT_MIX_SESSION = 0

    /** Above the default of 0, so a media player's own effect on this session can't lock us out. */
    const val PRIORITY = 1000

    /** Gain sent for "silent". Far below anything audible, still a finite number for the effect. */
    const val MUTE_DB = -140f

    /**
     * Opens the best gain stage the device offers. DynamicsProcessing is preferred because its
     * input gain is exact and unbounded; the Equalizer fallback only reaches about -15 dB.
     */
    fun open(only: Backend? = null): GainEffect {
        val attempts = buildList<Pair<String, () -> GainEffect>> {
            if (only != Backend.EQUALIZER) {
                add("DynamicsProcessing" to { DynamicsGain(withPreEq = false) })
                // Some vendor builds reject a configuration with every stage switched off.
                add("DynamicsProcessing+eq" to { DynamicsGain(withPreEq = true) })
            }
            if (only != Backend.DYNAMICS) add("Equalizer" to { EqualizerGain() })
        }
        val errors = StringBuilder()
        for ((label, create) in attempts) {
            try {
                return create()
            } catch (t: Throwable) {
                Log.w(TAG, "$label unavailable: $t")
                errors.append(label).append(": ").append(t.message ?: t.javaClass.simpleName).append("; ")
            }
        }
        throw IllegalStateException(errors.toString().trimEnd(' ', ';'))
    }
}

private class DynamicsGain(withPreEq: Boolean) : GainEffect {
    private val fx: DynamicsProcessing
    override val name = "DynamicsProcessing"
    override val floorDb = GainEffects.MUTE_DB

    init {
        // Only the input gain is used; compressor, limiter and post-EQ stay out of the signal path.
        val config = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_TIME_RESOLUTION,
            2,                                   // widened to the output's real channel count by the framework
            withPreEq, if (withPreEq) 1 else 0,
            false, 0,
            false, 0,
            false,
        ).build()
        fx = DynamicsProcessing(GainEffects.PRIORITY, GainEffects.OUTPUT_MIX_SESSION, config)
        try {
            fx.setInputGainAllChannelsTo(0f)
        } catch (t: Throwable) {
            fx.release()
            throw t
        }
    }

    override fun setGainDb(db: Float) = fx.setInputGainAllChannelsTo(db)

    override fun setEnabled(on: Boolean) {
        fx.enabled = on
    }

    override fun isHealthy() = fx.hasControl() && fx.enabled

    override fun release() = fx.release()
}

private class EqualizerGain : GainEffect {
    private val fx = Equalizer(GainEffects.PRIORITY, GainEffects.OUTPUT_MIX_SESSION)
    private val bands: Int
    private val minMillibel: Int
    override val name = "Equalizer"
    override val floorDb: Float

    init {
        try {
            bands = fx.numberOfBands.toInt()
            minMillibel = fx.bandLevelRange[0].toInt()
            floorDb = minMillibel / 100f
            setGainDb(0f)
        } catch (t: Throwable) {
            fx.release()
            throw t
        }
    }

    // Every band lowered by the same amount is a flat cut.
    override fun setGainDb(db: Float) {
        val level = (db * 100f).roundToInt().coerceIn(minMillibel, 0).toShort()
        for (band in 0 until bands) fx.setBandLevel(band.toShort(), level)
    }

    override fun setEnabled(on: Boolean) {
        fx.enabled = on
    }

    override fun isHealthy() = fx.hasControl() && fx.enabled

    override fun release() = fx.release()
}
