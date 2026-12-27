package net.jejer.hipda.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import net.jejer.hipda.R
import net.jejer.hipda.data.network.DOH_ROUNDS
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
import net.jejer.hipda.feature.compose.ComposeVectorIcons
import net.jejer.hipda.ui.designsystem.HiFilledFieldError
import net.jejer.hipda.ui.designsystem.HiFilledTextField
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.state.HiLoadingSpinner

private const val CUSTOM_PROVIDER = "custom"
private enum class ServiceDialog { Providers, Addresses, Add, Edit, Delete }

// 路径可能含个人标识。同名、同主机的自定义地址用列表序号区分，完整 URL 只在编辑时显示。
private fun serviceLabels(custom: List<DohServer>): Map<DohServer, String> {
    val labels = (DohServer.presets + custom).associateWith { server ->
        if (server.isPreset) server.name else {
            val host = server.host
            if (server.name.isBlank() || server.name == host) host else "${server.name} · $host"
        }
    }
    val counts = labels.values.groupingBy { it }.eachCount()
    return labels.mapValues { (server, label) ->
        if (counts.getValue(label) == 1 || server.isPreset) label else "$label #${custom.indexOf(server) + 1}"
    }
}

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
    val labels = remember(doh.custom) { serviceLabels(doh.custom) }
    // 提供商与已启用的配置分开。选取或编辑地址均不触发请求。
    var providerUrl by rememberSaveable(settings.forumServer) { mutableStateOf<String?>(null) }
    var customUrl by rememberSaveable(settings.forumServer) { mutableStateOf<String?>(null) }
    val preset = when (providerUrl) {
        null -> (selected ?: DohServer.presets.first()).takeIf { it.isPreset }
        else -> DohServer.presets.firstOrNull { it.url == providerUrl }
    }
    val candidate = preset ?: doh.custom.firstOrNull { it.url == (customUrl ?: selected?.url) } ?: doh.custom.firstOrNull()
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

    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (selected == null) {
            if (reason == null) SettingSummary(stringResource(R.string.settings_doh_default_hint))
        } else {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                val label = if (reason == null) R.string.settings_doh_selected else R.string.settings_doh_inactive
                Text(stringResource(label, labels.getValue(selected)), style = MaterialTheme.typography.bodyMedium)
                TextButton({ onChange(doh.select(null)) }) { Text(stringResource(R.string.settings_doh_reset)) }
            }
            if (reason == null) {
                if (status.fallbackHosts.isNotEmpty()) {
                    SettingSummary(stringResource(R.string.settings_doh_fallback, status.fallbackHosts.joinToString("、")))
                }
                if (status.failedHosts.isNotEmpty()) {
                    HiFilledFieldError(stringResource(R.string.settings_doh_failed_hosts, status.failedHosts.joinToString("、")))
                }
            }
        }
        NetworkCard {
            ProviderRow(
                stringResource(R.string.settings_doh_provider),
                preset?.name ?: stringResource(R.string.settings_doh_custom),
                painterResource(R.drawable.ic_dns_server),
            ) { dialog = ServiceDialog.Providers }
            if (preset == null) {
                HorizontalDivider()
                ProviderRow(
                    stringResource(R.string.settings_doh_custom_url),
                    candidate?.let(labels::getValue) ?: stringResource(R.string.settings_doh_empty),
                    rememberVectorPainter(ComposeVectorIcons.Link),
                ) { dialog = if (candidate == null) ServiceDialog.Add else ServiceDialog.Addresses }
            }
        }
        val unavailable = when {
            reason != null -> stringResource(
                if (selected == null) R.string.settings_doh_unavailable else R.string.settings_doh_paused,
                stringResource(reason),
            )
            candidate == null -> stringResource(R.string.settings_doh_url_required)
            else -> null
        }
        NetworkCard {
            if (unavailable != null || candidate == null) {
                SpeedRow(stringResource(R.string.settings_doh_test), unavailable.orEmpty(), enabled = false) {}
            } else {
                key(settings.forumServer, settings.directConnectMode, selected, status.generation, candidate, targets) {
                    DohTest(settings, candidate, labels, targets, network, status.generation, compare) {
                        onChange(doh.select(candidate))
                    }
                }
            }
        }
        if (selected != null && reason == null) {
            SettingSummary(stringResource(R.string.settings_doh_enable_scope, targets.joinToString("、")))
        }
    }

    when (dialog) {
        ServiceDialog.Providers -> ChoiceSheet(stringResource(R.string.settings_doh_provider), dismiss) {
            for (server in DohServer.presets) {
                SettingChoiceRow(server.name, server == preset, server.url) {
                    providerUrl = server.url
                    dismiss()
                }
            }
            SettingChoiceRow(stringResource(R.string.settings_doh_custom), preset == null) {
                providerUrl = CUSTOM_PROVIDER
                dismiss()
            }
        }
        ServiceDialog.Addresses -> ChoiceSheet(stringResource(R.string.settings_doh_custom_url), dismiss) {
            for (server in doh.custom) {
                SettingChoiceRow(labels.getValue(server), server == candidate) {
                    customUrl = server.url
                    dismiss()
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton({ dialog = ServiceDialog.Add }) { Text(stringResource(R.string.settings_doh_add)) }
                if (candidate != null) {
                    TextButton({ dialog = ServiceDialog.Edit }) { Text(stringResource(R.string.settings_doh_edit)) }
                    TextButton({ dialog = ServiceDialog.Delete }) {
                        Text(stringResource(R.string.settings_doh_delete), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        ServiceDialog.Add, ServiceDialog.Edit -> DohEditor(
            doh, if (dialog == ServiceDialog.Edit) candidate else null, dismiss,
        ) { server, updated ->
            providerUrl = CUSTOM_PROVIDER
            customUrl = server.url
            onChange(updated)
            dismiss()
        }
        ServiceDialog.Delete -> if (candidate != null) {
            AlertDialog(
                onDismissRequest = dismiss, shape = HiShapeTokens.Large,
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(stringResource(R.string.settings_doh_delete_confirm, labels.getValue(candidate)))
                        if (selected == candidate) SettingSummary(stringResource(R.string.settings_doh_delete_selected))
                    }
                },
                dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.settings_action_cancel)) } },
                confirmButton = {
                    TextButton({
                        providerUrl = CUSTOM_PROVIDER
                        customUrl = null
                        onChange(doh.remove(candidate))
                        dismiss()
                    }) { Text(stringResource(R.string.settings_doh_delete_action)) }
                },
            )
        }
        null -> Unit
    }
}

