package net.jejer.hipda.feature.profile

import net.jejer.hipda.parser.common.DiscuzUrlHelper
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.Extras
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.memory.MemoryCache
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.jejer.hipda.R
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.feature.common.*
import net.jejer.hipda.feature.forum.resolveThreadRowZebraBackground
import net.jejer.hipda.feature.mine.ListLoadMoreButton
import net.jejer.hipda.feature.mine.MineTabPager
import net.jejer.hipda.feature.mine.pullToRefreshTarget
import net.jejer.hipda.feature.mine.MineThreadDivider
import net.jejer.hipda.feature.mine.mineRowPadding
import net.jejer.hipda.feature.mine.MineThreadRow
import net.jejer.hipda.ui.designsystem.HI_HIGHLIGHTER_TAB_ROW_HEIGHT
import net.jejer.hipda.ui.designsystem.HiHighlighterTab
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.hiTonalButtonBorder
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale
import net.jejer.hipda.ui.designsystem.state.*
import net.jejer.hipda.ui.designsystem.topbar.HiSolidTopBar
import net.jejer.hipda.ui.designsystem.topbar.rememberHiScrollToTopAction

/** 用户资料页（纯色顶栏零毛玻璃；固定资料头 + `资料 | TA 的帖子` 双标签滑动切换、独立刷新）。 */
@Composable
fun UserProfileScreen(
    viewModel: UserProfileViewModel,
    showBack: Boolean,
    onBack: () -> Unit,
    onOpenThread: (ThreadNavArgs) -> Unit,
    onOpenSmsConversation: (SmsConversationArgs) -> Unit,
    onOpenLogin: () -> Unit,
    contentPadding: PaddingValues,
    onOpenExternalLink: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = LocalPaneSnackbarController.current
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val addedFmt = stringResource(R.string.profile_blacklist_added)
    val removedFmt = stringResource(R.string.profile_blacklist_removed)
    val undoLabel = stringResource(R.string.settings_action_undo)
    val loginLabel = stringResource(R.string.common_action_login)
    val loginPrompt = stringResource(R.string.settings_action_login_prompt)
    var activeSnackbarJob by remember { mutableStateOf<Job?>(null) }
    fun showDetailSnackbar(msg: String, action: String? = null, onAction: (() -> Unit)? = null) {
        activeSnackbarJob?.cancel()
        activeSnackbarJob = scope.launch { snackbar.show(msg, PaneSnackbarTarget.DetailPane, action, onAction) }
    }

    val latestOpenLogin by rememberUpdatedState(onOpenLogin)
    LaunchedEffect(viewModel, resources, snackbar, loginPrompt, loginLabel) {
        viewModel.refreshErrors.collect { error ->
            if (error.isLoginRequired) showDetailSnackbar(loginPrompt, loginLabel, latestOpenLogin)
            else showDetailSnackbar(resources.getString(error.messageRes, *error.formatArgs.toTypedArray()))
        }
    }

    UserProfileScreenContent(
        uiState, showBack, onBack, viewModel::selectTab, viewModel::loadProfile, viewModel::loadThreadsFirstPage, viewModel::loadNextThreadsPage,
        onOpenSms = { onOpenSmsConversation(SmsConversationArgs(uiState.uid, uiState.displayUsername.ifBlank { uiState.uid })) },
        onToggleBlacklist = {
            activeSnackbarJob?.cancel(); activeSnackbarJob = null
            viewModel.toggleBlacklist(
                onSuccess = { token ->
                    showDetailSnackbar(String.format(if (token.wasAdded) addedFmt else removedFmt, token.username), undoLabel) {
                        viewModel.undoBlacklistMutation(token) { showDetailSnackbar(resources.getString(it.messageRes, *it.formatArgs.toTypedArray())) }
                    }
                },
                onError = { err -> if (err.action == UiErrorAction.Login) showDetailSnackbar(loginPrompt, loginLabel, onOpenLogin) else showDetailSnackbar(resources.getString(err.messageRes, *err.formatArgs.toTypedArray())) },
            )
        },
        onOpenThread, onOpenLogin, contentPadding, onOpenExternalLink, modifier,
        onShowMessage = { msg -> showDetailSnackbar(msg) },
    )
}

