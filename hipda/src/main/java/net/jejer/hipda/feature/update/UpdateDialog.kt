package net.jejer.hipda.feature.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import net.jejer.hipda.ui.designsystem.findComponentActivity
import android.net.Uri
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import net.jejer.hipda.R
import net.jejer.hipda.data.update.ApkDownloads
import net.jejer.hipda.data.update.UpdateController
import net.jejer.hipda.data.update.UpdateFailure
import net.jejer.hipda.data.update.UpdateState
import net.jejer.hipda.data.update.preparingPackage
import net.jejer.hipda.feature.routing.ExternalLinkOpener
import net.jejer.hipda.feature.settings.formatCacheSizeBytes
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.state.displayDownloadProgress

const val GITHUB_RELEASES_LATEST_URL: String = "https://github.com/zhaofucheng/hipda-next-ng/releases/latest"

internal val UpdateState.hasDialog: Boolean
    get() = this is UpdateState.Available || this is UpdateState.Downloading ||
        this is UpdateState.NeedsInstallPermission || this is UpdateState.Failed

/** 全局唯一的更新弹窗与安装确认页宿主，由 `NextAppRoot` 挂载。 */
@Composable
fun UpdateDialogHost(
    controller: UpdateController,
    externalLinkOpener: ExternalLinkOpener,
    onOpenFeedback: (() -> Unit)? = null,
    showDialog: Boolean = true,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestContext by rememberUpdatedState(context)

    LaunchedEffect(lifecycleOwner, controller) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            controller.state.collect { current ->
                if (current is UpdateState.ConfirmInstall) {
                    if (ConfirmInstallLaunchTracker.tryMarkLaunched(controller, current)) {
                        launchConfirmInstall(latestContext, current.confirmIntent, controller)
                    }
                } else {
                    ConfirmInstallLaunchTracker.clear(controller)
                }
            }
        }
    }

    // System confirmation has its own lifecycle and must not rely on an app dialog being present.
    if (!showDialog) return
    val state by controller.state.collectAsStateWithLifecycle()
    if (state.preparingPackage) {
        UpdateAlertDialog(
            title = stringResource(R.string.update_preparing),
            onDismissRequest = controller::cancel,
            dismissOnClickOutside = false,
            confirmButton = { UpdateDialogAction(R.string.update_action_cancel, controller::cancel) },
        )
        return
    }
    when (val current = state) {
        is UpdateState.Available -> UpdateAlertDialog(
            title = stringResource(R.string.update_dialog_available_title, current.manifest.versionName),
            onDismissRequest = controller::dismiss,
            text = current.manifest.notes.takeIf { it.isNotBlank() }?.let { notes ->
                { UpdateBodyText(notes, scrollable = true) }
            },
            dismissButton = {
                UpdateDialogAction(R.string.update_action_later, controller::dismiss)
                UpdateDialogAction(R.string.update_action_ignore, controller::ignoreCurrent)
            },
            confirmButton = { UpdateDialogAction(R.string.update_action_update, controller::startUpdate) },
        )
        is UpdateState.Downloading -> {
            val progress = if (current.totalBytes > 0L) {
                displayDownloadProgress((current.downloadedBytes.toFloat() / current.totalBytes).coerceIn(0f, 1f))
            } else {
                0f
            }
            UpdateAlertDialog(
                title = when {
                    current.retry > 0 -> stringResource(R.string.update_dialog_retrying, current.retry, ApkDownloads.MAX_RETRIES)
                    current.resumed -> stringResource(R.string.update_dialog_resuming)
                    else -> stringResource(R.string.update_dialog_downloading_title)
                },
                onDismissRequest = controller::cancel,
                dismissOnClickOutside = false,
                text = {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            val style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum")
                            Text(
                                text = stringResource(R.string.update_dialog_download_percent, (progress * 100).toInt()),
                                style = style,
                            )
                            Text(
                                text = if (HiTheme.state.eInkMode) formatCacheSizeBytes(current.totalBytes) else stringResource(
                                    R.string.update_dialog_downloading_progress,
                                    formatCacheSizeBytes(current.downloadedBytes),
                                    formatCacheSizeBytes(current.totalBytes),
                                ),
                                style = style,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                confirmButton = { UpdateDialogAction(R.string.update_action_cancel, controller::cancel) },
            )
        }
        is UpdateState.NeedsInstallPermission -> NeedsInstallPermissionDialog(
            onDismiss = controller::dismiss,
            onInstallPermissionResult = controller::onInstallPermissionResult,
        )
        is UpdateState.Failed -> {
            var noBrowser by rememberSaveable(current.failure) { mutableStateOf(false) }
            val (titleRes, messageRes) = when (current.failure) {
                UpdateFailure.Check -> R.string.update_dialog_check_failed_title to R.string.update_dialog_check_failed_message
                UpdateFailure.Download -> R.string.update_dialog_download_failed_title to R.string.update_dialog_download_failed_message
                UpdateFailure.Storage -> R.string.update_dialog_storage_failed_title to R.string.update_dialog_storage_failed_message
                UpdateFailure.Verification -> R.string.update_dialog_verification_failed_title to R.string.update_dialog_verification_failed_message
                UpdateFailure.Install -> R.string.update_dialog_install_failed_title to null
            }
            UpdateAlertDialog(
                title = stringResource(titleRes),
                onDismissRequest = controller::dismiss,
                text = if (noBrowser) ({ UpdateBodyText(stringResource(R.string.routing_error_no_browser)) })
                    else messageRes?.let { message -> { UpdateBodyText(stringResource(message)) } },
                dismissButton = {
                    UpdateDialogAction(R.string.update_action_close, controller::dismiss)
                    if (onOpenFeedback != null && (current.failure == UpdateFailure.Check || current.failure == UpdateFailure.Download)) {
                        UpdateDialogAction(R.string.update_action_open_feedback) {
                            controller.dismiss()
                            onOpenFeedback()
                        }
                    }
                    UpdateDialogAction(R.string.update_action_open_github) {
                        if (externalLinkOpener.open(GITHUB_RELEASES_LATEST_URL)) controller.dismiss()
                        else noBrowser = true
                    }
                },
                confirmButton = {
                    UpdateDialogAction(R.string.update_action_retry) {
                        if (current.failure == UpdateFailure.Check) controller.checkNow() else controller.startUpdate()
                    }
                },
            )
        }
        UpdateState.Idle,
        UpdateState.Checking,
        UpdateState.UpToDate,
        is UpdateState.Incompatible,
        is UpdateState.ConfirmInstall,
        is UpdateState.Installing -> Unit
    }
}

@Composable
private fun NeedsInstallPermissionDialog(
    onDismiss: () -> Unit,
    onInstallPermissionResult: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestOnPermissionResult by rememberUpdatedState(onInstallPermissionResult)
    var pendingPermissionReturn by rememberSaveable { mutableStateOf(false) }
    var settingsUnavailable by rememberSaveable { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && pendingPermissionReturn) {
                pendingPermissionReturn = false
                latestOnPermissionResult()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    UpdateAlertDialog(
        title = stringResource(R.string.update_dialog_permission_title),
        onDismissRequest = onDismiss,
        text = {
            UpdateBodyText(stringResource(if (settingsUnavailable) R.string.update_permission_settings_failed else R.string.update_dialog_permission_message))
        },
        dismissButton = { UpdateDialogAction(R.string.update_action_cancel, onDismiss) },
        confirmButton = {
            UpdateDialogAction(R.string.update_action_open_settings) {
                pendingPermissionReturn = true
                settingsUnavailable = !openUnknownAppSourcesSettings(context)
                if (settingsUnavailable) pendingPermissionReturn = false
            }
        },
    )
}

@Composable
private fun UpdateBodyText(text: String, scrollable: Boolean = false) {
    val style = MaterialTheme.typography.bodyMedium
    val color = MaterialTheme.colorScheme.onSurface
    if (scrollable) {
        Box(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
            Text(
                text = text,
                style = style,
                color = color,
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            )
        }
    } else {
        Text(text = text, style = style, color = color)
    }
}

@Composable
private fun UpdateAlertDialog(
    title: String,
    onDismissRequest: () -> Unit,
    dismissOnClickOutside: Boolean = true,
    text: (@Composable () -> Unit)? = null,
    dismissButton: (@Composable () -> Unit)? = null,
    confirmButton: @Composable () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        shape = HiShapeTokens.Large,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = dismissOnClickOutside,
            usePlatformDefaultWidth = false,
        ),
        modifier = Modifier.padding(horizontal = 24.dp).widthIn(min = 280.dp, max = 520.dp),
        title = { Text(title) },
        text = text,
        dismissButton = dismissButton,
        confirmButton = confirmButton,
    )
}

