package app.fader.audio

import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.util.Log
import kotlin.math.pow
import kotlin.math.roundToInt

/** A system-wide gain stage, with an equalizer, sitting on the device's output mix. */
internal interface GainEffect {
    val name: String
    val backend: Backend

    /** Quietest gain this effect can apply; requests below it are clamped. */
    val floorDb: Float

    /**
     * Frequencies at which this stage shapes the sound, one per equalizer band it has.
     * Empty when it cannot equalize.
     */
    val eqCentersHz: FloatArray

    val equalizes: Boolean get() = eqCentersHz.isNotEmpty()

    fun setGainDb(db: Float)

    /** Sets equalizer band [index] (see [eqCentersHz]) to [db], on top of the gain. */
    fun setEqBand(index: Int, db: Float)

    fun setEnabled(on: Boolean)

    /** False once another app has taken the effect over or the audio server dropped it. */
    fun isHealthy(): Boolean
    fun release()
}

enum class Backend { DYNAMICS, EQUALIZER }

internal object GainEffects {
    private const val TAG = "Fader"

    /** Session 0 is the output mix: an effect there processes everything headed to the output. */
    const val OUTPUT_MIX_SESSION = 0

    /** Above the default of 0, so a media player's own effect on this session can't lock us out. */
    const val PRIORITY = 1000

    /** Gain sent for "silent". Far below anything audible, still a finite number for the effect. */
    const val MUTE_DB = -140f

    /**
     * How much audio DynamicsProcessing takes in at a time with the equalizer, in ms; the
     * platform rounds it up to a power-of-two block. Longer blocks resolve the bass more finely
     * and delay the sound more. Debug builds change it to compare.
     */
    @Volatile
    var frameDurationMs = 30f

    /**
     * The same for the fader alone, which needs no frequency resolution: the platform's default,
     * so the sound is delayed as little as it allows by default.
     */
    @Volatile
    var faderFrameDurationMs = 10f

