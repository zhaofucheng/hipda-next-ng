package net.jejer.hipda.feature.app

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import net.jejer.hipda.R
import net.jejer.hipda.feature.app.NextAppHostViewModel.ResetState

@Composable
internal fun SettingsResetDialog(state: ResetState, host: NextAppHostViewModel) {
    val context = LocalContext.current
    val message = when (state) {
        ResetState.Hidden -> return
        ResetState.Confirm -> R.string.settings_reset_all_body
        ResetState.Saving -> R.string.settings_reset_saving
        ResetState.Failed -> R.string.settings_reset_all_failed
        ResetState.RetryIcon -> R.string.settings_reset_icon_failed
        ResetState.Done -> R.string.settings_reset_all_done
    }
    AlertDialog(
        onDismissRequest = host::closeReset,
        title = { Text(stringResource(R.string.settings_reset_all)) },
        text = { Text(stringResource(message)) },
        confirmButton = {
            if (state == ResetState.Done) {
                TextButton(onClick = host::closeReset) { Text(stringResource(R.string.settings_action_close)) }
            } else if (state != ResetState.Saving) {
                TextButton(onClick = { host.confirmReset(context) }) {
                    Text(stringResource(if (state == ResetState.Confirm) R.string.settings_reset_all_confirm else R.string.settings_retry))
                }
            }
        },
        dismissButton = {
            if (state != ResetState.Saving && state != ResetState.Done) {
                TextButton(onClick = host::closeReset) { Text(stringResource(R.string.settings_action_cancel)) }
            }
        },
    )
}
