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
     * Opens the best gain stage the device offers. DynamicsProcessing is preferred because it
     * can apply an exact gain of any depth; the Equalizer fallback is coarse, only reaches
     * about -15 dB and is not guaranteed to be flat.
     */
    fun open(only: Backend? = null): GainEffect {
        val attempts = buildList<Pair<String, () -> GainEffect>> {
            if (only != Backend.EQUALIZER) add("DynamicsProcessing" to { DynamicsGain() })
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

/**
 * DynamicsProcessing used as a plain volume control.
 *
 * Two things here look redundant and are not. Both come from measuring the level written to
 * the Bluetooth output on a Xiaomi 17 (HyperOS 4, Android 17) from 40 Hz to 20 kHz:
 *
 * - Every stage is declared in use and set to pass the signal through. With stages left out,
 *   the effect was neither flat nor accurate: its input gain cut bass by twice the requested
 *   decibels and left treble untouched, and at 0 dB it still took 1.5 dB off 40 Hz.
 * - The gain goes on the limiter's post gain. In the platform's implementation that is the one
 *   gain applied to the whole spectrum whatever the band layout, and it measured exact.
 */
private class DynamicsGain : GainEffect {
    private val fx: DynamicsProcessing
    private val limiter = neutralLimiter()
    override val name = "DynamicsProcessing"
    override val floorDb = GainEffects.MUTE_DB

    init {
        val eq = DynamicsProcessing.Eq(true, true, 1).apply {
            setBand(0, DynamicsProcessing.EqBand(true, FULL_BAND_HZ, 0f))
        }
        val mbc = DynamicsProcessing.Mbc(true, true, 1).apply { setBand(0, neutralMbcBand()) }
        val config = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_TIME_RESOLUTION,
            CHANNELS,
            true, 1,    // pre-EQ
            true, 1,    // multiband compressor
            true, 1,    // post-EQ
            true,       // limiter
        )
            .setInputGainAllChannelsTo(0f)
            .setPreEqAllChannelsTo(eq)
            .setMbcAllChannelsTo(mbc)
            .setPostEqAllChannelsTo(eq)
            .setLimiterAllChannelsTo(limiter)
            .build()
        fx = DynamicsProcessing(GainEffects.PRIORITY, GainEffects.OUTPUT_MIX_SESSION, config)
    }

    override fun setGainDb(db: Float) {
        limiter.postGain = db
        fx.setLimiterAllChannelsTo(limiter)
    }

    override fun setEnabled(on: Boolean) {
        fx.enabled = on
    }

    override fun isHealthy() = fx.hasControl() && fx.enabled

    override fun release() = fx.release()

    private companion object {
        const val CHANNELS = 2

        /** Top of the framework's own default band layout, and below Nyquist at 44.1 kHz. */
        const val FULL_BAND_HZ = 20_000f

        // Ratio 1 and an unreachable noise gate: the compressor never changes the level.
        fun neutralMbcBand() = DynamicsProcessing.MbcBand(
            true, FULL_BAND_HZ,
            3f, 80f,        // attack, release (ms)
            1f, 0f, 0f,     // ratio, threshold, knee
            -140f, 1f,      // noise gate threshold, expander ratio
            0f, 0f,         // pre gain, post gain
        )

        // Ratio 1: the limiter never limits, which leaves only its post gain.
        fun neutralLimiter() = DynamicsProcessing.Limiter(
            true, true, 0,  // in use, enabled, link group
            1f, 60f,        // attack, release (ms)
            1f, 0f,         // ratio, threshold
            0f,             // post gain
        )
    }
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
