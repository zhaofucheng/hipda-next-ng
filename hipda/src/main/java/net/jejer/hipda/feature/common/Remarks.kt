package net.jejer.hipda.feature.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import net.jejer.hipda.R
import net.jejer.hipda.data.user.RemarkJson
import net.jejer.hipda.data.user.UserRemark
import net.jejer.hipda.data.user.UserRemarkStore
import net.jejer.hipda.parser.common.DiscuzUrlHelper
import net.jejer.hipda.ui.designsystem.HiShapeTokens

internal val LocalRemarks = staticCompositionLocalOf<Remarks?> { null }

internal class Remarks(
    private val store: UserRemarkStore,
    private val scope: CoroutineScope,
    private val snackbar: PaneSnackbarController,
    records: State<Map<String, UserRemark>>,
    private val resources: android.content.res.Resources,
) {
    val items by records
    var editing by mutableStateOf<UserRemark?>(null)
    fun edit(uid: String = "", username: String = "") {
        val current = items[uid]
        editing = UserRemark(uid, username.ifBlank { current?.username.orEmpty() }, current?.remark.orEmpty(), 0)
    }

    private fun update(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                snackbar.show(resources.getString(R.string.remark_failure))
            }
        }
    }

    fun save(item: UserRemark) = update {
        store.merge(listOf(item), true)
        editing = null
    }

    fun remove(uid: String?) = update {
        val old = items[uid]
        store.remove(uid)
        editing = null
        if (old != null) snackbar.show(
            resources.getString(R.string.remark_deleted), actionLabel = resources.getString(R.string.settings_action_undo),
        ) { update { store.merge(listOf(old), false) } }
    }

    fun merge(entries: List<UserRemark>, overwrite: Boolean) = update {
        val existing = entries.count { it.uid in items }
        store.merge(entries, overwrite)
        snackbar.show(resources.getString(R.string.remark_result, entries.size - existing,
            if (overwrite) existing else 0, if (overwrite) 0 else existing))
    }
}

@Composable
internal fun rememberRemarks(store: UserRemarkStore, snackbar: PaneSnackbarController): Remarks {
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val flow = remember(store) {
        store.records.catch { snackbar.show(resources.getString(R.string.remark_failure)) }
    }
    val records = flow.collectAsStateWithLifecycle(initialValue = emptyMap())
    return remember(store, scope, resources) { Remarks(store, scope, snackbar, records, resources) }
}

@Composable
internal fun RemarkBadge(uid: String?, username: String, maxWidth: Dp = 72.dp, editable: Boolean = false) {
    val controller = LocalRemarks.current ?: return
    val record = controller.items[uid] ?: return
    val action = if (editable) Modifier.clickable { controller.edit(record.uid, username) } else Modifier
    Surface(shape = HiShapeTokens.Small, color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier.widthIn(max = maxWidth).then(action)) {
        Text(record.remark, Modifier.padding(horizontal = 5.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun RemarkDialog(controller: Remarks) {
    val target = controller.editing ?: return
    var id by remember(target) { mutableStateOf(target.uid) }
    var name by remember(target) { mutableStateOf(target.username) }
    var value by remember(target) { mutableStateOf(target.remark) }
    val validId = DiscuzUrlHelper.isValidId(id) && id.toInt().toString() == id
    val duplicate = target.uid.isEmpty() && id in controller.items
    AlertDialog(
        onDismissRequest = { controller.editing = null },
        title = { Text(stringResource(if (target.remark.isEmpty()) R.string.remark_set else R.string.remark_change)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (target.uid.isEmpty()) {
                    OutlinedTextField(id, { id = it.trim() }, singleLine = true, label = { Text("UID") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(name, { name = it.take(128) }, singleLine = true, label = { Text(stringResource(R.string.remark_name)) })
                } else Text("$name · UID $id")
                OutlinedTextField(value, { value = it }, singleLine = true, label = { Text(stringResource(R.string.remark_limit)) },
                    isError = value.isNotEmpty() && !RemarkJson.validRemark(value.trim()))
                if (duplicate) Text(stringResource(R.string.remark_duplicate), color = MaterialTheme.colorScheme.error)
                if (target.remark.isNotBlank()) TextButton({ controller.remove(id) }) { Text(stringResource(R.string.remark_delete)) }
            }
        },
        confirmButton = {
            TextButton(
                { controller.save(UserRemark(id, name.trim().take(128), value.trim(), System.currentTimeMillis())) },
                enabled = validId && !duplicate && RemarkJson.validRemark(value.trim()),
            ) { Text(stringResource(android.R.string.ok)) }
        },
        dismissButton = { TextButton({ controller.editing = null }) { Text(stringResource(android.R.string.cancel)) } },
    )
}
