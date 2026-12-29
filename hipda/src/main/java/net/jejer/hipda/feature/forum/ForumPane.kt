package net.jejer.hipda.feature.forum

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowDown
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import coil3.memory.MemoryCache
import androidx.lifecycle.viewmodel.compose.viewModel
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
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
import net.jejer.hipda.feature.app.FeatureTip
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.data.network.access.ChallengeState
import net.jejer.hipda.data.settings.HapticAction
import net.jejer.hipda.data.settings.ThreadListTime
import net.jejer.hipda.data.settings.ThreadLongPressAction
import net.jejer.hipda.data.settings.PostImageQuality
import net.jejer.hipda.feature.imageviewer.LocalImageViewerVisible
import net.jejer.hipda.feature.common.*
import net.jejer.hipda.data.threaddetail.ThreadPrefetchOutcome
import net.jejer.hipda.data.threadlist.ThreadListItem
import net.jejer.hipda.feature.threaddetail.media.ImageLoadMode
import net.jejer.hipda.feature.threaddetail.media.ImageLoadingPolicy
import net.jejer.hipda.feature.threaddetail.media.LocalPostImageQuality
import net.jejer.hipda.ui.challenge.ChallengeStatusView
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.hiListDividerColor
import net.jejer.hipda.ui.designsystem.hiListDividerThickness
import net.jejer.hipda.ui.designsystem.feedback.hiListItemPressIndication
import net.jejer.hipda.ui.designsystem.feedback.rememberHiHaptics
import net.jejer.hipda.ui.designsystem.glass.hiGlassSource
import net.jejer.hipda.ui.designsystem.glass.rememberHiGlassState
import net.jejer.hipda.ui.designsystem.motion.HiMotion
import net.jejer.hipda.ui.designsystem.motion.rememberHiMotionCoroutineScope
import net.jejer.hipda.ui.designsystem.state.*
import net.jejer.hipda.ui.designsystem.topbar.rememberHiScrollToTopAction
import net.jejer.hipda.ui.shell.ForumMetadataRegistry
import net.jejer.hipda.ui.shell.ShellContentScope

private const val NEW_THREAD_PULSE_PERIOD_MS = 700L
private const val FORUM_PREFETCH_THRESHOLD: Int = 4
private const val THREAD_PREFETCH_IDLE_DELAY_MS: Long = 350L
private const val THREAD_PREFETCH_INTERVAL_MS: Long = 150L
private const val THREAD_PREFETCH_MAX_ITEMS: Int = 8
private const val THREAD_PREFETCH_CONCURRENCY: Int = 2

internal fun threadListFingerprint(item: ThreadListItem): String =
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

/** 列表、预取与翻页共用同一份可见顺序。顶部的提示条与折叠入口各自独立占位。 */
private class ForumRows(items: List<ThreadListItem>, collapsed: Boolean, hasTipBanner: Boolean = false) {
    val tipCount = if (hasTipBanner) 1 else 0
    val stickyCount = items.count { it.summary.isSticky }
    val firstThreadIndex = tipCount + if (stickyCount > 0) 1 else 0
    val threads = if (collapsed && stickyCount > 0) items.filterNot { it.summary.isSticky } else items
    val footerIndex = firstThreadIndex + threads.size
    val onlyHeader get() = stickyCount > 0 && threads.isEmpty()

    // 摘要到达时只取一次滚动位置，避免已移出顶部的行突然增高，也不让每行订阅滚动。
    fun canRevealDigest(index: Int, state: LazyListState): Boolean =
        index + firstThreadIndex >= Snapshot.withoutReadObservation { state.firstVisibleItemIndex }

    // 切换折叠状态时，新数据可能先于下一次布局到达。校验 key，避免按上一帧的行号预取。
    fun threadAt(info: LazyListItemInfo): ThreadListItem? =
        threads.getOrNull(info.index - firstThreadIndex)?.takeIf { it.tid == info.key }
}

