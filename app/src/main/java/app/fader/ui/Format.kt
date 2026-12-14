package app.fader.ui

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.fader.Output
import app.fader.OutputKind
import app.fader.R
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

/** What to call [output] on screen. */
@Composable
internal fun outputLabel(output: Output): String = output.name ?: stringResource(output.kindLabel)

/** A picture of [output]'s kind, for beside its name. */
@DrawableRes
internal fun outputIcon(output: Output): Int = when (output.kind) {
    OutputKind.SPEAKER -> R.drawable.ic_phone_speaker
    OutputKind.WIRED -> R.drawable.ic_headphones
    OutputKind.BLUETOOTH -> R.drawable.ic_bluetooth
    OutputKind.USB -> R.drawable.ic_usb
    OutputKind.HDMI -> R.drawable.ic_tv
    OutputKind.OTHER -> R.drawable.ic_speaker
}

/** An equalizer band's setting: "0", "+3", "−1.5". */
internal fun formatEqDb(db: Float): String {
    val magnitude = abs(db)
    val digits = if (magnitude % 1f == 0f) "%.0f" else "%.1f"
    val text = String.format(Locale.getDefault(), digits, magnitude)
    return when {
        db > 0f -> "+$text"
        db < 0f -> "−$text"
        else -> text
    }
}
