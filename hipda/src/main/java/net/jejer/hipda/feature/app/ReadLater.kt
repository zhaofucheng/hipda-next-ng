package net.jejer.hipda.feature.app

import android.content.Context
import android.content.res.Resources
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.jejer.hipda.R
import net.jejer.hipda.data.readlater.ReadLaterEntry
import net.jejer.hipda.data.readlater.ReadLaterStore
import net.jejer.hipda.data.threaddetail.ReadLaterRefreshResult
import net.jejer.hipda.data.threaddetail.ReadLaterThreadSnapshot
import net.jejer.hipda.feature.common.*
import net.jejer.hipda.feature.settings.HiExpandableSection
import net.jejer.hipda.feature.settings.SwitchSettingRow
import net.jejer.hipda.ui.designsystem.HiCappedFontScale
import net.jejer.hipda.ui.designsystem.contrastingContent
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.hiFullscreenOverlaySafePadding
import net.jejer.hipda.ui.designsystem.state.HiLoadingSpinner

internal val LocalReadLater = staticCompositionLocalOf<ReadLaterActions?> { null }

internal fun computeReadLaterNewReplies(
    totalReplies: Int?,
    lastReadReplies: Int?,
): Int = if (totalReplies != null && lastReadReplies != null && totalReplies > lastReadReplies) {
    totalReplies - lastReadReplies
} else {
    0
}

internal class ReadLaterActions(
    private val scope: CoroutineScope,
    private val snackbar: PaneSnackbarController,
    private val resources: Resources,
) {
    fun save(entry: ReadLaterEntry): Boolean {
        val saved = ReadLaterStore.addWithUndo(entry)
        if (saved == null) {
            scope.launch { snackbar.show(resources.getString(R.string.later_full)) }
            return false
        }
        val undoAction = saved.undo
        val messageRes = if (undoAction == null) R.string.later_updated else R.string.later_saved
        scope.launch {
            snackbar.show(
                resources.getString(messageRes),
                actionLabel = if (undoAction != null) resources.getString(R.string.settings_action_undo) else null,
                onAction = undoAction,
            )
        }
        return true
    }

    fun toggle(entry: ReadLaterEntry) {
        if (ReadLaterStore.contains(entry.tid)) remove(entry.tid) else save(entry)
    }

    fun remove(tid: String? = null, target: PaneSnackbarController = snackbar, ownerScope: CoroutineScope = scope) {
        val undo = ReadLaterStore.remove(tid)
        ownerScope.launch {
            target.show(
                resources.getString(if (tid == null) R.string.later_cleared else R.string.later_removed),
                actionLabel = resources.getString(R.string.settings_action_undo),
                onAction = undo,
            )
        }
    }
}

