package net.jejer.hipda.feature.mine

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import kotlinx.coroutines.flow.collectLatest
import net.jejer.hipda.R
import net.jejer.hipda.feature.common.*
import net.jejer.hipda.feature.forum.resolveThreadRowDividerStartIndent
import net.jejer.hipda.feature.forum.resolveThreadRowZebraBackground
import net.jejer.hipda.ui.designsystem.HiFilledTextField
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale
import net.jejer.hipda.ui.designsystem.motion.HiMotion
import net.jejer.hipda.ui.designsystem.state.HiEmptyState
import net.jejer.hipda.ui.designsystem.topbar.rememberHiScrollToTopAction

/** 「浏览历史」页：纯离线 Room 记录、单条删除与一键清空，立即生效并可经 Snackbar 撤销恢复（零毛玻璃）。 */
@Composable
fun BrowseHistoryPane(
    viewModel: BrowseHistoryViewModel, showBack: Boolean, onBack: (() -> Unit)?,
    onOpenThread: (ThreadNavArgs) -> Unit, modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp), listState: LazyListState = rememberLazyListState(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = LocalPaneSnackbarController.current
    val resources = LocalResources.current

    LaunchedEffect(viewModel, snackbar, resources) {
        viewModel.snackbarEvents.collectLatest { ev ->
            if (ev is BrowseHistorySnackbarEvent.Deleted) {
                try {
                    snackbar.show(resources.getString(R.string.search_snackbar_deleted), PaneSnackbarTarget.ContentArea, resources.getString(R.string.feedback_action_undo)) { viewModel.undoDelete(ev.token.id) }
                } finally {
                    viewModel.expireUndo(ev.token.id)
                }
            }
        }
    }
    BrowseHistoryScreenContent(uiState, modifier, showBack, onBack, contentPadding, listState, viewModel, onOpenThread)
}

