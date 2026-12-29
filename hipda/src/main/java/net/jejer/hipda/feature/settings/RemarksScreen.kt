package net.jejer.hipda.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.jejer.hipda.R
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.user.RemarkJson
import net.jejer.hipda.data.user.UserRemark
import net.jejer.hipda.feature.common.LocalRemarks
import net.jejer.hipda.feature.common.accountAvatarUrl
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme

@Composable
internal fun RemarksScreen(
    back: () -> Unit,
    padding: PaddingValues,
    modifier: Modifier,
    forumServer: String = AppSettings.DEFAULT_FORUM_SERVER,
    onOpenUserProfile: ((uid: String, username: String) -> Unit)? = null,
) {
    val controller = LocalRemarks.current ?: return
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    val records = controller.items
    var keyword by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    var preview by remember { mutableStateOf<List<UserRemark>?>(null) }
    var menu by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var message by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }

    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            try {
                preview = withContext(Dispatchers.IO) {
                    require(uri.scheme == "content")
                    requireNotNull(resolver.openInputStream(uri)).use { RemarkJson.readFrom(it).items }
                }
                message = 0
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = R.string.remark_invalid }
            finally { busy = false }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    require(uri.scheme == "content")
                    val bytes = RemarkJson.encode(records.values)
                    requireNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                }
                message = R.string.remark_export_done
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = R.string.remark_failure }
            finally { busy = false }
        }
    }
    fun launchPicker(action: () -> Unit) {
        menu = false
        try { action() } catch (_: RuntimeException) { message = R.string.remark_failure }
    }
    val filtered = remember(records, keyword) {
        val query = keyword.trim()
        records.values.filter { it.uid.contains(query) || it.username.contains(query, true) || it.remark.contains(query, true) }
            .sortedByDescending { it.updatedAt }
    }
    Column(modifier.fillMaxSize()) {
        SettingsSolidTopBar(stringResource(R.string.remark_title), false, true, back) {
            IconButton({ controller.edit() }) { Icon(Icons.Rounded.Add, stringResource(R.string.remark_add)) }
            Box {
                IconButton({ menu = true }, enabled = !busy) { Icon(Icons.Rounded.MoreVert, "更多") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text(stringResource(R.string.remark_import)) }, {
                        launchPicker { load.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
                    })
                    DropdownMenuItem({ Text(stringResource(R.string.remark_export)) }, {
                        launchPicker { export.launch("hipda-user-remarks-${java.time.LocalDate.now()}.json") }
                    }, enabled = records.isNotEmpty())
                    DropdownMenuItem({ Text(stringResource(R.string.remark_clear)) }, { menu = false; confirmClear = true }, enabled = records.isNotEmpty())
                }
            }
        }
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp), state = listState, contentPadding = padding) {
            item(key = "remarks_header", contentType = "header") {
                OutlinedTextField(keyword, { keyword = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.remark_search)) })
                val cs = MaterialTheme.colorScheme
                val eInkMode = HiTheme.state.eInkMode
                Surface(
                    shape = HiShapeTokens.Small,
                    color = if (eInkMode) HiEInkTokens.PaperWhite else cs.secondaryContainer.copy(alpha = 0.55f),
                    border = if (eInkMode) BorderStroke(1.dp, HiEInkTokens.WireframeBorder) else BorderStroke(0.5.dp, cs.outlineVariant.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Warning,
                            contentDescription = null,
                            tint = if (eInkMode) HiEInkTokens.InkBlack else cs.onSecondaryContainer,
                            modifier = Modifier.padding(top = 2.dp).size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.remark_hint),
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                            color = if (eInkMode) HiEInkTokens.InkBlack else cs.onSecondaryContainer,
                        )
                    }
                }
                if (busy) {
                    if (eInkMode) net.jejer.hipda.ui.designsystem.state.HiLoadingSpinner(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                if (message != 0) Text(stringResource(message), color = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.remark_count, records.size), style = MaterialTheme.typography.labelLarge)
            }
            items(filtered, key = { it.uid }) { row ->
                val openProfileLabel = stringResource(R.string.thread_detail_open_profile)
                val rowClickModifier = if (onOpenUserProfile != null) {
                    Modifier.clickable(role = Role.Button, onClickLabel = openProfileLabel) {
                        onOpenUserProfile(row.uid, row.username)
                    }
                } else {
                    Modifier.clickable { controller.edit(row.uid, row.username) }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .then(rowClickModifier)
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        UserAvatarCircle(
                            avatarUrl = accountAvatarUrl(row.uid, forumServer),
                            displayName = row.username.ifBlank { row.remark },
                            size = 36.dp,
                            modifier = Modifier.testTag("remark_avatar_${row.uid}"),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(row.remark, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOf(row.username, "UID ${row.uid}").filter(String::isNotBlank).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    IconButton({ controller.edit(row.uid, row.username) }) { Icon(Icons.Rounded.Edit, stringResource(R.string.remark_change)) }
                    IconButton({ controller.remove(row.uid) }) { Icon(Icons.Rounded.Delete, stringResource(R.string.remark_delete)) }
                }
            }
        }
    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false }, text = { Text(stringResource(R.string.remark_clear_warning)) },
        confirmButton = { TextButton({ confirmClear = false; controller.remove(null) }) { Text(stringResource(R.string.remark_clear)) } },
        dismissButton = { TextButton({ confirmClear = false }) { Text(stringResource(android.R.string.cancel)) } },
    )
    preview?.let { incoming ->
        val conflicts = incoming.count { it.uid in records }
        AlertDialog(
            onDismissRequest = { preview = null }, title = { Text(stringResource(R.string.remark_import)) },
            text = {
                Column {
                    Text(stringResource(R.string.remark_conflicts, incoming.size, conflicts))
                    LazyColumn(Modifier.heightIn(max = 220.dp)) {
                        items(incoming, key = { it.uid }) { Text("${it.remark} · ${it.username} (UID ${it.uid})", Modifier.padding(vertical = 4.dp)) }
                    }
                }
            },
            confirmButton = {
                TextButton({ controller.merge(incoming, false); preview = null }) { Text(stringResource(R.string.remark_merge)) }
            },
            dismissButton = {
                if (conflicts > 0) TextButton({ controller.merge(incoming, true); preview = null }) { Text(stringResource(R.string.remark_replace)) }
                TextButton({ preview = null }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}