    /**
     * Opens the best gain stage the device offers. DynamicsProcessing is preferred because it
     * can apply an exact gain of any depth and a finely divided equalizer; the Equalizer
     * fallback is coarse, only reaches about -15 dB and is not guaranteed to be flat.
     *
     * @param equalize whether the stage needs equalizer bands. Without them DynamicsProcessing
     *   works on short blocks and delays the sound far less.
     * @param gainDb the level the stage starts at.
     */
    fun open(only: Backend?, equalize: Boolean, gainDb: Float): GainEffect {
        val attempts = buildList<Pair<String, () -> GainEffect>> {
            if (only != Backend.EQUALIZER) {
                if (equalize) add("DynamicsProcessing" to { DynamicsGain(equalize = true, gainDb) })
                // Also in case a vendor build refuses that many bands: the fader alone is still
                // worth having.
                add("DynamicsProcessing without EQ" to { DynamicsGain(equalize = false, gainDb) })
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

    /**
     * A DynamicsProcessing stage with or without equalizer bands, and nothing else: for taking
     * over from one already attached, where a coarser fallback would be a step down.
     */
    fun openDynamics(equalize: Boolean, gainDb: Float): GainEffect = DynamicsGain(equalize, gainDb)
}

/**
 * DynamicsProcessing used as a volume control and an equalizer.
 *
 * Everything below comes from measuring the level written to the Bluetooth output on a
 * Xiaomi 17 (HyperOS 4, Android 17), with tones from 31 Hz to 20 kHz:
 *
 * - The frequency-resolution variant, the only one AOSP implements. The time-resolution
 *   variant also ran there but ignored every band from the sixth on, in all three band stages.
 * - Every stage is declared in use and set to pass the signal through. With stages left out
 *   (on the time-resolution variant) the effect was neither flat nor accurate: its input gain
 *   cut bass by twice the requested decibels and left treble untouched.
 * - The gain goes on the limiter's post gain. In the platform's implementation that is the one
 *   gain applied to the whole spectrum whatever the band layout, and it measured exact.
 * - The equalizer curve goes on the pre-EQ, split into [EQ_BANDS] bands a third of an octave
 *   wide. The platform gives each band one flat gain over the FFT bins it covers, so the curve
 *   is sampled finely enough that the steps between neighbouring bands stay small.
 * - With the equalizer, frames of [GainEffects.frameDurationMs]: the platform processes blocks
 *   of the next power of two in samples, 2048 at 44.1 or 48 kHz, about 21 Hz per bin. With its
 *   default of 10 ms (512 samples, 86 Hz per bin) the 31 and 63 Hz bands could not be told
 *   apart. A block delays the sound by its length, here about 45 ms.
 * - Without it, [GainEffects.faderFrameDurationMs]: the post gain is one number for the whole
 *   spectrum and needs no frequency resolution, so the stage keeps the default 512-sample
 *   blocks, which delay the sound about 11 ms.
 *
 * @param gainDb the level the stage starts at. It reaches the effect last, after the rest of the
 *   configuration, so a stage taking over from a running one needs [OutputMute] meanwhile.
 */
private class DynamicsGain(equalize: Boolean, gainDb: Float) : GainEffect {
    private val fx: DynamicsProcessing
    private val limiter = neutralLimiter().apply { postGain = gainDb }
    override val name = "DynamicsProcessing"
    override val backend = Backend.DYNAMICS
    override val floorDb = GainEffects.MUTE_DB
    override val eqCentersHz: FloatArray = if (equalize) EQ_CENTERS_HZ.copyOf() else FloatArray(0)

    init {
        val preEq = if (equalize) {
            DynamicsProcessing.Eq(true, true, EQ_BANDS).apply {
                for (b in 0 until EQ_BANDS) setBand(b, DynamicsProcessing.EqBand(true, EQ_EDGES_HZ[b], 0f))
            }
        } else {
            fullBandEq()
        }
        val mbc = DynamicsProcessing.Mbc(true, true, 1).apply { setBand(0, neutralMbcBand()) }
        val config = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
            CHANNELS,
            true, preEq.bandCount,  // pre-EQ
            true, 1,                // multiband compressor
            true, 1,                // post-EQ
            true,                   // limiter
        )
            .setPreferredFrameDuration(if (equalize) GainEffects.frameDurationMs else GainEffects.faderFrameDurationMs)
            .setInputGainAllChannelsTo(0f)
            .setPreEqAllChannelsTo(preEq)
            .setMbcAllChannelsTo(mbc)
            .setPostEqAllChannelsTo(fullBandEq())
            .setLimiterAllChannelsTo(limiter)
            .build()
        fx = DynamicsProcessing(GainEffects.PRIORITY, GainEffects.OUTPUT_MIX_SESSION, config)
    }

    override fun setGainDb(db: Float) {
        limiter.postGain = db
        fx.setLimiterAllChannelsTo(limiter)
    }

    override fun setEqBand(index: Int, db: Float) {
        fx.setPreEqBandAllChannelsTo(index, DynamicsProcessing.EqBand(true, EQ_EDGES_HZ[index], db))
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

        /** Equalizer bands from 20 Hz up to [FULL_BAND_HZ], each a third of an octave wide. */
        const val EQ_BANDS = 30
        const val EQ_BOTTOM_HZ = 20f

        /** Upper edge of each band, which is how DynamicsProcessing lays bands out. */
        val EQ_EDGES_HZ = FloatArray(EQ_BANDS) { edge(it + 1f) }

        /** The middle of each band on a log scale, where the curve is sampled. */
        val EQ_CENTERS_HZ = FloatArray(EQ_BANDS) { edge(it + 0.5f) }

        fun edge(band: Float) = EQ_BOTTOM_HZ * (FULL_BAND_HZ / EQ_BOTTOM_HZ).pow(band / EQ_BANDS)

        fun fullBandEq() = DynamicsProcessing.Eq(true, true, 1).apply {
            setBand(0, DynamicsProcessing.EqBand(true, FULL_BAND_HZ, 0f))
        }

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

/**
 * Silences the output mix until closed, whatever happens to the gain stage meanwhile.
 *
 * Android keeps one effect of each type on the output. A new DynamicsProcessing therefore does not
 * run beside the old one but reconfigures it, and that resets it to full level first: the gain
 * comes in a later call, after every equalizer band's. Sound processed in between passes at full
 * level, up to one buffer of it (measured: up to 31 ms, 32 dB over the fader's level). This is an
 * effect of another type, which the reset does not touch. Like every effect it goes away with the
 * process, so unlike a muted system volume it cannot be left behind.
 */
internal class OutputMute private constructor(private val fx: LoudnessEnhancer) : AutoCloseable {
    // Another app may have a LoudnessEnhancer here too, and would be left with our setting.
    private val previousMb = fx.targetGain.roundToInt()

    override fun close() {
        try {
            fx.setTargetGain(previousMb)
        } catch (_: Throwable) {
        }
        fx.release()
    }

    companion object {
        private const val TAG = "Fader"
        private const val MUTE_MB = -14_000

        /** Null if the phone refuses the effect. The silence starts with the next buffer but one. */
        fun open(): OutputMute? {
            val fx = try {
                LoudnessEnhancer(GainEffects.OUTPUT_MIX_SESSION)
            } catch (t: Throwable) {
                Log.w(TAG, "mute unavailable: $t")
                return null
            }
            return try {
                OutputMute(fx).also {
                    fx.setTargetGain(MUTE_MB)
                    fx.enabled = true
                    check(fx.enabled) { "not enabled" }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "mute failed: $t")
                fx.release()
                null
            }
        }
    }
}

/**
 * The platform Equalizer as a fallback. Every band lowered by the same amount is a flat cut,
 * and the equalizer curve is added on top at each band's centre. Its few bands are wide, so
 * the curve comes out only roughly.
 */
private class EqualizerGain : GainEffect {
    private val fx = Equalizer(GainEffects.PRIORITY, GainEffects.OUTPUT_MIX_SESSION)
    private val bands: Int
    private val minMillibel: Int
    override val name = "Equalizer"
    override val backend = Backend.EQUALIZER
    override val floorDb: Float
    override val eqCentersHz: FloatArray

    private var gainDb = 0f
    private val eqDb: FloatArray

    init {
        try {
            bands = fx.numberOfBands.toInt()
            minMillibel = fx.bandLevelRange[0].toInt()
            floorDb = minMillibel / 100f
            eqCentersHz = FloatArray(bands) { fx.getCenterFreq(it.toShort()) / 1000f }
            eqDb = FloatArray(bands)
            setGainDb(0f)
        } catch (t: Throwable) {
            fx.release()
            throw t
        }
    }

    override fun setGainDb(db: Float) {
        gainDb = db
        for (band in 0 until bands) write(band)
    }

    override fun setEqBand(index: Int, db: Float) {
        eqDb[index] = db
        write(index)
    }

    private fun write(band: Int) {
        val level = ((gainDb + eqDb[band]) * 100f).roundToInt().coerceIn(minMillibel, 0).toShort()
        fx.setBandLevel(band.toShort(), level)
    }

    override fun setEnabled(on: Boolean) {
        fx.enabled = on
    }

    override fun isHealthy() = fx.hasControl() && fx.enabled

    override fun release() = fx.release()
}
