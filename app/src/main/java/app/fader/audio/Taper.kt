package app.fader.audio

import kotlin.math.log10
import kotlin.math.pow

/**
 * Maps the fader's travel (0..1) to gain in decibels.
 *
 * The law is amplitude = position², i.e. 40·log10(position) dB. Loudness roughly doubles
 * every 10 dB, so this makes perceived loudness close to proportional to the position:
 * halfway up sounds about half as loud, and the bottom of the travel fades out to silence.
 */
object Taper {
    const val SILENT_DB = Float.NEGATIVE_INFINITY

    fun dbAt(position: Float): Float = when {
        position <= 0f -> SILENT_DB
        position >= 1f -> 0f
        else -> 40f * log10(position)
    }

    fun positionAt(db: Float): Float = when {
        db >= 0f -> 1f
        db == SILENT_DB -> 0f
        else -> 10f.pow(db / 40f)
    }
}
