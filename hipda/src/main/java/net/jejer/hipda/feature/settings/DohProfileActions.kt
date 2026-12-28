package net.jejer.hipda.feature.settings

import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.jejer.hipda.R
import net.jejer.hipda.data.settings.DohProfiles
import net.jejer.hipda.data.settings.DohSettings
import net.jejer.hipda.ui.designsystem.HiShapeTokens

private data class ImportPreview(val merged: DohSettings, val count: Int)

@Composable
internal fun DohProfileActions(doh: DohSettings, onChange: (DohSettings) -> Unit, onAdd: () -> Unit) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    // Discard a preview if the user changes the active settings while the document is being read.
    var imported by remember(doh) { mutableStateOf<ImportPreview?>(null) }
    var confirmExport by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    val canPick = LocalActivityResultRegistryOwner.current != null
    val open = if (canPick) rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            try {
                imported = withContext(Dispatchers.IO) {
                    require(uri.scheme == "content")
                    val profiles = DohProfiles.read(requireNotNull(resolver.openInputStream(uri)))
                    ImportPreview(DohProfiles.merge(doh, profiles), profiles.size)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = R.string.settings_doh_import_error
            } finally {
                busy = false
            }
        }
    } else null
    val save = if (canPick) rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    require(uri.scheme == "content" && doh.custom.isNotEmpty())
                    requireNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(DohProfiles.encode(doh)) }
                }
                message = R.string.settings_doh_export_done
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = R.string.settings_doh_export_error
            } finally {
                busy = false
            }
        }
    } else null
    fun pick(launch: () -> Unit) {
        message = null
        try {
            launch()
        } catch (_: RuntimeException) {
            message = R.string.settings_doh_picker_error
        }
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        TextButton(onClick = onAdd, enabled = !busy) { Text(stringResource(R.string.settings_doh_add)) }
        TextButton({ pick { open?.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) } },
            enabled = !busy && open != null) { Text(stringResource(R.string.settings_doh_import)) }
        TextButton({ confirmExport = true }, enabled = !busy && save != null && doh.custom.isNotEmpty()) {
            Text(stringResource(R.string.settings_doh_export))
        }
    }
    message?.let { SettingSummary(stringResource(it)) }
    val preview = imported
    if (preview == null && !confirmExport) return
    val merged = preview?.merged
    val added = merged?.custom?.drop(doh.custom.size).orEmpty()
    val dismiss = { imported = null; confirmExport = false }
    AlertDialog(
        onDismissRequest = dismiss, shape = HiShapeTokens.Large,
        title = { Text(stringResource(if (confirmExport) R.string.settings_doh_export_title else R.string.settings_doh_import_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    confirmExport -> Text(stringResource(R.string.settings_doh_export_notice, doh.custom.size))
                    added.isEmpty() -> Text(stringResource(R.string.settings_doh_no_import))
                    else -> {
                        Text(stringResource(R.string.settings_doh_import_notice, added.size, requireNotNull(preview).count - added.size))
                        added.forEach { server -> SettingSummary(server.displayLabel) }
                    }
                }
            }
        },
        dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.settings_action_cancel)) } },
        confirmButton = {
            if (confirmExport) {
                TextButton({ dismiss(); pick { save?.launch("hipda-doh.json") } }) { Text(stringResource(R.string.settings_doh_export)) }
            } else if (merged != null && added.isNotEmpty()) {
                TextButton({ dismiss(); onChange(merged) }) { Text(stringResource(R.string.settings_doh_import)) }
            }
        },
    )
}
