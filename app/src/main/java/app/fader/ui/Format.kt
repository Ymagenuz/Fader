package app.fader.ui

import java.util.Locale
import kotlin.math.abs

/** Step of the on-screen − / + buttons, as a fraction of the fader's travel. */
internal const val BUTTON_NUDGE = 0.005f

/** The fader's travel as a percentage with one decimal, without the unit. */
internal fun formatPercent(position: Float): String =
    String.format(Locale.getDefault(), "%.1f", position * 100f)

/** One decimal, with a real minus sign. */
internal fun formatDb(db: Float): String {
    val magnitude = String.format(Locale.getDefault(), "%.1f", abs(db))
    return if (db < -0.05f) "−$magnitude" else magnitude
}