@Composable
private fun NetworkCard(content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(), shape = HiShapeTokens.Large,
        color = colors.surface, border = BorderStroke(1.dp, colors.outlineVariant),
    ) { Column(content = content) }
}

@Composable
private fun RowIcon(painter: Painter) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.size(40.dp).background(colors.surfaceContainerHigh, HiShapeTokens.Full), Alignment.Center) {
        Icon(painter, contentDescription = null, modifier = Modifier.size(22.dp), tint = colors.onSurfaceVariant)
    }
}

@Composable
private fun ProviderRow(title: String, summary: String, icon: Painter, onClick: () -> Unit) {
    ClickableSettingRow(
        title, summary, role = Role.Button, leading = { RowIcon(icon) },
        trailing = { Icon(Icons.Rounded.KeyboardArrowDown, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        onClick = onClick,
    )
}

@Composable
private fun SpeedRow(title: String, summary: String, enabled: Boolean = true, running: Boolean = false, onClick: () -> Unit) {
    Box(Modifier.alpha(if (enabled || HiTheme.state.eInkMode) 1f else 0.8f)) {
        ClickableSettingRow(
            title, summary, role = Role.Button, enabled = enabled,
            leading = {
                if (running) Box(Modifier.size(40.dp), Alignment.Center) { HiLoadingSpinner(Modifier.size(22.dp)) }
                else RowIcon(painterResource(R.drawable.ic_connection_speed))
            },
            onClick = onClick,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChoiceSheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
            Text(title, Modifier.padding(bottom = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            Column(Modifier.fillMaxWidth().selectableGroup(), content = content)
        }
    }
}

@Composable
private fun DohEditor(doh: DohSettings, original: DohServer?, onDismiss: () -> Unit, onSave: (DohServer, DohSettings) -> Unit) {
    var name by rememberSaveable { mutableStateOf(original?.name.orEmpty()) }
    var url by rememberSaveable { mutableStateOf(original?.url.orEmpty()) }
    var ips by rememberSaveable { mutableStateOf(original?.bootstrapIps.orEmpty().joinToString(", ")) }
    var post by rememberSaveable { mutableStateOf(original?.post ?: false) }
    var advanced by rememberSaveable { mutableStateOf(ips.isNotBlank() || post) }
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
                HiFilledTextField(
                    url, { url = it; error = null },
                    label = stringResource(R.string.settings_doh_url),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    singleLine = true, inModal = true,
                )
                HiFilledTextField(name, { name = it; error = null }, label = stringResource(R.string.settings_doh_name), singleLine = true, inModal = true)
                TextButton({ advanced = !advanced }) {
                    Text(stringResource(R.string.settings_doh_advanced))
                    Icon(if (advanced) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, null)
                }
                if (advanced) {
                    HiFilledTextField(ips, { ips = it; error = null }, label = stringResource(R.string.settings_doh_ips), singleLine = true, inModal = true)
                    DohCheckbox(stringResource(R.string.settings_doh_post), post) { post = it; error = null }
                }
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
    labels: Map<DohServer, String>,
    targets: List<String>,
    network: StateFlow<DohStatus>,
    generation: Long,
    compare: suspend (AppSettings, DohServer, String) -> DohComparison,
    onEnable: () -> Unit,
) {
    val selected = settings.doh.selected
    val baseline = selected?.takeUnless { it == candidate }?.let(labels::getValue) ?: stringResource(R.string.settings_doh_default)
    val candidateLabel = labels.getValue(candidate)
    var confirm by remember { mutableStateOf(false) }
    var request by remember { mutableStateOf<TestRequest?>(null) }
    var results by remember { mutableStateOf<List<Pair<String, DohComparison>>>(emptyList()) }
    var interrupted by remember { mutableStateOf<DohError?>(null) }
    fun isCurrent() = network.value.let { it.generation == generation && it.paused == null }

    // 请求只由确认按钮创建，离页或更换测试条件会取消整个批次，旋转后也不自动重发。
    request?.let { run ->
        LaunchedEffect(run) {
            try {
                for (host in run.hosts) {
                    if (request !== run || !isCurrent()) return@LaunchedEffect
                    val result = try {
                        compare(settings, candidate, host)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        val failed = DohMeasurement(error = DohError.CONNECTION)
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
                    results = results + (host to result)
                }
            } finally {
                if (request === run) request = null
            }
        }
    }

    val running = request
    val title = when {
        running != null -> R.string.settings_doh_cancel_test
        results.isNotEmpty() || selected == candidate -> R.string.settings_doh_retest
        else -> R.string.settings_doh_test
    }
    val summary = if (running == null) {
        stringResource(R.string.settings_doh_compare, baseline, candidateLabel)
    } else {
        stringResource(R.string.settings_doh_running, running.hosts.getOrNull(results.size) ?: running.hosts.last())
    }
    SpeedRow(stringResource(title), summary, running = running != null) {
        if (running != null) {
            request = null
            results = emptyList()
        } else confirm = true
    }

    if (interrupted != null || results.isNotEmpty()) {
        HorizontalDivider()
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            interrupted?.let { HiFilledFieldError(stringResource(it.messageId)) }
            results.forEach { (host, comparison) ->
                Text(host, style = MaterialTheme.typography.titleSmall)
                Measurement(baseline, comparison.baseline)
                Measurement(candidateLabel, comparison.candidate)
            }
            if (running == null && interrupted == null) {
                SettingSummary(stringResource(R.string.settings_doh_times_hint, DOH_ROUNDS))
                if (candidate != selected) {
                    if (results.first().second.candidate.passed) {
                        if (results.drop(1).any { !it.second.candidate.passed }) {
                            HiFilledFieldError(stringResource(R.string.settings_doh_images_failed))
                        }
                        if (selected == null) {
                            SettingSummary(stringResource(R.string.settings_doh_enable_scope, targets.joinToString("、")))
                        }
                        Button({ if (isCurrent()) onEnable() }, Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.settings_doh_enable, candidate.name.ifBlank { candidateLabel }))
                        }
                    } else {
                        HiFilledFieldError(stringResource(R.string.settings_doh_not_passed, DOH_ROUNDS))
                    }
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
                    Text(stringResource(R.string.settings_doh_scope, baseline, candidateLabel, targets.first(), DOH_ROUNDS))
                    if (targets.size > 1) {
                        DohCheckbox(stringResource(R.string.settings_doh_images), images) { images = it }
                        SettingSummary(targets.drop(1).joinToString("、"))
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
    val value = if (measurement.passed) {
        stringResource(R.string.settings_doh_times, measurement.millis.average().roundToLong())
    } else {
        stringResource((measurement.error ?: DohError.CONNECTION).messageId)
    }
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.padding(end = 8.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            SettingSummary(stringResource(R.string.settings_doh_count, measurement.millis.size, DOH_ROUNDS))
        }
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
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
