package net.jejer.hipda.feature.app

import android.content.Context
import android.content.res.Resources
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import net.jejer.hipda.R
import net.jejer.hipda.data.readlater.ReadLaterEntry
import net.jejer.hipda.data.readlater.ReadLaterStore
import net.jejer.hipda.data.threaddetail.ThreadPrefetchOutcome
import net.jejer.hipda.feature.common.*
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.glass.HiGlassSurface
import net.jejer.hipda.ui.designsystem.glass.rememberHiGlassState

internal val LocalReadLater = staticCompositionLocalOf<ReadLaterActions?> { null }

internal class ReadLaterActions(
    private val scope: CoroutineScope,
    private val snackbar: PaneSnackbarController,
    private val resources: Resources,
) {
    fun save(entry: ReadLaterEntry): Boolean {
        val saved = ReadLaterStore.add(entry)
        scope.launch { snackbar.show(resources.getString(if (saved) R.string.later_saved else R.string.later_full)) }
        return saved
    }

    fun toggle(entry: ReadLaterEntry) {
        if (ReadLaterStore.contains(entry.tid)) remove(entry.tid) else save(entry)
    }

    fun remove(tid: String? = null, target: PaneSnackbarController = snackbar) {
        val undo = ReadLaterStore.remove(tid)
        scope.launch {
            target.show(
                resources.getString(if (tid == null) R.string.later_cleared else R.string.later_removed),
                actionLabel = resources.getString(R.string.settings_action_undo), onAction = undo,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReadLaterDock(actions: ReadLaterActions, host: NextAppHostViewModel, prefetch: Boolean) {
    val entries by ReadLaterStore.entries.collectAsStateWithLifecycle()
    if (entries.isEmpty()) return
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("hipda_read_later", Context.MODE_PRIVATE) }
    val refresh = LocalFloatingRefreshConfig.current
    var right by remember { mutableStateOf(prefs.getBoolean("right", true)) }
    var ratio by remember { mutableFloatStateOf(prefs.getFloat("ratio", 0.62f)) }
    var open by remember { mutableStateOf(false) }
    if (!open) {
        val otherSide = (refresh.enabled || refresh.pagingEnabled) && refresh.onRight == right &&
            kotlin.math.abs(refresh.yRatio - ratio) < 0.35f
        val config = FloatingRefreshConfig(onRight = if (otherSide) !right else right, yRatio = ratio) { side, y ->
            right = side
            ratio = y
            prefs.edit { putBoolean("right", side); putFloat("ratio", y) }
        }
        key(config.onRight, ratio) {
            EdgeDock(config, 68.dp, 42.dp) { position, drag, dragging ->
                HiGlassSurface(
                    rememberHiGlassState(), position.size(68.dp, 42.dp).then(drag).clickable(enabled = !dragging) { open = true },
                    shape = HiShapeTokens.Full,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(HiTopBarIcons.ReadLaterFilled, stringResource(R.string.later_title), Modifier.size(19.dp))
                        Text(entries.size.toString(), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        return
    }
    val ids = remember(entries) { entries.map { it.tid } }
    val positions by remember(ids) { host.readingPositions(ids) }.collectAsStateWithLifecycle(initialValue = null)
    val pages = remember(positions) { positions.orEmpty().associate { it.tid to it.page } }
    LaunchedEffect(prefetch, positions != null) {
        if (!prefetch) return@LaunchedEffect
        val saved = positions ?: return@LaunchedEffect
        val skip = saved.filter { it.page > 1 || it.filterMode != net.jejer.hipda.data.local.ReadingFilterMode.NONE }.map { it.tid }.toSet()
        for (entry in entries.filterNot { it.tid in skip || host.peekCachedThreadPage1(it.tid) != null }.take(5)) {
            if (ReadLaterStore.contains(entry.tid) && host.prefetchThread(entry.tid, entry.forumName) == ThreadPrefetchOutcome.AbortBatch) break
        }
    }
    val sheetSnackbar = remember { SnackbarHostState() }
    val sheetFeedback = remember(sheetSnackbar) { SingleHostPaneSnackbarController(sheetSnackbar) }
    ModalBottomSheet(onDismissRequest = { open = false }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.later_title) + " (${entries.size})", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton({ actions.remove() }) { Text(stringResource(R.string.later_clear)) }
        }
        SnackbarHost(sheetSnackbar)
        LazyColumn(Modifier.fillMaxWidth().navigationBarsPadding()) {
            items(entries, key = { it.tid }) { item ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable {
                        open = false
                        host.openThread(ThreadNavArgs(item.tid, item.title, item.fid, item.forumName, item.author))
                    }.padding(10.dp)) {
                        Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val progress = pages[item.tid]?.let { stringResource(R.string.later_page, it) } ?: stringResource(R.string.later_unread)
                        Text(listOfNotNull(item.author, item.forumName, progress).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton({ if (entries.size == 1) actions.remove(item.tid) else actions.remove(item.tid, sheetFeedback) }) { Icon(Icons.Rounded.Close, stringResource(R.string.later_remove)) }
                }
            }
        }
    }
}
