package app.fader.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.fader.R
import app.fader.audio.Taper
import kotlin.math.roundToInt

private val CapWidth = 116.dp
private val CapHeight = 56.dp
private val TrackWidth = 10.dp

/** Decibel marks printed beside the track; the bottom of the travel is labelled separately. */
private val ScaleMarks = listOf(0, -3, -6, -10, -15, -20, -30, -40)
private const val SILENT_LABEL = "−∞"

/**
 * A mixing-desk fader. Dragging anywhere moves the cap by the distance dragged rather than
 * jumping it to the finger, so a stray touch can never slam the volume to a new level.
 *
 * @param live draws the lit part of the track in the accent colour when the fader is
 *   actually shaping the sound, and in grey when it is only being pre-set.
 * @param capAtEdge puts the cap against the right-hand edge with the scale to its left,
 *   instead of centring the track. For a fader standing at the side of the window, where a
 *   centred track would leave an empty band beside the cap.
 */
@Composable
fun VerticalFader(
    position: Float,
    onPositionChange: (Float) -> Unit,
    live: Boolean,
    modifier: Modifier = Modifier,
    capAtEdge: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
    val labels = remember(measurer, labelStyle) {
        ScaleMarks.map { db ->
            val text = if (db == 0) "0" else "−${-db}"
            db to measurer.measure(text, labelStyle)
        }
    }
    val silentLabel = remember(measurer, labelStyle) { measurer.measure(SILENT_LABEL, labelStyle) }

    val haptics = LocalHapticFeedback.current
    val latestPosition by rememberUpdatedState(position)
    val latestOnChange by rememberUpdatedState(onPositionChange)
    var held by remember { mutableStateOf(false) }
    val lift by animateFloatAsState(if (held) 1f else 0f, label = "cap lift")

    val description = stringResource(R.string.fader_label)
    val spoken = stringResource(R.string.percent_spoken, (position * 100f).roundToInt())

    Canvas(
        modifier
            .semantics {
                contentDescription = description
                stateDescription = spoken
                progressBarRangeInfo = ProgressBarRangeInfo(position, 0f..1f)
                setProgress { target ->
                    latestOnChange(target.coerceIn(0f, 1f))
                    true
                }
            }
            .pointerInput(Unit) {
                var dragged = 0f
                detectVerticalDragGestures(
                    onDragStart = {
                        dragged = latestPosition
                        held = true
                    },
                    onDragEnd = { held = false },
                    onDragCancel = { held = false },
                ) { change, dy ->
                    change.consume()
                    val travel = size.height - CapHeight.toPx()
                    if (travel <= 0f) return@detectVerticalDragGestures
                    val before = dragged
                    dragged = (dragged - dy / travel).coerceIn(0f, 1f)
                    if (dragged != before) {
                        // A tick at either end stop.
                        if (dragged == 0f || dragged == 1f) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                        latestOnChange(dragged)
                    }
                }
            }
    ) {
        val capW = CapWidth.toPx()
        val capH = CapHeight.toPx()
        val trackW = TrackWidth.toPx()
        val centerX = if (capAtEdge) size.width - capW / 2f else size.width / 2f
        val top = capH / 2f
        val travel = size.height - capH
        fun yAt(p: Float) = top + (1f - p) * travel
        val capY = yAt(position)

        // Scale: ticks hug the track, labels sit clear of the cap so it never covers them.
        val tickColor = colors.outline
        val labelColor = colors.onSurfaceVariant
        val labelRight = centerX - capW / 2f - 10.dp.toPx()
        fun mark(y: Float, major: Boolean) {
            val reach = if (major) 22.dp.toPx() else 16.dp.toPx()
            val gap = trackW / 2f + 6.dp.toPx()
            val stroke = 1.dp.toPx()
            drawLine(tickColor, Offset(centerX - gap - reach, y), Offset(centerX - gap, y), stroke)
            drawLine(tickColor, Offset(centerX + gap, y), Offset(centerX + gap + reach, y), stroke)
        }
        for ((db, layout) in labels) {
            val y = yAt(Taper.positionAt(db.toFloat()))
            mark(y, major = db % 10 == 0)
            drawText(layout, labelColor, Offset(labelRight - layout.size.width, y - layout.size.height / 2f))
        }
        val bottomY = yAt(0f)
        mark(bottomY, major = true)
        drawText(silentLabel, labelColor, Offset(labelRight - silentLabel.size.width, bottomY - silentLabel.size.height / 2f))

        // Track, then its lit part from the cap down.
        val trackRadius = CornerRadius(trackW / 2f)
        drawRoundRect(
            color = colors.surfaceContainerHighest,
            topLeft = Offset(centerX - trackW / 2f, top - trackW / 2f),
            size = Size(trackW, travel + trackW),
            cornerRadius = trackRadius,
        )
        val lit = if (live) colors.primary else colors.outline
        if (position > 0f) {
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(lit, lit.copy(alpha = 0.45f)),
                    startY = capY,
                    endY = bottomY + trackW / 2f,
                ),
                topLeft = Offset(centerX - trackW / 2f, capY),
                size = Size(trackW, bottomY - capY + trackW / 2f),
                cornerRadius = trackRadius,
            )
        }

        // Cap: a light block on the dark panel (and the reverse in light theme), with a
        // groove that marks the exact level.
        val capLeft = centerX - capW / 2f
        val capTop = capY - capH / 2f
        val capRadius = CornerRadius(12.dp.toPx())
        val shadowDrop = (3f + 4f * lift).dp.toPx()
        drawRoundRect(
            color = Color.Black.copy(alpha = 0.28f + 0.10f * lift),
            topLeft = Offset(capLeft + 1.dp.toPx(), capTop + shadowDrop),
            size = Size(capW - 2.dp.toPx(), capH),
            cornerRadius = capRadius,
        )
        drawRoundRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    lerp(colors.onSurface, colors.surface, 0.04f),
                    lerp(colors.onSurface, colors.surface, 0.30f),
                ),
                startY = capTop,
                endY = capTop + capH,
            ),
            topLeft = Offset(capLeft, capTop),
            size = Size(capW, capH),
            cornerRadius = capRadius,
        )
        val grip = colors.surface.copy(alpha = 0.22f)
        val inset = 18.dp.toPx()
        for (offset in listOf(-14, -8, 8, 14)) {
            val y = capY + offset.dp.toPx()
            drawLine(grip, Offset(capLeft + inset, y), Offset(capLeft + capW - inset, y), 1.5.dp.toPx(), StrokeCap.Round)
        }
        // The groove is cut dark into the cap; when the fader is live it is lit from inside.
        val grooveStart = Offset(capLeft + 12.dp.toPx(), capY)
        val grooveEnd = Offset(capLeft + capW - 12.dp.toPx(), capY)
        drawLine(colors.surface, grooveStart, grooveEnd, 6.dp.toPx(), StrokeCap.Round)
        if (live) drawLine(colors.primary, grooveStart, grooveEnd, 2.5.dp.toPx(), StrokeCap.Round)
    }
}
