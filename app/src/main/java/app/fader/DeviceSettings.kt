package app.fader

import android.content.Context
import androidx.core.content.edit
import app.fader.audio.Eq
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class EqSettings(
    val enabled: Boolean = false,
    /** One setting per band of [Eq], in dB. */
    val gains: List<Float> = Eq.FLAT,
) {
    /** Leaves the sound as it is. */
    val flat: Boolean get() = !enabled || gains.all { it == 0f }
}

/** What Fader does on one output. A new output starts untouched: full level, no equalizer. */
data class DeviceSettings(
    /** Fader travel, 0 (silent) to 1 (untouched system volume). */
    val position: Float = 1f,
    val eq: EqSettings = EqSettings(),
) {
    /** Leaves the sound exactly as the system plays it. */
    val neutral: Boolean get() = position >= 1f && eq.flat
}

/** Each output's settings, kept under its [Output.key]. */
internal class DeviceStore(context: Context) {
    private val prefs = context.getSharedPreferences("outputs", Context.MODE_PRIVATE)

    fun load(key: String): DeviceSettings? {
        val json = prefs.getString(key, null) ?: return null
        return try {
            val o = JSONObject(json)
            val gains = o.optJSONArray(GAINS)
            DeviceSettings(
                position = o.optDouble(POSITION, 1.0).toFloat().takeIf { !it.isNaN() }?.coerceIn(0f, 1f) ?: 1f,
                eq = EqSettings(
                    enabled = o.optBoolean(EQ, false),
                    gains = if (gains != null && gains.length() == Eq.BANDS) {
                        List(Eq.BANDS) { Eq.snap(gains.optDouble(it, 0.0).toFloat()) }
                    } else {
                        Eq.FLAT
                    },
                ),
            )
        } catch (e: JSONException) {
            null
        }
    }

    fun save(key: String, settings: DeviceSettings) {
        val o = JSONObject()
            .put(POSITION, settings.position.toDouble())
            .put(EQ, settings.eq.enabled)
            .put(GAINS, JSONArray(settings.eq.gains.map { it.toDouble() }))
        prefs.edit { putString(key, o.toString()) }
    }

    private companion object {
        const val POSITION = "position"
        const val EQ = "eq"
        const val GAINS = "gains"
    }
}