/** 一批只用一个帧时钟。滚动复用行、收起胶囊和阅读部分帖子均不重置进度。 */
@Composable
internal fun rememberNewThreadPulse(viewModel: ForumViewModel, batch: ForumRefreshBatch?): FloatState? {
    if (batch == null || batch.newTids.isEmpty()) return null
    // 主题已将墨水屏、应用关闭动画及系统减动效统一为零倍率。
    val scale = HiTheme.motionDurationScale.scaleFactor
    val pulse = remember(viewModel, batch.id, scale) { mutableFloatStateOf(0f) }
    LaunchedEffect(pulse) {
        if (!viewModel.claimNewThreadPulse(batch.id) || scale <= 0f) return@LaunchedEffect
        val start = withFrameMillis { it }
        do {
            val cycles = withFrameMillis { it - start } / (NEW_THREAD_PULSE_PERIOD_MS * scale)
            pulse.floatValue = if (cycles >= 2f) 0f else (0.5 - 0.5 * cos(2 * PI * cycles)).toFloat()
        } while (cycles < 2f)
    }
    return pulse
}

private data class ForumPrefetchTick(
    val state: ForumUiState,
    val pos: Pair<Int, Int>,
    val nearBottom: Boolean,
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
    onPreviewThread: ((ThreadNavArgs, ThreadListItem) -> Unit)? = null,
    viewModel: ForumViewModel = viewModel(),
    topBarScrollState: ForumTopBarScrollState = rememberForumTopBarScrollState(collapsible = LocalAutoHideTopBarOnScroll.current),
    reselectCommands: Flow<ForumReselectCommand> = emptyFlow(),
    allowListPrefetch: Boolean = true,
) {
    // 横滑手势和滚动监听的生命周期可能跨越模式切换。
    val barState by rememberUpdatedState(topBarScrollState.forCurrentMode())
    val uiState = viewModel.uiState.collectAsStateWithLifecycle().value
    LaunchedEffect(source, listState) {
        viewModel.bindSource(source)
        // 返回预览也会重新挂载列表，只有恢复到顶部时才需要展开侧栏模式的标题行。
        if (!chromeSpec.showForumTabs && listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) {
            barState.expand()
        }
    }
    var handledScrollResetToken by rememberSaveable { mutableLongStateOf(0L) }
    val authGen = viewModel.authGeneration.collectAsStateWithLifecycle().value
    val sourceMatched = uiState.source == source && uiState.sessionGeneration == authGen
    LaunchedEffect(sourceMatched, uiState.scrollResetToken, uiState.refreshOnForumSwitch) {
        if (!sourceMatched) return@LaunchedEffect
        if (!uiState.refreshOnForumSwitch || uiState.scrollResetToken == 0L) {
            handledScrollResetToken = uiState.scrollResetToken
        } else if (uiState.scrollResetToken != handledScrollResetToken) {
            handledScrollResetToken = uiState.scrollResetToken
            barState.expand()
            listState.requestScrollToItem(0)
        }
    }
    val resolvedForumMeta = source.fid?.let { ForumMetadataRegistry.resolve(it) }
    val headerTitle = resolvedForumMeta?.fullName ?: stringResource(R.string.shell_sidebar_today_new)
    val topBarTitle = if (source == ForumListSource.HotDay) stringResource(R.string.forum_hot_day_title)
    else resolvedForumMeta?.topBarTitle ?: headerTitle

    val snackbarController = LocalPaneSnackbarController.current
    val resources = LocalResources.current
    val context = LocalContext.current
    LifecycleStartEffect(viewModel, context) {
        // 只在列表可见时监听日期变化，恢复前台时一并校准，不为每行运行计时器。
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = viewModel.syncReferenceDate()
        }
        val filter = IntentFilter(Intent.ACTION_DATE_CHANGED).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        viewModel.syncReferenceDate()
        onStopOrDispose { context.unregisterReceiver(receiver) }
    }
    val threadPrefetchConfig = LocalThreadPrefetchConfig.current
    val previewDigests by threadPrefetchConfig.previewDigestsFlow.collectAsStateWithLifecycle()
    val prefetchedTids by threadPrefetchConfig.prefetchedTidsFlow.collectAsStateWithLifecycle()
    val previewExpanded = threadPrefetchConfig.previewExpanded
    val revealedDigestTids = remember(source, previewExpanded, authGen) { HashSet<String>() }
    var digestTipJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val digestTipExpandedMsg = stringResource(R.string.forum_digest_tip_expanded)
    val digestTipNoPrefetchMsg = stringResource(R.string.forum_digest_tip_expanded_no_prefetch)
    val digestTipCollapsedMsg = stringResource(R.string.forum_digest_tip_collapsed)
    val imageQuality = LocalPostImageQuality.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val latestAllowListPrefetch by rememberUpdatedState(allowListPrefetch)
    val canPrefetch = allowListPrefetch && sourceMatched && threadPrefetchConfig.enabled && imageQuality != PostImageQuality.CLICK_TO_LOAD &&
        lifecycle.isAtLeast(Lifecycle.State.STARTED) && !LocalImageViewerVisible.current
    val thumbLoader = if (canPrefetch && !previewExpanded) currentHiImageLoader() else null
    var lastInteractedTid by remember(source, authGen) { mutableStateOf<String?>(null) }
    val tipController = LocalFeatureTipController.current
    val showForumTip = tipController?.shouldShow(FeatureTip.FORUM_LIST) == true && uiState.items.isNotEmpty()
    val rows = remember(uiState.items, uiState.stickyCollapsed, showForumTip) { ForumRows(uiState.items, uiState.stickyCollapsed, showForumTip) }
    val latestRows by rememberUpdatedState(rows)
    val latestUiState by rememberUpdatedState(uiState)
    // 单栏返回预览不显示分栏选中底色，仍保留当前帖的预加载保护。
    val highlightedTid = selectedTid.takeUnless { shellContentScope?.paneLayout?.hasDetailPane == false }
    val latestSelectedTid by rememberUpdatedState(selectedTid)
    val latestInteractedTid by rememberUpdatedState(lastInteractedTid)
    val latestHeaderTitle by rememberUpdatedState(headerTitle)
    LaunchedEffect(source, listState, authGen, canPrefetch, imageQuality, thumbLoader, threadPrefetchConfig.onPrefetchThread) {
        fun syncTargets(candidates: List<String>) {
            // 详情接手前也要保护刚点按的请求。仓库只取消未被前台认领的任务。
            threadPrefetchConfig.onSyncPrefetchTargets(buildSet {
                addAll(candidates)
                latestSelectedTid?.let(::add)
                latestInteractedTid?.let(::add)
            })
        }
        if (!canPrefetch) {
            syncTargets(emptyList())
            return@LaunchedEffect
        }
        snapshotFlow {
            val s = latestUiState
            val ready = s.source == source && !s.isLoading && !s.isRefreshing && s.error == null && s.items.isNotEmpty()
            val layout = listState.layoutInfo
            val scrolling = listState.isScrollInProgress
            val currentSelected = latestSelectedTid
            val candidateIds = when {
                !ready -> emptyList()
                // 滑动期间仅保留仍可见的在途请求，停稳后再按中心距离排序。
                scrolling -> layout.visibleItemsInfo.mapNotNull { latestRows.threadAt(it)?.tid }
                else -> selectCenterRadiatingPrefetchTids(
                    visibleCandidates = layout.visibleItemsInfo.mapNotNull { info ->
                        val item = latestRows.threadAt(info) ?: return@mapNotNull null
                        if (item.summary.isSticky || item.isAuthorBlocked || item.tid == currentSelected) return@mapNotNull null
                        PrefetchCandidateLayout(item.tid, info.offset + info.size / 2, item.isVisited)
                    },
                    viewportMidY = (layout.viewportStartOffset + layout.viewportEndOffset) / 2,
                )
            }
            scrolling to candidateIds
        }.collectLatest { (scrolling, candidateIds) ->
            syncTargets(candidateIds)
            if (scrolling || candidateIds.isEmpty()) return@collectLatest
            delay(THREAD_PREFETCH_IDLE_DELAY_MS)
            val metered = ImageLoadingPolicy.isMeteredNetwork(context)
            if (ImageLoadingPolicy.resolveForNetwork(context, metered) == ImageLoadMode.ClickToLoad) return@collectLatest
            val s = latestUiState
            if (!viewModel.isCurrentSession(s) || s.source != source || s.isLoading || s.isRefreshing || s.error != null || s.items.isEmpty()) return@collectLatest
            val itemByTid = listState.layoutInfo.visibleItemsInfo.mapNotNull(latestRows::threadAt).associateBy { it.tid }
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
                    val forumName = if (source.fid != null) latestHeaderTitle else item.summary.typeName
                    val fingerprint = threadListFingerprint(item)
                    launch {
                        val outcome = semaphore.withPermit {
                            if (aborted.get() || !latestAllowListPrefetch || !viewModel.isCurrentSession(s)) return@launch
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
                            if (aborted.get() || !latestAllowListPrefetch || !viewModel.isCurrentSession(s) || ImageLoadingPolicy.isMeteredNetwork(context)) return@launch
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
    val pendingCollapseAlign = remember(source, listState, barState) { booleanArrayOf(true) }
    SideEffect {
        if (canAlignList && pendingCollapseAlign[0]) {
            pendingCollapseAlign[0] = false
            val collapsePx = Snapshot.withoutReadObservation { barState.collapseOffsetPx }.roundToInt()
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
                // 切版块时新列表在首帧对齐前也会报 (0, 0)，只在同一列表滚回顶部时展开。
                if (isListScrolled && !scrolled) barState.expand()
                isListScrolled = scrolled
            }
    }
    val coroutineScope = rememberCoroutineScope()
    val scrollToTop = rememberHiScrollToTopAction(listState) { barState.expand() }
    val latestScrollToTop by rememberUpdatedState(scrollToTop)
    LaunchedEffect(reselectCommands, viewModel) {
        reselectCommands.collect { command ->
            latestScrollToTop()
            if (command == ForumReselectCommand.ScrollToTopAndRefresh) {
                viewModel.refreshIfIdle()
            }
        }
    }
    val latestSelectedTypeId by rememberUpdatedState(uiState.selectedTypeId)
    val onSelectTypeId = remember(viewModel, listState, coroutineScope) {
        { typeId: String? ->
            val normalized = typeId?.trim()?.takeIf { it.isNotEmpty() }
            if (normalized != latestSelectedTypeId) {
                viewModel.selectTypeId(normalized)
                barState.expand()
                coroutineScope.launch { listState.scrollToItem(0) }
            }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize().nestedScroll(barState.nestedScrollConnection)) {
        val rowAvailableWidth = (maxWidth - contentPadding.calculateStartPadding(layoutDir) - contentPadding.calculateEndPadding(layoutDir)).coerceAtLeast(0.dp)
        val compactRow = rowAvailableWidth < FORUM_COMPACT_ROW_WIDTH_THRESHOLD
        val widthPx = constraints.maxWidth.toFloat()
        val defaultTopBarHeightPx = with(LocalDensity.current) { topBarExpandedHeight.toPx() }
        val topBarHeightRef = remember { floatArrayOf(0f) }
        val motionScope = rememberHiMotionCoroutineScope()
        val latestReducedMotion by rememberUpdatedState(HiTheme.isReducedMotion)
        val forumHaptics by rememberUpdatedState(rememberHiHaptics(HapticAction.SWITCH_FORUM))
        val latestOnSelectSource by rememberUpdatedState(onSelectSource)
        val latestWidthPx by rememberUpdatedState(widthPx)
        val latestFollowed by rememberUpdatedState(uiState.followedForums)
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
        val eInkMode = HiTheme.state.eInkMode
        val swipeContainerModifier = if (chromeSpec.showForumTabs) {
            Modifier.fillMaxSize().clipToBounds().forumHorizontalSwipe(
                swipeState = swipeState,
                getWidthPx = { latestWidthPx },
                getTopBarBottomPx = { ((topBarHeightRef[0].takeIf { it > 0f } ?: defaultTopBarHeightPx) - barState.collapseOffsetPx).coerceAtLeast(0f) },
                getNeighbor = { step -> adjacentForumSource(source, latestFollowed, step) },
                onCommitSwitch = { neighbor, enterSign ->
                    if (enterSign != 0f) viewModel.armSwipeHandoff(neighbor, enterSign) else viewModel.clearSwipeHandoff()
                    forumHaptics.tap()
                    latestOnSelectSource(neighbor)
                },
            // 墨水屏仍按位移和速度识别横滑，松手后只更新目标版块一次。
            ).then(if (eInkMode) Modifier else Modifier.graphicsLayer { translationX = swipeState.offsetPx })
        } else Modifier.fillMaxSize()

        val showChallenge = sourceMatched && uiState.items.isEmpty() && (uiState.challengeState !is ChallengeState.Idle || uiState.challengeFailure != null)

        Box(modifier = swipeContainerModifier) {
            when {
                !sourceMatched -> Box(Modifier.fillMaxSize())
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
                        action = HiStateAction(stringResource(R.string.common_action_refresh)) { viewModel.refreshIfIdle() },
                        icon = Icons.AutoMirrored.Outlined.List,
                    )
                }
                else -> key(source, authGen) {
                    val pullState = rememberPullToRefreshState()
                    // 自动刷新用顶栏已有的进度提示，避免下拉指示器遮住刚切入的首行。
                    val pullRefreshing = uiState.isRefreshing && !uiState.isSwitchRefresh
                    val glassSourceModifier = if (shellContentScope?.shellGlassState != null) {
                        with(shellContentScope) { Modifier.shellGlassSource() }
                    } else {
                        (chromeSpec.externalGlassState ?: topBarGlassState)?.let(Modifier::hiGlassSource) ?: Modifier
                    }
                    LaunchedEffect(listState) {
                        var pausedAnchor: Pair<Int, Int>? = null
                        var lastTriggeredCount: Int? = null
                        snapshotFlow {
                            // 过渡中不观察布局，恢复后沿用上一次触底记录，避免相同页再次触发。
                            if (!latestAllowListPrefetch) return@snapshotFlow null
                            ForumPrefetchTick(
                                state = latestUiState,
                                pos = listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset,
                                nearBottom = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.let {
                                    it.index >= latestRows.footerIndex - FORUM_PREFETCH_THRESHOLD + 1
                                } == true,
                                canScrollForward = listState.canScrollForward,
                            )
                        }.collect { tick ->
                            val (s, pos, nearBottom, canScrollForward) = tick ?: return@collect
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
                            if (s.isLoadingMore || latestRows.onlyHeader) return@collect
                            val atInitialTop = pos.first == 0 && pos.second <= barState.maxCollapseOffsetPx.roundToInt()
                            if (s.autoLoadMorePaused) {
                                val anchor = pausedAnchor ?: return@collect
                                if (atInitialTop || !isScrolledPast(pos, anchor)) return@collect
                            } else if (canScrollForward && atInitialTop) {
                                return@collect
                            }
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
                        isRefreshing = pullRefreshing,
                        onRefresh = { viewModel.refreshIfIdle() },
                        state = pullState,
                        modifier = Modifier.fillMaxSize(),
                        indicator = {
                            if (eInkMode) {
                                if (pullRefreshing) {
                                    Surface(
                                        shape = HiShapeTokens.Full,
                                        color = HiEInkTokens.PaperWhite,
                                        border = BorderStroke(1.dp, HiEInkTokens.WireframeBorder),
                                        modifier = Modifier.align(Alignment.TopCenter).padding(top = topBarExpandedHeight + 8.dp),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.state_loading),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = HiEInkTokens.InkBlack,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                            } else {
                                PullToRefreshDefaults.Indicator(pullState, pullRefreshing, Modifier.align(Alignment.TopCenter).padding(top = topBarExpandedHeight))
                            }
                        },
                    ) {
                        val themeState = HiTheme.state
                        val showDividers = !themeState.threadListZebra
                        val todayLabel = if (uiState.showTodayInThreadList) stringResource(R.string.forum_today) else null
                        val dividerStartIndent = resolveThreadRowDividerStartIndent(themeState.threadListLayout, rowAvailableWidth, allowAvatarLayout = themeState.showAvatars, order = themeState.threadListOrder)
                        val preview = onPreviewThread.takeIf { threadPrefetchConfig.longPressAction == ThreadLongPressAction.PREVIEW }
                        val longPressLabelRes = if (preview != null) R.string.forum_peek_preview_action else R.string.common_action_open_last_page
                        val newThreadPulse = rememberNewThreadPulse(viewModel, uiState.refreshBatch)
                        val newTids = uiState.refreshBatch?.newTids.orEmpty()
                        val floatingConfig = LocalFloatingRefreshConfig.current
                        val swipePagingActive = floatingConfig.isSwipePagingActive(themeState.eInkMode)
                        val instantPaging = latestReducedMotion
                        val swipePagingModifier = Modifier.hiSwipePaging(
                            enabled = swipePagingActive,
                            canScrollBackward = { listState.canScrollBackward },
                            onPageUp = { coroutineScope.launch { listState.pageByViewport(down = false, instant = instantPaging) } },
                            onPageDown = {
                                if (!listState.canScrollForward && uiState.hasMore && !uiState.isLoadingMore) {
                                    viewModel.loadMore()
                                } else {
                                    coroutineScope.launch { listState.pageByViewport(down = true, instant = instantPaging) }
                                }
                            },
                            onPullRefresh = { viewModel.refreshIfIdle() },
                        )
                        LazyColumn(
                            state = listState,
                            userScrollEnabled = !swipePagingActive,
                            modifier = Modifier.fillMaxSize().then(swipePagingModifier).background(MaterialTheme.colorScheme.background).then(glassSourceModifier),
                            contentPadding = listContentPadding,
                        ) {
                            if (showForumTip) {
                                item(key = "forum_feature_tip", contentType = "feature_tip") {
                                    val isSidebarPerm = shellContentScope?.paneLayout?.isSidebar == true
                                    val hasSticky = rows.stickyCount > 0 && source is ForumListSource.Forum
                                    val longPressText = stringResource(
                                        if (threadPrefetchConfig.longPressAction == ThreadLongPressAction.PREVIEW) {
                                            R.string.forum_tip_long_press_preview
                                        } else {
                                            R.string.forum_tip_long_press_last_page
                                        },
                                    )
                                    val navText = stringResource(
                                        when {
                                            isSidebarPerm -> R.string.forum_tip_nav_wide
                                            chromeSpec.showForumTabs -> R.string.forum_tip_nav_tabs
                                            else -> R.string.forum_tip_nav_sidebar
                                        },
                                    )
                                    val stickySuffix = if (hasSticky) stringResource(R.string.forum_tip_sticky_suffix) else ""
                                    FeatureTipBanner(
                                        text = stringResource(R.string.forum_tip_fmt, longPressText, navText, stickySuffix),
                                        onDismiss = { tipController.markSeen(FeatureTip.FORUM_LIST) },
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                            if (rows.stickyCount > 0 && source is ForumListSource.Forum) {
                                item(key = "forum_sticky_header", contentType = "sticky_header") {
                                    StickyThreadHeader(rows.stickyCount, uiState.stickyCollapsed) {
                                        viewModel.toggleStickyThreads(source)
                                    }
                                }
                            }
                            itemsIndexed(
                                items = rows.threads,
                                key = { _, item -> item.tid },
                                contentType = { _, _ -> "thread_row" },
                            ) { index, item ->
                                val rowModifier = if (latestReducedMotion) Modifier else Modifier.animateItem(
                                    fadeInSpec = null,
                                    placementSpec = HiMotion.spatialDefault(),
                                    fadeOutSpec = null,
                                )
                                Column(rowModifier) {
                                    val fid = uiState.source.fid ?: 0
                                    val navArgs = ThreadNavArgs(
                                        tid = item.tid,
                                        title = item.summary.title,
                                        titleColor = item.summary.titleColor,
                                        fid = fid,
                                        forumName = if (fid > 0) headerTitle else item.summary.typeName,
                                        author = item.summary.author,
                                        listFingerprint = threadListFingerprint(item),
                                        replyCountAtOpen = item.replyCount,
                                        previousReplies = item.lastReadReplies.takeIf { item.newReplies > 0 },
                                    )
                                    val isSelected = item.tid == highlightedTid
                                    val isPrefetched = threadPrefetchConfig.enabled && (item.tid in prefetchedTids || item.tid in threadPrefetchConfig.prefetchedTids)
                                    val digest = if (previewExpanded || uiState.threadListTime == ThreadListTime.CREATED) {
                                        previewDigests[item.tid]
                                    } else null
                                    val visibleDigest = when {
                                        !previewExpanded || digest?.hasPreview != true -> null
                                        item.tid in revealedDigestTids -> digest
                                        rows.canRevealDigest(index, listState) -> {
                                            SideEffect { revealedDigestTids.add(item.tid) }
                                            digest
                                        }
                                        else -> null
                                    }
                                    ThreadListRow(
                                        item = item,
                                        newThreadPulse = if (item.tid in newTids) newThreadPulse else null,
                                        timeMode = uiState.threadListTime,
                                        firstPostTime = digest?.firstPostTime,
                                        rowIndex = index,
                                        selected = isSelected,
                                        compactLayout = compactRow,
                                        referenceDate = uiState.referenceDate,
                                        todayLabel = todayLabel,
                                        availableWidth = rowAvailableWidth,
                                        onClick = {
                                            if (!viewModel.isCurrentSession(uiState)) return@ThreadListRow
                                            lastInteractedTid = item.tid
                                            viewModel.onThreadOpened(item.tid)
                                            onOpenThread(navArgs)
                                        },
                                        onNewReplies = {
                                            if (viewModel.isCurrentSession(uiState)) {
                                                lastInteractedTid = item.tid
                                                onOpenThread(navArgs.copy(openNewReplies = true))
                                            }
                                        },
                                        onLongClickLabelRes = longPressLabelRes,
                                        isPrefetched = isPrefetched,
                                        previewDigest = visibleDigest,
                                        onLongClick = {
                                            if (!viewModel.isCurrentSession(uiState)) return@ThreadListRow
                                            tipController?.markSeen(FeatureTip.FORUM_LIST)
                                            lastInteractedTid = item.tid
                                            if (preview != null) {
                                                preview(navArgs, item)
                                            } else {
                                                viewModel.onThreadOpened(item.tid)
                                                onOpenThread(navArgs.copy(openLastPage = true))
                                            }
                                        },
                                    )
                                    if (showDividers) {
                                        val isNgClassic = themeState.isNgClassic
                                        val dividerThickness = hiListDividerThickness(themeState)
                                        val nextIsSelected = highlightedTid != null && rows.threads.getOrNull(index + 1)?.tid == highlightedTid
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
                                    (uiState.autoLoadMorePaused || rows.onlyHeader) && uiState.hasMore -> Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), Alignment.Center) {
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
        val batch = uiState.refreshBatch?.takeIf { sourceMatched && it.showFeedback }
        val dismissFeedback = { viewModel.dismissNewThreadsPill(batch?.id) }
        val firstNewListIndex = remember(rows, batch?.newTids) {
            val newIds = batch?.newTids
            if (newIds.isNullOrEmpty()) -1
            else {
                val threadIdx = rows.threads.indexOfFirst { it.tid in newIds }
                if (threadIdx < 0) -1 else threadIdx + rows.firstThreadIndex
            }
        }
        val arrowDirection by remember(listState, firstNewListIndex) {
            derivedStateOf {
                if (firstNewListIndex < 0) -1
                else {
                    val visible = listState.layoutInfo.visibleItemsInfo
                    val firstVisible = visible.firstOrNull()?.index ?: 0
                    val lastVisible = visible.lastOrNull()?.index ?: 0
                    when {
                        firstNewListIndex < firstVisible -> -1
                        firstNewListIndex > lastVisible -> 1
                        else -> 0
                    }
                }
            }
        }
        NewThreadsPill(
            count = if (sourceMatched) uiState.newThreadsCount else 0,
            onClick = {
                dismissFeedback()
                if (firstNewListIndex >= 0) {
                    barState.expand()
                    coroutineScope.launch {
                        if (latestReducedMotion) listState.scrollToItem(firstNewListIndex)
                        else listState.animateScrollToItem(firstNewListIndex)
                    }
                } else {
                    scrollToTop()
                }
            },
            onDismissCount = dismissFeedback,
            statusMessage = if (batch != null && batch.newTids.isEmpty()) upToDateLabel else null,
            statusToken = batch?.id ?: 0L,
            onDismissStatus = dismissFeedback,
            arrowDirection = arrowDirection,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = topBarExpandedHeight + 8.dp)
                .graphicsLayer { translationY = -barState.collapseOffsetPx },
        )

        val onRefreshForum = remember(viewModel, scrollToTop) {
            {
                scrollToTop()
                viewModel.refreshIfIdle()
            }
        }

        ForumFloatingActions(
            source = source,
            listState = listState,
            available = sourceMatched && uiState.items.isNotEmpty(),
            isRefreshing = sourceMatched && uiState.isRefreshing,
            onRefresh = onRefreshForum,
            topInset = topBarExpandedHeight + 12.dp,
            bottomInset = contentPadding.calculateBottomPadding() + 16.dp,
        )

        ForumTopBar(
            title = topBarTitle,
            source = source,
            followedForums = uiState.followedForums,
            sortByPostTime = uiState.sortByPostTime,
            showForumTabs = chromeSpec.showForumTabs,
            glassState = topBarGlassState,
            isScrolled = { sourceMatched && uiState.items.isNotEmpty() && isListScrolled },
            scrollState = barState,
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
            isRefreshing = sourceMatched && uiState.isRefreshing,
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
    }
}

/** 只在悬浮控件内观察滚动方向，避免一次转向让整个列表和顶栏重新组合。 */
@Composable
private fun ForumFloatingActions(
    source: ForumListSource,
    listState: LazyListState,
    available: Boolean,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    topInset: Dp,
    bottomInset: Dp,
) {
    val config = LocalFloatingRefreshConfig.current
    val scope = rememberCoroutineScope()
    val instant = HiTheme.isReducedMotion
    fun page(down: Boolean) {
        scope.launch { listState.pageByViewport(down = down, instant = instant) }
    }
    BindVolumeKeyPaging(enabled = config.volumeKeyPagingEnabled && available) { down ->
        page(down)
        true
    }
    if (!config.enabled && !config.pagingEnabled) return

    val eInkMode = HiTheme.state.eInkMode
    val autoHide = !eInkMode && !config.pagingEnabled
    val threshold = with(LocalDensity.current) { 6.dp.roundToPx() }
    var hidden by remember(source, listState, autoHide) { mutableStateOf(false) }
    LaunchedEffect(listState, source, autoHide, threshold) {
        if (!autoHide) return@LaunchedEffect
        var anchorIndex = listState.firstVisibleItemIndex
        var anchorOffset = listState.firstVisibleItemScrollOffset
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) ->
                // 按累计距离判断方向，避免慢滑或高刷新率下单帧位移始终小于阈值。
                if (index == 0 && offset == 0) hidden = false
                else if (index == anchorIndex && abs(offset - anchorOffset) < threshold) return@collect
                else hidden = index > anchorIndex || (index == anchorIndex && offset > anchorOffset)
                anchorIndex = index
                anchorOffset = offset
            }
    }
    HiFloatingRefreshButton(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        topInset = topInset,
        bottomInset = bottomInset,
        visible = !hidden,
        suppressForOverlay = !available,
        onPageUp = { page(false) },
        onPageDown = { page(true) },
        canPageUp = config.pagingEnabled && listState.canScrollBackward,
        canPageDown = config.pagingEnabled && listState.canScrollForward,
        buttons = LocalReadingTypographyController.current?.floatingStyle,
    )
}

@Composable
private fun StickyThreadHeader(count: Int, collapsed: Boolean, onToggle: () -> Unit) {
    val haptics = rememberHiHaptics()
    val state = stringResource(if (collapsed) R.string.forum_sticky_collapsed else R.string.forum_sticky_expanded)
    val action = stringResource(if (collapsed) R.string.forum_expand_sticky else R.string.forum_collapse_sticky)
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth()
            .clickable(interactionSource = null, indication = hiListItemPressIndication(), role = Role.Button, onClickLabel = action) {
                haptics.tap()
                onToggle()
            }
            .semantics { stateDescription = state }
            .heightIn(min = if (collapsed) 26.dp else 36.dp)
            .padding(horizontal = 16.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            if (collapsed) Icons.AutoMirrored.Rounded.KeyboardArrowRight else Icons.Rounded.KeyboardArrowDown,
            contentDescription = null, modifier = Modifier.size(16.dp), tint = color,
        )
        Text(stringResource(R.string.forum_sticky_count, count), style = MaterialTheme.typography.labelMedium, color = color)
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
