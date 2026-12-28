package net.jejer.hipda.feature.threaddetail.body

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import net.jejer.hipda.R
import net.jejer.hipda.data.threaddetail.ThreadDetailFloorItem
import net.jejer.hipda.feature.common.readablePrimaryOn
import net.jejer.hipda.feature.threaddetail.interact.extractFloorPlainText
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme

internal typealias ReplyPreviewLoader = suspend (pid: String, tid: String?) -> ThreadDetailFloorItem?
internal val LocalReplyPreviewLoader = staticCompositionLocalOf<ReplyPreviewLoader?> { null }

@Composable
internal fun ReplyPreviewButton(
    pid: String,
    tid: String?,
    label: String,
    load: ReplyPreviewLoader,
    jump: () -> Unit,
) {
    var expanded by remember(pid, tid) { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    val eInk = HiTheme.state.eInkMode
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = stringResource(R.string.thread_detail_reply_preview),
                modifier = Modifier.size(18.dp),
                tint = cs.readablePrimaryOn(cs.background),
            )
        }
        if (!expanded) return@Box
        var loading by remember { mutableStateOf(true) }
        var preview by remember { mutableStateOf<ThreadDetailFloorItem?>(null) }
        LaunchedEffect(pid, tid, load) {
            loading = true
            preview = try {
                load(pid, tid)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                loading = false
            }
        }
        DropdownMenu(
            expanded = true,
            onDismissRequest = { expanded = false },
            modifier = Modifier.width(284.dp),
            shape = HiShapeTokens.Medium,
            containerColor = cs.surfaceContainerHigh,
            shadowElevation = if (eInk) 0.dp else 4.dp,
            border = if (eInk) BorderStroke(1.dp, HiEInkTokens.InkBlack) else null,
        ) {
            val item = preview
            val floor = item?.floor
            val title = if (floor == null) label else stringResource(R.string.thread_detail_floor_title, floor.floor, floor.author)
            val summary = when {
                loading -> stringResource(R.string.state_loading)
                item == null -> stringResource(R.string.thread_detail_reply_preview_failed)
                item.isAuthorBlocked -> stringResource(R.string.common_floor_blocked_compact, item.floor.author, item.floor.floor)
                else -> remember(item) { extractFloorPlainText(item.floor) }.ifBlank {
                    stringResource(R.string.thread_detail_reply_preview_no_text)
                }
            }
            Column(Modifier.padding(horizontal = 14.dp)) {
                Text(title, style = MaterialTheme.typography.labelLarge, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                Text(summary, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface, maxLines = 4, overflow = TextOverflow.Ellipsis)
                TextButton(
                    onClick = {
                        expanded = false
                        jump()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = cs.readablePrimaryOn(cs.surfaceContainerHigh)),
                    modifier = Modifier.align(Alignment.End),
                ) { Text(stringResource(R.string.thread_detail_reply_preview_jump)) }
            }
        }
    }
}