@Composable
internal fun ReadLaterDock(
    actions: ReadLaterActions,
    host: NextAppHostViewModel,
    buttons: ReaderButtons = ReaderButtons(),
    activeThreadTid: String? = null,
) {
    val entries by ReadLaterStore.entries.collectAsStateWithLifecycle()
    val iconColorId by ReadLaterStore.iconColorId.collectAsStateWithLifecycle()
    val dockState by ReadLaterStore.dockState.collectAsStateWithLifecycle()
    if (entries.isEmpty()) return
    val context = LocalContext.current
    val refresh = LocalFloatingRefreshConfig.current
    val hasCustomDock = dockState.hasCustomDock
    val xRatio = dockState.xRatio
    val ratio = dockState.yRatio
    var open by remember { mutableStateOf(false) }

    val refreshVisible = refresh.enabled || refresh.pagingEnabled
    // U1: 首次默认左侧；仅当用户把悬浮刷新/翻屏放到左侧且待读未自定义拖动时自动避让到右侧。
    val effectiveXRatio = if (!hasCustomDock && refreshVisible && refresh.xRatio < 0.5f) {
        1f
    } else {
        xRatio
    }
    val scale = buttons.scale
    val pillSize = 42.dp * scale

    fun saveDock(nextX: Float, nextRatio: Float) {
        ReadLaterStore.saveDockPosition(context, nextX, nextRatio)
    }

    if (!open) {
        val config = FloatingRefreshConfig(
            xRatio = effectiveXRatio,
            yRatio = ratio,
        ) { nextX, y ->
            val adjustedY = if (refreshVisible && abs(nextX - refresh.xRatio) < 0.14f && abs(y - refresh.yRatio) < 0.14f) {
                val below = refresh.yRatio + 0.20f
                val above = refresh.yRatio - 0.20f
                when {
                    below <= 0.95f -> below
                    above >= 0.08f -> above
                    else -> y.coerceIn(0.08f, 0.95f)
                }
            } else {
                y.coerceIn(0.08f, 0.95f)
            }
            saveDock(nextX, adjustedY)
        }
        EdgeDock(config, pillSize, pillSize, directDrag = true) { position, drag, dragging ->
            ReadLaterFloatingPill(
                count = entries.size,
                buttons = buttons,
                modifier = position.then(drag),
                dragging = dragging,
                iconColorId = iconColorId,
                onClick = { open = true },
            )
        }
        return
    }

    val ids = remember(entries) { entries.map { it.tid } }
    val positions by remember(ids) { host.readingPositions(ids) }.collectAsStateWithLifecycle(initialValue = null)
    val pages = remember(positions) { positions.orEmpty().associate { it.tid to it.page } }
    val readReplies by remember(ids) { host.readReplyCounts(ids) }.collectAsStateWithLifecycle(initialValue = emptyMap())
    val autoRemoveOnOpen by ReadLaterStore.autoRemoveOnOpen.collectAsStateWithLifecycle()
    val snapshots = remember { mutableStateMapOf<String, ReadLaterThreadSnapshot>() }
    var refreshing by remember { mutableStateOf(false) }

    LaunchedEffect(open, positions != null) {
        if (!open || positions == null) return@LaunchedEffect
        if (entries.isEmpty()) return@LaunchedEffect
        refreshing = true
        try {
            var requestCount = 0
            for (entry in entries) {
                if (!ReadLaterStore.contains(entry.tid)) continue
                if (requestCount > 0) delay(100L)
                requestCount++
                val savedPage = pages[entry.tid] ?: 0
                when (val result = host.refreshReadLaterSnapshot(entry.tid, savedPage, entry.forumName)) {
                    is ReadLaterRefreshResult.Updated -> snapshots[entry.tid] = result.snapshot
                    ReadLaterRefreshResult.Skip -> Unit
                    ReadLaterRefreshResult.AbortBatch -> break
                }
            }
        } finally {
            refreshing = false
        }
    }

    fun openEntry(item: ReadLaterEntry, chase: Boolean) {
        open = false
        if (!chase && activeThreadTid == item.tid) return
        host.openThread(ThreadNavArgs(
            item.tid, item.title, item.fid, item.forumName, item.author,
            replyCountAtOpen = snapshots[item.tid]?.totalReplies,
            previousReplies = readReplies[item.tid], openNewReplies = chase, estimatedReplyCount = true,
        ))
    }
    ReadLaterFloatingCard(
        entries = entries,
        pages = pages,
        positionsLoaded = positions != null,
        readReplies = readReplies,
        snapshots = snapshots,
        refreshing = refreshing,
        autoRemoveOnOpen = autoRemoveOnOpen,
        iconColorId = iconColorId,
        activeThreadTid = activeThreadTid,
        onToggleAutoRemove = { ReadLaterStore.setAutoRemoveOnOpen(context, it) },
        onSelectIconColor = { ReadLaterStore.setIconColor(context, it) },
        onMoveItemUp = { tid -> ReadLaterStore.moveUp(tid) },
        onOpenThread = { openEntry(it, false) },
        onNewReplies = { openEntry(it, true) },
        onRemoveItem = { tid, feedback, sheetScope ->
            if (entries.size == 1) {
                open = false
                actions.remove(tid)
            } else {
                actions.remove(tid, feedback, sheetScope)
            }
        },
        onClearAll = {
            open = false
            actions.remove()
        },
        onDismiss = { open = false },
    )
}

