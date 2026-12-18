package app.fader

import android.media.AudioDeviceInfo
import android.media.AudioManager

/** How loud Fader's output is, put as the system volume that would sound the same. */
sealed interface EquivalentVolume {
    /** The fader is all the way down. */
    data object Silent : EquivalentVolume

    /** As loud as this system volume step, with a fraction where it falls between two steps. */
    data class Step(val value: Float, val exact: Boolean) : EquivalentVolume

    /** Quieter than the phone's lowest step, which its volume curve says nothing below. */
    data object BelowFirstStep : EquivalentVolume

    /** The output plays at a fixed level, so no step of the system volume would sound the same. */
    data object Unknown : EquivalentVolume
}

/**
 * Works out [EquivalentVolume] from the phone's own volume curve: how many decibels each step of
 * the system volume turns the sound down on the output in use. The fader's cut is added to the
 * current step's, and the step with that much cut is looked up, between two steps by straight
 * lines in decibels.
 *
 * The phone has one curve per kind of output. Headphones with absolute volume turn the sound down
 * themselves, by a curve of their own, so for them the result is the phone's estimate. With the
 * equalizer boosting, the fader's level is the level of the loudest band (see Eq), so this is how
 * loud that band plays.
 */
class EquivalentVolumes(private val audio: AudioManager) {

    /** The curves read so far, by device type and highest step. They do not change at run time. */
    private val curves = HashMap<Pair<Int, Int>, FloatArray?>()

    fun of(output: Output, index: Int, max: Int, gainDb: Float): EquivalentVolume {
        if (gainDb == Float.NEGATIVE_INFINITY) return EquivalentVolume.Silent
        // Muted, or untouched by the fader: exactly the system volume.
        if (index <= 0 || gainDb >= 0f) return EquivalentVolume.Step(index.toFloat(), exact = true)
        val curve = curve(deviceType(output), max) ?: return EquivalentVolume.Unknown
        if (index >= curve.size) return EquivalentVolume.Unknown
        val target = curve[index] + gainDb
        if (target < curve[1]) return EquivalentVolume.BelowFirstStep
        // The highest step at or below the target, from the current one downwards. Step 0 is
        // muted and never reached, since the target is at least step 1's level.
        var upper = index
        while (upper > 1 && curve[upper - 1] > target) upper--
        val lower = upper - 1
        val span = curve[upper] - curve[lower]
        val value = if (span > 0f) lower + (target - curve[lower]) / span else lower.toFloat()
        return EquivalentVolume.Step(value.coerceIn(1f, index.toFloat()), exact = false)
    }

    /** The cut of every step from 0 to [max] in dB, or null where the phone does not cut. */
    private fun curve(type: Int, max: Int): FloatArray? = curves.getOrPut(type to max) {
        if (max < 2) return@getOrPut null
        val db = try {
            FloatArray(max + 1) { audio.getStreamVolumeDb(AudioManager.STREAM_MUSIC, it, type) }
        } catch (e: IllegalArgumentException) {
            return@getOrPut null
        }
        // Less than a decibel from the lowest step to the highest is no curve at all.
        if (db[max] - db[1] < 1f || db.any { it.isNaN() }) null else db
    }

    /** The kind of device the phone's curve is chosen by; each output kind has one. */
    private fun deviceType(output: Output): Int = when (output.kind) {
        OutputKind.SPEAKER, OutputKind.OTHER -> AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        OutputKind.WIRED -> AudioDeviceInfo.TYPE_WIRED_HEADPHONES
        OutputKind.BLUETOOTH -> AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
        OutputKind.USB -> AudioDeviceInfo.TYPE_USB_HEADSET
        OutputKind.HDMI -> AudioDeviceInfo.TYPE_HDMI
    }
}
