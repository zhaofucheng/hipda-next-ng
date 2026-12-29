package net.jejer.hipda.feature.mine

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.collectLatest
import net.jejer.hipda.R
import net.jejer.hipda.feature.common.LocalPaneSnackbarController
import net.jejer.hipda.feature.common.LocalThreadPrefetchConfig
import net.jejer.hipda.feature.common.ThreadNavArgs
import net.jejer.hipda.feature.forum.formatFullThreadDate
import net.jejer.hipda.ui.designsystem.HI_HIGHLIGHTER_TAB_ROW_HEIGHT
import net.jejer.hipda.ui.designsystem.HiHighlighterTab
import net.jejer.hipda.ui.designsystem.topbar.rememberHiScrollToTopAction
import net.jejer.hipda.ui.shell.ShellSidebarEntry

/** 「我的帖子 / 我的回复」页：单栏下显示 `主题 | 回复` 双标签，宽屏侧栏态隐藏重复标签行，回复项携带 `targetPid`。 */
@Composable
fun MyPostsPane(
    viewModel: MyPostsViewModel, entry: ShellSidebarEntry, isSidebar: Boolean, showBack: Boolean,
    onBack: (() -> Unit)?, onSelectMineEntry: (ShellSidebarEntry) -> Unit,
    onOpenThread: (ThreadNavArgs) -> Unit, onOpenLogin: () -> Unit,
    modifier: Modifier = Modifier, contentPadding: PaddingValues = PaddingValues(0.dp),
    listState: LazyListState = rememberLazyListState(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = LocalPaneSnackbarController.current
    val resources = LocalResources.current
    val entryTab = if (entry == ShellSidebarEntry.MyReplies) MyPostsTab.Replies else MyPostsTab.Threads

    LaunchedEffect(viewModel, entryTab) { viewModel.selectTab(entryTab) }
    LaunchedEffect(viewModel, snackbar, resources) {
        viewModel.refreshErrors.collectLatest { err -> showErrorSnackbar(snackbar, resources, err, { viewModel.refresh(priority = it) }, onOpenLogin) }
    }

    fun selectTab(tab: MyPostsTab) {
        viewModel.selectTab(tab)
        onSelectMineEntry(if (tab == MyPostsTab.Threads) ShellSidebarEntry.MyThreads else ShellSidebarEntry.MyReplies)
    }

    val repliesListState = rememberLazyListState()
    val activeTab = if (isSidebar) entryTab else uiState.selectedTab
    val isThreads = activeTab == MyPostsTab.Threads
    val activeListState = if (isThreads) listState else repliesListState
    val title = stringResource(if (isSidebar && !isThreads) R.string.shell_sidebar_my_replies else R.string.shell_sidebar_my_threads)
    val isScrolled by rememberListScrolled(activeListState)
    val scrollToTop = rememberHiScrollToTopAction(activeListState)
    val openLastPageLabel = stringResource(R.string.common_action_open_last_page)

    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).semantics { paneTitle = title; isTraversalGroup = true }) {
        MineSolidTopBar(title, isScrolled, showBack, onBack, onScrollToTop = scrollToTop, bottomSlot = if (!isSidebar) {
            {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = HI_HIGHLIGHTER_TAB_ROW_HEIGHT).selectableGroup(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HiHighlighterTab(stringResource(R.string.mine_tab_threads), isThreads, {
                        if (!isThreads) selectTab(MyPostsTab.Threads)
                    }, Modifier.weight(1f))
                    HiHighlighterTab(stringResource(R.string.mine_tab_replies), !isThreads, {
                        if (isThreads) selectTab(MyPostsTab.Replies)
                    }, Modifier.weight(1f))
                }
            }
        } else null)
        MineTabPager(
            tabs = MyPostsTab.entries,
            selected = activeTab,
            onSelect = ::selectTab,
            modifier = Modifier.weight(1f),
        ) { tab ->
            val threads = tab == MyPostsTab.Threads
            val digests = if (threads) LocalThreadPrefetchConfig.current.previewDigestsFlow.collectAsStateWithLifecycle() else null
            MinePaginatedList(
                uiState.tabState(tab), uiState.challengeState,
                stringResource(if (threads) R.string.mine_empty_my_threads else R.string.mine_empty_my_replies),
                if (threads) listState else repliesListState, contentPadding, MyPostRow::key,
                { viewModel.refresh(tab) }, { viewModel.loadMore(tab) }, { viewModel.retry(tab, it) }, onOpenLogin,
                isSignedIn = uiState.isSignedIn, autoLoadMoreEnabled = tab == activeTab,
            ) { item, _ ->
                val navArgs = ThreadNavArgs(item.tid, item.title, forumName = item.forumName, targetPid = item.pid)
                // “我的主题”页只提供最后发表时间，已有首楼时才可展示发帖时间。
                val firstPost = digests?.value?.get(item.tid)?.firstPostTime
                val time = remember(firstPost, item.time) { formatFullThreadDate(firstPost ?: item.time) }
                MineThreadRow(
                    tid = item.tid,
                    title = item.title,
                    preview = item.preview,
                    forumName = item.forumName,
                    trailingStats = if (threads && firstPost == null && time.isNotBlank()) {
                        stringResource(R.string.mine_last_activity, time)
                    } else time,
                    onLongClickLabel = openLastPageLabel,
                    onLongClick = { onOpenThread(navArgs.copy(openLastPage = true)) },
                ) {
                    onOpenThread(navArgs)
                }
            }
        }
    }
}
