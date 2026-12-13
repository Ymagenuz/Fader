package app.fader.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.fader.R
import app.fader.update.UpdateFailure
import app.fader.update.UpdateState
import kotlin.math.roundToInt

/** What the main screen needs to show and drive updates. */
class UpdateUi(
    val state: UpdateState,
    val installedVersion: String,
    val onCheck: () -> Unit,
    val onInstall: () -> Unit,
) {
    val available: Boolean get() = state is UpdateState.Available
}

/** The settings sheet's row for updates: the installed version, what is going on, and one button. */
@Composable
internal fun UpdateRow(update: UpdateUi) {
    val colors = MaterialTheme.colorScheme
    val s = update.state
    val summary = when (s) {
        UpdateState.Idle -> stringResource(R.string.update_idle)
        UpdateState.Checking -> stringResource(R.string.update_checking)
        UpdateState.UpToDate -> stringResource(R.string.update_up_to_date)
        is UpdateState.Available -> stringResource(R.string.update_available, s.release.version)
        is UpdateState.Downloading ->
            stringResource(R.string.update_downloading, s.release.version, (s.progress * 100f).roundToInt())
        is UpdateState.Confirm -> stringResource(R.string.update_installing, s.release.version)
        is UpdateState.Installing -> stringResource(R.string.update_installing, s.release.version)
        is UpdateState.Failed -> stringResource(
            when (s.failure) {
                UpdateFailure.Network -> R.string.update_failed_network
                UpdateFailure.Corrupt -> R.string.update_failed_corrupt
                UpdateFailure.Incompatible -> R.string.update_failed_incompatible
                UpdateFailure.Blocked -> R.string.update_failed_blocked
                UpdateFailure.Storage -> R.string.update_failed_storage
                UpdateFailure.Other -> R.string.update_failed_other
            }
        )
    }
    val failed = s is UpdateState.Failed
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.update_title, update.installedVersion),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = when {
                    failed -> colors.error
                    update.available -> colors.primary
                    else -> colors.onSurfaceVariant
                },
            )
        }
        Spacer(Modifier.width(16.dp))
        when {
            s is UpdateState.Available || (s is UpdateState.Failed && s.release != null) ->
                TextButton(onClick = update.onInstall) { Text(stringResource(R.string.update_install)) }
            s == UpdateState.Idle || s == UpdateState.UpToDate || s is UpdateState.Failed ->
                TextButton(onClick = update.onCheck) { Text(stringResource(R.string.update_check)) }
            // Checking, downloading or installing.
            else -> CircularProgressIndicator(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .size(24.dp),
                strokeWidth = 2.5.dp,
            )
        }
    }
}
