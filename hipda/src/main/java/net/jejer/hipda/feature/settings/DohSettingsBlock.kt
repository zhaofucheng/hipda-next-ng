package net.jejer.hipda.feature.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import net.jejer.hipda.R
import net.jejer.hipda.data.network.DohComparison
import net.jejer.hipda.data.network.DohError
import net.jejer.hipda.data.network.DohMeasurement
import net.jejer.hipda.data.network.DohPause
import net.jejer.hipda.data.network.DohStatus
import net.jejer.hipda.data.network.ForumDoh
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.DirectConnectMode
import net.jejer.hipda.data.settings.DohServer
import net.jejer.hipda.data.settings.DohSettings
import net.jejer.hipda.ui.designsystem.HiFilledFieldError
import net.jejer.hipda.ui.designsystem.HiFilledTextField
import net.jejer.hipda.ui.designsystem.HiShapeTokens

private enum class ServiceDialog { Pick, Add, Edit, Delete }

// 自定义路径可能含个人标识，仅在编辑时显示完整地址。
private val DohServer.label: String
    get() = if (displayName == host) host else "$displayName · $host"

@Composable
internal fun DohSettingsBlock(
    settings: AppSettings,
    onChange: (DohSettings) -> Unit,
    network: StateFlow<DohStatus> = ForumDoh.status,
    targets: List<String> = ForumDoh.targets(settings.forumServer),
    compare: suspend (AppSettings, DohServer, String) -> DohComparison = ForumDoh::compare,
) {
    val status by network.collectAsStateWithLifecycle()
    val doh = settings.doh
    val selected = doh.selected
    val services = DohServer.presets + doh.custom
    var candidateUrl by rememberSaveable(settings.forumServer) { mutableStateOf<String?>(null) }
    val candidate = services.firstOrNull { it.url == candidateUrl } ?: selected ?: services.first()
    var dialog by rememberSaveable(settings.forumServer, doh) { mutableStateOf<ServiceDialog?>(null) }
    val dismiss = { dialog = null }
    val reason = when {
        settings.directConnectMode == DirectConnectMode.SYSTEM -> R.string.settings_doh_system
        targets.isEmpty() -> R.string.settings_doh_unsupported
        else -> when (status.paused) {
            DohPause.OFFLINE -> R.string.settings_doh_offline
            DohPause.PROXY -> R.string.settings_doh_proxy
            DohPause.PRIVATE_DNS -> R.string.settings_doh_private_dns
            DohPause.IPV6_ONLY -> R.string.settings_doh_ipv6_only
            DohPause.UNKNOWN -> R.string.settings_doh_unknown
            DohPause.FAKE_IP -> R.string.settings_doh_fake_ip
            null -> null
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.settings_doh_selected, selected?.label ?: stringResource(R.string.settings_doh_default)),
                style = MaterialTheme.typography.bodyLarge,
            )
            if (selected != null) TextButton({ onChange(doh.select(null)) }) { Text(stringResource(R.string.settings_doh_reset)) }
        }
        if (reason != null) {
            val message = if (selected == null) R.string.settings_doh_unavailable else R.string.settings_doh_paused
            SettingSummary(stringResource(message, stringResource(reason)))
        } else if (selected == null) {
            SettingSummary(stringResource(R.string.settings_doh_default_hint))
        } else {
            SettingSummary(stringResource(R.string.settings_doh_enable_scope, targets.joinToString("、")))
            if (status.fallbackHosts.isNotEmpty()) {
                SettingSummary(stringResource(R.string.settings_doh_fallback, status.fallbackHosts.joinToString("、")))
            }
            if (status.failedHosts.isNotEmpty()) {
                HiFilledFieldError(stringResource(R.string.settings_doh_failed_hosts, status.failedHosts.joinToString("、")))
            }
        }
    }
    ClickableSettingRow(stringResource(R.string.settings_doh_candidate), candidate.label, showChevron = true) {
        dialog = ServiceDialog.Pick
    }
    if (candidate.host == "dns.quad9.net" || selected?.host == "dns.quad9.net") {
        Box(Modifier.padding(horizontal = 16.dp)) { SettingSummary(stringResource(R.string.settings_doh_quad9)) }
    }
    FlowRow(Modifier.padding(horizontal = 8.dp)) {
        TextButton({ dialog = ServiceDialog.Add }) { Text(stringResource(R.string.settings_doh_add)) }
        if (!candidate.isPreset) {
            TextButton({ dialog = ServiceDialog.Edit }) { Text(stringResource(R.string.settings_doh_edit)) }
            TextButton({ dialog = ServiceDialog.Delete }) { Text(stringResource(R.string.settings_doh_delete)) }
        }
    }
    if (reason == null) {
        // 仅测试结果和请求随网络、配置或候选失效。已选服务始终从仓库读取。
        key(settings.forumServer, settings.directConnectMode, selected, status.generation, candidate, targets) {
            DohTest(settings, candidate, targets, network, status.generation, compare) { onChange(doh.select(candidate)) }
        }
    }

    when (dialog) {
        ServiceDialog.Pick -> AlertDialog(
            onDismissRequest = dismiss, shape = HiShapeTokens.Large,
            title = { Text(stringResource(R.string.settings_doh_pick)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                    services.forEach { server ->
                        SettingChoiceRow(server.label, server == candidate) {
                            candidateUrl = server.url
                            dismiss()
                        }
                    }
                }
            },
            confirmButton = { TextButton(dismiss) { Text(stringResource(R.string.settings_action_close)) } },
        )
        ServiceDialog.Add, ServiceDialog.Edit -> DohEditor(
            doh, if (dialog == ServiceDialog.Edit) candidate else null, dismiss,
        ) { server, updated ->
            candidateUrl = server.url
            onChange(updated)
            dismiss()
        }
        ServiceDialog.Delete -> AlertDialog(
            onDismissRequest = dismiss, shape = HiShapeTokens.Large,
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.settings_doh_delete_confirm, candidate.label))
                    if (selected == candidate) SettingSummary(stringResource(R.string.settings_doh_delete_selected))
                }
            },
            dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.settings_action_cancel)) } },
            confirmButton = {
                TextButton({
                    candidateUrl = null
                    onChange(doh.remove(candidate))
                    dismiss()
                }) { Text(stringResource(R.string.settings_doh_delete_action)) }
            },
        )
        null -> Unit
    }
}

