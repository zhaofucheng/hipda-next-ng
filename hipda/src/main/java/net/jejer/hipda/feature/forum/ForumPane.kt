package net.jejer.hipda.feature.forum

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import coil3.memory.MemoryCache
import androidx.lifecycle.viewmodel.compose.viewModel
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import net.jejer.hipda.R
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.data.network.access.ChallengeState
import net.jejer.hipda.data.settings.ThreadListTime
import net.jejer.hipda.data.settings.ThreadLongPressAction
import net.jejer.hipda.data.settings.PostImageQuality
import net.jejer.hipda.feature.imageviewer.LocalImageViewerVisible
import net.jejer.hipda.feature.common.*
import net.jejer.hipda.data.threaddetail.ThreadPrefetchOutcome
import net.jejer.hipda.feature.threaddetail.media.ImageLoadMode
import net.jejer.hipda.feature.threaddetail.media.ImageLoadingPolicy
import net.jejer.hipda.feature.threaddetail.media.LocalPostImageQuality
import net.jejer.hipda.ui.challenge.ChallengeStatusView
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.hiListDividerColor
import net.jejer.hipda.ui.designsystem.hiListDividerThickness
import net.jejer.hipda.ui.designsystem.glass.hiGlassSource
import net.jejer.hipda.ui.designsystem.glass.rememberHiGlassState
import net.jejer.hipda.ui.designsystem.motion.HiMotion
import net.jejer.hipda.ui.designsystem.motion.rememberHiMotionCoroutineScope
import net.jejer.hipda.ui.designsystem.state.*
import net.jejer.hipda.ui.designsystem.topbar.rememberHiScrollToTopAction
import net.jejer.hipda.ui.shell.ForumMetadataRegistry
import net.jejer.hipda.ui.shell.ShellContentScope

private const val FORUM_PREFETCH_THRESHOLD: Int = 4
private const val THREAD_PREFETCH_IDLE_DELAY_MS: Long = 200L
private const val THREAD_PREFETCH_INTERVAL_MS: Long = 80L
private const val THREAD_PREFETCH_MAX_ITEMS: Int = 8
private const val THREAD_PREFETCH_CONCURRENCY: Int = 2

internal fun threadListFingerprint(item: net.jejer.hipda.data.threadlist.ThreadListItem): String =
    "${item.summary.title}|${item.summary.replyCountText.trim()}|${item.summary.timeUpdate?.trim().orEmpty()}"

internal data class PrefetchCandidateLayout(
    val tid: String,
    val centerY: Int,
    val isVisited: Boolean,
)

/** 从可视区域中心向两侧辐射选取最多 [maxItems] 个预加载目标（同距离下未读优先）。 */
internal fun selectCenterRadiatingPrefetchTids(
    visibleCandidates: List<PrefetchCandidateLayout>,
    viewportMidY: Int,
    maxItems: Int = THREAD_PREFETCH_MAX_ITEMS,
): List<String> = visibleCandidates
    .distinctBy { it.tid }
    .sortedWith(
        compareBy<PrefetchCandidateLayout> { abs(it.centerY - viewportMidY) }
            .thenBy { it.isVisited },
    )
    .take(maxItems)
    .map { it.tid }

private data class ForumPrefetchTick(
    val state: ForumUiState,
    val pos: Pair<Int, Int>,
    val lastVisible: Int?,
    val canScrollForward: Boolean,
)

private fun isScrolledPast(pos: Pair<Int, Int>, anchor: Pair<Int, Int>): Boolean =
    pos.first > anchor.first || (pos.first == anchor.first && pos.second > anchor.second)

