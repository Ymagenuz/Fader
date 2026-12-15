package app.fader.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fader.EqSettings
import app.fader.FaderState
import app.fader.R
import app.fader.audio.Eq
import app.fader.audio.EqPreset
import kotlin.math.abs

/** Room left of the graph for its dB scale. */
private val AxisWidth = 30.dp

/** Space above and below the scale's ends, so a band set to either end is drawn whole. */
private val GraphPad = 12.dp

private val KnobRadius = 7.dp

private val AxisMarks = listOf(12, 6, 0, -6, -12)

/** Narrowest sheet in which the graph goes beside the other controls rather than under them. */
private val SideBySideMinWidth = 480.dp

/** The column beside the graph in a wide, short sheet. */
private val SideColumnWidth = 232.dp

/**
 * The equalizer of the output media is playing on. Each output keeps its own curve; moving a
 * band or choosing a preset switches the equalizer on.
 */
@Composable
internal fun EqualizerSheet(state: FaderState, onEqChange: (EqSettings) -> Unit) {
    val eq = state.eq
    val onGainsChange = { gains: List<Float> -> onEqChange(EqSettings(enabled = true, gains = gains)) }
    BoxWithConstraints {
        // A phone on its side leaves the sheet wide but short. Stacked, the graph would get
        // little height or push the rest off screen, so there it takes the full height beside
        // the other controls, as the fader does on the main screen.
        if (maxHeight != Dp.Infinity && maxWidth > maxHeight && maxWidth >= SideBySideMinWidth) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(maxHeight)
                    .padding(start = 24.dp, end = 16.dp, bottom = 16.dp)
            ) {
                // Scrolls only when the window is too short to show it all.
                Column(
                    Modifier
                        .width(SideColumnWidth)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                ) {
                    EqHeader(state, onEqChange)
                    Spacer(Modifier.height(12.dp))
                    Presets(eq, onEqChange, wrap = true)
                }
                Spacer(Modifier.width(16.dp))
                // The note goes under the graph: under the presets it would be scrolled out of sight.
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    EqGraph(
                        gains = eq.gains,
                        enabled = eq.enabled,
                        onGainsChange = onGainsChange,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    EqNote(state, Modifier.padding(start = AxisWidth))
                }
            }
        } else {
            // As tall as comfortable for dragging, without pushing the rest off the screen.
            val graphHeight = if (maxHeight == Dp.Infinity) 240.dp else (maxHeight * 0.45f).coerceIn(150.dp, 280.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 24.dp),
            ) {
                EqHeader(state, onEqChange, Modifier.padding(horizontal = 24.dp))
                Spacer(Modifier.height(12.dp))
                Presets(eq, onEqChange, wrap = false)
                Spacer(Modifier.height(12.dp))
                EqGraph(
                    gains = eq.gains,
                    enabled = eq.enabled,
                    onGainsChange = onGainsChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .height(graphHeight),
                )
                Spacer(Modifier.height(12.dp))
                EqNote(state, Modifier.padding(horizontal = 24.dp))
            }
        }
    }
}

/** Title, the output the curve is saved for, and the on/off switch. */
@Composable
private fun EqHeader(state: FaderState, onEqChange: (EqSettings) -> Unit, modifier: Modifier = Modifier) {
    val eq = state.eq
    val switchLabel = stringResource(R.string.eq_switch)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.equalizer), style = MaterialTheme.typography.titleLarge)
            Text(
                text = stringResource(R.string.eq_for, outputLabel(state.output)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(16.dp))
        Switch(
            checked = eq.enabled,
            onCheckedChange = { onEqChange(eq.copy(enabled = it)) },
            modifier = Modifier.semantics { contentDescription = switchLabel },
        )
    }
}

