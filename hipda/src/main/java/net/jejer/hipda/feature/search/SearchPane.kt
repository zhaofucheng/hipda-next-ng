package net.jejer.hipda.feature.search

import android.content.ClipboardManager
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.flow.collectLatest
import net.jejer.hipda.R
import net.jejer.hipda.data.search.ForumLinkResolver
import net.jejer.hipda.data.search.ResolvedForumLink
import net.jejer.hipda.data.search.SearchSortOrder
import net.jejer.hipda.data.search.SearchTimeRange
import net.jejer.hipda.data.settings.HapticAction
import net.jejer.hipda.feature.common.*
import net.jejer.hipda.feature.common.authorMetadata
import net.jejer.hipda.feature.common.identityAccentOn
import net.jejer.hipda.feature.compose.ComposeSendCapsuleButton
import net.jejer.hipda.feature.forum.formatThreadTime
import net.jejer.hipda.feature.forum.threadRowClickable
import net.jejer.hipda.feature.mine.*
import net.jejer.hipda.parser.search.SearchItem
import net.jejer.hipda.ui.designsystem.HiCappedFontScale
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiFilledTextField
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiSwitch
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.feedback.*
import net.jejer.hipda.ui.designsystem.hiTopSafeBar
import net.jejer.hipda.ui.designsystem.motion.*
import net.jejer.hipda.ui.designsystem.state.HiStateAction
import net.jejer.hipda.ui.designsystem.topbar.hiTopBarStyle
import net.jejer.hipda.ui.designsystem.topbar.hiTopBarTapToScrollTop
import net.jejer.hipda.ui.designsystem.topbar.rememberHiScrollToTopAction
import net.jejer.hipda.ui.shell.ForumMetadataRegistry
import net.jejer.hipda.ui.shell.LocalSidebarModalDrawerVisible

/** 快捷搜索页：3 要素紧凑顶栏、折叠筛选卡、极简胶囊历史、标题与全文差异化结果卡片。 */
@Composable
fun SearchPane(
    viewModel: SearchViewModel, showBack: Boolean, onBack: (() -> Unit)?,
    onOpenThread: (ThreadNavArgs) -> Unit, onOpenForum: (fid: Int) -> Unit,
    onOpenUserProfile: (uid: String, username: String) -> Unit, onOpenLogin: () -> Unit,
    modifier: Modifier = Modifier, contentPadding: PaddingValues = PaddingValues(0.dp),
    listState: LazyListState = rememberLazyListState(),
    searchFocusRequestToken: Long,
    onConsumeSearchFocusRequest: (Long) -> Boolean,
) {
    val searchFocusRequest = if (searchFocusRequestToken > 0L) {
        SearchFocusRequest(searchFocusRequestToken) { onConsumeSearchFocusRequest(searchFocusRequestToken) }
    } else {
        null
    }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var handledSession by rememberSaveable { mutableLongStateOf(0L) }
    LaunchedEffect(uiState.sessionGeneration, listState) {
        if (uiState.sessionGeneration > handledSession) {
            handledSession = uiState.sessionGeneration
            listState.requestScrollToItem(0)
        }
    }
    val snackbar = LocalPaneSnackbarController.current
    val resources = LocalResources.current
    LaunchedEffect(viewModel, snackbar, resources) {
        viewModel.snackbarEvents.collectLatest { ev ->
            when (ev) {
                is SearchSnackbarEvent.HistoryDeleted -> {
                    try {
                        snackbar.show(
                            resources.getString(R.string.search_snackbar_deleted),
                            PaneSnackbarTarget.ContentArea,
                            resources.getString(R.string.feedback_action_undo),
                        ) { viewModel.undoDeleteHistory(ev.token.id) }
                    } finally {
                        viewModel.expireHistoryUndo(ev.token.id)
                    }
                }
                is SearchSnackbarEvent.HistoryCleared -> {
                    snackbar.show(
                        resources.getString(R.string.search_snackbar_cleared),
                        PaneSnackbarTarget.ContentArea,
                        resources.getString(R.string.feedback_action_undo),
                    ) { viewModel.undoClearAllHistory(ev.snapshot) }
                }
                is SearchSnackbarEvent.RefreshError -> showErrorSnackbar(snackbar, resources, ev.error, viewModel::refresh, onOpenLogin)
            }
        }
    }
    SearchScreenContent(
        uiState = uiState, modifier = modifier, showBack = showBack, onBack = onBack,
        contentPadding = contentPadding, listState = listState, vm = viewModel,
        onOpenThread = onOpenThread, onOpenLogin = onOpenLogin,
        onOpenForum = onOpenForum, onOpenUserProfile = onOpenUserProfile,
        searchFocusRequest = searchFocusRequest,
        onOpenResolvedLink = {
            viewModel.uiState.value.let { dispatchAllowedForumLink(it.query, it.forumServer, onOpenThread, onOpenForum, onOpenUserProfile) }
        },
    )
}