@Composable
internal fun BrowseHistoryScreenContent(
    uiState: BrowseHistoryUiState, modifier: Modifier = Modifier, showBack: Boolean = false, onBack: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp), listState: LazyListState = rememberLazyListState(),
    vm: BrowseHistoryViewModel? = null, onOpenThread: (ThreadNavArgs) -> Unit = {},
    referenceDate: LocalDate = LocalDate.now(),
) {
    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val title = stringResource(R.string.shell_sidebar_history)
    var query by rememberSaveable { mutableStateOf<String?>(null) }
    val searching = query != null
    val keyword = query.orEmpty().trim()
    val results = remember(uiState.items, keyword) { uiState.matchingItems(keyword) }
    val searchListState = rememberLazyListState()
    val activeListState = if (keyword.isEmpty()) listState else searchListState
    val isScrolled by rememberListScrolled(activeListState)
    val scrollToTop = rememberHiScrollToTopAction(activeListState)
    var requestFocus by remember { mutableStateOf(false) }
    val closeSearch = { query = null }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    if (confirmClear) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.history_clear_confirm)) },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; vm?.clearAll() }) {
                    Text(stringResource(R.string.mine_action_clear_history))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.settings_action_cancel)) }
            },
        )
    }
    BackHandler(enabled = searching, onBack = closeSearch)
    val listBottomPadding = rememberListBottomPadding(contentPadding)
    val deleteDesc = stringResource(R.string.mine_action_delete)
    val openLastPageLabel = stringResource(R.string.common_action_open_last_page)

    Column(modifier.fillMaxSize().background(cs.surface).semantics { paneTitle = title; isTraversalGroup = true }) {
        MineSolidTopBar(
            title, isScrolled, showBack, if (searching) closeSearch else onBack, onScrollToTop = scrollToTop,
            trailingAction = {
                if (searching) {
                    MineIconButton(Icons.Rounded.Close, stringResource(R.string.mine_action_close_history_search), closeSearch)
                } else if (uiState.items.isNotEmpty()) {
                    MineIconButton(Icons.Rounded.Search, stringResource(R.string.mine_action_search_history), {
                        requestFocus = true
                        query = ""
                    })
                    val clearInt = remember { MutableInteractionSource() }
                    TextButton(onClick = { confirmClear = true }, interactionSource = clearInt, modifier = Modifier.defaultMinSize(48.dp, 48.dp).hiPressScale(clearInt)) {
                        Text(stringResource(R.string.mine_action_clear_history))
                    }
                }
            },
            bottomSlot = {
                if (searching) {
                    val focus = remember { FocusRequester() }
                    HiFilledTextField(
                        value = query.orEmpty(),
                        onValueChange = {
                            query = it
                            searchListState.requestScrollToItem(0)
                        },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).focusRequester(focus),
                        placeholder = { Text(stringResource(R.string.mine_history_search_hint)) },
                        singleLine = true,
                        trailingIcon = {
                            if (!query.isNullOrEmpty()) {
                                MineIconButton(Icons.Rounded.Close, stringResource(R.string.search_action_clear_input), { query = "" })
                            }
                        },
                    )
                    LaunchedEffect(focus) {
                        if (requestFocus) {
                            focus.requestFocus()
                            requestFocus = false
                        }
                    }
                }
            },
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                uiState.isLoading && uiState.items.isEmpty() -> MineListSkeleton(listBottomPadding)
                uiState.items.isEmpty() -> Box(Modifier.fillMaxSize().padding(listBottomPadding), Alignment.Center) { HiEmptyState(stringResource(R.string.mine_empty_history)) }
                results.isEmpty() -> Box(Modifier.fillMaxSize().padding(listBottomPadding), Alignment.Center) { HiEmptyState(stringResource(R.string.search_empty_results)) }
                else -> BoxWithConstraints(Modifier.fillMaxSize()) {
                    val layoutDir = LocalLayoutDirection.current
                    val rowWidth = (maxWidth - listBottomPadding.calculateStartPadding(layoutDir) - listBottomPadding.calculateEndPadding(layoutDir)).coerceAtLeast(0.dp)
                    val dividerStartIndent = resolveThreadRowDividerStartIndent(themeState.threadListLayout, rowWidth, allowAvatarLayout = false)
                    val remarksMap = LocalRemarks.current?.items
                    val remarksByName = remember(remarksMap) {
                        remarksMap?.values?.filter { it.username.isNotBlank() }?.associateBy { it.username.trim().lowercase() }.orEmpty()
                    }
                    LazyColumn(state = activeListState, modifier = Modifier.fillMaxSize(), contentPadding = listBottomPadding) {
                        itemsIndexed(items = results, key = { _, it -> it.tid }, contentType = { _, _ -> "history_row" }) { index, item ->
                            val formattedTime = remember(item.lastVisitedAt) { formatHistoryTimestamp(item.lastVisitedAt) }
                            val navArgs = ThreadNavArgs(item.tid, item.title, item.fid.toIntOrNull() ?: 0, item.forumName.takeIf(String::isNotBlank), item.author.takeIf(String::isNotBlank))
                            val rowBg = resolveThreadRowZebraBackground(cs, index, pureBlack = themeState.pureBlack || themeState.eInkMode, zebraEnabled = themeState.threadListZebra)
                            val rowModifier = if (searching || HiTheme.isReducedMotion) Modifier else {
                                Modifier.animateItem(HiMotion.effectsDefault(), HiMotion.spatialDefault(), HiMotion.exit(HiMotion.effectsDefault()))
                            }
                            val matchedRemark = remarksByName[item.author.trim().lowercase()]?.remark
                            val displayAuthor = if (matchedRemark != null) "${item.author}（$matchedRemark）" else item.author
                            Column(rowModifier.fillMaxWidth().background(rowBg)) {
                                MineThreadRow(
                                    tid = navArgs.tid,
                                    title = item.title,
                                    forumName = item.forumName,
                                    author = displayAuthor,
                                    time = formattedTime,
                                    referenceDate = referenceDate,
                                    dismissDesc = deleteDesc,
                                    onDismiss = { vm?.deleteItem(item) },
                                    onLongClickLabel = openLastPageLabel,
                                    onLongClick = { onOpenThread(navArgs.copy(openLastPage = true)) },
                                    rowBackground = rowBg,
                                    availableWidth = rowWidth,
                                ) {
                                    onOpenThread(navArgs)
                                }
                                if (!themeState.threadListZebra) MineThreadDivider(dividerStartIndent)
                            }
                        }
                    }
                }
            }
        }
    }
}
