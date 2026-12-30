package net.jejer.hipda.feature.app

import net.jejer.hipda.feature.common.identityAccentOn
import net.jejer.hipda.feature.common.authorMetadata
import android.content.res.Resources
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.jejer.hipda.R
import net.jejer.hipda.data.readlater.ReadLaterEntry
import net.jejer.hipda.data.readlater.ReadLaterStore
import net.jejer.hipda.data.threaddetail.ReadLaterRefreshResult
import net.jejer.hipda.data.threaddetail.ReadLaterThreadSnapshot
import net.jejer.hipda.feature.common.*
import net.jejer.hipda.feature.threaddetail.chrome.ThreadBottomToolbarContentGap
import net.jejer.hipda.feature.threaddetail.chrome.toolbarExtent
import net.jejer.hipda.feature.settings.SwitchSettingRow
import net.jejer.hipda.ui.designsystem.HiCappedFontScale
import net.jejer.hipda.ui.designsystem.contrastingContent
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.hiFullscreenOverlaySafePadding
import net.jejer.hipda.ui.designsystem.feedback.horizontalDismiss
import net.jejer.hipda.ui.designsystem.motion.HiMotion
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
    private val tips: FeatureTipController? = null,
) {
    fun save(entry: ReadLaterEntry, failureTarget: PaneSnackbarTarget = PaneSnackbarTarget.ContentArea): Boolean {
        val saved = ReadLaterStore.addWithUndo(entry)
        if (saved == null) {
            scope.launch { snackbar.show(resources.getString(R.string.later_full), failureTarget) }
            return false
        }
        val undoAction = saved.undo
        // 带撤销的提示不会被普通消息覆盖，在第六条保存时就给出容量反馈。
        val messageRes = when {
            undoAction == null -> R.string.later_updated
            ReadLaterStore.entries.value.size >= ReadLaterStore.MAX_ITEMS -> R.string.later_saved_full
            tips?.shouldShow(FeatureTip.READ_LATER_SWIPE) == true -> {
                tips.markSeen(FeatureTip.READ_LATER_SWIPE)
                R.string.later_saved_swipe
            }
            else -> R.string.later_saved
        }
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

    fun remove(
        tid: String? = null,
        target: PaneSnackbarController = snackbar,
        ownerScope: CoroutineScope = scope,
        region: PaneSnackbarTarget = PaneSnackbarTarget.ContentArea,
    ) {
        val undo = ReadLaterStore.remove(tid)
        ownerScope.launch {
            target.show(
                resources.getString(if (tid == null) R.string.later_cleared else R.string.later_removed),
                target = region,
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

    if (!open) {
        val config = FloatingRefreshConfig(xRatio = effectiveXRatio, yRatio = ratio) { nextX, y ->
            ReadLaterStore.saveDockPosition(context, nextX, y.coerceIn(0.08f, 0.95f))
        }
        val toolbarInset = if (activeThreadTid != null) {
            WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + buttons.toolbarExtent + ThreadBottomToolbarContentGap
        } else 0.dp
        EdgeDock(config, pillSize, pillSize, bottomInset = toolbarInset, avoidPaging = true) { position, drag, dragging, _ ->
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

private enum class ReadLaterMode { Reading, Settings, Manage }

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
    val reducedMotion = HiTheme.isReducedMotion
    val sheetSnackbar = remember { SnackbarHostState() }
    val sheetFeedback = remember(sheetSnackbar) { MultiPaneSnackbarController(sheetSnackbar) }
    val sheetScope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var mode by remember { mutableStateOf(ReadLaterMode.Reading) }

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
                .padding(10.dp),
            contentAlignment = Alignment.Center,
        ) {
            val maxCardHeight = minOf(624.dp, maxHeight)
            Surface(
                shape = HiShapeTokens.Large,
                color = cs.surfaceContainerHigh,
                border = if (eInkMode) {
                    BorderStroke(1.25.dp, HiEInkTokens.WireframeBorder)
                } else {
                    BorderStroke(0.5.dp, cs.outlineVariant.copy(alpha = 0.6f))
                },
                shadowElevation = if (eInkMode) 0.dp else 10.dp,
                modifier = Modifier
                    .widthIn(max = 488.dp)
                    .fillMaxWidth()
                    .heightIn(max = maxCardHeight)
                    .clickable(remember { MutableInteractionSource() }, indication = null) {},
            ) {
                HiCappedFontScale {
                    Column(Modifier.fillMaxWidth()) {
                        val managing = mode == ReadLaterMode.Manage
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.later_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = cs.onSurface,
                                modifier = Modifier.weight(1f, fill = false),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${entries.size}/${ReadLaterStore.MAX_ITEMS}",
                                modifier = Modifier.padding(start = 6.dp, end = 4.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                            )
                            if (refreshing && !eInkMode) HiLoadingSpinner(Modifier.size(14.dp), strokeWidth = 2.dp)
                        }
                        if (managing) {
                            TextButton(onClick = onClearAll, contentPadding = PaddingValues(horizontal = 6.dp)) {
                                Text(stringResource(R.string.later_clear), color = cs.error)
                            }
                        } else {
                            IconButton(onClick = {
                                mode = if (mode == ReadLaterMode.Settings) ReadLaterMode.Reading else ReadLaterMode.Settings
                                if (mode == ReadLaterMode.Settings) listState.requestScrollToItem(0)
                            }) {
                                Icon(
                                    Icons.Rounded.Settings,
                                    contentDescription = stringResource(R.string.later_settings_cd),
                                    tint = if (mode == ReadLaterMode.Settings) cs.primary else cs.onSurfaceVariant,
                                )
                            }
                        }
                        TextButton(
                            onClick = { mode = if (managing) ReadLaterMode.Reading else ReadLaterMode.Manage },
                            contentPadding = PaddingValues(horizontal = 6.dp),
                        ) {
                            Text(
                                stringResource(if (managing) R.string.later_done else R.string.later_manage),
                                color = cs.contentAccentOn(cs.surfaceContainerHigh),
                            )
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, stringResource(R.string.settings_action_close), tint = cs.onSurfaceVariant)
                        }
                    }
                    if (eInkMode) HorizontalDivider(color = HiEInkTokens.WireframeBorder)
                    Box(
                        Modifier.fillMaxWidth().weight(1f, fill = false)
                            .padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
                            .clip(HiShapeTokens.Medium)
                            .background(cs.surface),
                    ) {
                        LazyColumn(
                                Modifier.fillMaxWidth(),
                                state = listState,
                                contentPadding = PaddingValues(bottom = if (sheetSnackbar.currentSnackbarData == null) 0.dp else 60.dp),
                            ) {
                                if (mode == ReadLaterMode.Settings) {
                                    item(key = "settings") {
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
                                }
                                itemsIndexed(entries, key = { _, it -> it.tid }) { index, item ->
                                    val snapshot = snapshots[item.tid]
                                    val current = activeThreadTid == item.tid
                                    val savedPage = pages[item.tid]
                                    val progress = when {
                                        !positionsLoaded || (current && savedPage == null) -> null
                                        savedPage == null -> stringResource(R.string.later_unread)
                                        snapshot != null && snapshot.lastPage > 1 ->
                                            stringResource(R.string.later_page_of, savedPage, snapshot.lastPage)
                                        else -> stringResource(R.string.later_page, savedPage)
                                    }
                                    if (index > 0) {
                                        HorizontalDivider(
                                            Modifier.padding(horizontal = 12.dp),
                                            thickness = 0.5.dp,
                                            color = if (eInkMode) HiEInkTokens.ReadingDivider else cs.outlineVariant.copy(alpha = 0.55f),
                                        )
                                    }
                                    ReadLaterRow(
                                        modifier = if (reducedMotion) Modifier else Modifier.animateItem(
                                            fadeInSpec = null, placementSpec = HiMotion.spatialFast(), fadeOutSpec = null,
                                        ),
                                        managing = managing,
                                        item = item,
                                        current = current,
                                        progress = progress,
                                        delta = computeReadLaterNewReplies(snapshot?.totalReplies, readReplies[item.tid]),
                                        onOpen = { onOpenThread(item) },
                                        onChase = { onNewReplies(item) },
                                        onMoveUp = if (managing && index > 0) ({ onMoveItemUp(item.tid) }) else null,
                                        onRemove = { onRemoveItem(item.tid, sheetFeedback, sheetScope) },
                                    )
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
private fun ReadLaterRow(
    modifier: Modifier,
    managing: Boolean,
    item: ReadLaterEntry,
    current: Boolean,
    progress: String?,
    delta: Int,
    onOpen: () -> Unit,
    onChase: () -> Unit,
    onMoveUp: (() -> Unit)?,
    onRemove: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val ink = HiTheme.state.eInkMode
    val accent = cs.contentAccentOn(cs.surface)
    val remarks = LocalRemarks.current?.items
    val author = remember(remarks, item.author) {
        item.author?.trim()?.takeIf { it.isNotEmpty() }?.let { name ->
            val remark = remarks?.values?.firstOrNull { it.username.trim().equals(name, ignoreCase = true) }?.remark
            if (remark.isNullOrBlank()) name else "$name（$remark）"
        }
    }
    val reading = if (current) stringResource(R.string.later_reading) else null
    val authorColor = cs.identityAccentOn(cs.surface)
    val meta = remember(reading, author, authorColor, item.forumName, progress) {
        authorMetadata(author, authorColor, listOfNotNull(reading, progress).joinToString(" · "), item.forumName)
    }
    val removeLabel = stringResource(R.string.later_remove)
    val swipe = if (managing) Modifier else Modifier.horizontalDismiss(item.tid, onRemove, stringResource(R.string.later_swipe_remove))
    Row(modifier.fillMaxWidth().then(swipe).background(cs.surface), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.weight(1f).semantics { dismiss(removeLabel) { onRemove(); true } }.clickable(onClick = onOpen).heightIn(min = 56.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (current) Box(Modifier.size(3.dp, 28.dp).background(accent, HiShapeTokens.Full))
            Column(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 11.dp, bottom = 11.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ThreadTitle(
                    tid = item.tid,
                    title = remember(item.title) { AnnotatedString(item.title) },
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.onSurface,
                    rowBackground = cs.surface,
                    maxLines = 2,
                )
                if (meta.isNotBlank()) {
                    Text(
                        meta, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (managing) {
            if (onMoveUp != null) {
                IconButton(onClick = onMoveUp) {
                    Icon(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.later_move_up), tint = cs.onSurfaceVariant)
                }
            }
            IconButton(onClick = onRemove) {
                Icon(Icons.Rounded.Close, removeLabel, tint = cs.onSurfaceVariant)
            }
        } else if (delta > 0) {
            val newReplies = stringResource(R.string.later_new_replies, delta)
            Box(
                Modifier.clip(HiShapeTokens.Small).semantics { contentDescription = newReplies }
                    .clickable(role = Role.Button, onClickLabel = stringResource(R.string.reading_new_count, delta), onClick = onChase)
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "+$delta", color = accent, maxLines = 1,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = if (ink) FontWeight.Bold else FontWeight.SemiBold,
                        fontFeatureSettings = "tnum",
                    ),
                )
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
                            .size(40.dp)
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
