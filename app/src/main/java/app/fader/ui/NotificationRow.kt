package app.fader.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.fader.NotificationStyle
import app.fader.NotificationSupport
import app.fader.R

/** What the settings sheet needs to show and change the notification's style. */
class NotificationUi(
    val support: NotificationSupport,
    /** What the phone calls Live Updates: HyperOS shows them in its Super Island. */
    @param:StringRes val islandName: Int,
    val onStyleChange: (NotificationStyle) -> Unit,
    /** Opens where Live Updates are allowed for Fader. */
    val onAllowIsland: () -> Unit,
    /** Opens where the notification of [NotificationStyle.NONE] is turned off. */
    val onHide: () -> Unit,
)

/**
 * The settings sheet's choice of notification: a Live Update, a standard one, or none, for those
 * who use the tile. Where the chosen one needs a step in the system settings, its row says so and
 * has the button that goes there.
 */
@Composable
internal fun NotificationSection(chosen: NotificationStyle, ui: NotificationUi) {
    val support = ui.support
    val shown = support.shown(chosen)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .selectableGroup(),
    ) {
        Text(stringResource(R.string.pref_notification), style = MaterialTheme.typography.bodyLarge)
        val islandOff = shown == NotificationStyle.ISLAND && !support.islandAllowed
        StyleOption(
            title = stringResource(ui.islandName),
            summary = stringResource(
                when {
                    !support.islandAvailable -> R.string.pref_notification_island_unavailable
                    islandOff -> R.string.pref_notification_island_off
                    else -> R.string.pref_notification_island_summary
                }
            ),
            selected = shown == NotificationStyle.ISLAND,
            enabled = support.islandAvailable,
            attention = islandOff,
            action = if (islandOff) R.string.pref_notification_island_allow to ui.onAllowIsland else null,
            onSelect = { ui.onStyleChange(NotificationStyle.ISLAND) },
        )
        StyleOption(
            title = stringResource(R.string.pref_notification_standard),
            summary = stringResource(R.string.pref_notification_standard_summary),
            selected = shown == NotificationStyle.STANDARD,
            onSelect = { ui.onStyleChange(NotificationStyle.STANDARD) },
        )
        val stillShown = shown == NotificationStyle.NONE && !support.hidden
        StyleOption(
            title = stringResource(R.string.pref_notification_none),
            summary = stringResource(
                when {
                    shown != NotificationStyle.NONE -> R.string.pref_notification_none_summary
                    stillShown -> R.string.pref_notification_none_todo
                    else -> R.string.pref_notification_none_done
                }
            ),
            selected = shown == NotificationStyle.NONE,
            attention = stillShown,
            action = if (stillShown) R.string.pref_notification_none_hide to ui.onHide else null,
            onSelect = { ui.onStyleChange(NotificationStyle.NONE) },
        )
    }
}

@Composable
private fun StyleOption(
    title: String,
    summary: String,
    selected: Boolean,
    onSelect: () -> Unit,
    enabled: Boolean = true,
    /** The summary asks for a step in the system settings. */
    attention: Boolean = false,
    /** The button for that step: its label and what it does. */
    action: Pair<Int, () -> Unit>? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = 0.38f),
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = if (attention) colors.primary else colors.onSurfaceVariant,
            )
        }
        if (action != null) {
            Spacer(Modifier.width(16.dp))
            TextButton(onClick = action.second) { Text(stringResource(action.first)) }
        }
    }
}
