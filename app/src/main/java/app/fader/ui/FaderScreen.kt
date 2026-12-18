package app.fader.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import app.fader.EqSettings
import app.fader.FaderState
import app.fader.R
import kotlin.math.roundToInt

/** Narrowest window in which the fader fits beside the other controls. */
private val SideBySideMinWidth = 560.dp

/** The cap plus room for the scale labels to its left. */
private val SideFaderWidth = 168.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FaderScreen(
    state: FaderState,
    onEnabledChange: (Boolean) -> Unit,
    onPositionChange: (Float) -> Unit,
    onNudge: (Float) -> Unit,
    onSystemVolumeChange: (Int) -> Unit,
    onEqChange: (EqSettings) -> Unit,
    /** The phone's battery saving may freeze Fader in the background (see BackgroundLimits). */
    mayBeFrozen: Boolean,
    onLiftLimits: () -> Unit,
    /** Asks the system to add the Quick Settings tile; null where Android cannot (before 13). */
    onAddTile: (() -> Unit)?,
    notification: NotificationUi,
    update: UpdateUi,
) {
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showEq by rememberSaveable { mutableStateOf(false) }
    val actions = HeaderActions(
        onOpenEq = { showEq = true },
        onOpenSettings = { showSettings = true },
        // A dot on the settings button announces what is waiting to be done there: installing a
        // found update, or letting Fader keep running.
        settingsBadge = when {
            update.available -> R.string.update_badge
            state.enabled && mayBeFrozen -> R.string.pref_background_badge
            else -> null
        },
    )

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // A phone on its side is wide but short. Stacked, the fader would be left with almost
        // no travel, so there it gets the window's full height beside the other controls.
        if (maxWidth > maxHeight && maxWidth >= SideBySideMinWidth) {
            SideBySide(state, onEnabledChange, onPositionChange, onNudge, onSystemVolumeChange, actions)
        } else {
            Stacked(state, onEnabledChange, onPositionChange, onNudge, onSystemVolumeChange, actions)
        }
    }

    if (showEq) {
        Sheet(onDismissRequest = { showEq = false }) { EqualizerSheet(state, onEqChange) }
    }
    if (showSettings) {
        Sheet(onDismissRequest = { showSettings = false }) {
            SettingsSheet(state, mayBeFrozen, onLiftLimits, onAddTile, notification, update)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(onDismissRequest: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        // No half-open stop: it would cut the sheet off in a short window.
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
    ) {
        content()
    }
}

/** What the header's buttons open, and what the dot on the settings button stands for, if it has one. */
private class HeaderActions(
    val onOpenEq: () -> Unit,
    val onOpenSettings: () -> Unit,
    @param:StringRes val settingsBadge: Int?,
)

/** Upright windows: everything in one column, the fader taking whatever height is left. */
@Composable
private fun Stacked(
    state: FaderState,
    onEnabledChange: (Boolean) -> Unit,
    onPositionChange: (Float) -> Unit,
    onNudge: (Float) -> Unit,
    onSystemVolumeChange: (Int) -> Unit,
    actions: HeaderActions,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.navigationBars,
        topBar = {
            Header(
                state = state,
                onEnabledChange = onEnabledChange,
                actions = actions,
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(start = 24.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            StatusLine(state)
            Spacer(Modifier.height(20.dp))
            Readout(state, onNudge)
            Spacer(Modifier.height(12.dp))
            VerticalFader(
                position = state.position,
                onPositionChange = onPositionChange,
                live = state.live,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .width(280.dp),
            )
            Spacer(Modifier.height(16.dp))
            SystemVolume(state, onSystemVolumeChange)
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** Wide, short windows: readout and system volume on the left, the fader at full height on the right. */
@Composable
private fun SideBySide(
    state: FaderState,
    onEnabledChange: (Boolean) -> Unit,
    onPositionChange: (Float) -> Unit,
    onNudge: (Float) -> Unit,
    onSystemVolumeChange: (Int) -> Unit,
    actions: HeaderActions,
) {
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val direction = LocalLayoutDirection.current
    // Sideways, the camera cutout or the navigation bar sits at one end only. Keeping clear of
    // it by the same amount at both ends leaves the layout in the middle of the screen
    // whichever way round the phone is held.
    val side = max(safe.calculateLeftPadding(direction), safe.calculateRightPadding(direction)) + 24.dp
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = side,
                    end = side,
                    top = safe.calculateTopPadding(),
                    bottom = safe.calculateBottomPadding(),
                ),
        ) {
            // Spread over the height; scrolls only when the window is too short to show it all.
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 8.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Header(state, onEnabledChange, actions)
                    StatusLine(state)
                }
                Box(Modifier.padding(vertical = 8.dp)) { Readout(state, onNudge) }
                // Height is scarce here; the hint's wording is also in the settings sheet.
                SystemVolume(state, onSystemVolumeChange, showHint = false)
            }
            Spacer(Modifier.width(32.dp))
            VerticalFader(
                position = state.position,
                onPositionChange = onPositionChange,
                live = state.live,
                modifier = Modifier
                    .fillMaxHeight()
                    .width(SideFaderWidth)
                    .padding(vertical = 12.dp),
                // Flush with the pane's edge, so the right margin matches the left one.
                capAtEdge = true,
            )
        }
    }
}

