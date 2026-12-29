package net.jejer.hipda.feature.messages

import net.jejer.hipda.feature.common.AccountAvatarImage

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.time.LocalDate
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import net.jejer.hipda.R
import net.jejer.hipda.data.message.NotifyEntry
import net.jejer.hipda.data.message.SmsLastMessagePreview
import net.jejer.hipda.data.network.access.*
import net.jejer.hipda.feature.common.*
import net.jejer.hipda.feature.forum.FORUM_COMPACT_ROW_WIDTH_THRESHOLD
import net.jejer.hipda.feature.forum.formatThreadTime
import net.jejer.hipda.feature.forum.resolveThreadRowBackground
import net.jejer.hipda.feature.forum.resolveThreadTitleColor
import net.jejer.hipda.parser.message.*
import net.jejer.hipda.ui.challenge.*
import net.jejer.hipda.ui.designsystem.*
import net.jejer.hipda.ui.designsystem.feedback.*
import net.jejer.hipda.ui.designsystem.motion.*
import net.jejer.hipda.ui.designsystem.state.*
import net.jejer.hipda.ui.shell.ShellSidebarEntry

private val TOP_BAR_ROW_HEIGHT = 48.dp

/** 消息列表主界面（纯色顶栏，零毛玻璃）：单栏与铰链双栏含 `短消息 | 提醒` 标签行与未读点，侧栏态隐藏标签行。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessagesListScreen(
    entry: ShellSidebarEntry, isSidebar: Boolean, showBack: Boolean, onBack: (() -> Unit)?,
    selectedConversationUid: String?, onSelectMessageEntry: (ShellSidebarEntry) -> Unit,
    onOpenConversation: (SmsConversationArgs) -> Unit, onOpenThread: (ThreadNavArgs) -> Unit,
    onOpenUserProfile: (uid: String, username: String, openThreadsTab: Boolean) -> Unit, onOpenLogin: () -> Unit,
    contentPadding: PaddingValues, listState: LazyListState, viewModel: MessagesListViewModel,
    modifier: Modifier = Modifier,
    referenceDate: LocalDate = LocalDate.now(),
) {
    val activeEntry = normalizeMessageEntry(entry)
    LaunchedEffect(activeEntry) { viewModel.bindEntry(activeEntry) }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val snackbarController = LocalPaneSnackbarController.current
    val resources = LocalResources.current
    LaunchedEffect(viewModel, snackbarController, resources, activeEntry) {
        viewModel.events.collectLatest { event ->
            when (event) {
                MessagesListEvent.AllNotificationsMarkedRead ->
                    snackbarController.show(resources.getString(R.string.messages_snackbar_all_read), PaneSnackbarTarget.ContentArea)
                MessagesListEvent.RequireLogin ->
                    snackbarController.show(resources.getString(R.string.messages_login_to_operate), PaneSnackbarTarget.ContentArea, resources.getString(R.string.common_action_login), onOpenLogin)
                is MessagesListEvent.ShowError ->
                    snackbarController.showMessageUiError(event.error, resources, PaneSnackbarTarget.ContentArea, { viewModel.refresh(activeEntry, it, forceFullLoad = true) }, onOpenLogin)
            }
        }
    }

    val notifyListState = rememberLazyListState()
    val smsListState = listState
    val activeListState = if (activeEntry == ShellSidebarEntry.Notify) notifyListState else smsListState
    val activeHasItems = if (activeEntry == ShellSidebarEntry.Notify) uiState.notify.entries.isNotEmpty() else uiState.sms.items.isNotEmpty()
    val pagerState = rememberPagerState(initialPage = if (activeEntry == ShellSidebarEntry.Sms) 1 else 0, pageCount = { 2 })
    val lifecycleOwner = LocalLifecycleOwner.current
    // Both pages stay composed. Only the settled foreground SMS page may fetch previews.
    if (activeEntry == ShellSidebarEntry.Sms && pagerState.settledPage == 1) {
        LaunchedEffect(viewModel, lifecycleOwner, smsListState) {
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                viewModel.observeVisibleSms(snapshotFlow {
                    smsListState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }
                }.distinctUntilChanged())
            }
        }
    }
    val coroutineScope = rememberCoroutineScope()
    val instantSwitch = HiTheme.state.eInkMode || HiTheme.isReducedMotion
    val targetPage = if (activeEntry == ShellSidebarEntry.Sms) 1 else 0
    val loadedBatch = if (activeEntry == ShellSidebarEntry.Sms) uiState.sms.loadedBatchId else uiState.notify.loadedBatchId
    LaunchedEffect(viewModel, activeEntry, loadedBatch, pagerState.settledPage) {
        if (loadedBatch != null && pagerState.settledPage == targetPage) viewModel.onTabDisplayed(activeEntry, loadedBatch)
    }
    var lastReportedPage by remember { mutableStateOf(targetPage) }
    LaunchedEffect(targetPage) {
        lastReportedPage = targetPage
        if (pagerState.currentPage != targetPage && !pagerState.isScrollInProgress) {
            if (instantSwitch) pagerState.scrollToPage(targetPage)
            else pagerState.animateScrollToPage(targetPage)
        }
    }
    val latestOnSelectMessageEntry by rememberUpdatedState(onSelectMessageEntry)
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.distinctUntilChanged().drop(1).collect { page ->
            if (page != lastReportedPage) {
                lastReportedPage = page
                latestOnSelectMessageEntry(if (page == 1) ShellSidebarEntry.Sms else ShellSidebarEntry.Notify)
            }
        }
    }

    // 修复：进入提醒/短消息页存在未读（含异步加载完成）或刷新后顶部插入新未读时，自动滚回最顶 (0, 0)
    val firstNotifyKey = uiState.notify.entries.firstOrNull()?.key
    val hasTopUnreadNotify = uiState.notifyUnreadCount > 0 || uiState.notify.entries.firstOrNull()?.isRead == false
    val hasTopUnreadSms = uiState.smsUnreadCount > 0 || uiState.sms.items.firstOrNull()?.isNew == true
    var didAutoScrollNotifyForVisit by remember(activeEntry) { mutableStateOf(false) }
    var didAutoScrollSmsForVisit by remember(activeEntry) { mutableStateOf(false) }
    var lastTopNotifyKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(activeEntry, hasTopUnreadNotify, uiState.notify.isLoading, uiState.notify.entries.size) {
        if (activeEntry == ShellSidebarEntry.Notify && !didAutoScrollNotifyForVisit && hasTopUnreadNotify && !uiState.notify.isLoading) {
            notifyListState.scrollToItem(0, 0)
            didAutoScrollNotifyForVisit = true
        }
    }
    LaunchedEffect(activeEntry, hasTopUnreadSms, uiState.sms.isLoading, uiState.sms.items.size) {
        if (activeEntry == ShellSidebarEntry.Sms && !didAutoScrollSmsForVisit && hasTopUnreadSms && !uiState.sms.isLoading) {
            smsListState.scrollToItem(0, 0)
            didAutoScrollSmsForVisit = true
        }
    }
    LaunchedEffect(activeEntry, firstNotifyKey) {
        val prev = lastTopNotifyKey
        lastTopNotifyKey = firstNotifyKey
        if (activeEntry == ShellSidebarEntry.Notify && firstNotifyKey != null && firstNotifyKey != prev && uiState.notify.entries.firstOrNull()?.isRead == false) {
            notifyListState.scrollToItem(0, 0)
        }
    }
    val firstSmsKey = uiState.sms.items.firstOrNull()?.let { "${it.uid}:${it.time}:${it.isNew}" }
    var lastTopSmsKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(activeEntry, firstSmsKey) {
        val prev = lastTopSmsKey
        lastTopSmsKey = firstSmsKey
        if (activeEntry == ShellSidebarEntry.Sms && firstSmsKey != null && firstSmsKey != prev && uiState.sms.items.firstOrNull()?.isNew == true) {
            smsListState.scrollToItem(0, 0)
        }
    }
    val isScrolled by remember(activeListState, activeHasItems) {
        derivedStateOf { activeHasItems && (activeListState.firstVisibleItemIndex > 0 || activeListState.firstVisibleItemScrollOffset > 0) }
    }
    var clearDialogTarget by remember(uiState.sms.ownerUid) { mutableStateOf<SmsConversationItem?>(null) }
    val layoutDir = LocalLayoutDirection.current
    val listBottomPadding = remember(contentPadding, layoutDir) {
        PaddingValues(start = contentPadding.calculateStartPadding(layoutDir), end = contentPadding.calculateEndPadding(layoutDir), bottom = contentPadding.calculateBottomPadding())
    }
    val cs = MaterialTheme.colorScheme
    val topTitle = stringResource(R.string.shell_nav_messages)
    val showMarkAllRead = uiState.isLoggedIn && uiState.notify.error == null && uiState.notify.challengeFailure == null &&
        (uiState.notify.entries.isNotEmpty() || uiState.challengeState is ChallengeState.Idle)
    val canMarkAllRead = showMarkAllRead && !uiState.notify.isMarkingAllRead && (uiState.notifyUnreadCount > 0 || uiState.notify.entries.any { !it.isRead })

    val renderTab: @Composable (ShellSidebarEntry) -> Unit = { target ->
        val isNotify = target == ShellSidebarEntry.Notify
        val tabState = if (isNotify) notifyListState else smsListState
        val isEmpty = if (isNotify) uiState.notify.entries.isEmpty() else uiState.sms.items.isEmpty()
        val isLoading = if (isNotify) uiState.notify.isLoading else uiState.sms.isLoading
        val isRefreshing = if (isNotify) uiState.notify.isRefreshing else uiState.sms.isRefreshing
        val hasLoadedOnce = if (isNotify) uiState.notify.hasLoadedOnce else uiState.sms.hasLoadedOnce
        val error = if (isNotify) uiState.notify.error else uiState.sms.error
        val chFailure = if (isNotify) uiState.notify.challengeFailure else uiState.sms.challengeFailure
        val emptyMsg = stringResource(if (isNotify) R.string.common_empty_notify else R.string.common_empty_sms)
        val uidCounts = remember(uiState.sms.items) { uiState.sms.items.groupingBy { it.uid }.eachCount() }

        BoxWithConstraints(Modifier.fillMaxSize()) {
            val compact = maxWidth < FORUM_COMPACT_ROW_WIDTH_THRESHOLD
            val showAvatars = HiTheme.state.showAvatars
            val dividerStartIndent = if (compact || !showAvatars) 16.dp else 68.dp
            MessagePaneStateBox(
                isEmpty, isLoading, hasLoadedOnce, error, uiState.challengeState, chFailure, emptyMsg, listBottomPadding,
                { viewModel.refresh(target, it, forceFullLoad = true) }, onOpenLogin, skeleton = { MessagesListSkeleton(compact, listBottomPadding) },
            ) {
                PullToRefreshBox(isRefreshing = isRefreshing, onRefresh = { viewModel.refresh(target) }, modifier = Modifier.fillMaxSize()) {
                    val themeState = HiTheme.state
                    val dividerColor = hiListDividerColor(MaterialTheme.colorScheme, themeState)
                    val dividerThickness = hiListDividerThickness(themeState)
                    LazyColumn(state = tabState, modifier = Modifier.fillMaxSize(), contentPadding = listBottomPadding) {
                        if (isNotify) {
                            items(uiState.notify.entries, key = { it.key }, contentType = { "notify_row" }) { item ->
                                Column(Modifier.animateItem(HiMotion.effectsDefault(), HiMotion.spatialDefault(), HiMotion.exit(HiMotion.effectsDefault()))) {
                                    NotifyEntryRow(
                                        entry = item,
                                        compact = compact,
                                        referenceDate = referenceDate,
                                        onClick = { viewModel.onNotificationOpened(item); dispatchNotificationTarget(item, onOpenThread, onOpenUserProfile) },
                                        onMarkRead = { viewModel.onNotificationOpened(item) },
                                        onOpenAuthorProfile = { uid, username -> onOpenUserProfile(uid, username, true) },
                                    )
                                    HorizontalDivider(Modifier.padding(start = dividerStartIndent), color = dividerColor, thickness = dividerThickness)
                                }
                            }
                        } else {
                            itemsIndexed(
                                uiState.sms.items,
                                key = { idx, item -> if (item.uid.isNotBlank() && uidCounts[item.uid] == 1) item.uid else "${item.uid}:${item.time}:$idx" },
                                contentType = { _, _ -> "sms_row" },
                            ) { index, item ->
                                val isSelected = !selectedConversationUid.isNullOrBlank() && item.uid == selectedConversationUid
                                val nextIsSelected = !selectedConversationUid.isNullOrBlank() && uiState.sms.items.getOrNull(index + 1)?.uid == selectedConversationUid
                                Column(Modifier.animateItem(HiMotion.effectsDefault(), HiMotion.spatialDefault(), HiMotion.exit(HiMotion.effectsDefault()))) {
                                    SmsConversationRow(
                                        item, isSelected, compact, uiState.sms.clearingUid == item.uid, referenceDate,
                                        uiState.sms.previews[item.uid], item.uid in uiState.sms.loadingPreviews,
                                        { viewModel.markConversationLocallyRead(item.uid); onOpenConversation(SmsConversationArgs(item.uid, item.author)) },
                                        { uid, username -> onOpenUserProfile(uid, username, true) },
                                        { clearDialogTarget = item },
                                    )
                                    if (!isSelected && !nextIsSelected) {
                                        HorizontalDivider(Modifier.padding(start = dividerStartIndent), color = dividerColor, thickness = dividerThickness)
                                    } else {
                                        Spacer(Modifier.height(dividerThickness))
                                    }
                                }
                            }
                        }
                        item(key = if (isNotify) "notify_list_footer" else "sms_list_footer", contentType = "footer") { HiListFooter(HiFooterState.End) }
                    }
                }
            }
        }
    }

    Column(modifier = modifier.fillMaxSize().background(cs.surface)) {
        MessagesSolidTopBarFrame(
            title = topTitle, showBack = showBack, onBack = onBack, isScrolled = isScrolled,
            sidebarMenu = if (!isSidebar) LocalRootSidebarMenuSpec.current else null,
            actions = {
                if (activeEntry == ShellSidebarEntry.Notify) {
                    if (showMarkAllRead) {
                        val interaction = remember { MutableInteractionSource() }
                        TextButton(onClick = viewModel::markAllNotificationsRead, enabled = canMarkAllRead, interactionSource = interaction, shape = HiShapeTokens.Small, modifier = Modifier.defaultMinSize(48.dp, 48.dp).hiPressScale(interaction)) {
                            Text(stringResource(R.string.messages_action_mark_all_read), maxLines = 1, softWrap = false)
                        }
                    }
                } else {
                    val interaction = remember { MutableInteractionSource() }
                    IconButton(onClick = viewModel::onNewSmsClick, interactionSource = interaction, modifier = Modifier.defaultMinSize(48.dp, 48.dp).hiPressScale(interaction)) {
                        Icon(Icons.Rounded.Edit, stringResource(R.string.messages_action_new_sms), tint = cs.onSurface, modifier = Modifier.size(22.dp))
                    }
                }
            },
            belowRow = {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = HI_HIGHLIGHTER_TAB_ROW_HEIGHT).selectableGroup(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val tabs = listOf(ShellSidebarEntry.Notify, ShellSidebarEntry.Sms)
                    tabs.forEachIndexed { pageIndex, tabEntry ->
                        val isNotify = tabEntry == ShellSidebarEntry.Notify
                        val label = stringResource(if (isNotify) R.string.shell_sidebar_notify else R.string.shell_sidebar_sms)
                        val unreadCount = if (isNotify) uiState.notifyUnreadCount else uiState.smsUnreadCount
                        val unreadCd = if (unreadCount > 0) stringResource(R.string.shell_sidebar_unread_cd, label, unreadCount) else null
                        HiHighlighterTab(
                            text = label,
                            selected = activeEntry == tabEntry,
                            onClick = {
                                if (lastReportedPage != pageIndex) {
                                    lastReportedPage = pageIndex
                                    onSelectMessageEntry(tabEntry)
                                }
                                coroutineScope.launch {
                                    if (instantSwitch) pagerState.scrollToPage(pageIndex)
                                    else pagerState.animateScrollToPage(pageIndex)
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .then(if (unreadCd != null) Modifier.semantics { contentDescription = unreadCd } else Modifier),
                            trailingContent = {
                                AnimatedVisibility(
                                    visible = unreadCount > 0, label = "TabUnreadDot",
                                    enter = hiScaleIn(HiMotion.spatialFast()) + hiFadeIn(HiMotion.effectsFast()),
                                    exit = hiScaleOut(HiMotion.exit(HiMotion.spatialFast())) + hiFadeOut(HiMotion.exit(HiMotion.effectsFast())),
                                ) { Box(Modifier.size(7.dp).clip(HiShapeTokens.Full).background(cs.error)) }
                            },
                        )
                    }
                }
            },
        )
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { page ->
            if (page == 1) {
                key(uiState.sms.ownerUid) { renderTab(ShellSidebarEntry.Sms) }
            } else {
                renderTab(ShellSidebarEntry.Notify)
            }
        }
    }

    clearDialogTarget?.let { target ->
        ClearConversationConfirmDialog(target.author, { clearDialogTarget = null }) { clearDialogTarget = null; viewModel.clearConversation(target.uid) }
    }
    if (uiState.compose.isVisible) {
        NewSmsDialog(uiState.compose, viewModel::onNewSmsRecipientChange, viewModel::onNewSmsBodyChange, viewModel::sendNewSms, viewModel::dismissNewSmsDialog, onOpenLogin)
    }
}

@Composable
internal fun MessagesSolidTopBarFrame(
    title: String, showBack: Boolean, onBack: (() -> Unit)?, isScrolled: Boolean,
    onTitleClick: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}, belowRow: @Composable ColumnScope.() -> Unit = {},
    sidebarMenu: RootSidebarMenuSpec? = null,
) {
    val cs = MaterialTheme.colorScheme
    val hasBack = showBack && onBack != null
    val bgColor by animateColorAsState(if (isScrolled) cs.surfaceContainer else cs.surface, HiMotion.effectsDefault(), label = "MessagesTopBarBg")
    val dividerAlpha by animateFloatAsState(if (isScrolled) 1f else 0f, HiMotion.effectsDefault(), label = "MessagesTopBarDividerAlpha")
    Column(Modifier.fillMaxWidth().background(bgColor)) {
        Spacer(Modifier.windowInsetsTopHeight(WindowInsets.hiTopSafeBar))
        HiCappedFontScale {
            Row(Modifier.fillMaxWidth().height(TOP_BAR_ROW_HEIGHT).padding(start = if (hasBack || sidebarMenu != null) 4.dp else 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (hasBack) {
                    val backInteraction = remember { MutableInteractionSource() }
                    IconButton(onClick = onBack, interactionSource = backInteraction, modifier = Modifier.defaultMinSize(48.dp, 48.dp).hiPressScale(backInteraction)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.common_action_back), tint = cs.onSurface)
                    }
                } else if (sidebarMenu != null) {
                    RootSidebarMenuButton(onClick = sidebarMenu.onOpenSidebar, unreadCount = sidebarMenu.unreadCount)
                }
                Text(
                    text = title, style = MaterialTheme.typography.titleLarge, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).then(if (onTitleClick != null) Modifier.clickable(onClick = onTitleClick).padding(vertical = 10.dp) else Modifier),
                )
                actions()
            }
            belowRow()
        }
        HorizontalDivider(modifier = Modifier.graphicsLayer { alpha = dividerAlpha }, color = cs.outlineVariant.copy(alpha = 0.6f), thickness = 0.5.dp)
    }
}

/** 复用设计系统 [HiContentState]（保留 150ms 防闪延迟）并统一接入安全验证状态视图。 */
@Composable
internal fun MessagePaneStateBox(
    isEmpty: Boolean, isLoading: Boolean, hasLoadedOnce: Boolean, error: UiError?,
    challengeState: ChallengeState, challengeFailure: ChallengeFailureKind?, emptyMessage: String,
    contentPadding: PaddingValues, onRetry: (AccessPriority) -> Unit, onOpenLogin: () -> Unit,
    skeleton: @Composable () -> Unit, content: @Composable () -> Unit,
) {
    if (isEmpty && (challengeState !is ChallengeState.Idle || challengeFailure != null)) {
        Box(Modifier.fillMaxSize().padding(contentPadding), Alignment.Center) { ChallengeStatusView(challengeState, onRetry, failure = challengeFailure, errorDetails = error?.details) }
        return
    }
    val loadState: HiLoadState<Unit> = when {
        !isEmpty -> HiLoadState.Content(Unit)
        error != null -> HiLoadState.Error(stringResource(error.messageRes), error.details)
        isLoading || !hasLoadedOnce -> HiLoadState.Loading
        else -> HiLoadState.Empty
    }
    HiContentState(
        state = loadState, modifier = Modifier.fillMaxSize(), passive = true, skeleton = skeleton,
        empty = {
            Box(Modifier.padding(contentPadding)) {
                HiEmptyState(
                    emptyMessage,
                    action = HiStateAction(stringResource(R.string.common_action_refresh)) { onRetry(AccessPriority.UserBlocking) },
                )
            }
        },
        error = { err -> Box(Modifier.padding(contentPadding)) { HiErrorState(err.message, details = err.details, action = error?.toStateAction(onRetry, onOpenLogin)) } },
        content = { content() },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SmsConversationRow(
    item: SmsConversationItem, selected: Boolean, compact: Boolean, isClearing: Boolean, referenceDate: LocalDate,
    preview: SmsLastMessagePreview?, loadingPreview: Boolean,
    onClick: () -> Unit, onOpenPeerThreads: (uid: String, username: String) -> Unit, onClearClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    var menuExpanded by remember { mutableStateOf(false) }
    val stateLabel = stringResource(if (item.isNew) R.string.messages_state_unread else R.string.messages_state_read)
    val yesterdayLabel = stringResource(R.string.forum_time_yesterday)
    val dayBeforeYesterdayLabel = stringResource(R.string.forum_time_day_before_yesterday)
    val bodySmall = MaterialTheme.typography.bodySmall
    val metaNumericStyle = remember(bodySmall) { bodySmall.copy(fontFeatureSettings = "tnum") }
    val authorStyle = if (item.isNew) HiTheme.typography.threadTitle.copy(fontWeight = FontWeight.SemiBold) else HiTheme.typography.threadTitleRead
    val timeText = remember(item.time, referenceDate, yesterdayLabel, dayBeforeYesterdayLabel) { formatThreadTime(item.time, referenceDate, yesterdayLabel, dayBeforeYesterdayLabel) }
    val avatarClick: (() -> Unit)? = item.uid.trim().takeIf(String::isNotEmpty)?.let { uid -> { onOpenPeerThreads(uid, item.author) } }

    val themeState = HiTheme.state
    val rowBg = when {
        selected -> resolveThreadRowBackground(cs, true)
        item.isNew -> cs.primaryContainer.copy(alpha = if (themeState.pureBlack) 0.22f else if (themeState.darkTheme) 0.28f else 0.36f)
        else -> Color.Transparent
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(HiShapeTokens.Medium)
                .background(rowBg)
                .semantics { stateDescription = stateLabel }
                .combinedClickable(
                    interactionSource = interaction, indication = hiListItemPressIndication(),
                    hapticFeedbackEnabled = !isClearing, onClick = onClick,
                    onLongClickLabel = if (!isClearing) stringResource(R.string.messages_action_clear) else null,
                    onLongClick = if (!isClearing) ({ menuExpanded = true }) else null,
                )
                .padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            val showAvatars = themeState.showAvatars
            if (!compact && showAvatars) MessageAvatar(item.avatarUrl, item.author, 40.dp, onClick = avatarClick)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (compact && showAvatars) MessageAvatar(item.avatarUrl, item.author, 20.dp, onClick = avatarClick)
                    Text(item.author, style = authorStyle, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    RemarkBadge(item.uid, item.author, 64.dp)
                    Spacer(Modifier.weight(1f))
                    if (isClearing) {
                        HiLoadingSpinner(Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        if (item.isNew) Box(Modifier.size(8.dp).clip(HiShapeTokens.Full).background(cs.error))
                        if (timeText.isNotEmpty()) Text(timeText, style = metaNumericStyle, color = cs.onSurfaceVariant, maxLines = 1, softWrap = false)
                    }
                }
                SmsPreviewLine(item, preview, compact, loadingPreview)
            }
        }
        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }, modifier = Modifier.background(cs.surfaceContainerHigh)) {
            DropdownMenuItem(text = { Text(stringResource(R.string.messages_action_clear), color = cs.error) }, onClick = { menuExpanded = false; onClearClick() })
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NotifyEntryRow(
    entry: NotifyEntry,
    compact: Boolean,
    referenceDate: LocalDate,
    onClick: () -> Unit,
    onMarkRead: () -> Unit = {},
    onOpenAuthorProfile: ((uid: String, username: String) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val item = entry.item
    val unread = !entry.isRead
    val interaction = remember { MutableInteractionSource() }
    var menuExpanded by remember { mutableStateOf(false) }
    val stateLabel = stringResource(if (unread) R.string.messages_state_unread else R.string.messages_state_read)
    val yesterdayLabel = stringResource(R.string.forum_time_yesterday)
    val dayBeforeYesterdayLabel = stringResource(R.string.forum_time_day_before_yesterday)
    val themeState = HiTheme.state
    val titleColor = remember(cs, unread, themeState.darkTheme) {
        resolveThreadTitleColor(cs, isVisited = !unread, darkTheme = themeState.darkTheme, rowBackground = cs.surface)
    }
    val titleStyle = if (unread) HiTheme.typography.threadTitle.copy(fontWeight = FontWeight.SemiBold) else HiTheme.typography.threadTitleRead
    val bodySmall = MaterialTheme.typography.bodySmall
    val metaNumericStyle = remember(bodySmall) { bodySmall.copy(fontFeatureSettings = "tnum") }
    val avatarClick: (() -> Unit)? = item.authorUid?.trim()?.takeIf { it.isNotEmpty() }?.let { uid ->
        onOpenAuthorProfile?.let { open -> { open(uid, item.author.orEmpty()) } }
    }

    val rowBg = if (unread) {
        cs.primaryContainer.copy(alpha = if (themeState.pureBlack) 0.22f else if (themeState.darkTheme) 0.28f else 0.36f)
    } else {
        Color.Transparent
    }

    Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(HiShapeTokens.Medium)
                .background(rowBg)
                .semantics { stateDescription = stateLabel }
                .combinedClickable(
                    interactionSource = interaction,
                    indication = hiListItemPressIndication(),
                    hapticFeedbackEnabled = unread,
                    onClick = onClick,
                    onLongClickLabel = if (unread) stringResource(R.string.messages_action_mark_read) else null,
                    onLongClick = if (unread) ({ menuExpanded = true }) else null,
                )
                .padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top,
        ) {
            val showAvatars = themeState.showAvatars
            if (!compact && showAvatars) NotifyAvatar(item, 40.dp, onClick = avatarClick)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        item.title.ifBlank { item.author.orEmpty() },
                        style = titleStyle,
                        color = titleColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (unread) {
                        Box(
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .clip(HiShapeTokens.Full)
                                .background(cs.error)
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stateLabel,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = cs.onError,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                        }
                    }
                }
                if (!item.quoteOriginal.isNullOrBlank() || !item.quoteReply.isNullOrBlank()) {
                    item.quoteOriginal?.trim()?.takeIf { it.isNotEmpty() }?.let { orig ->
                        Box(Modifier.fillMaxWidth().clip(HiShapeTokens.Small).background(cs.surfaceContainerLow).padding(horizontal = 10.dp, vertical = 6.dp)) {
                            Text(orig, style = bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    item.quoteReply?.trim()?.takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = if (unread) cs.onSurface else cs.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                } else if (item.info.isNotBlank()) {
                    Text(item.info.trim(), style = MaterialTheme.typography.bodyMedium, color = if (unread) cs.onSurface else cs.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                val authorText = item.author?.trim().orEmpty()
                val timeText = remember(item.time, referenceDate, yesterdayLabel, dayBeforeYesterdayLabel) { formatThreadTime(item.time.orEmpty(), referenceDate, yesterdayLabel, dayBeforeYesterdayLabel) }
                if (compact || authorText.isNotEmpty() || timeText.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (compact && showAvatars) NotifyAvatar(item, 20.dp, onClick = avatarClick)
                        if (authorText.isNotEmpty()) {
                            Text(authorText, style = bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            RemarkBadge(item.authorUid, authorText, 56.dp)
                            Spacer(Modifier.weight(1f))
                        } else Spacer(Modifier.weight(1f))
                        if (timeText.isNotEmpty()) {
                            Text(timeText, style = metaNumericStyle, color = cs.onSurfaceVariant, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
        if (unread) {
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }, modifier = Modifier.background(cs.surfaceContainerHigh)) {
                DropdownMenuItem(text = { Text(stringResource(R.string.messages_action_mark_read)) }, onClick = { menuExpanded = false; onMarkRead() })
            }
        }
    }
}

@Composable
private fun NotifyAvatar(item: NotifyItem, size: Dp, onClick: (() -> Unit)? = null) {
    if (item.author != null || item.avatarUrl != null) {
        MessageAvatar(item.avatarUrl, item.author.orEmpty(), size, onClick = onClick)
    } else {
        val cs = MaterialTheme.colorScheme
        Box(Modifier.size(size).clip(HiShapeTokens.Full).background(cs.secondaryContainer), Alignment.Center) {
            Icon(Icons.Rounded.Notifications, null, tint = cs.onSecondaryContainer, modifier = Modifier.size(if (size >= 32.dp) 20.dp else 12.dp))
        }
    }
}

@Composable
internal fun ClearConversationConfirmDialog(username: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, shape = HiShapeTokens.Large,
        title = { Text(stringResource(R.string.messages_clear_confirm_title, username)) },
        text = { Text(stringResource(R.string.messages_clear_confirm_message)) },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) { Text(stringResource(R.string.messages_action_cancel)) } },
        confirmButton = { TextButton(onClick = onConfirm, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) { Text(stringResource(R.string.messages_action_clear), color = MaterialTheme.colorScheme.error) } },
    )
}

@Composable
internal fun MessageAvatar(
    avatarUrl: String?, name: String, size: Dp, modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val initial = remember(name) { name.trim().firstOrNull()?.uppercase() ?: "?" }
    val safeUrl = remember(avatarUrl) { sanitizeMessageImageUrl(avatarUrl) }
    val sizePx = with(LocalDensity.current) { size.roundToPx() }
    val context = LocalContext.current
    val imageLoader = currentHiImageLoader()
    val clickMod = if (onClick != null) {
        val desc = stringResource(R.string.profile_avatar_content_desc)
        val cd = name.trim().let { if (it.isNotEmpty()) "$it $desc" else desc }
        Modifier.semantics { contentDescription = cd }.clickable(role = Role.Button, onClickLabel = stringResource(R.string.profile_tab_threads), onClick = onClick)
    } else Modifier
    Box(modifier.size(size).clip(HiShapeTokens.Full).background(cs.secondaryContainer).then(clickMod), Alignment.Center) {
        Text(initial, style = if (size >= 32.dp) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelSmall, color = cs.onSecondaryContainer, maxLines = 1, softWrap = false)
        if (safeUrl != null) AccountAvatarImage(safeUrl, size)
    }
}

@Composable
internal fun MessagesListSkeleton(compact: Boolean, contentPadding: PaddingValues) {
    val showAvatars = HiTheme.state.showAvatars
    Column(Modifier.fillMaxSize().padding(contentPadding).padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        repeat(6) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!compact && showAvatars) HiSkeletonBlock(40.dp, 40.dp, HiShapeTokens.Full)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (compact && showAvatars) HiSkeletonBlock(20.dp, 20.dp, HiShapeTokens.Full)
                        HiSkeletonBlock(120.dp, 16.dp)
                    }
                    HiSkeletonBlock(Dp.Unspecified, 14.dp, modifier = Modifier.fillMaxWidth(0.88f))
                }
            }
        }
    }
}

internal fun dispatchNotificationTarget(entry: NotifyEntry, onOpenThread: (ThreadNavArgs) -> Unit, onOpenUserProfile: (uid: String, username: String, openThreadsTab: Boolean) -> Unit) {
    val item = entry.item
    val tid = item.tid?.trim()?.takeIf { it.isNotEmpty() }
    if (tid != null) onOpenThread(ThreadNavArgs(tid = tid, title = item.title, author = item.author, targetPid = item.pid?.trim()?.takeIf { it.isNotEmpty() }))
    else if (item.kind == NotifyKind.FRIEND) item.authorUid?.trim()?.takeIf { it.isNotEmpty() }?.let { onOpenUserProfile(it, item.author.orEmpty(), false) }
}