private val AvatarReloadNonceKey = Extras.Key(default = 0)

internal suspend fun evictProfileAvatarCache(imageLoader: ImageLoader, avatarUrl: String) {
    imageLoader.memoryCache?.let { memCache ->
        val matchingKeys = memCache.keys.filter { it.key == avatarUrl }
        matchingKeys.forEach { memCache.remove(it) }
        memCache.remove(MemoryCache.Key(avatarUrl))
    }
    withContext(Dispatchers.IO) {
        imageLoader.diskCache?.remove(avatarUrl)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserProfileScreenContent(
    uiState: UserProfileUiState,
    showBack: Boolean,
    onBack: () -> Unit,
    onSelectTab: (UserProfileTab) -> Unit,
    onRetryProfile: (AccessPriority) -> Unit,
    onRetryThreads: (AccessPriority) -> Unit,
    onLoadMoreThreads: () -> Unit,
    onOpenSms: () -> Unit,
    onToggleBlacklist: () -> Unit,
    onOpenThread: (ThreadNavArgs) -> Unit,
    onOpenLogin: () -> Unit,
    contentPadding: PaddingValues,
    onOpenExternalLink: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    infoListState: LazyListState = rememberLazyListState(),
    threadsListState: LazyListState = rememberLazyListState(),
    onShowMessage: ((String) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val uriHandler = LocalUriHandler.current
    val linkDispatcher = LocalPostLinkDispatcher.current
    val snackbar = LocalPaneSnackbarController.current
    val scope = rememberCoroutineScope()
    var localSnackbarJob by remember { mutableStateOf<Job?>(null) }
    val showMessage: (String) -> Unit = onShowMessage ?: { msg ->
        localSnackbarJob?.cancel()
        localSnackbarJob = scope.launch { snackbar.show(msg, PaneSnackbarTarget.DetailPane) }
    }
    val safeLinkOpener: (String) -> Unit = remember(onOpenExternalLink, linkDispatcher, uriHandler) {
        { rawUrl ->
            ProfileUrlSanitizer.sanitizeProfileLinkUrl(rawUrl)?.let { safe ->
                when {
                    onOpenExternalLink != null -> onOpenExternalLink(safe)
                    linkDispatcher != null -> linkDispatcher.dispatch(safe)
                    else -> runCatching { uriHandler.openUri(safe) }
                }
            }
        }
    }
    val activeListState = if (uiState.selectedTab == UserProfileTab.Info) infoListState else threadsListState
    val scrolled by remember(activeListState) { derivedStateOf { activeListState.firstVisibleItemIndex > 0 || activeListState.firstVisibleItemScrollOffset > 0 } }
    val scrollToTop = rememberHiScrollToTopAction(activeListState)
    val title = uiState.displayUsername.ifBlank { stringResource(R.string.profile_uid_format, uiState.uid) }

    Column(modifier.fillMaxSize().background(cs.surface), horizontalAlignment = Alignment.CenterHorizontally) {
        HiSolidTopBar(
            title = title,
            isScrolled = scrolled,
            showBack = showBack,
            onBack = if (showBack) onBack else null,
            onScrollToTop = scrollToTop,
            titleHorizontalPadding = if (showBack) 4.dp else 0.dp,
            endPadding = if (showBack) 4.dp else 16.dp,
        )
        ProfileFixedHeader(uiState, onOpenSms, onToggleBlacklist, showMessage)
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = HI_HIGHLIGHTER_TAB_ROW_HEIGHT).selectableGroup(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HiHighlighterTab(stringResource(R.string.profile_tab_info), uiState.selectedTab == UserProfileTab.Info, { onSelectTab(UserProfileTab.Info) }, Modifier.weight(1f))
            HiHighlighterTab(stringResource(R.string.profile_tab_threads), uiState.selectedTab == UserProfileTab.Threads, { onSelectTab(UserProfileTab.Threads) }, Modifier.weight(1f))
        }
        MineTabPager(
            tabs = UserProfileTab.entries,
            selected = uiState.selectedTab,
            onSelect = onSelectTab,
            modifier = Modifier.weight(1f).widthIn(max = 680.dp),
        ) { tab ->
            val info = tab == UserProfileTab.Info
            val refresh = if (info) onRetryProfile else onRetryThreads
            HiPullToRefreshBox(
                isRefreshing = if (info) uiState.isRefreshingProfile else uiState.isRefreshingThreads,
                onRefresh = { refresh(AccessPriority.UserBlocking) },
                modifier = Modifier.fillMaxSize(),
            ) {
                if (info) {
                    ProfileInfoTab(uiState, infoListState, contentPadding, onRetryProfile, onOpenLogin, safeLinkOpener)
                } else {
                    ProfileThreadsTab(uiState, threadsListState, contentPadding, onRetryThreads, onLoadMoreThreads, onOpenThread, onOpenLogin)
                }
            }
        }
    }
}

@Composable
private fun ProfileFixedHeader(
    uiState: UserProfileUiState,
    onOpenSms: () -> Unit,
    onToggleBlacklist: () -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val displayName = uiState.displayUsername.ifBlank { stringResource(R.string.profile_uid_format, uiState.uid) }
    val safeAvatar = remember(uiState.avatarUrl) { ProfileUrlSanitizer.sanitizeProfileImageUrl(uiState.avatarUrl) }
    val sizePx = with(LocalDensity.current) { 64.dp.roundToPx() }
    val context = LocalContext.current
    val imageLoader = currentHiImageLoader()
    val scope = rememberCoroutineScope()
    val refreshedMsg = stringResource(R.string.profile_avatar_refreshed)
    val notSetMsg = stringResource(R.string.profile_avatar_not_set)
    val avatarDesc = stringResource(R.string.profile_avatar_content_desc)
    val refreshAvatarLabel = stringResource(R.string.profile_action_refresh_avatar)
    val remarks = LocalRemarks.current
    val note = remarks?.items?.get(uiState.uid)
    var avatarReloadNonce by remember(safeAvatar) { mutableIntStateOf(0) }
    var lastAvatarPainter by remember(safeAvatar) { mutableStateOf<Painter?>(null) }
    val avatarInt = remember { MutableInteractionSource() }

    Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().background(cs.surface).padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .hiPressScale(avatarInt)
                    .clip(HiShapeTokens.Full)
                    .background(cs.primaryContainer)
                    .semantics { contentDescription = avatarDesc }
                    .clickable(
                        interactionSource = avatarInt,
                        indication = null,
                        role = Role.Button,
                        onClickLabel = refreshAvatarLabel,
                    ) {
                        if (safeAvatar == null) {
                            onShowMessage(notSetMsg)
                        } else {
                            scope.launch {
                                evictProfileAvatarCache(imageLoader, safeAvatar)
                                avatarReloadNonce += 1
                                onShowMessage(refreshedMsg)
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(displayName.trim().firstOrNull()?.uppercase() ?: "?", style = MaterialTheme.typography.headlineSmall, color = cs.onPrimaryContainer)
                if (safeAvatar != null) {
                    val avatarRequest = remember(context, safeAvatar, sizePx, avatarReloadNonce) {
                        ImageRequest.Builder(context)
                            .data(safeAvatar)
                            .size(sizePx)
                            .memoryCacheKey(safeAvatar)
                            .diskCacheKey(safeAvatar)
                            .apply {
                                if (avatarReloadNonce > 0) {
                                    memoryCachePolicy(CachePolicy.WRITE_ONLY)
                                    diskCachePolicy(CachePolicy.WRITE_ONLY)
                                    extras[AvatarReloadNonceKey] = avatarReloadNonce
                                }
                            }
                            .build()
                    }
                    key(avatarReloadNonce) {
                        AsyncImage(
                            model = avatarRequest,
                            contentDescription = null,
                            imageLoader = imageLoader,
                            modifier = Modifier.fillMaxSize(),
                            placeholder = lastAvatarPainter,
                            onSuccess = { lastAvatarPainter = it.painter },
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        note?.remark ?: displayName, style = MaterialTheme.typography.titleLarge,
                        color = cs.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    uiState.managementRole?.let { ProfileBadge(it) }
                    if (uiState.isOnline) ProfileBadge(stringResource(R.string.profile_status_online), online = true)
                }
                if (uiState.uid.isNotBlank()) {
                    val stats = listOf(stringResource(R.string.profile_uid_format, uiState.uid)) + uiState.headerStats
                    Text(
                        stats.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (note != null) {
                    Text(
                        stringResource(R.string.remark_original_id, displayName), style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        val tonalBorder = hiTonalButtonBorder(HiTheme.state.eInkMode)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val smsInt = remember { MutableInteractionSource() }
            FilledTonalButton(
                onOpenSms, Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).hiPressScale(smsInt),
                enabled = DiscuzUrlHelper.isValidId(uiState.uid), contentPadding = PaddingValues(horizontal = 4.dp),
                shape = HiShapeTokens.Small, border = tonalBorder, interactionSource = smsInt,
            ) { Text(stringResource(R.string.profile_action_sms), maxLines = 1) }
            if (remarks != null && DiscuzUrlHelper.isValidId(uiState.uid)) {
                FilledTonalButton(
                    { remarks.edit(uiState.uid, uiState.displayUsername) },
                    Modifier.defaultMinSize(minHeight = 48.dp), contentPadding = PaddingValues(horizontal = 10.dp),
                    border = tonalBorder,
                ) { Text(stringResource(R.string.remark_short), maxLines = 1) }
            }
            val blInt = remember { MutableInteractionSource() }
            FilledTonalButton(
                onToggleBlacklist,
                Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).hiPressScale(blInt),
                contentPadding = PaddingValues(horizontal = 10.dp),
                enabled = !uiState.isBlacklistMutating && uiState.displayUsername.isNotBlank(),
                shape = HiShapeTokens.Full,
                colors = ButtonDefaults.filledTonalButtonColors(containerColor = cs.surfaceContainerHigh, contentColor = cs.onSurface),
                border = tonalBorder,
                interactionSource = blInt,
            ) {
                if (uiState.isBlacklistMutating) HiLoadingSpinner(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text(stringResource(if (uiState.isBlocked) R.string.profile_action_remove_blacklist else R.string.profile_action_add_blacklist), maxLines = 1)
            }
        }
    }
}

@Composable
private fun ProfileInfoTab(uiState: UserProfileUiState, listState: LazyListState, contentPadding: PaddingValues, onRetry: (AccessPriority) -> Unit, onOpenLogin: () -> Unit, onLinkClick: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    HiContentState(
        state = uiState.profileLoadState, modifier = Modifier.fillMaxSize().pullToRefreshTarget(uiState.profileLoadState !is HiLoadState.Content),
        skeleton = { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { HiSkeletonBlock(120.dp, 18.dp); HiSkeletonBlock(240.dp, 16.dp); HiSkeletonBlock(200.dp, 16.dp) } },
        empty = { HiEmptyState(stringResource(R.string.profile_empty_info)) },
        error = { err -> HiErrorState(stringResource(uiState.profileError?.messageRes ?: R.string.common_error_load_failed), action = uiState.profileError?.toStateAction(onRetry, onOpenLogin), details = err.details) },
    ) { parsed ->
        val context = LocalContext.current
        val imageLoader = currentHiImageLoader()
        val accent = cs.textAccentOn(cs.surfaceContainerLow)
        LazyColumn(state = listState, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = contentPadding.calculateBottomPadding() + 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
            itemsIndexed(parsed.sections, key = { idx, it -> "${idx}:${it.title.orEmpty()}" }) { _, section ->
                Surface(Modifier.fillMaxWidth(), shape = HiShapeTokens.Medium, color = cs.surfaceContainerLow, border = hiTonalButtonBorder(HiTheme.state.eInkMode)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        section.title?.takeIf(String::isNotBlank)?.let { Text(it, style = MaterialTheme.typography.titleSmall, color = accent, modifier = Modifier.semantics { heading() }) }
                        section.lines.forEach { line ->
                            val annotated = remember(line, accent, onLinkClick) { ProfileUrlSanitizer.buildSafeAnnotatedText(line, accent, onLinkClick) }
                            if (annotated.isNotEmpty()) Text(annotated, style = HiTheme.typography.postBody, color = cs.onSurface, modifier = Modifier.fillMaxWidth())
                            remember(line) { ProfileUrlSanitizer.extractSafeSignatureImageUrls(line) }.forEach { imgUrl ->
                                AsyncImage(remember(context, imgUrl) { ImageRequest.Builder(context).data(imgUrl).build() }, null, imageLoader, Modifier.fillMaxWidth().heightIn(max = 180.dp).clip(HiShapeTokens.Small), contentScale = ContentScale.Fit)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileThreadsTab(uiState: UserProfileUiState, listState: LazyListState, contentPadding: PaddingValues, onRetry: (AccessPriority) -> Unit, onLoadMore: () -> Unit, onOpenThread: (ThreadNavArgs) -> Unit, onOpenLogin: () -> Unit) {
    HiContentState(
        state = uiState.threadsLoadState, modifier = Modifier.fillMaxSize().pullToRefreshTarget(uiState.threadsLoadState !is HiLoadState.Content),
        skeleton = { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) { repeat(4) { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { HiSkeletonBlock(260.dp, 18.dp); HiSkeletonBlock(140.dp, 14.dp) } } } },
        empty = { HiEmptyState(stringResource(R.string.profile_empty_threads)) },
        error = { err -> HiErrorState(stringResource(uiState.threadsError?.messageRes ?: R.string.common_error_load_failed), action = uiState.threadsError?.toStateAction(onRetry, onOpenLogin), details = err.details) },
    ) { items ->
        val latestOnLoadMore by rememberUpdatedState(onLoadMore)
        val canLoadMore = uiState.selectedTab == UserProfileTab.Threads && uiState.hasNextThreadsPage &&
            !uiState.isRefreshingThreads && !uiState.isLoadingNextThreadsPage && !uiState.nextThreadsPageFailed && !uiState.autoLoadMoreThreadsPaused
        val shouldLoadMore by remember(listState, canLoadMore, items.size) {
            derivedStateOf {
                val total = listState.layoutInfo.totalItemsCount
                val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                canLoadMore && total > 0 && last >= total - 3
            }
        }
        LaunchedEffect(shouldLoadMore) { if (shouldLoadMore) latestOnLoadMore() }

        val themeState = HiTheme.state
        val openLastPageLabel = stringResource(R.string.common_action_open_last_page)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val rowWidth = maxWidth
            val dividerStartIndent = mineRowPadding(rowWidth)
            LazyColumn(state = listState, contentPadding = PaddingValues(top = 4.dp, bottom = contentPadding.calculateBottomPadding() + 24.dp), modifier = Modifier.fillMaxSize()) {
                itemsIndexed(items, key = { idx, it -> "${idx}:${it.tid.orEmpty()}:${it.pid.orEmpty()}" }) { index, item ->
                    val tid = item.tid?.trim().orEmpty()
                    val navArgs = ThreadNavArgs(tid, item.title, fid = item.fid ?: 0, forumName = item.forumName, author = item.author ?: uiState.displayUsername.ifBlank { null }, targetPid = item.pid, titleColor = item.titleColor)
                    val rowBg = resolveThreadRowZebraBackground(MaterialTheme.colorScheme, index, pureBlack = themeState.pureBlack || themeState.eInkMode, zebraEnabled = themeState.threadListZebra)
                    Column(Modifier.fillMaxWidth().background(rowBg)) {
                        MineThreadRow(
                            tid = tid,
                            title = item.title,
                            forumName = item.forumName,
                            author = navArgs.author,
                            time = item.time,
                            enabled = tid.isNotEmpty(),
                            onLongClickLabel = openLastPageLabel,
                            onLongClick = { onOpenThread(navArgs.copy(openLastPage = true)) },
                            titleColor = item.titleColor,
                            isTitleBold = item.isTitleBold,
                            rowBackground = rowBg,
                            availableWidth = rowWidth,
                        ) {
                            onOpenThread(navArgs)
                        }
                        if (!themeState.threadListZebra) MineThreadDivider(dividerStartIndent)
                    }
                }
                item("threads_footer") {
                    when {
                        uiState.isLoadingNextThreadsPage -> HiListFooter(HiFooterState.Loading)
                        uiState.nextThreadsPageFailed -> HiListFooter(HiFooterState.Failed(latestOnLoadMore))
                        uiState.autoLoadMoreThreadsPaused && uiState.hasNextThreadsPage -> ListLoadMoreButton(latestOnLoadMore)
                        !uiState.hasNextThreadsPage -> HiListFooter(HiFooterState.End)
                    }
                }
            }
        }
    }
}