@Composable
private fun UpdateDialogAction(@StringRes labelRes: Int, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) {
        Text(stringResource(labelRes))
    }
}

private fun launchConfirmInstall(
    context: Context,
    confirmIntent: Intent,
    controller: UpdateController,
) {
    val intentToLaunch = if (context.findComponentActivity() == null) {
        Intent(confirmIntent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    } else {
        confirmIntent
    }
    val launched = try {
        context.startActivity(intentToLaunch)
        true
    } catch (_: Exception) {
        false
    }
    if (launched) controller.onConfirmIntentLaunched() else controller.onConfirmIntentLaunchFailed()
}

private fun openUnknownAppSourcesSettings(context: Context): Boolean {
    val addNewTask = context.findComponentActivity() == null
    val primary = Intent(
        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.fromParts("package", context.packageName, null),
    ).apply { if (addNewTask) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    val fallback = Intent(Settings.ACTION_SECURITY_SETTINGS).apply {
        if (addNewTask) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    for (intent in listOf(primary, fallback)) {
        try {
            context.startActivity(intent)
            return true
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }
    return false
}

/** 按对象引用身份记录每个 [UpdateController] 已启动的 [UpdateState.ConfirmInstall]，避免旋转或 Activity 重建重复启动。 */
private object ConfirmInstallLaunchTracker {
    private val launched = WeakHashMap<UpdateController, WeakReference<UpdateState.ConfirmInstall>>()

    @Synchronized
    fun tryMarkLaunched(controller: UpdateController, state: UpdateState.ConfirmInstall): Boolean {
        if (launched[controller]?.get() === state) return false
        launched[controller] = WeakReference(state)
        return true
    }

    @Synchronized
    fun clear(controller: UpdateController) {
        launched.remove(controller)
    }
}