/** What the boosts cost in level, or how to use the graph, or that this phone cannot equalize. */
@Composable
private fun EqNote(state: FaderState, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val eq = state.eq
    val headroom = Eq.headroomDb(eq.gains)
    val (note, noteColor) = when {
        state.engine.engaged && !state.engine.equalizes ->
            stringResource(R.string.eq_unsupported) to colors.error
        eq.enabled && headroom > 0f ->
            stringResource(R.string.eq_headroom, formatDb(headroom)) to colors.onSurfaceVariant
        else -> stringResource(R.string.eq_hint) to colors.onSurfaceVariant
    }
    Text(text = note, style = MaterialTheme.typography.bodySmall, color = noteColor, modifier = modifier)
}

/**
 * @param wrap lay the presets out in as many rows as they need, for a narrow column; otherwise
 *   one row that scrolls sideways, running to the sheet's edges.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Presets(eq: EqSettings, onEqChange: (EqSettings) -> Unit, wrap: Boolean) {
    val chips = @Composable {
        for (preset in EqPreset.entries) {
            FilterChip(
                selected = eq.enabled && eq.gains == preset.gains,
                onClick = { onEqChange(EqSettings(enabled = true, gains = preset.gains)) },
                label = { Text(stringResource(preset.label)) },
            )
        }
    }
    if (wrap) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(PaddingValues(horizontal = 24.dp)),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            chips()
        }
    }
}

@get:StringRes
private val EqPreset.label: Int
    get() = when (this) {
        EqPreset.FLAT -> R.string.eq_preset_flat
        EqPreset.BASS_BOOST -> R.string.eq_preset_bass_boost
        EqPreset.BASS_CUT -> R.string.eq_preset_bass_cut
        EqPreset.TREBLE_BOOST -> R.string.eq_preset_treble_boost
        EqPreset.TREBLE_CUT -> R.string.eq_preset_treble_cut
        EqPreset.VOCAL -> R.string.eq_preset_vocal
        EqPreset.LOUDNESS -> R.string.eq_preset_loudness
    }

/**
 * The response curve over the audio band, with a point for each band. Dragging anywhere in a
 * band's column moves its point by the distance dragged, the way the fader moves.
 */
