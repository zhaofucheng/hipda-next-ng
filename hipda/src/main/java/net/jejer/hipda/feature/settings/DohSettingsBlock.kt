package net.jejer.hipda.feature.settings

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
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
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.DirectConnectMode
import net.jejer.hipda.data.settings.DohServer
import net.jejer.hipda.data.settings.DohSettings
import net.jejer.hipda.feature.common.contentAccentOn
import net.jejer.hipda.ui.designsystem.HiFilledFieldError
import net.jejer.hipda.ui.designsystem.HiFilledTextField
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme

private enum class ServiceDialog { Add, Edit, Delete }

// Never display personal paths outside the editor, including in accessibility labels and previews.
internal val DohServer.displayLabel: String
    get() = if (name.isBlank() || name == host) host else "$name · $host"

private fun serviceLabels(doh: DohSettings, default: String): Map<DohServer, String> {
    val labels = doh.providers.associateWith { it.name.ifBlank { it.host } }
    val counts = (labels.values + default).groupingBy { it }.eachCount()
    return labels.mapValues { (server, label) ->
        if (counts.getValue(label) == 1 || server !in doh.custom) label else "$label #${doh.custom.indexOf(server) + 1}"
    }
}

private fun unavailableReason(settings: AppSettings, targets: List<String>, status: DohStatus): Int? = when {
    settings.directConnectMode == DirectConnectMode.SYSTEM -> R.string.settings_doh_system
    targets.isEmpty() -> R.string.settings_doh_unsupported
    settings.dohPending -> R.string.settings_doh_pending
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
    val default = stringResource(R.string.settings_doh_default)
    val labels = remember(doh.custom, default) { serviceLabels(doh, default) }
    val routes = listOf(null) + labels.keys
    val reason = unavailableReason(settings, targets, status)
    val tests = rememberDohSpeedTests(settings, onChange, network, status, targets, measure)
    val run = tests.running
    val canManage = !settings.dohPending && run == null
    var images by rememberSaveable(settings.forumServer, targets) { mutableStateOf(false) }
    val hosts = if (images) targets else targets.take(1)
    var confirmAll by remember(tests) { mutableStateOf(false) }
    var dialog by rememberSaveable(settings.forumServer, doh) { mutableStateOf<ServiceDialog?>(null) }
    var customUrl by rememberSaveable(doh.custom) { mutableStateOf<String?>(null) }
    val custom = doh.custom.firstOrNull { it.url == customUrl }
    val dismiss = { dialog = null }
    val samples = routes.associateWith(tests::result)

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        if (reason != null) {
            val message = if (doh.selected == null) R.string.settings_doh_unavailable else R.string.settings_doh_paused
            SettingSummary(stringResource(message, stringResource(reason)))
        } else {
            SettingSummary(stringResource(R.string.settings_doh_hint, DOH_ROUNDS))
            SettingSummary(stringResource(R.string.settings_doh_privacy, hosts.joinToString("、")))
            if (doh.selected != null) {
                if (status.fallbackHosts.isNotEmpty()) {
                    SettingSummary(stringResource(R.string.settings_doh_fallback, status.fallbackHosts.joinToString("、")))
                }
                if (status.failedHosts.isNotEmpty()) {
                    HiFilledFieldError(stringResource(R.string.settings_doh_failed_hosts, status.failedHosts.joinToString("、")))
                }
            }
        }
        FlowRow(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (targets.size > 1) {
                DohCheckbox(stringResource(R.string.settings_doh_images), images, enabled = reason == null && run == null) {
                    images = it
                }
            }
            TextButton(onClick = { if (run != null) tests.cancel() else confirmAll = true }, enabled = reason == null) {
                Text(stringResource(if (run == null) R.string.settings_doh_all else R.string.settings_doh_cancel_test))
            }
        }
        if (run != null && run.batch) SettingSummary(stringResource(R.string.settings_doh_progress, run.completed, run.total))
        tests.interruption?.let { HiFilledFieldError(stringResource(it.messageId)) }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Leave room for the name and timing when both action icons would crowd the text.
            val textWidth = with(LocalDensity.current) { MaterialTheme.typography.bodySmall.fontSize.toDp() * 13 }
            val selectorWidth = with(LocalDensity.current) { (MaterialTheme.typography.labelSmall.fontSize.toDp() * 3 + 4.dp).coerceAtLeast(36.dp) }
            val contentWidth = maxWidth - selectorWidth - 4.dp
            val stackActions = contentWidth < textWidth + 96.dp
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                @Composable
                fun Nodes(group: List<DohServer?>) {
                    for (route in group) key(route) {
                        val custom = route != null && route in doh.custom
                        val actionsWidth = if (custom && !stackActions) 96.dp else 48.dp
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        DohNodeRow(
                            route = route,
                            label = if (route == null) default else labels.getValue(route),
                            settings = settings,
                            tests = tests,
                            hosts = hosts,
                            available = reason == null,
                            sample = samples[route],
                            selectorWidth = selectorWidth,
                            actionsWidth = actionsWidth,
                            statusWidth = ((contentWidth - actionsWidth) * 0.6f).coerceAtLeast(0.dp),
                            onManage = {
                                customUrl = route?.url
                                dialog = it
                            },
                        )
                    }
                }
                Nodes(routes.filterNot { it in doh.custom })
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.settings_doh_custom), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    IconButton({ dialog = ServiceDialog.Add }, enabled = canManage) {
                        Icon(Icons.Rounded.Add, stringResource(R.string.settings_doh_add))
                    }
                }
                Nodes(doh.custom)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        DohProfileActions(doh, onChange, enabled = canManage)
        if (samples[doh.selected]?.main?.passed == false) SettingSummary(stringResource(R.string.settings_doh_retest_failed))
        if (samples.values.any { it != null }) SettingSummary(stringResource(R.string.settings_doh_times_hint))
        if (doh.selected != null && reason == null) {
            SettingSummary(stringResource(R.string.settings_doh_enable_scope, targets.joinToString("、")))
        }
    }
    if (confirmAll) {
        AlertDialog(
            onDismissRequest = { confirmAll = false }, shape = HiShapeTokens.Large,
            title = { Text(stringResource(R.string.settings_doh_all)) },
            text = {
                Text(
                    stringResource(R.string.settings_doh_all_scope, labels.size, hosts.joinToString("、"), DOH_ROUNDS),
                    Modifier.verticalScroll(rememberScrollState()),
                )
            },
            dismissButton = { TextButton({ confirmAll = false }) { Text(stringResource(R.string.settings_action_cancel)) } },
            confirmButton = {
                TextButton({ confirmAll = false; tests.start(routes, hosts) }) { Text(stringResource(R.string.settings_doh_start)) }
            },
        )
    }
    when (dialog) {
        ServiceDialog.Add, ServiceDialog.Edit -> DohEditor(
            doh, if (dialog == ServiceDialog.Edit) custom else null, dismiss,
        ) { updated ->
            onChange(updated)
            dismiss()
        }
        ServiceDialog.Delete -> if (custom != null) {
            AlertDialog(
                onDismissRequest = dismiss, shape = HiShapeTokens.Large,
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(stringResource(R.string.settings_doh_delete_confirm, labels.getValue(custom)))
                        if (doh.selected == custom) SettingSummary(stringResource(R.string.settings_doh_delete_selected))
                    }
                },
                dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.settings_action_cancel)) } },
                confirmButton = {
                    TextButton({ onChange(doh.remove(custom)); dismiss() }) { Text(stringResource(R.string.settings_doh_delete_action)) }
                },
            )
        }
        null -> Unit
    }
}