/** 完整论坛/今日新帖列表面板（保持 `E0` 锁定顶层签名，透明顶栏与 `LazyColumn` 严格兄弟拓扑）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForumPane(
    source: ForumListSource,
    chromeSpec: ForumChromeSpec,
    selectedTid: String?,
    onSelectSource: (ForumListSource) -> Unit,
    onOpenThread: (ThreadNavArgs) -> Unit,
    onOpenLogin: () -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    shellContentScope: ShellContentScope? = null,
    onNewThreadClick: () -> Unit = {},
    onManageForumsClick: () -> Unit = {},
    onSearchClick: (() -> Unit)? = null,
    onOpenImageViewer: ((ImageViewerLaunchArgs) -> Unit)? = null,
    viewModel: ForumViewModel = viewModel(),
    topBarScrollState: ForumTopBarScrollState = rememberForumTopBarScrollState(collapsible = LocalAutoHideTopBarOnScroll.current),
    reselectCommands: Flow<ForumReselectCommand> = emptyFlow(),
) {
    val uiState = viewModel.uiState.collectAsStateWithLifecycle().value
    LaunchedEffect(source) {
        viewModel.bindSource(source)
        if (!chromeSpec.showForumTabs) topBarScrollState.expand()
    }
    var handledScrollResetToken by rememberSaveable { mutableLongStateOf(0L) }
    LaunchedEffect(uiState.scrollResetToken) {
        if (uiState.scrollResetToken == 0L) {
            handledScrollResetToken = 0L
        } else if (uiState.scrollResetToken != handledScrollResetToken) {
            handledScrollResetToken = uiState.scrollResetToken
            topBarScrollState.expand()
            listState.scrollToItem(0)
        }
    }
    val sourceMatched = uiState.source == source
    val resolvedForumMeta = when (source) {
        ForumListSource.TodayNew -> null
        is ForumListSource.Forum -> ForumMetadataRegistry.resolve(source.fid)
    }
    val headerTitle = resolvedForumMeta?.fullName ?: stringResource(R.string.shell_sidebar_today_new)
    val topBarTitle = resolvedForumMeta?.topBarTitle ?: headerTitle

    val snackbarController = LocalPaneSnackbarController.current
    val resources = LocalResources.current
    val context = LocalContext.current
    val threadPrefetchConfig = LocalThreadPrefetchConfig.current
    val autoHideTopBar = LocalAutoHideTopBarOnScroll.current
    val previewDigests by threadPrefetchConfig.previewDigestsFlow.collectAsStateWithLifecycle()
    val previewExpanded = threadPrefetchConfig.previewExpanded
    val revealedDigestTids = remember(source, previewExpanded) { HashSet<String>() }
    var digestTipJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val digestTipExpandedMsg = stringResource(R.string.forum_digest_tip_expanded)
    val digestTipNoPrefetchMsg = stringResource(R.string.forum_digest_tip_expanded_no_prefetch)
    val digestTipCollapsedMsg = stringResource(R.string.forum_digest_tip_collapsed)
    val imageQuality = LocalPostImageQuality.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val canPrefetch = threadPrefetchConfig.enabled && imageQuality != PostImageQuality.CLICK_TO_LOAD &&
        lifecycle.isAtLeast(Lifecycle.State.STARTED) && !LocalImageViewerVisible.current
    val thumbLoader = if (canPrefetch && !previewExpanded) currentHiImageLoader() else null
    var peekTargetArgs by remember { mutableStateOf<ThreadNavArgs?>(null) }
    var lastInteractedTid by remember(source) { mutableStateOf<String?>(null) }
    val latestUiStateForPrefetch by rememberUpdatedState(uiState)
    val latestSelectedTid by rememberUpdatedState(selectedTid)
    val latestInteractedTid by rememberUpdatedState(lastInteractedTid)
    val latestHeaderTitle by rememberUpdatedState(headerTitle)
    LaunchedEffect(source, listState, canPrefetch, imageQuality, thumbLoader, threadPrefetchConfig.onPrefetchThread) {
        if (!canPrefetch) {
            threadPrefetchConfig.onSyncPrefetchTargets(emptySet())
            return@LaunchedEffect
        }
        snapshotFlow {
            val s = latestUiStateForPrefetch
            val ready = s.source == source && !s.isLoading && !s.isRefreshing && s.error == null && s.items.isNotEmpty()
            val layout = listState.layoutInfo
            val midY = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
            val currentSelected = latestSelectedTid
            val candidateIds = if (ready) {
                selectCenterRadiatingPrefetchTids(
                    visibleCandidates = layout.visibleItemsInfo.mapNotNull { info ->
                        val item = s.items.getOrNull(info.index) ?: return@mapNotNull null
                        if (item.summary.isSticky || item.isAuthorBlocked || item.tid == currentSelected) return@mapNotNull null
                        PrefetchCandidateLayout(item.tid, info.offset + info.size / 2, item.isVisited)
                    },
                    viewportMidY = midY,
                    maxItems = THREAD_PREFETCH_MAX_ITEMS,
                )
            } else {
                emptyList()
            }
            Triple(listState.isScrollInProgress, ready, candidateIds)
        }.distinctUntilChanged().collectLatest { (scrolling, ready, candidateIds) ->
            val currentSelected = latestSelectedTid
            val currentInteracted = latestInteractedTid
            val targetSet = candidateIds.toSet()
            // 取消滑出目标集合且未认领的在途预加载；始终保留 currentSelected 与刚点击/长按的 currentInteracted 防止自杀式取消
            val protectedTargets = buildSet(targetSet.size + 2) {
                addAll(targetSet)
                currentSelected?.let(::add)
                currentInteracted?.let(::add)
            }
            threadPrefetchConfig.onSyncPrefetchTargets(protectedTargets)
            if (scrolling || !ready || candidateIds.isEmpty()) return@collectLatest
            delay(THREAD_PREFETCH_IDLE_DELAY_MS)
            val metered = ImageLoadingPolicy.isMeteredNetwork(context)
            if (ImageLoadingPolicy.resolveForNetwork(context, metered) == ImageLoadMode.ClickToLoad) return@collectLatest
            val s = latestUiStateForPrefetch
            if (s.source != source || s.isLoading || s.isRefreshing || s.error != null || s.items.isEmpty()) return@collectLatest
            val itemByTid = s.items.associateBy { it.tid }
            val candidates = candidateIds.mapNotNull { itemByTid[it] }
            if (candidates.isEmpty()) return@collectLatest
            val semaphore = Semaphore(THREAD_PREFETCH_CONCURRENCY)
            val aborted = AtomicBoolean(false)
            val warmed = mutableSetOf<String>()
            coroutineScope {
                for (index in candidates.indices) {
                    if (aborted.get()) break
                    if (index > 0) delay(THREAD_PREFETCH_INTERVAL_MS)
                    val item = candidates[index]
                    val forumName = if (source is ForumListSource.Forum) latestHeaderTitle else item.summary.typeName
                    val fingerprint = threadListFingerprint(item)
                    launch {
                        val outcome = semaphore.withPermit {
                            if (aborted.get()) return@launch
                            threadPrefetchConfig.onPrefetchThread(item.tid, forumName, fingerprint)
                        }
                        if (outcome == ThreadPrefetchOutcome.AbortBatch) aborted.set(true)
                        if (outcome != ThreadPrefetchOutcome.Prefetched || aborted.get() || thumbLoader == null) return@launch
                        val digest = threadPrefetchConfig.previewDigestsFlow.value[item.tid]
                        val image = warmThumbnail(index, digest, previewExpanded, metered) ?: return@launch
                        val url = image.thumbUrl
                        val cache = thumbLoader.memoryCache
                        if (warmed.add(url) && cache?.get(MemoryCache.Key(previewThumbMemoryKey(url))) == null &&
                            cache?.get(MemoryCache.Key(url)) == null &&
                            (imageQuality == PostImageQuality.THUMB_ONLY || !thumbLoader.hasCachedOriginal(image.viewerUrl))
                        ) {
                            // 首页请求或磁盘检查期间可能换网，也可能有其他帖子要求中止本批预取。
                            if (aborted.get() || ImageLoadingPolicy.isMeteredNetwork(context)) return@launch
                            // 不占用首页预加载的信号量。collectLatest 在滚动或切换版块时取消尚未完成的图片。
                            thumbLoader.execute(previewThumbRequest(context, url))
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(viewModel, snackbarController, resources) {
        viewModel.refreshErrors.collect { err ->
            val onAction = err.action?.let { act ->
                { when (act) { UiErrorAction.Retry -> viewModel.retry(AccessPriority.UserBlocking); UiErrorAction.Login -> onOpenLogin(); UiErrorAction.Reverify -> viewModel.retry(AccessPriority.UserExplicit) } }
            }
            snackbarController.show(resources.getString(err.messageRes), PaneSnackbarTarget.ContentArea, err.action?.let { resources.getString(it.labelRes) }, onAction)
        }
    }

    // U19：切版块保持顶栏上行收起/展开状态；仅标签行模式下收起态切版块时对齐首帧偏移，避免标签行下方露空条
    val canAlignList = chromeSpec.showForumTabs && sourceMatched && uiState.items.isNotEmpty() && !uiState.refreshOnForumSwitch
    val pendingCollapseAlign = remember(source, listState, topBarScrollState) { booleanArrayOf(true) }
    SideEffect {
        if (canAlignList && pendingCollapseAlign[0]) {
            pendingCollapseAlign[0] = false
            val collapsePx = Snapshot.withoutReadObservation { topBarScrollState.collapseOffsetPx }.roundToInt()
            if (collapsePx > 0) {
                val idx = Snapshot.withoutReadObservation { listState.firstVisibleItemIndex }
                val off = Snapshot.withoutReadObservation { listState.firstVisibleItemScrollOffset }
                if (idx == 0 && off < collapsePx) listState.requestScrollToItem(0, collapsePx)
            }
        }
    }

    val topBarGlassState = if (!chromeSpec.useGlassTopBar) null
        else shellContentScope?.shellGlassState ?: chromeSpec.externalGlassState ?: rememberHiGlassState()

    val topBarExpandedHeight = forumTopBarExpandedHeight(chromeSpec.showForumTabs)
    val layoutDir = LocalLayoutDirection.current
    val listContentPadding = remember(contentPadding, topBarExpandedHeight, layoutDir) {
        PaddingValues(contentPadding.calculateStartPadding(layoutDir), topBarExpandedHeight + contentPadding.calculateTopPadding(), contentPadding.calculateEndPadding(layoutDir), contentPadding.calculateBottomPadding())
    }
    var isListScrolled by remember(listState) {
        mutableStateOf(Snapshot.withoutReadObservation { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 })
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 }
            .distinctUntilChanged()
            .collect { scrolled ->
                isListScrolled = scrolled
                if (!scrolled) topBarScrollState.expand()
            }
    }
    LaunchedEffect(autoHideTopBar, topBarScrollState) {
        if (!autoHideTopBar) topBarScrollState.expand()
    }
    val coroutineScope = rememberCoroutineScope()
    val scrollToTop = rememberHiScrollToTopAction(listState) { topBarScrollState.expand() }
    val latestScrollToTop by rememberUpdatedState(scrollToTop)
    LaunchedEffect(reselectCommands, viewModel) {
        reselectCommands.collect { command ->
            latestScrollToTop()
            if (command == ForumReselectCommand.ScrollToTopAndRefresh) {
                val live = viewModel.uiState.value
                if (!live.isRefreshing && !live.isLoading) viewModel.refresh()
            }
        }
    }
    val latestSelectedTypeId by rememberUpdatedState(uiState.selectedTypeId)
    val onSelectTypeId = remember(viewModel, listState, topBarScrollState, coroutineScope) {
        { typeId: String? ->
            val normalized = typeId?.trim()?.takeIf { it.isNotEmpty() }
            if (normalized != latestSelectedTypeId) {
                viewModel.selectTypeId(normalized)
                topBarScrollState.expand()
                coroutineScope.launch { listState.scrollToItem(0) }
            }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize().nestedScroll(topBarScrollState.nestedScrollConnection)) {
        val rowAvailableWidth = (maxWidth - contentPadding.calculateStartPadding(layoutDir) - contentPadding.calculateEndPadding(layoutDir)).coerceAtLeast(0.dp)
        val compactRow = rowAvailableWidth < FORUM_COMPACT_ROW_WIDTH_THRESHOLD
        val widthPx = constraints.maxWidth.toFloat()
        val defaultTopBarHeightPx = with(LocalDensity.current) { topBarExpandedHeight.toPx() }
        val topBarHeightRef = remember { floatArrayOf(0f) }
        val motionScope = rememberHiMotionCoroutineScope()
        val latestReducedMotion by rememberUpdatedState(HiTheme.isReducedMotion)
        val latestOnSelectSource by rememberUpdatedState(onSelectSource)
        val latestWidthPx by rememberUpdatedState(widthPx)
        val latestFollowed by rememberUpdatedState(uiState.followedForums)
        val authGen = viewModel.authGeneration.collectAsStateWithLifecycle().value
        val swipeState = remember(source, viewModel, motionScope, authGen) {
            val enterSign = viewModel.consumeSwipeHandoff(source).takeIf { chromeSpec.showForumTabs }
            val initPx = if (enterSign != null && widthPx > 0f && !latestReducedMotion) enterSign * widthPx else 0f
            ForumSwipeState(initPx, motionScope, { latestReducedMotion }) { viewModel.authGeneration.value == authGen }
        }
        LaunchedEffect(swipeState) { swipeState.startPendingEnterIfNeeded() }
        LaunchedEffect(chromeSpec.showForumTabs, swipeState) { if (!chromeSpec.showForumTabs) { viewModel.clearSwipeHandoff(); swipeState.resetImmediate() } }
        DisposableEffect(swipeState) { onDispose { swipeState.resetImmediate() } }
        val onTopBarSelectSource = remember(viewModel, swipeState) {
            { target: ForumListSource -> viewModel.clearSwipeHandoff(); swipeState.resetImmediate(); latestOnSelectSource(target) }
        }
        val swipeContainerModifier = if (chromeSpec.showForumTabs) {
            Modifier.fillMaxSize().clipToBounds().forumHorizontalSwipe(
                swipeState = swipeState,
                getWidthPx = { latestWidthPx },
                getTopBarBottomPx = { ((topBarHeightRef[0].takeIf { it > 0f } ?: defaultTopBarHeightPx) - topBarScrollState.collapseOffsetPx).coerceAtLeast(0f) },
                getNeighbor = { step -> adjacentForumSource(source, latestFollowed, step) },
                onCommitSwitch = { neighbor, enterSign ->
                    if (enterSign != 0f) viewModel.armSwipeHandoff(neighbor, enterSign) else viewModel.clearSwipeHandoff()
                    viewModel.bindSource(neighbor)
                    latestOnSelectSource(neighbor)
                },
            ).graphicsLayer { translationX = swipeState.offsetPx }
        } else Modifier.fillMaxSize()

        val showChallenge = sourceMatched && uiState.items.isEmpty() && (uiState.challengeState !is ChallengeState.Idle || uiState.challengeFailure != null)

        Box(modifier = swipeContainerModifier) {
            when {
                !sourceMatched -> if (uiState.refreshOnForumSwitch) ForumListSkeleton(listContentPadding) else Box(Modifier.fillMaxSize())
                showChallenge -> Box(Modifier.fillMaxSize().padding(listContentPadding), Alignment.Center) {
                    ChallengeStatusView(uiState.challengeState, viewModel::retry, failure = uiState.challengeFailure, errorDetails = uiState.error?.details)
                }
                uiState.isLoading && uiState.items.isEmpty() -> ForumListSkeleton(listContentPadding)
                uiState.error != null && uiState.items.isEmpty() -> Box(Modifier.fillMaxSize().padding(listContentPadding), Alignment.Center) {
                    uiState.error.let { err -> HiErrorState(stringResource(err.messageRes), details = err.displayDetails, action = err.toStateAction(viewModel::retry, onOpenLogin)) }
                }
                !uiState.isLoading && uiState.items.isEmpty() -> Box(Modifier.fillMaxSize().padding(listContentPadding), Alignment.Center) {
                    HiEmptyState(
                        message = stringResource(R.string.common_empty_threads),
                        action = HiStateAction(stringResource(R.string.common_action_refresh)) { viewModel.refresh() },
                        icon = Icons.AutoMirrored.Outlined.List,
                    )
                }
                else -> {
                    val pullState = rememberPullToRefreshState()
                    val glassSourceModifier = if (shellContentScope?.shellGlassState != null) {
                        with(shellContentScope) { Modifier.shellGlassSource() }
                    } else {
                        (chromeSpec.externalGlassState ?: topBarGlassState)?.let(Modifier::hiGlassSource) ?: Modifier
                    }
                    val latestUiState by rememberUpdatedState(uiState)
                    LaunchedEffect(listState, uiState.source, topBarScrollState) {
                        var pausedAnchor: Pair<Int, Int>? = null
                        var lastTriggeredCount: Int? = null
                        snapshotFlow {
                            ForumPrefetchTick(
                                state = latestUiState,
                                pos = listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset,
                                lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index,
                                canScrollForward = listState.canScrollForward,
                            )
                        }.collect { (s, pos, lastVisible, canScrollForward) ->
                            if (!s.autoLoadMorePaused) {
                                pausedAnchor = null
                            } else {
                                val prev = pausedAnchor
                                if (prev == null || isScrolledPast(prev, pos)) pausedAnchor = pos
                            }
                            if (!s.hasMore || s.isLoading || s.isRefreshing || s.error != null) {
                                lastTriggeredCount = null
                                return@collect
                            }
                            if (s.isLoadingMore) return@collect
                            val atInitialTop = pos.first == 0 && pos.second <= topBarScrollState.maxCollapseOffsetPx.roundToInt()
                            if (s.autoLoadMorePaused) {
                                val anchor = pausedAnchor ?: return@collect
                                if (atInitialTop || !isScrolledPast(pos, anchor)) return@collect
                            } else if (canScrollForward && atInitialTop) {
                                return@collect
                            }
                            val nearBottom = lastVisible != null && lastVisible >= s.items.size - FORUM_PREFETCH_THRESHOLD + 1
                            if (!nearBottom) {
                                lastTriggeredCount = null
                                return@collect
                            }
                            if (lastTriggeredCount != s.items.size) {
                                lastTriggeredCount = s.items.size
                                pausedAnchor = pos
                                viewModel.loadMore()
                            }
                        }
                    }

                    PullToRefreshBox(
                        isRefreshing = uiState.isRefreshing,
                        onRefresh = { viewModel.refresh() },
                        state = pullState,
                        modifier = Modifier.fillMaxSize(),
                        indicator = { PullToRefreshDefaults.Indicator(pullState, uiState.isRefreshing, Modifier.align(Alignment.TopCenter).padding(top = topBarExpandedHeight)) },
                    ) {
                        val themeState = HiTheme.state
                        val showDividers = !themeState.threadListZebra
                        val dividerStartIndent = resolveThreadRowDividerStartIndent(themeState.threadListLayout, rowAvailableWidth, allowAvatarLayout = themeState.showAvatars, order = themeState.threadListOrder)
                        val usePeekPreview = threadPrefetchConfig.longPressAction == ThreadLongPressAction.PREVIEW &&
                            threadPrefetchConfig.onLoadPreview != null
                        val longPressLabelRes = if (usePeekPreview) R.string.forum_peek_preview_action else R.string.common_action_open_last_page
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).then(glassSourceModifier),
                            contentPadding = listContentPadding,
                        ) {
                            itemsIndexed(items = uiState.items, key = { _, item -> item.tid }) { index, item ->
                                Column(Modifier.animateItem(HiMotion.effectsDefault(), HiMotion.spatialDefault(), HiMotion.exit(HiMotion.effectsDefault()))) {
                                    val fid = (uiState.source as? ForumListSource.Forum)?.fid ?: 0
                                    val navArgs = ThreadNavArgs(
                                        tid = item.tid,
                                        title = item.summary.title,
                                        fid = fid,
                                        forumName = if (fid > 0) headerTitle else item.summary.typeName,
                                        author = item.summary.author,
                                        listFingerprint = threadListFingerprint(item),
                                        replyCountAtOpen = item.replyCount,
                                    )
                                    val isSelected = item.tid == selectedTid
                                    val isPrefetched = threadPrefetchConfig.enabled && item.tid in threadPrefetchConfig.prefetchedTids
                                    val digest = if (previewExpanded || uiState.threadListTime == ThreadListTime.CREATED) {
                                        previewDigests[item.tid]
                                    } else null
                                    val cachedDigest = digest?.takeIf { previewExpanded && it.hasPreview }
                                    val allowReveal = if (cachedDigest == null) {
                                        false
                                    } else if (item.tid in revealedDigestTids) {
                                        true
                                    } else if (index >= Snapshot.withoutReadObservation { listState.firstVisibleItemIndex }) {
                                        // 仅在当前视口及下方首次显现摘要，防止已滚出顶部的条目突然撑高引起跳动
                                        revealedDigestTids.add(item.tid)
                                        true
                                    } else {
                                        false
                                    }
                                    ThreadListRow(
                                        item = item,
                                        timeMode = uiState.threadListTime,
                                        firstPostTime = digest?.firstPostTime,
                                        rowIndex = index,
                                        selected = isSelected,
                                        compactLayout = compactRow,
                                        referenceDate = uiState.referenceDate,
                                        availableWidth = rowAvailableWidth,
                                        onClick = {
                                            lastInteractedTid = item.tid
                                            onOpenThread(navArgs)
                                        },
                                        onLongClickLabelRes = longPressLabelRes,
                                        isPrefetched = isPrefetched,
                                        previewDigest = if (allowReveal) cachedDigest else null,
                                        onLongClick = {
                                            lastInteractedTid = item.tid
                                            if (usePeekPreview) {
                                                peekTargetArgs = navArgs
                                            } else {
                                                onOpenThread(navArgs.copy(openLastPage = true))
                                            }
                                        },
                                    )
                                    if (showDividers) {
                                        val isNgClassic = themeState.isNgClassic
                                        val dividerThickness = hiListDividerThickness(themeState)
                                        val nextIsSelected = selectedTid != null && uiState.items.getOrNull(index + 1)?.tid == selectedTid
                                        if (!isSelected && !nextIsSelected) {
                                            HorizontalDivider(
                                                Modifier.padding(start = if (isNgClassic) 0.dp else dividerStartIndent),
                                                color = hiListDividerColor(MaterialTheme.colorScheme, themeState),
                                                thickness = dividerThickness,
                                            )
                                        } else {
                                            Spacer(Modifier.height(dividerThickness))
                                        }
                                    }
                                }
                            }
                            item(key = "forum_footer") {
                                when {
                                    uiState.isLoadingMore -> HiListFooter(HiFooterState.Loading)
                                    uiState.error != null -> HiListFooter(HiFooterState.Failed { viewModel.loadMore() })
                                    uiState.autoLoadMorePaused && uiState.hasMore -> Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), Alignment.Center) {
                                        TextButton(
                                            onClick = { viewModel.loadMore() },
                                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primary),
                                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                                        ) {
                                            Text(stringResource(R.string.common_action_load_more))
                                        }
                                    }
                                    !uiState.hasMore -> HiListFooter(HiFooterState.End)
                                }
                            }
                        }
                    }
                }
            }
        }

        val upToDateLabel = stringResource(R.string.forum_refresh_up_to_date)
        val refreshFeedback = if (sourceMatched) uiState.refreshFeedback else null
        NewThreadsPill(
            count = if (sourceMatched) uiState.newThreadsCount else 0,
            onClick = {
                viewModel.dismissNewThreadsPill()
                viewModel.dismissRefreshFeedback()
                scrollToTop()
            },
            onDismissCount = viewModel::dismissNewThreadsPill,
            statusMessage = if (refreshFeedback != null && refreshFeedback.newCount == 0) upToDateLabel else null,
            statusToken = refreshFeedback?.id ?: 0L,
            onDismissStatus = viewModel::dismissRefreshFeedback,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = topBarExpandedHeight + 8.dp)
                .graphicsLayer { translationY = -topBarScrollState.collapseOffsetPx },
        )

        var floatingRefreshScrollHidden by remember(source) { mutableStateOf(false) }
        LaunchedEffect(listState, source) {
            var prevIndex = listState.firstVisibleItemIndex
            var prevOffset = listState.firstVisibleItemScrollOffset
            snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
                .distinctUntilChanged()
                .collect { (index, offset) ->
                    when {
                        index == 0 && offset == 0 -> floatingRefreshScrollHidden = false
                        index > prevIndex || (index == prevIndex && offset > prevOffset + 12) ->
                            floatingRefreshScrollHidden = true
                        index < prevIndex || (index == prevIndex && offset < prevOffset - 12) ->
                            floatingRefreshScrollHidden = false
                    }
                    prevIndex = index
                    prevOffset = offset
                }
        }
        val onRefreshForum = remember(viewModel, scrollToTop) {
            {
                scrollToTop()
                viewModel.refresh()
            }
        }

        val instantPaging = HiTheme.state.eInkMode || HiTheme.isReducedMotion
        val latestInstantPaging by rememberUpdatedState(instantPaging)
        BindVolumeKeyPaging(
            enabled = LocalFloatingRefreshConfig.current.volumeKeyPagingEnabled &&
                sourceMatched &&
                uiState.items.isNotEmpty() &&
                peekTargetArgs == null,
            priority = VOLUME_PAGING_PRIORITY_LIST,
        ) { down ->
            coroutineScope.launch { listState.pageByViewport(down = down, instant = latestInstantPaging) }
            true
        }
        HiFloatingRefreshButton(
            isRefreshing = uiState.isRefreshing,
            onRefresh = onRefreshForum,
            topInset = topBarExpandedHeight + 12.dp,
            bottomInset = contentPadding.calculateBottomPadding() + 16.dp,
            visible = sourceMatched && uiState.items.isNotEmpty() && !floatingRefreshScrollHidden,
            suppressForOverlay = !sourceMatched || uiState.items.isEmpty() || peekTargetArgs != null,
            onPageUp = { coroutineScope.launch { listState.pageByViewport(down = false, instant = latestInstantPaging) } },
            onPageDown = { coroutineScope.launch { listState.pageByViewport(down = true, instant = latestInstantPaging) } },
            canPageUp = listState.canScrollBackward,
            canPageDown = listState.canScrollForward,
        )

        ForumTopBar(
            title = topBarTitle,
            source = source,
            followedForums = uiState.followedForums,
            sortByPostTime = uiState.sortByPostTime,
            showForumTabs = chromeSpec.showForumTabs,
            glassState = topBarGlassState,
            isScrolled = { sourceMatched && uiState.items.isNotEmpty() && isListScrolled },
            scrollState = topBarScrollState,
            onSelectSource = onTopBarSelectSource,
            onNewThreadClick = onNewThreadClick,
            onSelectSortByPostTime = viewModel::setSortByPostTime,
            onManageForumsClick = onManageForumsClick,
            onOpenSidebar = chromeSpec.onOpenSidebar,
            modifier = Modifier.align(Alignment.TopStart).onSizeChanged { topBarHeightRef[0] = it.height.toFloat() },
            selectedTypeId = if (sourceMatched) uiState.selectedTypeId else null,
            onSelectTypeId = onSelectTypeId,
            onScrollToTop = scrollToTop,
            sidebarUnreadCount = chromeSpec.sidebarUnreadCount,
            isRefreshing = uiState.isRefreshing,
            onRefresh = onRefreshForum,
            onSearchClick = onSearchClick,
            previewExpanded = previewExpanded,
            onTogglePreviewExpanded = threadPrefetchConfig.onTogglePreviewExpanded?.let { toggle ->
                {
                    val nextExpanded = !previewExpanded
                    toggle()
                    val tipMsg = when {
                        nextExpanded && threadPrefetchConfig.enabled -> digestTipExpandedMsg
                        nextExpanded -> digestTipNoPrefetchMsg
                        else -> digestTipCollapsedMsg
                    }
                    digestTipJob?.cancel()
                    digestTipJob = coroutineScope.launch {
                        snackbarController.show(tipMsg, PaneSnackbarTarget.ContentArea)
                    }
                }
            },
        )
        val activePeek = peekTargetArgs
        val previewLoader = threadPrefetchConfig.onLoadPreview
        if (activePeek != null && previewLoader != null) {
            val initialCached = remember(activePeek.tid, activePeek.listFingerprint) {
                threadPrefetchConfig.onPeekCachedPage1?.invoke(activePeek.tid, activePeek.listFingerprint)
            }
            ThreadPeekPreviewDialog(
                navArgs = activePeek,
                initialCached = initialCached,
                loadPreview = previewLoader,
                onDismiss = { peekTargetArgs = null },
                onOpenThread = onOpenThread,
                onOpenImageViewer = onOpenImageViewer,
            )
        }
    }
}

@Composable
private fun ForumListSkeleton(contentPadding: PaddingValues) {
    Column(
        modifier = Modifier.fillMaxSize().padding(contentPadding).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        repeat(6) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HiSkeletonBlock(Dp.Unspecified, 18.dp, modifier = Modifier.fillMaxWidth(0.92f))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    HiSkeletonBlock(18.dp, 18.dp, HiShapeTokens.Full)
                    HiSkeletonBlock(76.dp, 14.dp)
                    HiSkeletonBlock(48.dp, 14.dp)
                }
            }
        }
    }
}