@Composable
private fun EqGraph(
    gains: List<Float>,
    enabled: Boolean,
    onGainsChange: (List<Float>) -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val accent = if (enabled) colors.primary else colors.outline
    // The bottom sheet's own colour, which rings each point to set it off the curve.
    val background = colors.surfaceContainerLow
    val labelStyle = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
    val measurer = rememberTextMeasurer()
    val axisLabels = remember(measurer, labelStyle) {
        AxisMarks.map { db -> db to measurer.measure(formatEqDb(db.toFloat()), labelStyle) }
    }
    val latestGains by rememberUpdatedState(gains)
    val latestOnChange by rememberUpdatedState(onGainsChange)
    val setBand = { band: Int, db: Float ->
        val snapped = Eq.snap(db)
        if (snapped != latestGains[band]) {
            latestOnChange(latestGains.toMutableList().also { it[band] = snapped })
        }
    }

    Column(modifier) {
        // Each band's setting, above its column.
        Row(Modifier.padding(start = AxisWidth)) {
            for (g in gains) {
                Text(
                    text = formatEqDb(g),
                    style = labelStyle,
                    color = if (enabled && g != 0f) colors.primary else colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Row(
            Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            Canvas(
                Modifier
                    .width(AxisWidth)
                    .fillMaxHeight()
            ) {
                val pad = GraphPad.toPx()
                for ((db, layout) in axisLabels) {
                    val y = pad + (Eq.MAX_DB - db) / (2 * Eq.MAX_DB) * (size.height - 2 * pad)
                    drawText(
                        layout,
                        colors.onSurfaceVariant,
                        Offset(size.width - layout.size.width - 6.dp.toPx(), y - layout.size.height / 2f),
                    )
                }
            }
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val w = size.width
                    val pad = GraphPad.toPx()
                    val travel = size.height - 2 * pad
                    fun yAt(db: Float) = pad + (Eq.MAX_DB - db) / (2 * Eq.MAX_DB) * travel
                    // Band i sits in the middle of the i-th of [Eq.BANDS] equal columns.
                    fun xAt(band: Float) = (band + 0.5f) * w / Eq.BANDS
                    val hairline = 1.dp.toPx()

                    for (db in AxisMarks) {
                        val y = yAt(db.toFloat())
                        drawLine(
                            color = if (db == 0) colors.outline else colors.outlineVariant,
                            start = Offset(0f, y),
                            end = Offset(w, y),
                            strokeWidth = hairline,
                        )
                    }
                    for (band in 0 until Eq.BANDS) {
                        val x = xAt(band.toFloat())
                        drawLine(colors.outlineVariant, Offset(x, pad), Offset(x, pad + travel), hairline)
                    }

                    val curve = Path()
                    val samples = 120
                    for (s in 0..samples) {
                        val x = w * s / samples
                        val band = x / w * Eq.BANDS - 0.5f
                        val y = yAt(Eq.responseDb(gains, Eq.hzAt(band)))
                        if (s == 0) curve.moveTo(x, y) else curve.lineTo(x, y)
                    }
                    val area = Path().apply {
                        addPath(curve)
                        lineTo(w, yAt(0f))
                        lineTo(0f, yAt(0f))
                        close()
                    }
                    drawPath(area, accent.copy(alpha = 0.14f))
                    drawPath(
                        curve,
                        accent,
                        style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )

                    val knob = KnobRadius.toPx()
                    gains.forEachIndexed { band, g ->
                        val center = Offset(xAt(band.toFloat()), yAt(g))
                        drawCircle(background, knob + 2.dp.toPx(), center)
                        drawCircle(accent, knob, center)
                    }
                }
                Row(Modifier.fillMaxSize()) {
                    for (band in 0 until Eq.BANDS) {
                        BandHandle(
                            band = band,
                            value = gains[band],
                            current = { latestGains[band] },
                            onChange = { setBand(band, it) },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }
                }
            }
        }
        // Each band's frequency, under its column.
        Row(Modifier.padding(start = AxisWidth)) {
            for (hz in Eq.NOMINAL_HZ) {
                Text(
                    text = if (hz < 1000) "$hz" else "${hz / 1000}k",
                    style = labelStyle,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** The touch target and accessibility node for one band; the graph draws it. */
@Composable
private fun BandHandle(
    band: Int,
    value: Float,
    current: () -> Float,
    onChange: (Float) -> Unit,
    modifier: Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val latestOnChange by rememberUpdatedState(onChange)
    val hz = Eq.NOMINAL_HZ[band]
    val name = if (hz < 1000) stringResource(R.string.eq_band_hz, hz) else stringResource(R.string.eq_band_khz, hz / 1000)
    val spoken = stringResource(R.string.db_value, formatEqDb(value))
    Box(
        modifier
            .semantics {
                contentDescription = name
                stateDescription = spoken
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = value,
                    range = -Eq.MAX_DB..Eq.MAX_DB,
                    steps = (2 * Eq.MAX_DB / Eq.STEP_DB).toInt() - 1,
                )
                setProgress { target ->
                    latestOnChange(target)
                    true
                }
            }
            .pointerInput(Unit) {
                // Unrounded, so slow drags still add up to a step.
                var dragged = 0f
                detectVerticalDragGestures(onDragStart = { dragged = current() }) { change, dy ->
                    change.consume()
                    val travel = size.height - 2 * GraphPad.toPx()
                    if (travel <= 0f) return@detectVerticalDragGestures
                    dragged = (dragged - dy / travel * 2 * Eq.MAX_DB).coerceIn(-Eq.MAX_DB, Eq.MAX_DB)
                    val before = current()
                    val after = Eq.snap(dragged)
                    if (after != before) {
                        // A tick at 0 dB and at either end.
                        if (after == 0f || abs(after) == Eq.MAX_DB) {
                            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        }
                        latestOnChange(after)
                    }
                }
            }
    )
}