private val SEARCH_WIDE_BREAKPOINT: Dp = 840.dp
private val SEARCH_MAX_BODY_WIDTH: Dp = 680.dp
private val SEARCH_CAPSULE_VISUAL_HEIGHT: Dp = 32.dp
private val SEARCH_INPUT_VISUAL_HEIGHT: Dp = 42.dp
private val SEARCH_INPUT_TOUCH_HEIGHT: Dp = 48.dp
private val SEARCH_INPUT_STYLE = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 20.sp)
private val SEARCH_TOP_CHIP_MIN_HEIGHT: Dp = 32.dp
private val SEARCH_TOP_CHIP_BORDER_WIDTH: Dp = 1.dp
private val SEARCH_ROW_END_FADE_WIDTH: Dp = 28.dp
private const val MAX_VISIBLE_RECENT_HISTORY = 12

/**
 * 一次性搜索聚焦请求：请求号与认领动作绑在一起。
 */
@Immutable
class SearchFocusRequest(val token: Long, val claim: () -> Boolean)

private fun FocusRequester.requestSearchInputFocus(): Boolean =
    try {
        requestFocus(FocusDirection.Enter)
    } catch (_: IllegalStateException) {
        false
    }

internal fun formatCompactSearchCount(count: Int): String = when {
    count >= 10_000 -> {
        val value = count / 10_000f
        val formatted = String.format(Locale.US, "%.1f", value).removeSuffix(".0")
        "${formatted}w"
    }
    count >= 1_000 -> {
        val value = count / 1_000f
        val formatted = String.format(Locale.US, "%.1f", value).removeSuffix(".0")
        "${formatted}k"
    }
    else -> count.toString()
}