@Composable
private fun DohEditor(doh: DohSettings, original: DohServer?, onDismiss: () -> Unit, onSave: (DohServer, DohSettings) -> Unit) {
    var name by rememberSaveable { mutableStateOf(original?.name.orEmpty()) }
    var url by rememberSaveable { mutableStateOf(original?.url.orEmpty()) }
    var ips by rememberSaveable { mutableStateOf(original?.bootstrapIps.orEmpty().joinToString(", ")) }
    var post by rememberSaveable { mutableStateOf(original?.post ?: false) }
    var error by remember { mutableStateOf<Int?>(null) }
    val scroll = rememberScrollState()
    LaunchedEffect(error) { if (error != null) scroll.scrollTo(0) }
    AlertDialog(
        onDismissRequest = onDismiss, shape = HiShapeTokens.Large,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.padding(horizontal = 24.dp).widthIn(min = 280.dp, max = 480.dp),
        title = { Text(stringResource(if (original == null) R.string.settings_doh_add else R.string.settings_doh_edit)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                error?.let { HiFilledFieldError(stringResource(it)) }
                if (original != null && original == doh.selected) SettingSummary(stringResource(R.string.settings_doh_edit_selected))
                HiFilledTextField(name, { name = it; error = null }, label = stringResource(R.string.settings_doh_name), singleLine = true, inModal = true)
                HiFilledTextField(url, { url = it; error = null }, label = stringResource(R.string.settings_doh_url), singleLine = true, inModal = true)
                HiFilledTextField(ips, { ips = it; error = null }, label = stringResource(R.string.settings_doh_ips), singleLine = true, inModal = true)
                DohCheckbox(stringResource(R.string.settings_doh_post), post) { post = it; error = null }
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.settings_action_cancel)) } },
        confirmButton = {
            TextButton({
                val server = DohServer.create(name, url, ips, post)
                val updated = server?.let { doh.save(it, original) }
                when {
                    server == null -> error = R.string.settings_doh_invalid
                    updated == null -> error = R.string.settings_doh_conflict
                    else -> onSave(server, updated)
                }
            }) { Text(stringResource(R.string.settings_doh_save)) }
        },
    )
}

@Composable
private fun DohCheckbox(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Checkbox, onValueChange = onChange),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = null)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

// 同一组域名取消后可立即重测，每次确认都对应一个独立请求。
private class TestRequest(val hosts: List<String>)