@Composable
internal fun ReadLaterFloatingCard(
    entries: List<ReadLaterEntry>,
    pages: Map<String, Int>,
    positionsLoaded: Boolean,
    readReplies: Map<String, Int?>,
    snapshots: Map<String, ReadLaterThreadSnapshot>,
    refreshing: Boolean,
    autoRemoveOnOpen: Boolean,
    activeThreadTid: String?,
    onToggleAutoRemove: (Boolean) -> Unit,
    onOpenThread: (ReadLaterEntry) -> Unit,
    onRemoveItem: (tid: String, feedback: PaneSnackbarController, scope: CoroutineScope) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
    iconColorId: String = ReadLaterStore.DEFAULT_ICON_COLOR,
    onSelectIconColor: (String) -> Unit = {},
    onMoveItemUp: (String) -> Unit = {},
    onNewReplies: (ReadLaterEntry) -> Unit = onOpenThread,
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val sheetSnackbar = remember { SnackbarHostState() }
    val sheetFeedback = remember(sheetSnackbar) { MultiPaneSnackbarController(sheetSnackbar) }
    val sheetScope = rememberCoroutineScope()
    var showSettings by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(if (eInkMode) Color.Transparent else Color.Black.copy(alpha = 0.24f))
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
                .hiFullscreenOverlaySafePadding()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            val maxCardHeight = minOf(560.dp, maxHeight * 0.82f)
            Surface(
                shape = HiShapeTokens.Large,
                color = if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerLow,
                border = if (eInkMode) {
                    BorderStroke(1.25.dp, HiEInkTokens.WireframeBorder)
                } else {
                    BorderStroke(0.5.dp, cs.outlineVariant.copy(alpha = 0.6f))
                },
                shadowElevation = if (eInkMode) 0.dp else 10.dp,
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
                    .heightIn(max = maxCardHeight)
                    .clickable(remember { MutableInteractionSource() }, indication = null) {},
            ) {
                HiCappedFontScale {
                    Column(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    "${stringResource(R.string.later_title)} · ${entries.size}/${ReadLaterStore.MAX_ITEMS}",
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (refreshing) {
                                    HiLoadingSpinner(Modifier.size(16.dp), strokeWidth = 2.dp)
                                }
                            }
                            IconButton(onClick = { showSettings = !showSettings }) {
                                Icon(
                                    Icons.Rounded.Settings,
                                    contentDescription = stringResource(R.string.later_settings_cd),
                                    tint = if (showSettings && !eInkMode) cs.primary else cs.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = onClearAll, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                Text(stringResource(R.string.later_clear))
                            }
                            IconButton(onClick = onDismiss) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.settings_action_close),
                                    tint = cs.onSurfaceVariant,
                                )
                            }
                        }
                        HiExpandableSection(showSettings) {
                            Column(Modifier.fillMaxWidth()) {
                                SwitchSettingRow(
                                    title = stringResource(R.string.later_auto_remove_title),
                                    summary = stringResource(R.string.later_auto_remove_summary),
                                    checked = autoRemoveOnOpen,
                                    onCheckedChange = onToggleAutoRemove,
                                )
                                ReadLaterColorSelectorRow(
                                    selectedColorId = iconColorId,
                                    eInkMode = eInkMode,
                                    onSelect = onSelectIconColor,
                                )
                                HorizontalDivider(thickness = 0.5.dp, color = cs.outlineVariant.copy(alpha = 0.55f))
                            }
                        }
                        Text(
                            stringResource(if (autoRemoveOnOpen) R.string.later_sheet_hint_auto_remove else R.string.later_sheet_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
                        )
                        Spacer(Modifier.height(4.dp))
                        HorizontalDivider(thickness = 0.5.dp, color = cs.outlineVariant.copy(alpha = 0.55f))
                        Box(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                            LazyColumn(
                                Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(top = 4.dp, bottom = 60.dp),
                            ) {
                                itemsIndexed(entries, key = { _, it -> it.tid }) { index, item ->
                                    val isCurrent = activeThreadTid != null && activeThreadTid == item.tid
                                    val snapshot = snapshots[item.tid]
                                    val delta = computeReadLaterNewReplies(snapshot?.totalReplies, readReplies[item.tid])
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(
                                            Modifier
                                                .weight(1f)
                                                .clip(HiShapeTokens.Small)
                                                .clickable { onOpenThread(item) }
                                                .padding(horizontal = 10.dp, vertical = 10.dp),
                                            verticalArrangement = Arrangement.spacedBy(3.dp),
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                net.jejer.hipda.feature.common.ThreadTitle(
                                                    tid = item.tid,
                                                    title = remember(item.title) { androidx.compose.ui.text.AnnotatedString(item.title) },
                                                    style = LocalTextStyle.current,
                                                    modifier = Modifier.weight(1f, fill = false),
                                                    maxLines = 2,
                                                    color = if (isCurrent && !eInkMode) cs.primary else cs.onSurface,
                                                    rowBackground = cs.surfaceContainerLow,
                                                )
                                                if (delta > 0) {
                                                    val newRepliesDesc = stringResource(R.string.later_new_replies, delta)
                                                    Text(
                                                        text = "+$delta",
                                                        style = MaterialTheme.typography.labelSmall.copy(
                                                            fontWeight = if (eInkMode) FontWeight.Bold else FontWeight.SemiBold,
                                                            fontFeatureSettings = "tnum",
                                                        ),
                                                        color = if (eInkMode) HiEInkTokens.InkBlack else cs.primary,
                                                        maxLines = 1,
                                                        modifier = Modifier.semantics { contentDescription = newRepliesDesc }
                                                            .clickable(onClickLabel = stringResource(R.string.reading_new_count, delta)) {
                                                                onNewReplies(item)
                                                            },
                                                    )
                                                }
                                                if (isCurrent) {
                                                    Text(
                                                        stringResource(R.string.later_reading),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = if (eInkMode) HiEInkTokens.InkBlack else cs.onPrimaryContainer,
                                                        maxLines = 1,
                                                        modifier = Modifier
                                                            .clip(HiShapeTokens.Full)
                                                            .background(if (eInkMode) HiEInkTokens.PaperWhite else cs.primaryContainer)
                                                            .then(
                                                                if (eInkMode) Modifier.border(1.dp, HiEInkTokens.WireframeBorder, HiShapeTokens.Full)
                                                                else Modifier,
                                                            )
                                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                                    )
                                                }
                                            }
                                            val savedPage = pages[item.tid]
                                            val progress = if (!positionsLoaded) null else when {
                                                savedPage != null && (snapshot?.lastPage ?: 0) > 1 ->
                                                    stringResource(R.string.later_page_of, savedPage, snapshot!!.lastPage)
                                                savedPage != null -> stringResource(R.string.later_page, savedPage)
                                                else -> stringResource(R.string.later_unread)
                                            }
                                            val matchedRemark = item.author?.trim()?.lowercase()?.let { key ->
                                                LocalRemarks.current?.items?.values?.firstOrNull { it.username.trim().lowercase() == key }?.remark
                                            }
                                            val displayAuthor = if (matchedRemark != null && !item.author.isNullOrBlank()) "${item.author}（$matchedRemark）" else item.author
                                            val meta = listOfNotNull(displayAuthor, item.forumName, progress).joinToString(" · ")
                                            if (meta.isNotBlank()) {
                                                Text(meta, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                                            }
                                        }
                                        if (entries.size > 1) {
                                            IconButton(
                                                onClick = { onMoveItemUp(item.tid) },
                                                enabled = index > 0,
                                            ) {
                                                Icon(
                                                    Icons.Rounded.KeyboardArrowUp,
                                                    contentDescription = stringResource(R.string.later_move_up),
                                                    tint = if (index > 0) cs.onSurfaceVariant else cs.onSurfaceVariant.copy(alpha = 0.3f),
                                                )
                                            }
                                        }
                                        IconButton({ onRemoveItem(item.tid, sheetFeedback, sheetScope) }) {
                                            Icon(Icons.Rounded.Close, stringResource(R.string.later_remove))
                                        }
                                    }
                                }
                            }
                            net.jejer.hipda.ui.designsystem.feedback.HiSnackbarHost(
                                sheetSnackbar,
                                bottomClearance = 8.dp,
                                modifier = Modifier.align(Alignment.BottomCenter).wrapContentHeight(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReadLaterFinishPromptCard(
    onRemove: () -> Unit,
    onKeep: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    Surface(
        shape = HiShapeTokens.Medium,
        color = if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerLow,
        border = BorderStroke(
            width = if (eInkMode) 1.dp else 0.75.dp,
            color = if (eInkMode) HiEInkTokens.WireframeBorder else cs.outlineVariant.copy(alpha = 0.65f),
        ),
        modifier = modifier
            .widthIn(max = 680.dp)
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.later_finish_prompt_title),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = if (eInkMode) HiEInkTokens.InkBlack else cs.onSurface,
            )
            Text(
                text = stringResource(R.string.later_finish_prompt_body),
                style = MaterialTheme.typography.bodySmall,
                color = if (eInkMode) HiEInkTokens.InkBlack else cs.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onKeep) {
                    Text(stringResource(R.string.later_finish_prompt_keep))
                }
                TextButton(onClick = onRemove) {
                    Text(stringResource(R.string.later_finish_prompt_remove))
                }
            }
        }
    }
}

@Composable
private fun ReadLaterColorSelectorRow(
    selectedColorId: String,
    eInkMode: Boolean,
    onSelect: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val current = ReadLaterIconColor.fromId(selectedColorId)
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.later_color_title),
            style = MaterialTheme.typography.titleSmall,
            color = cs.onSurface,
        )
        if (eInkMode) {
            Text(
                text = stringResource(R.string.later_color_eink_hint),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        } else {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ReadLaterIconColor.entries.forEach { option ->
                    val isSelected = option == current
                    val label = stringResource(option.labelRes)
                    val swatch = resolveReadLaterAccentColor(option, cs, themeState, cs.surfaceContainerLow)
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.RadioButton) { onSelect(option.id) }
                            .semantics {
                                contentDescription = label
                                selected = isSelected
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(if (isSelected) 28.dp else 24.dp)
                                .then(
                                    if (isSelected) Modifier.border(2.dp, cs.onSurface, CircleShape).padding(2.dp)
                                    else Modifier.border(0.5.dp, cs.outlineVariant.copy(alpha = 0.6f), CircleShape),
                                )
                                .background(swatch, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isSelected) {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = swatch.contrastingContent(),
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
