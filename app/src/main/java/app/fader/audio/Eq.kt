package app.fader.audio

import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * The equalizer's shape: ten bands an octave apart, from 31 Hz to 16 kHz, each set between
 * -12 and +12 dB.
 *
 * Between the bands the response follows a smooth curve through the settings (monotone cubic
 * interpolation over log frequency). It passes exactly through every band's setting, stays flat
 * where neighbouring bands are equal and never overshoots them, so the curve's highest point is
 * the highest band. Below the lowest band and above the highest one it holds their level.
 */
object Eq {
    const val BANDS = 10
    const val MAX_DB = 12f
    const val STEP_DB = 0.5f

    /** Nominal centre of each band, as printed under it. */
    val NOMINAL_HZ = intArrayOf(31, 63, 125, 250, 500, 1_000, 2_000, 4_000, 8_000, 16_000)

    /** Exact centres: octaves either side of 1 kHz. */
    private val CENTERS_HZ = FloatArray(BANDS) { 1_000f * 2f.pow(it - 5) }

    val FLAT: List<Float> = List(BANDS) { 0f }

    /** The nearest setting a band can take: a multiple of [STEP_DB] within the range, never -0. */
    fun snap(db: Float): Float = ((db / STEP_DB).roundToInt() * STEP_DB).coerceIn(-MAX_DB, MAX_DB) + 0f

    /** Band position (0 for the lowest band, 9 for the highest, fractional in between) of [hz]. */
    fun bandAt(hz: Float): Float = log2(hz / CENTERS_HZ[0])

    /** Frequency at band position [band], the inverse of [bandAt]. */
    fun hzAt(band: Float): Float = CENTERS_HZ[0] * 2f.pow(band)

    /** The curve's level in dB at [hz]. */
    fun responseDb(gains: List<Float>, hz: Float): Float {
        val x = bandAt(hz)
        val last = BANDS - 1
        if (x <= 0f) return gains[0]
        if (x >= last) return gains[last]
        val k = floor(x).toInt().coerceAtMost(last - 1)
        val t = x - k
        val t2 = t * t
        val t3 = t2 * t
        // Cubic Hermite on a unit interval.
        return (2 * t3 - 3 * t2 + 1) * gains[k] +
            (t3 - 2 * t2 + t) * slope(gains, k) +
            (-2 * t3 + 3 * t2) * gains[k + 1] +
            (t3 - t2) * slope(gains, k + 1)
    }

    /**
     * How far everything is lowered so that boosts never push the sound past full scale: the
     * highest band, when it is above 0 dB. A boost thus raises a band relative to the rest
     * without making anything louder than the fader's own level.
     */
    fun headroomDb(gains: List<Float>): Float = max(0f, gains.max())

    /** What to apply at each of [hz]: the curve, lowered by its headroom. */
    fun targets(gains: List<Float>, hz: FloatArray): FloatArray {
        val headroom = headroomDb(gains)
        return FloatArray(hz.size) { responseDb(gains, hz[it]) - headroom }
    }

    /**
     * Fritsch–Carlson slope at band [k]: zero at the ends and wherever the settings turn, the
     * harmonic mean of the neighbouring steps elsewhere. That keeps the curve from overshooting.
     */
    private fun slope(g: List<Float>, k: Int): Float {
        if (k == 0 || k == BANDS - 1) return 0f
        val before = g[k] - g[k - 1]
        val after = g[k + 1] - g[k]
        if (before * after <= 0f) return 0f
        return 2f * before * after / (before + after)
    }
}

/** Ready-made curves. Choosing one switches the equalizer on. */
enum class EqPreset(val gains: List<Float>) {
    FLAT(Eq.FLAT),
    BASS_BOOST(listOf(6f, 5.5f, 4f, 2f, 0.5f, 0f, 0f, 0f, 0f, 0f)),
    BASS_CUT(listOf(-6f, -5.5f, -4f, -2f, -0.5f, 0f, 0f, 0f, 0f, 0f)),
    TREBLE_BOOST(listOf(0f, 0f, 0f, 0f, 0f, 0.5f, 2f, 4f, 5.5f, 6f)),
    TREBLE_CUT(listOf(0f, 0f, 0f, 0f, 0f, -0.5f, -2f, -4f, -5.5f, -6f)),
    VOCAL(listOf(-3f, -2.5f, -1.5f, 0f, 2f, 3f, 3f, 2f, 0.5f, -1f)),
    LOUDNESS(listOf(5f, 4f, 2f, 0f, -1f, -1f, 0f, 1.5f, 3f, 4f)),
}
