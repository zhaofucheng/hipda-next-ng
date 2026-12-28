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
import kotlinx.coroutines.flow.StateFlow
import net.jejer.hipda.R
import net.jejer.hipda.data.network.DOH_ROUNDS
import net.jejer.hipda.data.network.DohError
import net.jejer.hipda.data.network.DohMeasurement
import net.jejer.hipda.data.network.DohPause
import net.jejer.hipda.data.network.DohStatus
import net.jejer.hipda.data.network.ForumDoh
import net.jejer.hipda.data.network.compareDohRoutes
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.DirectConnectMode
import net.jejer.hipda.data.settings.DohServer
import net.jejer.hipda.data.settings.DohSettings
import net.jejer.hipda.ui.designsystem.HiFilledFieldError
import net.jejer.hipda.ui.designsystem.HiFilledTextField
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.state.HiLoadingSpinner

private enum class ServiceDialog { Add, Edit, Delete }

// Never display personal paths outside the editor. Identical names and hosts need a stable distinction.
internal val DohServer.displayLabel: String
    get() {
        val domain = host
        return if (name.isBlank() || name == domain) domain else "$name · $domain"
    }

private fun serviceLabels(doh: DohSettings): Map<DohServer, String> {
    val labels = doh.providers.associateWith { if (it in doh.custom) it.displayLabel else it.name }
    val counts = labels.values.groupingBy { it }.eachCount()
    return labels.mapValues { (server, label) ->
        if (counts.getValue(label) == 1 || server !in doh.custom) label else "$label #${doh.custom.indexOf(server) + 1}"
    }
}