@Composable
internal fun SearchScreenContent(
    uiState: SearchUiState, modifier: Modifier = Modifier,
    showBack: Boolean = false, onBack: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    listState: LazyListState = rememberLazyListState(),
    vm: SearchViewModel? = null, onOpenThread: (ThreadNavArgs) -> Unit = {},
    onOpenLogin: () -> Unit = {}, onOpenResolvedLink: () -> Unit = {},
    searchFocusRequest: SearchFocusRequest? = null,
    onOpenForum: (fid: Int) -> Unit = {},
    onOpenUserProfile: (uid: String, username: String) -> Unit = { _, _ -> },
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val searchPaneTitle = stringResource(R.string.shell_nav_search)
    val isScrolled by rememberListScrolled(listState)
    val scrollToTop = rememberHiScrollToTopAction(listState)
    val bar = hiTopBarStyle()
    val clearDesc = stringResource(R.string.search_action_clear_input)
    val openLastPageLabel = stringResource(R.string.common_action_open_last_page)
    val resultQuery = uiState.submittedQuery ?: uiState.query
    val highlightKeywords = remember(resultQuery) { parseSearchHighlightKeywords(resultQuery) }
    val highlightStyle = rememberSearchHighlightStyle(cs, eInkMode)
    val trimmedHighlightQuery = remember(resultQuery) { resultQuery.trim().ifEmpty { null } }
    val isSearchFocusEligible: () -> Boolean = {
        val latest = vm?.uiState?.value ?: uiState
        latest.query.isEmpty() && !latest.hasSubmitted && latest.resolvedLink == null
    }

    BoxWithConstraints(modifier.fillMaxSize().background(cs.surface).semantics { paneTitle = searchPaneTitle; isTraversalGroup = true }) {
        val bodyWidthModifier = if (maxWidth >= SEARCH_WIDE_BREAKPOINT) Modifier.widthIn(max = SEARCH_MAX_BODY_WIDTH).fillMaxWidth() else Modifier.fillMaxWidth()
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(
                Modifier.fillMaxWidth().background(bar.background).hiTopBarTapToScrollTop(scrollToTop, enabled = isScrolled),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.windowInsetsTopHeight(WindowInsets.hiTopSafeBar))
                Column(bodyWidthModifier) {
                    val hasBack = showBack && onBack != null
                    val sidebarMenu = LocalRootSidebarMenuSpec.current
                    Row(
                        Modifier.fillMaxWidth().padding(
                            start = if (hasBack || sidebarMenu != null) 4.dp else 16.dp,
                            end = 16.dp,
                            top = 8.dp,
                            bottom = 2.dp,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (hasBack) {
                            MineIconButton(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.common_action_back), onBack, cs.onSurface, 24.dp)
                        } else if (sidebarMenu != null) {
                            RootSidebarMenuButton(onClick = sidebarMenu.onOpenSidebar, unreadCount = sidebarMenu.unreadCount)
                        }
                        SearchCompactInput(
                            query = uiState.query,
                            onQueryChange = { vm?.onQueryChange(it) },
                            onClear = { vm?.clearQuery() },
                            onSubmit = {
                                val trimmedQuery = uiState.query.trim()
                                val submitLink = uiState.resolvedLink
                                    ?: ForumLinkResolver.resolveDirectInput(trimmedQuery, uiState.forumServer)
                                        ?.takeIf { !trimmedQuery.all { ch -> ch in '0'..'9' } }
                                when {
                                    uiState.resolvedLink != null -> onOpenResolvedLink()
                                    submitLink is ResolvedForumLink.Thread -> onOpenThread(ThreadNavArgs(tid = submitLink.tid))
                                    submitLink is ResolvedForumLink.ThreadLastPage -> onOpenThread(ThreadNavArgs(tid = submitLink.tid, openLastPage = true))
                                    submitLink is ResolvedForumLink.Post -> onOpenThread(ThreadNavArgs(tid = submitLink.tid.orEmpty(), targetPid = submitLink.pid))
                                    submitLink is ResolvedForumLink.Forum -> onOpenForum(submitLink.fid)
                                    submitLink is ResolvedForumLink.User -> onOpenUserProfile(submitLink.uid, "")
                                    else -> vm?.submitSearch()
                                }
                            },
                            clearDesc = clearDesc,
                            searchFocusRequest = searchFocusRequest,
                            isFocusEligible = isSearchFocusEligible,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    SearchCompactControlBarAndPanels(uiState, clearDesc, vm)
                }
                HorizontalDivider(color = bar.divider, thickness = bar.thickness)
            }

            val directLink = remember(uiState.resolvedLink, uiState.query, uiState.forumServer) {
                uiState.resolvedLink ?: run {
                    val raw = uiState.query
                    val isPaddedStandaloneUrl = raw != raw.trim() && raw.trim().startsWith("http", ignoreCase = true)
                    if (isPaddedStandaloneUrl) null
                    else ForumLinkResolver.resolveDirectInput(raw, uiState.forumServer)
                }
            }
            if (directLink != null) {
                Column(bodyWidthModifier) {
                    val linkInt = remember { MutableInteractionSource() }
                    val linkBackground = if (eInkMode) HiEInkTokens.PaperWhite else cs.primaryContainer.copy(alpha = 0.28f)
                    val directLabel = when (directLink) {
                        is ResolvedForumLink.Thread -> stringResource(R.string.search_open_thread_id, directLink.tid)
                        is ResolvedForumLink.ThreadLastPage -> stringResource(R.string.search_open_thread_last_page, directLink.tid)
                        is ResolvedForumLink.Post -> stringResource(R.string.search_open_post_floor)
                        is ResolvedForumLink.Forum -> stringResource(R.string.search_open_forum, directLink.fid)
                        is ResolvedForumLink.User -> stringResource(R.string.search_open_user, directLink.uid)
                    }
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 50.dp)
                            .background(linkBackground)
                            .clickable(linkInt, hiListItemPressIndication()) {
                                when {
                                    uiState.resolvedLink != null -> onOpenResolvedLink()
                                    directLink is ResolvedForumLink.Thread -> onOpenThread(ThreadNavArgs(tid = directLink.tid))
                                    directLink is ResolvedForumLink.ThreadLastPage -> onOpenThread(ThreadNavArgs(tid = directLink.tid, openLastPage = true))
                                    directLink is ResolvedForumLink.Post -> onOpenThread(ThreadNavArgs(tid = directLink.tid.orEmpty(), targetPid = directLink.pid))
                                    directLink is ResolvedForumLink.Forum -> onOpenForum(directLink.fid)
                                    directLink is ResolvedForumLink.User -> onOpenUserProfile(directLink.uid, "")
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, tint = cs.primary, modifier = Modifier.size(18.dp))
                        Text(directLabel, style = MaterialTheme.typography.titleSmall, color = cs.contentAccentOn(linkBackground), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    HorizontalDivider(
                        color = if (eInkMode) HiEInkTokens.WireframeBorder else cs.outlineVariant.copy(alpha = 0.5f),
                        thickness = if (eInkMode) 1.dp else 0.5.dp,
                    )
                }
            }

            if (!uiState.hasSubmitted) {
                Box(bodyWidthModifier.weight(1f)) {
                    SearchInitialContent(
                        recentHistory = uiState.recentHistory,
                        onClickHistory = { vm?.submitHistoryQuery(it) },
                        onDeleteHistory = { vm?.deleteHistory(it) },
                        onClearAllHistory = { vm?.clearAllHistory() },
                        contentPadding = rememberListBottomPadding(contentPadding),
                        listState = listState,
                    )
                }
            } else {
                val emptyAction = when {
                    !uiState.fullText && uiState.query.isNotBlank() ->
                        HiStateAction(stringResource(R.string.search_action_switch_fulltext)) { vm?.switchToFullTextAndSearch() }
                    uiState.hasActiveFilters ->
                        HiStateAction(stringResource(R.string.search_action_clear_filters)) { vm?.clearFiltersAndRetry() }
                    else -> null
                }
                val summaryHeader: (@Composable () -> Unit)? = uiState.totalCount?.let { total ->
                    {
                        SearchResultSummaryBar(
                            totalCount = total,
                            fullText = uiState.fullText,
                            isTruncatedTo1000 = uiState.isTruncatedTo1000,
                        )
                    }
                }
                MinePaginatedList(
                    tabState = uiState.results,
                    challengeState = uiState.challengeState,
                    emptyMessage = stringResource(R.string.search_empty_results),
                    listState = listState,
                    contentPadding = contentPadding,
                    itemKey = { "${it.tid.orEmpty()}:${it.pid.orEmpty()}:${it.title}" },
                    onRefresh = { vm?.refresh() },
                    onLoadMore = { vm?.loadMore() },
                    onRetry = { vm?.retry(it) },
                    onOpenLogin = onOpenLogin,
                    modifier = bodyWidthModifier.weight(1f),
                    emptyAction = emptyAction,
                    allowAvatarLayout = !uiState.fullText,
                    headerContent = summaryHeader,
                ) { item, rowBg ->
                    if (uiState.fullText && !item.pid.isNullOrBlank()) {
                        FullTextSearchRow(
                            item = item,
                            highlightKeywords = highlightKeywords,
                            highlightStyle = highlightStyle,
                            rowBackground = rowBg,
                            isAuthorBlocked = item.author?.trim() in uiState.blockedUsernames,
                            onClick = {
                                onOpenThread(
                                    ThreadNavArgs(
                                        tid = item.tid.orEmpty(),
                                        title = item.title,
                                        fid = item.fid ?: 0,
                                        forumName = item.forumName,
                                        author = item.author,
                                        titleColor = item.titleColor,
                                        targetPid = item.pid,
                                        highlightQuery = trimmedHighlightQuery,
                                    ),
                                )
                            },
                        )
                    } else {
                        val navArgs = item.tid?.takeIf(String::isNotBlank)?.let { tid ->
                            ThreadNavArgs(
                                tid = tid,
                                title = item.title,
                                fid = item.fid ?: 0,
                                forumName = item.forumName,
                                author = item.author,
                                titleColor = item.titleColor,
                                targetPid = item.pid?.takeIf(String::isNotBlank),
                                highlightQuery = trimmedHighlightQuery,
                            )
                        }
                        val highlightedTitle = remember(item.title, highlightKeywords, highlightStyle) {
                            if (highlightKeywords.isEmpty()) null
                            else applySearchHighlight(AnnotatedString(item.title), highlightKeywords, highlightStyle)
                        }
                        val trailingStats = remember(item.replyCount, item.viewCount) {
                            val r = item.replyCount
                            val v = item.viewCount
                            when {
                                r != null && v != null -> "${formatCompactSearchCount(r)}/${formatCompactSearchCount(v)}"
                                r != null -> formatCompactSearchCount(r)
                                else -> null
                            }
                        }
                        MineThreadRow(
                            tid = item.tid,
                            authorBadges = {
                                if (!item.author.isNullOrBlank()) RemarkBadge(item.authorUid, item.author.orEmpty(), 56.dp)
                                if (item.author?.trim() in uiState.blockedUsernames) net.jejer.hipda.feature.forum.ThreadBlacklistBadge()
                            },
                            title = item.title,
                            preview = item.snippet,
                            forumName = item.forumName,
                            author = item.author,
                            time = item.time,
                            enabled = navArgs != null,
                            onLongClickLabel = openLastPageLabel,
                            onLongClick = navArgs?.let { args -> { onOpenThread(args.copy(openLastPage = true)) } },
                            titleColor = item.titleColor,
                            isTitleBold = item.isTitleBold,
                            rowBackground = rowBg,
                            avatarUrl = item.avatarUrl,
                            highlightedTitle = highlightedTitle,
                            trailingStats = trailingStats,
                            hasImage = item.hasImage,
                            hasAttachment = item.hasAttachment,
                        ) {
                            navArgs?.let(onOpenThread)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResultSummaryBar(
    totalCount: Int,
    fullText: Boolean,
    isTruncatedTo1000: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val formattedCount = remember(totalCount) { NumberFormat.getIntegerInstance().format(totalCount) }
    val base = if (fullText) {
        stringResource(R.string.search_summary_fulltext, formattedCount)
    } else {
        stringResource(R.string.search_summary_title, formattedCount)
    }
    val text = if (isTruncatedTo1000) "$base · ${stringResource(R.string.search_summary_truncated)}" else base
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
        color = cs.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun FullTextSearchRow(
    item: SearchItem,
    highlightKeywords: List<String>,
    highlightStyle: androidx.compose.ui.text.SpanStyle,
    rowBackground: Color,
    isAuthorBlocked: Boolean = false,
    onClick: () -> Unit,
    referenceDate: LocalDate = LocalDate.now(),
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val resolving = item.pid == LocalResolvingSearchPostId.current
    val yesterdayLabel = stringResource(R.string.forum_time_yesterday)
    val dayBeforeYesterdayLabel = stringResource(R.string.forum_time_day_before_yesterday)
    val displayTitle = remember(item.title, highlightKeywords, highlightStyle) {
        applySearchHighlight(AnnotatedString(item.title), highlightKeywords, highlightStyle)
    }
    val displaySnippet = remember(item.snippet, highlightKeywords, highlightStyle) {
        item.snippet?.takeIf(String::isNotBlank)?.let {
            applySearchHighlight(AnnotatedString(it), highlightKeywords, highlightStyle)
        }
    }
    val authorColor = cs.identityAccentOn(rowBackground)
    val metaLeft = remember(authorColor, item.forumName, item.author, item.time, referenceDate, yesterdayLabel, dayBeforeYesterdayLabel) {
        val timeText = formatThreadTime(item.time.orEmpty(), referenceDate, yesterdayLabel, dayBeforeYesterdayLabel)
        authorMetadata(item.author?.trim(), authorColor, item.forumName?.trim(), timeText)
    }
    val replyLabel = item.replyCount?.let {
        stringResource(R.string.search_reply_count_short, formatCompactSearchCount(it))
    }
    val accentColor = if (eInkMode) HiEInkTokens.InkBlack else cs.primary.copy(alpha = 0.45f)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBackground)
            .threadRowClickable(onClick, enabled = !resolving)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        net.jejer.hipda.feature.common.ThreadTitle(
            tid = item.tid,
            title = displayTitle,
            rowBackground = rowBackground,
            style = HiTheme.typography.threadTitle,
            color = cs.onSurface,
            maxLines = 1,
        )
        if (displaySnippet != null) {
            Row(
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(if (eInkMode) 1.dp else 2.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(1.dp))
                        .background(accentColor),
                )
                Text(
                    text = displaySnippet,
                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                    color = if (eInkMode) HiEInkTokens.InkBlack else cs.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = metaLeft,
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (!item.author.isNullOrBlank()) {
                RemarkBadge(item.authorUid, item.author.orEmpty(), 56.dp)
            }
            if (isAuthorBlocked) {
                net.jejer.hipda.feature.forum.ThreadBlacklistBadge()
            }
            Spacer(Modifier.weight(1f))
            if (resolving) {
                Text(
                    text = stringResource(R.string.state_loading),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.contentAccentOn(rowBackground),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            } else if (!replyLabel.isNullOrEmpty()) {
                Text(
                    text = replyLabel,
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun SearchCompactInput(
    query: String, onQueryChange: (String) -> Unit, onClear: () -> Unit,
    onSubmit: () -> Unit, clearDesc: String,
    searchFocusRequest: SearchFocusRequest?, isFocusEligible: () -> Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val sidebarModalDrawerVisible = LocalSidebarModalDrawerVisible.current
    val searchHint = stringResource(R.string.search_input_hint)
    val pasteLabel = stringResource(R.string.search_paste_link_action)
    val inputStyle = remember(cs.onSurface) { SEARCH_INPUT_STYLE.copy(color = cs.onSurface) }
    HiCappedFontScale {
        BasicTextField(
            value = query, onValueChange = onQueryChange, singleLine = true,
            textStyle = inputStyle, cursorBrush = SolidColor(cs.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
            modifier = modifier.focusRequester(focusRequester).defaultMinSize(minHeight = SEARCH_INPUT_TOUCH_HEIGHT),
            decorationBox = { innerTextField ->
                Box(Modifier.fillMaxWidth().heightIn(min = SEARCH_INPUT_TOUCH_HEIGHT), contentAlignment = Alignment.CenterStart) {
                    Box(Modifier.fillMaxWidth().height(SEARCH_INPUT_VISUAL_HEIGHT)
                    .clip(HiShapeTokens.Full).background(cs.surfaceContainerHigh)
                    .then(if (HiTheme.state.eInkMode) Modifier.border(1.dp, HiEInkTokens.WireframeBorder, HiShapeTokens.Full) else Modifier))
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = if (query.isNotEmpty()) 0.dp else 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Search, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                Text(searchHint, style = SEARCH_INPUT_STYLE, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            innerTextField()
                        }
                        if (query.isNotEmpty()) {
                            MineIconButton(Icons.Rounded.Close, clearDesc, onClear)
                        } else {
                            Text(
                                text = pasteLabel,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                color = cs.contentAccentOn(cs.surfaceContainerHigh),
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .clip(HiShapeTokens.Full)
                                    .clickable(role = Role.Button) {
                                        val clipText = runCatching {
                                            context.getSystemService(ClipboardManager::class.java)
                                                ?.primaryClip
                                                ?.takeIf { it.itemCount > 0 }
                                                ?.getItemAt(0)
                                                ?.coerceToText(context)
                                                ?.toString()
                                                ?.trim()
                                        }.getOrNull()
                                        if (!clipText.isNullOrEmpty()) {
                                            onQueryChange(clipText)
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            },
        )
        LaunchedEffect(searchFocusRequest?.token, sidebarModalDrawerVisible) {
            val request = searchFocusRequest ?: return@LaunchedEffect
            if (sidebarModalDrawerVisible) return@LaunchedEffect
            if (!isFocusEligible()) {
                request.claim()
                return@LaunchedEffect
            }
            if (!focusRequester.requestSearchInputFocus()) return@LaunchedEffect
            if (request.claim()) keyboardController?.show()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchCompactControlBarAndPanels(
    uiState: SearchUiState,
    clearDesc: String,
    vm: SearchViewModel?,
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val haptics = rememberHiHaptics(HapticAction.SWITCH_TAB)
    val allForumsLabel = stringResource(R.string.search_filter_all_forums)
    val selectedForumLabel = uiState.selectedForumId?.let { ForumMetadataRegistry.resolve(it).fullName } ?: allForumsLabel
    val advancedCount = uiState.activeAdvancedFilterCount
    val filterButtonLabel = if (advancedCount > 0) {
        stringResource(R.string.search_filter_button_count, advancedCount)
    } else {
        stringResource(R.string.search_filter_button)
    }

    HiCappedFontScale {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 1. 左：[标题 | 全文] 一级双段胶囊
            SearchScopeSegmentedToggle(
                fullText = uiState.fullText,
                onSelect = { targetFullText ->
                    if (targetFullText != uiState.fullText && vm != null) {
                        haptics.tap()
                        vm.selectFullText(targetFullText)
                    }
                },
            )

            // 2. 中：单选版块快捷入口（外层占满剩余宽度但内层芯片仅包裹自身文字，兼顾窄屏完整显示与宽屏空白区滚顶）
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                SearchDropdownChip(
                    label = selectedForumLabel,
                    selected = uiState.selectedForumId != null || uiState.expandedPanel == SearchFilterPanel.Forum,
                    expanded = uiState.expandedPanel == SearchFilterPanel.Forum,
                    onClick = { vm?.togglePanel(SearchFilterPanel.Forum) },
                )
            }

            // 3. 右：筛选按钮（激活时附带一键清除 ×）
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                SearchDropdownChip(
                    label = filterButtonLabel,
                    selected = advancedCount > 0 || uiState.expandedPanel == SearchFilterPanel.Filter,
                    expanded = uiState.expandedPanel == SearchFilterPanel.Filter,
                    onClick = { vm?.togglePanel(SearchFilterPanel.Filter) },
                )
                if (advancedCount > 0) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(HiShapeTokens.Full)
                            .clickable(role = Role.Button, onClickLabel = clearDesc) {
                                vm?.clearAdvancedFilters()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.search_action_clear_filters),
                            tint = cs.primary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }

    var displayedPanel by remember { mutableStateOf(uiState.expandedPanel ?: SearchFilterPanel.Forum) }
    uiState.expandedPanel?.let { displayedPanel = it }
    AnimatedVisibility(
        visible = uiState.expandedPanel != null,
        enter = hiExpandVertically(HiMotion.spatialDefault(), expandFrom = Alignment.Top) + hiFadeIn(),
        exit = hiShrinkVertically(HiMotion.exit(HiMotion.spatialDefault()), shrinkTowards = Alignment.Top) + hiFadeOut(),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            shape = HiShapeTokens.Medium,
            color = if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerLow,
            border = if (eInkMode) BorderStroke(1.dp, HiEInkTokens.WireframeBorder) else null,
        ) {
            when (displayedPanel) {
                SearchFilterPanel.Forum -> {
                    val ordered = remember(uiState.followedForums) {
                        ForumMetadataRegistry.orderedChoices(uiState.followedForums)
                    }
                    val forumRowState = rememberLazyListState()
                    LazyRow(
                        state = forumRowState,
                        modifier = Modifier.fillMaxWidth().horizontalEndFade { forumRowState.canScrollForward },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        item("all") {
                            SearchFilterCapsule(allForumsLabel, uiState.selectedForumId == null) { vm?.selectForum(null) }
                        }
                        items(ordered, key = { it.fid }) { f ->
                            SearchFilterCapsule(f.fullName, uiState.selectedForumId == f.fid) { vm?.selectForum(f.fid) }
                        }
                    }
                }

                SearchFilterPanel.Filter -> {
                    SearchCompactFilterCard(uiState = uiState, clearDesc = clearDesc, vm = vm)
                }
            }
        }
    }
}

@Composable
private fun SearchScopeSegmentedToggle(
    fullText: Boolean,
    onSelect: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val containerBg = if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerHigh
    val border = if (eInkMode) BorderStroke(1.dp, HiEInkTokens.WireframeBorder) else null
    val titleLabel = stringResource(R.string.search_filter_title)
    val fullTextLabel = stringResource(R.string.search_filter_fulltext)
    Box(
        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = HiShapeTokens.Small,
            color = containerBg,
            border = border,
        ) {
            Row(
                modifier = Modifier.padding(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ScopeSegmentButton(titleLabel, selected = !fullText, onClick = { onSelect(false) })
                ScopeSegmentButton(fullTextLabel, selected = fullText, onClick = { onSelect(true) })
            }
        }
    }
}

@Composable
private fun ScopeSegmentButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val bgColor = when {
        selected && eInkMode -> HiEInkTokens.InkBlack
        selected -> cs.secondaryContainer
        else -> Color.Transparent
    }
    val fgColor = when {
        selected && eInkMode -> HiEInkTokens.PaperWhite
        selected -> cs.onSecondaryContainer
        else -> cs.onSurfaceVariant
    }
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .widthIn(min = 48.dp)
            .height(28.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(bgColor)
            .selectable(selected = selected, interactionSource = interaction, indication = null, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            ),
            color = fgColor,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun SearchDropdownChip(
    label: String,
    selected: Boolean,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val interaction = remember { MutableInteractionSource() }
    val bgColor = when {
        selected && eInkMode -> HiEInkTokens.InkBlack
        selected -> cs.secondaryContainer
        else -> Color.Transparent
    }
    val borderColor = when {
        selected && !eInkMode -> Color.Transparent
        eInkMode -> HiEInkTokens.WireframeBorder
        else -> cs.outlineVariant
    }
    val fgColor = when {
        selected && eInkMode -> HiEInkTokens.PaperWhite
        selected -> cs.onSecondaryContainer
        else -> cs.onSurfaceVariant
    }
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .hiPressScale(interaction)
            .selectable(selected = selected, interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = SEARCH_TOP_CHIP_MIN_HEIGHT)
                .clip(HiShapeTokens.Small)
                .background(bgColor)
                .then(if (borderColor.alpha > 0f) Modifier.border(SEARCH_TOP_CHIP_BORDER_WIDTH, borderColor, HiShapeTokens.Small) else Modifier)
                .padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = fgColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(
                imageVector = Icons.Rounded.ArrowDropDown,
                contentDescription = null,
                tint = fgColor,
                modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = if (expanded) 180f else 0f },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchCompactFilterCard(
    uiState: SearchUiState,
    clearDesc: String,
    vm: SearchViewModel?,
) {
    val cs = MaterialTheme.colorScheme
    val authorBase = stringResource(R.string.search_filter_author)
    val authorHint = stringResource(
        if (uiState.fullText) R.string.search_filter_author_hint_fulltext else R.string.search_filter_author_hint_title,
    )

    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 时间
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.search_filter_time), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val timeOptions = listOf(
                    SearchTimeRange.ALL to R.string.search_filter_time_all,
                    SearchTimeRange.WEEK_1 to R.string.search_filter_time_week,
                    SearchTimeRange.MONTH_1 to R.string.search_filter_time_month,
                    SearchTimeRange.MONTH_6 to R.string.search_filter_time_half_year,
                    SearchTimeRange.YEAR_1 to R.string.search_filter_time_year,
                )
                timeOptions.forEach { (range, labelRes) ->
                    SearchFilterCapsule(stringResource(labelRes), uiState.timeRange == range) {
                        vm?.selectTimeRange(range)
                    }
                }
            }
        }

        // 排序 & 精华（仅标题模式展示，服务端全文模式忽略这两个参数）
        if (!uiState.fullText) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.search_filter_sort), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val sortOptions = listOf(
                        SearchSortOrder.LAST_POST to R.string.search_filter_sort_last_post,
                        SearchSortOrder.DATELINE to R.string.search_filter_sort_dateline,
                        SearchSortOrder.REPLIES to R.string.search_filter_sort_replies,
                        SearchSortOrder.VIEWS to R.string.search_filter_sort_views,
                    )
                    sortOptions.forEach { (order, labelRes) ->
                        SearchFilterCapsule(stringResource(labelRes), uiState.sortOrder == order) {
                            vm?.selectSortOrder(order)
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(stringResource(R.string.search_filter_digest_only), style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
                HiSwitch(
                    checked = uiState.digestOnly,
                    onCheckedChange = { vm?.toggleDigestOnly() },
                )
            }
        }

        // 作者
        HiFilledTextField(
            value = uiState.author,
            onValueChange = { vm?.onAuthorChange(it) },
            singleLine = true,
            placeholder = { Text(authorHint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            trailingIcon = if (uiState.author.isNotEmpty()) {
                { MineIconButton(Icons.Rounded.Close, clearDesc, { vm?.onAuthorChange("") }, iconSize = 18.dp) }
            } else null,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { vm?.submitSearch() }),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = authorBase },
        )

        // 底部：重置 + 完成/搜索
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (uiState.activeAdvancedFilterCount > 0) {
                TextButton(onClick = { vm?.clearAdvancedFilters() }) {
                    Text(stringResource(R.string.search_filter_reset))
                }
            } else {
                Spacer(Modifier.width(1.dp))
            }
            ComposeSendCapsuleButton(
                isSubmitting = false,
                cooldownSeconds = 0,
                enabled = true,
                filled = true,
                onClick = {
                    if (uiState.query.isNotBlank() || uiState.author.isNotBlank()) vm?.submitSearch()
                    else vm?.closePanel()
                },
                label = stringResource(
                    if (uiState.query.isNotBlank() || uiState.author.isNotBlank()) R.string.search_action_submit
                    else R.string.search_filter_done,
                ),
            )
        }
    }
}

@Composable
private fun SearchFilterCapsule(label: String, selected: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val interaction = remember { MutableInteractionSource() }
    val bgColor = when {
        selected && eInkMode -> HiEInkTokens.InkBlack
        selected -> cs.secondaryContainer
        eInkMode -> HiEInkTokens.PaperWhite
        else -> cs.surfaceContainerHigh
    }
    val fgColor = when {
        selected && eInkMode -> HiEInkTokens.PaperWhite
        selected -> cs.onSecondaryContainer
        else -> cs.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .heightIn(min = SEARCH_CAPSULE_VISUAL_HEIGHT)
            .hiPressScale(interaction)
            .clip(HiShapeTokens.Full)
            .background(bgColor)
            .then(if (eInkMode && !selected) Modifier.border(1.dp, HiEInkTokens.WireframeBorder, HiShapeTokens.Full) else Modifier)
            .selectable(selected = selected, interactionSource = interaction, indication = null, role = Role.Checkbox, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = fgColor, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

private fun Modifier.horizontalEndFade(fadeWidth: Dp = SEARCH_ROW_END_FADE_WIDTH, canScrollForward: () -> Boolean): Modifier =
    graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
        drawContent()
        if (!canScrollForward()) return@drawWithContent
        val fadePx = fadeWidth.toPx().coerceAtMost(size.width)
        if (fadePx <= 0f) return@drawWithContent
        val isLtr = layoutDirection == LayoutDirection.Ltr
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(Color.Black, Color.Transparent),
                startX = if (isLtr) size.width - fadePx else fadePx,
                endX = if (isLtr) size.width else 0f,
            ),
            topLeft = Offset(if (isLtr) size.width - fadePx else 0f, 0f),
            size = Size(fadePx, size.height),
            blendMode = BlendMode.DstIn,
        )
    }

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun SearchInitialContent(
    recentHistory: List<String>,
    onClickHistory: (String) -> Unit,
    onDeleteHistory: (String) -> Unit,
    onClearAllHistory: () -> Unit,
    contentPadding: PaddingValues,
    listState: LazyListState,
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val deleteDesc = stringResource(R.string.search_action_delete_history)
    val displayedHistory = remember(recentHistory) { recentHistory.take(MAX_VISIBLE_RECENT_HISTORY) }
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = contentPadding) {
        if (displayedHistory.isEmpty()) {
            item("empty_tips", contentType = "empty_tips") {
                Text(
                    text = stringResource(R.string.search_empty_history_tips),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
                )
            }
        } else {
            item("recent_header") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        stringResource(R.string.search_recent_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.semantics { heading() },
                    )
                    TextButton(
                        onClick = onClearAllHistory,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(stringResource(R.string.search_action_clear_history), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            item("recent_capsules") {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    displayedHistory.forEach { query ->
                        key("history:$query") {
                            Surface(
                                shape = HiShapeTokens.Full,
                                color = if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerLow,
                                border = if (eInkMode) BorderStroke(1.dp, HiEInkTokens.WireframeBorder) else null,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = query,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .widthIn(max = 180.dp)
                                            .combinedClickable(
                                                onClick = { onClickHistory(query) },
                                                onLongClickLabel = deleteDesc,
                                                onLongClick = { onDeleteHistory(query) },
                                            )
                                            .padding(start = 14.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                                    )
                                    Box(
                                        modifier = Modifier
                                            .padding(end = 2.dp)
                                            .size(28.dp)
                                            .clip(HiShapeTokens.Full)
                                            .clickable(role = Role.Button, onClickLabel = deleteDesc) { onDeleteHistory(query) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            Icons.Rounded.Close,
                                            contentDescription = deleteDesc,
                                            tint = cs.onSurfaceVariant,
                                            modifier = Modifier.size(13.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
