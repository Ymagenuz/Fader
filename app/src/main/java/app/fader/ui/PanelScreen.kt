package app.fader.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import app.fader.FaderState
import app.fader.R
import kotlinx.coroutines.flow.first

/** Width of the fader inside the panel: the cap plus room for the scale to its left. */
private val PanelFaderWidth = 168.dp

/** Width of the column with the switch, readout and buttons. */
private val PanelControlsWidth = 200.dp

/** Below this height the fader would be too short under the controls, so it goes beside them. */
private val TallPanelMinHeight = 520.dp

/** Tallest the upright panel gets; beyond this the fader gains nothing a finger needs. */
private val TallPanelMaxHeight = 600.dp

private val PanelPadding = 16.dp

/**
 * A small fader that slides in from the edge of the screen over whatever app is in front,
 * for adjusting the level without leaving that app. Tapping outside it or going back closes it.
 *
 * @param visible drives the slide in and out; set its target to false to close the panel.
 * @param onDismissed called once the panel has finished sliding out.
 */
@Composable
fun PanelScreen(
    state: FaderState,
    visible: MutableTransitionState<Boolean>,
    onDismissRequest: () -> Unit,
    onDismissed: () -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onPositionChange: (Float) -> Unit,
    onNudge: (Float) -> Unit,
    onOpenApp: () -> Unit,
) {
    LaunchedEffect(visible) {
        snapshotFlow { visible.isIdle && !visible.targetState }.first { it }
        onDismissed()
    }

    // The panel comes in from the end edge, the left one in right-to-left languages.
    val fromEnd = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
    val closeLabel = stringResource(R.string.panel_close)

    AnimatedVisibility(visibleState = visible, enter = fadeIn(), exit = fadeOut()) {
        Box(Modifier.fillMaxSize()) {
            // The dimmed app behind. A sibling under the panel rather than its parent, so taps
            // on the panel never reach it.
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.32f))
                    .clickable(
                        interactionSource = null,
                        indication = null,
                        onClickLabel = closeLabel,
                        onClick = onDismissRequest,
                    )
            )
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(12.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                val tall = maxHeight >= TallPanelMinHeight
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shadowElevation = 8.dp,
                    modifier = Modifier.animateEnterExit(
                        enter = slideInHorizontally { fromEnd * it / 2 },
                        exit = slideOutHorizontally { fromEnd * it / 2 },
                    ),
                ) {
                    if (tall) {
                        TallPanel(
                            height = min(maxHeight, TallPanelMaxHeight),
                            state, onEnabledChange, onPositionChange, onNudge, onOpenApp,
                        )
                    } else {
                        WidePanel(state, onEnabledChange, onPositionChange, onNudge, onOpenApp)
                    }
                }
            }
        }
    }
}

@Composable
private fun PanelFader(state: FaderState, onPositionChange: (Float) -> Unit, modifier: Modifier) {
    VerticalFader(
        position = state.position,
        onPositionChange = onPositionChange,
        live = state.applying && state.engine.engaged,
        modifier = modifier,
        capAtEdge = true,
    )
}

/** Upright screens: one narrow column, the fader taking the height left under the controls. */
@Composable
private fun TallPanel(
    height: Dp,
    state: FaderState,
    onEnabledChange: (Boolean) -> Unit,
    onPositionChange: (Float) -> Unit,
    onNudge: (Float) -> Unit,
    onOpenApp: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(PanelControlsWidth)
            .height(height)
            .padding(PanelPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PanelHeader(state, onEnabledChange)
        Spacer(Modifier.height(12.dp))
        PanelReadout(state)
        Spacer(Modifier.height(8.dp))
        NudgeButtons(onNudge)
        Spacer(Modifier.height(12.dp))
        PanelFader(
            state, onPositionChange,
            Modifier
                .weight(1f)
                .width(PanelFaderWidth),
        )
        Spacer(Modifier.height(4.dp))
        OpenAppButton(onOpenApp)
    }
}

/** Short screens, such as a phone on its side: the fader at full height beside the controls. */
@Composable
private fun WidePanel(
    state: FaderState,
    onEnabledChange: (Boolean) -> Unit,
    onPositionChange: (Float) -> Unit,
    onNudge: (Float) -> Unit,
    onOpenApp: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxHeight()
            .padding(PanelPadding)
    ) {
        // Spread over the height; scrolls only when the window is too short to show it all.
        Column(
            modifier = Modifier
                .width(PanelControlsWidth - PanelPadding * 2)
                .fillMaxHeight()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PanelHeader(state, onEnabledChange)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                PanelReadout(state)
                Spacer(Modifier.height(8.dp))
                NudgeButtons(onNudge)
            }
            OpenAppButton(onOpenApp)
        }
        Spacer(Modifier.width(PanelPadding))
        PanelFader(
            state, onPositionChange,
            Modifier
                .fillMaxHeight()
                .width(PanelFaderWidth),
        )
    }
}

@Composable
private fun PanelHeader(state: FaderState, onEnabledChange: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val switchLabel = stringResource(R.string.switch_label)
    val failed = state.applying && state.engine.error != null
    val live = state.applying && state.engine.engaged
    val status = when {
        !state.enabled -> stringResource(R.string.panel_off)
        !state.routed -> stringResource(R.string.status_waiting)
        failed -> stringResource(R.string.panel_failed)
        !state.engine.engaged -> stringResource(R.string.status_starting)
        state.route.bluetooth && state.route.name != null -> stringResource(R.string.status_active_on, state.route.name)
        else -> stringResource(R.string.status_active)
    }
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = state.enabled,
                onCheckedChange = onEnabledChange,
                modifier = Modifier.semantics { contentDescription = switchLabel },
            )
        }
        Text(
            text = status,
            style = MaterialTheme.typography.bodySmall,
            color = when {
                failed -> colors.error
                live -> colors.primary
                else -> colors.onSurfaceVariant
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PanelReadout(state: FaderState) {
    val colors = MaterialTheme.colorScheme
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = formatPercent(state.position),
                style = MaterialTheme.typography.displaySmall.copy(
                    fontSize = 40.sp,
                    lineHeight = 44.sp,
                    fontWeight = FontWeight.Light,
                    fontFeatureSettings = "tnum",
                ),
                color = if (state.applying) colors.onSurface else colors.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.unit_percent),
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(start = 2.dp, bottom = 6.dp),
            )
        }
        Text(
            text = if (state.position <= 0f) {
                stringResource(R.string.db_silent)
            } else {
                stringResource(R.string.db_value, formatDb(state.gainDb))
            },
            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
            color = colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun NudgeButtons(onNudge: (Float) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        FilledTonalIconButton(onClick = { onNudge(-BUTTON_NUDGE) }, modifier = Modifier.size(48.dp)) {
            Icon(painterResource(R.drawable.ic_remove), contentDescription = stringResource(R.string.nudge_down))
        }
        FilledTonalIconButton(onClick = { onNudge(BUTTON_NUDGE) }, modifier = Modifier.size(48.dp)) {
            Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.nudge_up))
        }
    }
}

@Composable
private fun OpenAppButton(onOpenApp: () -> Unit) {
    TextButton(onClick = onOpenApp) {
        Text(stringResource(R.string.panel_open_app))
    }
}