@Composable
private fun DohNodeRow(
    route: DohServer?,
    label: String,
    settings: AppSettings,
    tests: DohSpeedTests,
    hosts: List<String>,
    available: Boolean,
    sample: DohTestResult?,
    selectorWidth: Dp,
    actionsWidth: Dp,
    statusWidth: Dp,
    onManage: (ServiceDialog) -> Unit,
) {
    val run = tests.running
    val selected = !settings.dohPending && route == settings.doh.selected
    val custom = route?.takeIf { it in settings.doh.custom }
    val paused = !available && route != null
    val activeTest = run?.takeIf { route in it.routes && sample == null }
    val running = activeTest != null
    val canTest = available && run?.batch != true
    val canSelect = !settings.dohPending && (route == null || canTest && !running)
    val canManage = !settings.dohPending && run == null
    val colors = MaterialTheme.colorScheme
    val ink = HiTheme.state.eInkMode
    val background = if (selected && !ink) colors.primary.copy(alpha = 0.08f).compositeOver(colors.surface) else colors.surface
    val accent = colors.contentAccentOn(background)
    val type = MaterialTheme.typography
    val highlight = when {
        !selected -> Modifier
        ink -> Modifier.border(1.dp, colors.outline, HiShapeTokens.Small)
        else -> Modifier.background(background, HiShapeTokens.Small)
    }
    Row(Modifier.fillMaxWidth().clip(HiShapeTokens.Small).then(highlight), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f)
                .selectable(selected, enabled = canSelect, role = Role.RadioButton) { tests.choose(route, hosts) }
                .heightIn(min = 56.dp).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Column(Modifier.width(selectorWidth), horizontalAlignment = Alignment.CenterHorizontally) {
                RadioButton(selected, onClick = null, enabled = canSelect || selected)
                val badge = when {
                    paused && selected -> R.string.settings_doh_inactive
                    sample?.fastest == true -> R.string.settings_doh_fastest
                    selected -> R.string.settings_doh_current
                    else -> null
                }
                if (badge != null) Text(stringResource(badge), style = type.labelSmall, color = accent, maxLines = 1)
            }
            // Each line keeps its own trailing value. Long names and hosts can scroll without revealing a URL path.
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        label, Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        style = type.titleSmall, color = if (selected) accent else colors.onSurface, maxLines = 1,
                    )
                    when {
                        activeTest != null -> {
                            val message = if (activeTest.activate) R.string.settings_doh_verifying else R.string.settings_doh_running
                            val short = if (activeTest.activate) R.string.settings_doh_verifying_short else message
                            CompactStatus(stringResource(short), stringResource(message), statusWidth, error = false)
                        }
                        sample != null -> Measurement(sample.main, statusWidth, image = false)
                    }
                }
                val detail = when {
                    route == null -> stringResource(R.string.settings_doh_default_detail)
                    route.name.isNotBlank() && route.name != route.host -> route.host
                    else -> null
                }
                if (detail != null || sample?.image != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (detail != null) {
                            Text(
                                detail, Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                                style = type.bodySmall, color = colors.onSurfaceVariant, maxLines = 1,
                            )
                        }
                        if (sample?.image != null) Measurement(sample.image, statusWidth, image = true)
                    }
                }
            }
        }
        FlowRow(Modifier.width(actionsWidth), itemVerticalAlignment = Alignment.CenterVertically) {
            val action = stringResource(when {
                running && canTest -> R.string.settings_action_cancel
                sample != null -> R.string.settings_doh_retest
                else -> R.string.settings_doh_test
            })
            IconButton(
                onClick = { if (running) tests.cancel() else tests.start(listOf(route), hosts) },
                enabled = canTest,
                modifier = Modifier.size(48.dp),
            ) {
                val description = "$action $label"
                if (running && canTest) {
                    Icon(Icons.Rounded.Close, description, Modifier.size(20.dp))
                } else {
                    Icon(painterResource(R.drawable.ic_connection_speed), description, Modifier.size(20.dp))
                }
            }
            if (custom != null) {
                var menu by remember { mutableStateOf(false) }
                Box(Modifier.width(48.dp)) {
                    IconButton({ menu = true }, enabled = canManage) {
                        Icon(Icons.Rounded.MoreVert, stringResource(R.string.settings_doh_manage, label), tint = colors.onSurfaceVariant)
                    }
                    DropdownMenu(expanded = menu && canManage, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.settings_doh_edit)) },
                            onClick = { menu = false; onManage(ServiceDialog.Edit) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.settings_doh_delete), color = colors.error) },
                            onClick = { menu = false; onManage(ServiceDialog.Delete) })
                    }
                }
            }
        }
    }
}