@Composable
private fun Header(
    state: FaderState,
    onEnabledChange: (Boolean) -> Unit,
    actions: HeaderActions,
    modifier: Modifier = Modifier,
) {
    val switchLabel = stringResource(R.string.switch_label)
    val badgeLabel = actions.settingsBadge?.let { stringResource(it) }
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = actions.onOpenEq) {
            Icon(
                painter = painterResource(R.drawable.ic_tune),
                contentDescription = stringResource(R.string.equalizer),
                // Lit while the equalizer is shaping this output's sound.
                tint = if (state.enabled && !state.eq.flat) MaterialTheme.colorScheme.primary else LocalContentColor.current,
            )
        }
        IconButton(onClick = actions.onOpenSettings) {
            BadgedBox(
                badge = {
                    if (badgeLabel != null) Badge(Modifier.semantics { contentDescription = badgeLabel })
                },
            ) {
                Icon(painterResource(R.drawable.ic_settings), contentDescription = stringResource(R.string.settings))
            }
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = state.enabled,
            onCheckedChange = onEnabledChange,
            modifier = Modifier.semantics { contentDescription = switchLabel },
        )
    }
}

@Composable
private fun StatusLine(state: FaderState) {
    val colors = MaterialTheme.colorScheme
    val text = when {
        !state.enabled -> stringResource(R.string.status_off)
        state.failed -> stringResource(R.string.status_failed)
        !state.live -> stringResource(R.string.status_starting)
        else -> stringResource(R.string.status_active_on, outputLabel(state.output))
    }
    val tint = when {
        state.failed -> colors.error
        state.live -> colors.primary
        else -> colors.onSurfaceVariant
    }
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = painterResource(outputIcon(state.output)),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = tint,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (state.live && state.engine.engaged && state.engine.limited) {
            Text(
                text = stringResource(R.string.status_limited, formatDb(state.engine.floorDb)),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(start = 26.dp, top = 2.dp),
            )
        }
    }
}

/** The level in big type, flanked by buttons for adjustments finer than a finger can drag. */
@Composable
private fun Readout(state: FaderState, onNudge: (Float) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val ink = if (state.enabled) colors.onBackground else colors.onSurfaceVariant
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        FilledTonalIconButton(onClick = { onNudge(-BUTTON_NUDGE) }, modifier = Modifier.size(48.dp)) {
            Icon(painterResource(R.drawable.ic_remove), contentDescription = stringResource(R.string.nudge_down))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = formatPercent(state.position),
                    style = MaterialTheme.typography.displayLarge.copy(
                        fontSize = 68.sp,
                        lineHeight = 72.sp,
                        fontWeight = FontWeight.Light,
                        fontFeatureSettings = "tnum",
                    ),
                    color = ink,
                )
                Text(
                    text = stringResource(R.string.unit_percent),
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, bottom = 12.dp),
                )
            }
            Text(
                text = if (state.position <= 0f) {
                    stringResource(R.string.db_silent)
                } else {
                    stringResource(R.string.db_value, formatDb(state.gainDb))
                },
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                color = colors.onSurfaceVariant,
            )
        }
        FilledTonalIconButton(onClick = { onNudge(BUTTON_NUDGE) }, modifier = Modifier.size(48.dp)) {
            Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.nudge_up))
        }
    }
}

@Composable
private fun SystemVolume(state: FaderState, onChange: (Int) -> Unit, showHint: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.system_volume),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.system_volume_value, state.systemVolume, state.systemVolumeMax),
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                color = colors.onSurfaceVariant,
            )
        }
        Slider(
            value = state.systemVolume.toFloat(),
            onValueChange = { onChange(it.roundToInt()) },
            valueRange = state.systemVolumeMin.toFloat()..state.systemVolumeMax.toFloat(),
            colors = SliderDefaults.colors(
                thumbColor = colors.secondary,
                activeTrackColor = colors.secondary,
                inactiveTrackColor = colors.surfaceContainerHighest,
            ),
        )
        if (showHint) {
            Text(
                text = stringResource(R.string.system_volume_hint),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingsSheet(
    state: FaderState,
    mayBeFrozen: Boolean,
    onLiftLimits: () -> Unit,
    onAddTile: (() -> Unit)?,
    notification: NotificationUi,
    update: UpdateUi,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 24.dp),
    ) {
        Text(stringResource(R.string.settings), style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        BackgroundRow(mayBeFrozen, onLiftLimits)
        NotificationSection(state.notificationStyle, notification)
        TileRow(onAddTile)
        UpdateRow(update)
        HorizontalDivider(Modifier.padding(vertical = 16.dp), color = colors.outlineVariant)
        Text(stringResource(R.string.about_title), style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.about_body),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(
                R.string.about_engine,
                state.engine.error ?: state.engine.backend ?: stringResource(R.string.about_engine_idle),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = if (state.engine.error != null) colors.error else colors.onSurfaceVariant,
        )
    }
}

/** Whether Fader can keep up in the background, and the way to the phone's setting for it. */
@Composable
private fun BackgroundRow(mayBeFrozen: Boolean, onLiftLimits: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.pref_background), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = stringResource(
                    if (mayBeFrozen) R.string.pref_background_limited else R.string.pref_background_allowed
                ),
                style = MaterialTheme.typography.bodySmall,
                color = if (mayBeFrozen) colors.primary else colors.onSurfaceVariant,
            )
        }
        if (mayBeFrozen) {
            Spacer(Modifier.width(16.dp))
            TextButton(onClick = onLiftLimits) { Text(stringResource(R.string.pref_background_allow)) }
        }
    }
}

@Composable
private fun TileRow(onAddTile: (() -> Unit)?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.pref_tile), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = stringResource(
                    if (onAddTile != null) R.string.pref_tile_summary else R.string.pref_tile_summary_manual
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (onAddTile != null) {
            Spacer(Modifier.width(16.dp))
            TextButton(onClick = onAddTile) { Text(stringResource(R.string.pref_tile_add)) }
        }
    }
}