@Composable
internal fun DohSettingsBlock(
    settings: AppSettings,
    onChange: (DohSettings) -> Unit,
    network: StateFlow<DohStatus> = ForumDoh.status,
    targets: List<String> = ForumDoh.targets(settings.forumServer),
    measure: suspend (AppSettings, DohServer?, String) -> DohMeasurement = ForumDoh::measure,
) {
    val status by network.collectAsStateWithLifecycle()
    val doh = settings.doh
    val selected = doh.selected
    val labels = remember(doh.custom) { serviceLabels(doh) }
    // A custom POST endpoint can share a URL with a built-in GET endpoint.
    var pendingUrl by rememberSaveable(settings.forumServer) { mutableStateOf<String?>(null) }
    var pendingCustom by rememberSaveable(settings.forumServer) { mutableStateOf(false) }
    fun choose(server: DohServer?) {
        pendingUrl = server?.url
        pendingCustom = server != null && server in doh.custom
    }
    val candidate = labels.keys.firstOrNull { it.url == pendingUrl && (it in doh.custom) == pendingCustom }
        ?: selected ?: DohServer.ali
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
        val unavailable = reason?.let {
            stringResource(if (selected == null) R.string.settings_doh_unavailable else R.string.settings_doh_paused, stringResource(it))
        }
        key(settings.forumServer, settings.directConnectMode, doh, status.generation, status.paused, targets) {
            DohTest(
                settings, candidate, labels, targets, network, status.generation, unavailable, measure,
                onChoose = ::choose,
                onEnable = { onChange(doh.select(candidate)) },
                onAdd = { dialog = ServiceDialog.Add },
            )
        }
        if (selected != null && reason == null) {
            SettingSummary(stringResource(R.string.settings_doh_enable_scope, targets.joinToString("、")))
        }
        if (candidate in doh.custom) {
            Row {
                TextButton({ dialog = ServiceDialog.Edit }) { Text(stringResource(R.string.settings_doh_edit)) }
                TextButton({ dialog = ServiceDialog.Delete }) {
                    Text(stringResource(R.string.settings_doh_delete), color = MaterialTheme.colorScheme.error)
                }
            }
        }
        DohProfileActions(doh, onChange, onAdd = { dialog = ServiceDialog.Add })
    }

    when (dialog) {
        ServiceDialog.Add, ServiceDialog.Edit -> DohEditor(
            doh, if (dialog == ServiceDialog.Edit) candidate else null, dismiss,
        ) { server, updated ->
            pendingCustom = true
            pendingUrl = server.url
            onChange(updated)
            dismiss()
        }
        ServiceDialog.Delete -> if (candidate in doh.custom) {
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
                        choose(null)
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
            content()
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

// Only a confirmed request may perform network work. Leaving this screen or changing networks invalidates it.
private class TestRequest(val hosts: List<String>, val routes: List<DohServer?>, val all: Boolean)

@Composable
private fun DohTest(
    settings: AppSettings,
    candidate: DohServer,
    labels: Map<DohServer, String>,
    targets: List<String>,
    network: StateFlow<DohStatus>,
    generation: Long,
    unavailable: String?,
    measure: suspend (AppSettings, DohServer?, String) -> DohMeasurement,
    onChoose: (DohServer) -> Unit,
    onEnable: () -> Unit,
    onAdd: () -> Unit,
) {
    val selected = settings.doh.selected
    val reference = selected?.takeUnless { it == candidate }
    val baseline = reference?.let(labels::getValue) ?: stringResource(R.string.settings_doh_default)
    val candidateLabel = labels.getValue(candidate)
    var showProviders by remember { mutableStateOf(false) }
    var confirmAll by remember { mutableStateOf<Boolean?>(null) }
    var request by remember { mutableStateOf<TestRequest?>(null) }
    var runningHost by remember { mutableStateOf<String?>(null) }
    val results = remember { mutableStateMapOf<Pair<String, DohServer?>, DohMeasurement>() }
    var interrupted by remember { mutableStateOf<DohError?>(null) }
    fun isCurrent() = network.value.let { it.generation == generation && it.paused == null }
    fun clearTest() {
        request = null
        runningHost = null
        interrupted = null
        results.clear()
    }
    LaunchedEffect(request) {
        val run = request ?: return@LaunchedEffect
        fun valid() = request === run && isCurrent() && interrupted == null
        try {
            for (host in run.hosts) {
                if (!valid()) break
                runningHost = host
                compareDohRoutes(run.routes, ::valid, { measure(settings, it, host) }) { route, result ->
                    if (result.error == DohError.CHANGED || result.error == DohError.CANCELLED) {
                        interrupted = result.error
                        results.clear()
                    } else results[host to route] = result
                }
            }
        } finally {
            if (request === run) runningHost = null
        }
    }
    val run = request
    val running = runningHost != null
    val main = targets.firstOrNull().orEmpty()
    val all = run != null && run.all
    val mainResult = results[main to candidate]
    val title = when {
        running -> R.string.settings_doh_cancel_test
        unavailable == null && (mainResult != null || selected == candidate) -> R.string.settings_doh_retest
        else -> R.string.settings_doh_test
    }
    val progress = if (run != null && run.all) {
        stringResource(R.string.settings_doh_progress, results.size, run.routes.size * run.hosts.size)
    } else stringResource(R.string.settings_doh_running, runningHost.orEmpty())
    NetworkCard {
        ProviderRow(
            stringResource(R.string.settings_doh_provider), candidateLabel, painterResource(R.drawable.ic_dns_server),
        ) { showProviders = true }
        HorizontalDivider()
        SpeedRow(
            stringResource(title),
            unavailable ?: if (running) progress else stringResource(R.string.settings_doh_compare, baseline, candidateLabel),
            enabled = unavailable == null, running = running,
        ) {
            if (running) clearTest() else confirmAll = false
        }
        if (unavailable == null && !running) {
            HorizontalDivider()
            TextButton({ if (all && results.isNotEmpty()) showProviders = true else confirmAll = true }, Modifier.fillMaxWidth()) {
                Text(stringResource(if (all && results.isNotEmpty()) R.string.settings_doh_show_results else R.string.settings_doh_all))
            }
        }
        interrupted?.let { HiFilledFieldError(stringResource(it.messageId)) }
        if (mainResult != null && run != null) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (host in run.hosts) {
                    val sample = results[host to candidate] ?: continue
                    Text(host, style = MaterialTheme.typography.titleSmall)
                    results[host to reference]?.let { Measurement(baseline, it) }
                    Measurement(candidateLabel, sample)
                }
                if (!running) {
                    SettingSummary(stringResource(R.string.settings_doh_times_hint, DOH_ROUNDS))
                    if (candidate != selected && mainResult.passed) {
                        if (run.hosts.drop(1).any { results[it to candidate]?.passed != true }) {
                            HiFilledFieldError(stringResource(R.string.settings_doh_images_failed))
                        }
                        if (selected == null) {
                            SettingSummary(stringResource(R.string.settings_doh_enable_scope, targets.joinToString("、")))
                        }
                        Button({ if (isCurrent()) onEnable() }, Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.settings_doh_enable, candidate.name.ifBlank { candidateLabel }))
                        }
                    } else if (!mainResult.passed && candidate == selected) {
                        HiFilledFieldError(stringResource(R.string.settings_doh_retest_failed))
                    } else if (!mainResult.passed) {
                        HiFilledFieldError(stringResource(R.string.settings_doh_not_passed, DOH_ROUNDS))
                    }
                }
            }
        }
    }
    if (showProviders) {
        ChoiceSheet(stringResource(R.string.settings_doh_provider), { showProviders = false }) {
            if (all && running) {
                TextButton({ clearTest() }) { Text(stringResource(R.string.settings_doh_cancel_progress, progress)) }
            } else if (!running && unavailable == null) {
                TextButton({ showProviders = false; confirmAll = true }) { Text(stringResource(R.string.settings_doh_all)) }
            }
            if (all) {
                results[main to null]?.let { Measurement(stringResource(R.string.settings_doh_default), it) }
                SettingSummary(stringResource(R.string.settings_doh_times_hint, DOH_ROUNDS))
            }
            ProviderChoices(
                labels, settings.doh, candidate, run?.takeIf { it.all }, results, running,
            ) { server ->
                if (!all && candidate != server) clearTest()
                onChoose(server)
                showProviders = false
            }
            TextButton({ showProviders = false; onAdd() }) { Text(stringResource(R.string.settings_doh_add)) }
        }
    }
    confirmAll?.let { batch ->
        var images by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { confirmAll = null }, shape = HiShapeTokens.Large,
            title = { Text(stringResource(if (batch) R.string.settings_doh_all else R.string.settings_doh_test)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (batch) stringResource(R.string.settings_doh_all_scope, labels.size, targets.first(), DOH_ROUNDS)
                        else stringResource(R.string.settings_doh_scope, baseline, candidateLabel, targets.first(), DOH_ROUNDS))
                    if (targets.size > 1) {
                        DohCheckbox(stringResource(R.string.settings_doh_images), images) { images = it }
                        SettingSummary(targets.drop(1).joinToString("、"))
                    }
                }
            },
            dismissButton = { TextButton({ confirmAll = null }) { Text(stringResource(R.string.settings_action_cancel)) } },
            confirmButton = {
                TextButton({
                    confirmAll = null
                    clearTest()
                    val routes = if (batch) listOf(null) + labels.keys else listOf(reference, candidate)
                    runningHost = targets.first()
                    request = TestRequest(if (images) targets else targets.take(1), routes, batch)
                    showProviders = batch
                }) { Text(stringResource(R.string.settings_doh_start)) }
            },
        )
    }
}