@Composable
private fun Measurement(sample: DohMeasurement, maxWidth: Dp, image: Boolean) {
    val time = sample.averageMs?.roundToLong()
    val value = if (time == null) {
        stringResource((sample.error ?: DohError.CONNECTION).messageId)
    } else stringResource(R.string.settings_doh_times, time)
    val format = if (image) R.string.settings_doh_image_result else R.string.settings_doh_main_result
    val description = stringResource(format, value, sample.millis.size, DOH_ROUNDS)
    val short = if (time == null) value else stringResource(
        R.string.settings_doh_short_result, time, sample.millis.size, DOH_ROUNDS,
    )
    val label = if (image) stringResource(R.string.settings_doh_short_image, short) else short
    CompactStatus(label, description, maxWidth, error = !sample.passed)
}

@Composable
private fun CompactStatus(label: String, description: String, maxWidth: Dp, error: Boolean) {
    Text(
        label,
        Modifier.widthIn(max = maxWidth).horizontalScroll(rememberScrollState())
            .clearAndSetSemantics { text = AnnotatedString(description) },
        maxLines = 1, style = MaterialTheme.typography.labelMedium,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun DohEditor(doh: DohSettings, original: DohServer?, onDismiss: () -> Unit, onSave: (DohSettings) -> Unit) {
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
                HiFilledTextField(name, { name = it; error = null }, label = stringResource(R.string.settings_doh_name), singleLine = true, inModal = true)
                HiFilledTextField(
                    url, { url = it; error = null },
                    label = stringResource(R.string.settings_doh_url),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    singleLine = true, inModal = true,
                )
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
                    else -> onSave(updated)
                }
            }) { Text(stringResource(R.string.settings_doh_save)) }
        },
    )
}

@Composable
private fun DohCheckbox(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.heightIn(min = 48.dp).toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Text(label, style = MaterialTheme.typography.bodyMedium)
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