@Composable
private fun DohTest(
    settings: AppSettings,
    candidate: DohServer,
    targets: List<String>,
    network: StateFlow<DohStatus>,
    generation: Long,
    compare: suspend (AppSettings, DohServer, String) -> DohComparison,
    onEnable: () -> Unit,
) {
    val selected = settings.doh.selected
    val baseline = selected?.takeUnless { it == candidate }?.label ?: stringResource(R.string.settings_doh_default)
    var confirm by remember { mutableStateOf(false) }
    var request by remember { mutableStateOf<TestRequest?>(null) }
    var results by remember { mutableStateOf<List<Pair<String, DohComparison>>>(emptyList()) }
    var interrupted by remember { mutableStateOf<DohError?>(null) }
    fun isCurrent() = network.value.let { it.generation == generation && it.paused == null }

    // 请求只由确认按钮创建，离页或更换测试条件会取消整个批次，旋转后也不自动重发。
    request?.let { run ->
        LaunchedEffect(run) {
            try {
                val batch = mutableListOf<Pair<String, DohComparison>>()
                for (host in run.hosts) {
                    if (request !== run || !isCurrent()) return@LaunchedEffect
                    val result = try {
                        compare(settings, candidate, host)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        val failed = DohMeasurement(emptyList(), DohError.CONNECTION)
                        DohComparison(failed, failed)
                    }
                    ensureActive()
                    if (request !== run || !isCurrent()) return@LaunchedEffect
                    val abort = listOf(result.baseline.error, result.candidate.error)
                        .firstOrNull { it == DohError.CHANGED || it == DohError.CANCELLED }
                    if (abort != null) {
                        interrupted = abort
                        return@LaunchedEffect
                    }
                    batch += host to result
                }
                results = batch
            } finally {
                if (request === run) request = null
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        interrupted?.let { HiFilledFieldError(stringResource(it.messageId)) }
        results.forEach { (host, comparison) ->
            Text(host, style = MaterialTheme.typography.titleSmall)
            Measurement(baseline, comparison.baseline)
            Measurement(candidate.displayName, comparison.candidate)
        }
        if (request != null) SettingSummary(stringResource(R.string.settings_doh_running))
        if (results.isNotEmpty()) SettingSummary(stringResource(R.string.settings_doh_times_hint))
        val main = results.firstOrNull()?.second?.candidate
        val passed = main?.millis?.size == 3 && main.error == null
        if (passed && selected != candidate) {
            if (selected == null) SettingSummary(stringResource(R.string.settings_doh_enable_scope, targets.joinToString("、")))
            if (results.drop(1).any { it.second.candidate.error != null }) {
                SettingSummary(stringResource(R.string.settings_doh_images_failed))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (request != null) {
                OutlinedButton({ request = null }) { Text(stringResource(R.string.settings_doh_cancel_test)) }
            } else {
                OutlinedButton({ confirm = true }) {
                    Text(stringResource(if (results.isEmpty() && selected != candidate) R.string.settings_doh_test else R.string.settings_doh_retest))
                }
                if (selected != candidate) {
                    Button({ if (passed && isCurrent()) onEnable() }, enabled = passed) { Text(stringResource(R.string.settings_doh_enable)) }
                }
            }
        }
    }

    if (confirm) {
        var images by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { confirm = false }, shape = HiShapeTokens.Large,
            title = { Text(stringResource(R.string.settings_doh_test)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.settings_doh_scope, baseline, candidate.label, targets.first()))
                    if (selected == candidate) SettingSummary(stringResource(R.string.settings_doh_retest_hint))
                    if (targets.size > 1) {
                        DohCheckbox(stringResource(R.string.settings_doh_images, targets.drop(1).joinToString("、")), images) { images = it }
                    }
                }
            },
            dismissButton = { TextButton({ confirm = false }) { Text(stringResource(R.string.settings_action_cancel)) } },
            confirmButton = {
                TextButton({
                    confirm = false
                    results = emptyList()
                    interrupted = null
                    request = TestRequest(if (images) targets else targets.take(1))
                }) { Text(stringResource(R.string.settings_doh_start)) }
            },
        )
    }
}

@Composable
private fun Measurement(label: String, measurement: DohMeasurement) {
    val times = measurement.millis.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.settings_doh_times, it.joinToString(" / ")) }
    val error = measurement.error?.let { stringResource(it.messageId) }
    val summary = listOfNotNull(times, error).joinToString(" · ").ifEmpty { stringResource(R.string.settings_doh_error_connection) }
    SettingSummary(stringResource(R.string.settings_doh_result, label, summary))
}

private val DohError.messageId: Int
    get() = when (this) {
        DohError.DNS -> R.string.settings_doh_error_dns
        DohError.TLS -> R.string.settings_doh_error_tls
        DohError.TIMEOUT -> R.string.settings_doh_error_timeout
        DohError.CONNECTION -> R.string.settings_doh_error_connection
        DohError.CHANGED -> R.string.settings_doh_error_changed
        DohError.CANCELLED -> R.string.settings_doh_error_cancelled
    }
