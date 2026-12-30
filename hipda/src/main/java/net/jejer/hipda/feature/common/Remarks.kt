package net.jejer.hipda.feature.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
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
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.hiTonalButtonBorder

internal val LocalRemarks = staticCompositionLocalOf<Remarks?> { null }

/** 紧凑型备注标签小图标，供帖内单行备注与原 ID 提示区分显示。 */
internal val RemarkTagIcon: ImageVector by lazy {
    ImageVector.Builder("Remarks.Tag", 24.dp, 24.dp, 24f, 24f).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(20.5f, 13.5f)
            lineTo(13.5f, 20.5f)
            curveTo(12.7f, 21.3f, 11.4f, 21.3f, 10.6f, 20.5f)
            lineTo(3.5f, 13.4f)
            verticalLineTo(4.5f)
            curveTo(3.5f, 3.9f, 3.9f, 3.5f, 4.5f, 3.5f)
            horizontalLineTo(13.4f)
            lineTo(20.5f, 10.6f)
            curveTo(21.3f, 11.4f, 21.3f, 12.7f, 20.5f, 13.5f)
            close()
            moveTo(8.5f, 8.5f)
            lineTo(8.6f, 8.5f)
        }
    }.build()
}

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
        val key = uid.trim()
        val current = items[key]
        editing = UserRemark(key, username.ifBlank { current?.username.orEmpty() }, current?.remark.orEmpty(), 0)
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
        val key = uid?.trim()
        val old = items[key]
        store.remove(key)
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
internal fun ProfileBadge(label: String, online: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = HiShapeTokens.Full, border = hiTonalButtonBorder(HiTheme.state.eInkMode),
        color = if (online) cs.primaryContainer else cs.surfaceContainerHigh,
    ) {
        Text(
            label, style = MaterialTheme.typography.labelSmall, maxLines = 1,
            color = if (online) cs.onPrimaryContainer else cs.onSurface,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
internal fun RemarkBadge(uid: String?, username: String, maxWidth: Dp = 72.dp, editable: Boolean = false) {
    val controller = LocalRemarks.current ?: return
    val record = controller.items[uid?.trim()] ?: return
    val eInkMode = HiTheme.state.eInkMode
    val action = if (editable) Modifier.clickable { controller.edit(record.uid, username) } else Modifier
    Surface(
        shape = HiShapeTokens.Small,
        color = if (eInkMode) HiEInkTokens.PaperWhite else MaterialTheme.colorScheme.surfaceContainerHighest,
        border = if (eInkMode) BorderStroke(1.dp, HiEInkTokens.WireframeBorder) else null,
        modifier = Modifier.widthIn(max = maxWidth).then(action),
    ) {
        Text(
            record.remark,
            Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = if (eInkMode) HiEInkTokens.InkBlack else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