@Composable
private fun ProviderChoices(
    labels: Map<DohServer, String>,
    doh: DohSettings,
    candidate: DohServer,
    run: TestRequest?,
    results: Map<Pair<String, DohServer?>, DohMeasurement>,
    running: Boolean,
    onChoose: (DohServer) -> Unit,
) {
    val selected = doh.selected
    val main = run?.hosts?.firstOrNull().orEmpty()
    val best = if (run != null && !running) run.routes.mapNotNull { server ->
        results[main to server]?.takeIf { it.passed }?.millis?.average()
    }.minOrNull() else null
    Column(Modifier.fillMaxWidth().selectableGroup()) {
        for ((server, label) in labels) {
            val custom = server in doh.custom
            val summary = if (custom) server.host else server.url
            val sample = if (run != null) results[main to server] else null
            val details = buildList {
                if (selected == server) add(stringResource(R.string.settings_doh_current))
                if (sample != null) {
                    add(measurementText(sample))
                    if (sample.passed && sample.millis.average() == best) add(stringResource(R.string.settings_doh_fastest))
                    if (run?.hosts?.drop(1)?.any { results[it to server]?.passed == false } == true) {
                        add(stringResource(R.string.settings_doh_image_warning))
                    }
                }
            }
            val name = if (custom && server.name.isNotBlank() && server.displayLabel == label) server.name else label
            SettingChoiceRow(name, candidate == server, (listOf(summary) + details).joinToString(" · ")) {
                onChoose(server)
            }
        }
    }
}

@Composable
private fun measurementText(measurement: DohMeasurement): String = if (measurement.passed) {
    stringResource(R.string.settings_doh_times, measurement.millis.average().roundToLong())
} else {
    stringResource((measurement.error ?: DohError.CONNECTION).messageId)
}

@Composable
private fun Measurement(label: String, measurement: DohMeasurement) {
    val value = measurementText(measurement)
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
