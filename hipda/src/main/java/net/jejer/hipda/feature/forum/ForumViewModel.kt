package net.jejer.hipda.feature.forum

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import net.jejer.hipda.data.auth.AuthRepository
import net.jejer.hipda.data.auth.AuthState
import net.jejer.hipda.data.network.access.*
import net.jejer.hipda.data.search.*
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.SettingsRepository
import net.jejer.hipda.data.settings.ThreadListTime
import net.jejer.hipda.data.threadlist.*
import net.jejer.hipda.feature.common.*
import net.jejer.hipda.parser.search.SearchItem
import net.jejer.hipda.parser.threadlist.ThreadSummary
import net.jejer.hipda.ui.challenge.ChallengeFailureKind

internal const val BUY_AND_SELL_FID: Int = 6
internal data class ForumSwipeHandoff(val targetSource: ForumListSource, val enterFromSign: Float)

@Immutable
data class ForumRefreshFeedback(val id: Long, val newCount: Int)

@Immutable
data class ForumUiState(
    val source: ForumListSource = ForumListSource.Forum(AppSettings.DEFAULT_FOLLOWED_FORUMS.first()),
    val followedForums: List<Int> = AppSettings.DEFAULT_FOLLOWED_FORUMS,
    val sortByPostTime: Boolean = false,
    val items: List<ThreadListItem> = emptyList(),
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isSwitchRefresh: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val newThreadsCount: Int = 0,
    val refreshFeedback: ForumRefreshFeedback? = null,
    val error: UiError? = null,
    val challengeFailure: ChallengeFailureKind? = null,
    val challengeState: ChallengeState = ChallengeState.Idle,
    val selectedTypeId: String? = null,
    val referenceDate: LocalDate = LocalDate.ofEpochDay(0),
    val autoLoadMorePaused: Boolean = false,
    val refreshOnForumSwitch: Boolean = true,
    val scrollResetToken: Long = 0L,
    val threadListTime: ThreadListTime = ThreadListTime.LAST_REPLY,
    val showTodayInThreadList: Boolean = true,
    val stickyCollapsed: Boolean = false,
)

private data class TodayNewState(
    val rawThreads: List<ThreadSummary> = emptyList(),
    val page: Int = 0,
    val searchId: String? = null,
    val hasMore: Boolean = false,
    val hasLoadedOnce: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val error: UiError? = null,
    val challengeFailure: ChallengeFailureKind? = null,
    val autoLoadMorePaused: Boolean = false,
)

private data class AuthSessionKey(val uid: String?, val lastLoginAt: Long?, val sessionEpoch: Long, val isSignedIn: Boolean, val isSessionExpired: Boolean)

private data class ForumAuxState(
    val newThreadsBySource: Map<ForumListSource, Int> = emptyMap(),
    val refreshFeedbackBySource: Map<ForumListSource, ForumRefreshFeedback> = emptyMap(),
    val switchRefreshingSource: ForumListSource? = null,
    val scrollResetToken: Long = 0L,
    val authGeneration: Int = 0,
    val uidGeneration: Int = 0,
    val queryUidGenerations: Map<ThreadListQuery, Int> = emptyMap(),
    val activeLoadMoreQueries: Set<ThreadListQuery> = emptySet(),
    val collapsedStickyForums: Set<Int> = emptySet(),
    val referenceDate: LocalDate = LocalDate.ofEpochDay(0),
)

/**
 * 论坛/今日新帖列表 ViewModel：显式 `sortByPostTime` 持久化（R-D4 S1）、账号水合/重登恢复与跨号按 `uid` 世代屏蔽旧缓存（B4-E1 ① / R-E0 R2-S1 / R-E1 S3）、
 * `TodayNew` `searchId` 翻页保底及响应式黑名单/已读（B4-E1 ③）、下拉刷新 `tid` diff 与慢网防闪空态（R-E0 S3）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ForumViewModel internal constructor(
    private val threadListRepository: ThreadListRepository,
    private val searchRepository: SearchRepository,
    private val settingsRepository: SettingsRepository,
    private val authRepository: AuthRepository,
    private val siteAccessGateway: SiteAccessGateway,
    private val todayProvider: () -> LocalDate,
) : ViewModel() {

    @Inject
    constructor(threadListRepository: ThreadListRepository, searchRepository: SearchRepository, settingsRepository: SettingsRepository, authRepository: AuthRepository, siteAccessGateway: SiteAccessGateway) :
        this(threadListRepository, searchRepository, settingsRepository, authRepository, siteAccessGateway, LocalDate::now)

    private val activeSource = MutableStateFlow<ForumListSource>(ForumListSource.Forum(AppSettings.DEFAULT_FOLLOWED_FORUMS.first()))
    private val buyAndSellTypeId = MutableStateFlow<String?>(null)
    private val latestSettings = settingsRepository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    // null 代表今日新帖。只记录已经返回结果的查询，取消的首屏请求下次进入时必须重试。
    private val completedQueries = HashSet<ThreadListQuery?>()
    private val todayNewState = MutableStateFlow(TodayNewState())
    private val todayNewItems = threadListRepository.observeFiltered(todayNewState.map { it.rawThreads }.distinctUntilChanged())
    private val auxState = MutableStateFlow(ForumAuxState(referenceDate = todayProvider()))
    private val _refreshErrors = MutableSharedFlow<UiError>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private var activeRefreshJob: Job? = null
    private var pendingSwipeHandoff: ForumSwipeHandoff? = null
    private var refreshFeedbackSeq: Long = 0L
    private val _authGeneration = MutableStateFlow(0)

    val refreshErrors: SharedFlow<UiError> = _refreshErrors.asSharedFlow()
    internal val authGeneration: StateFlow<Int> = _authGeneration.asStateFlow()

    // 只在版块、排序或分类改变时切换数据源。外观及触感设置不会重新订阅列表和已读记录。
    private val selection = combine(activeSource, latestSettings, buyAndSellTypeId) { src, settings, typeId ->
        val query = (src as? ForumListSource.Forum)?.let { forumQuery(it.fid, settings.isSortByPostTime(it.fid), typeId) }
        src to query
    }.distinctUntilChanged()

    val uiState: StateFlow<ForumUiState> = selection.flatMapLatest { (src, query) ->
        when (src) {
            ForumListSource.TodayNew -> combine(todayNewState, todayNewItems, auxState, siteAccessGateway.challengeState) { tn, items, aux, ch ->
                val switching = aux.switchRefreshingSource == src
                val loading = switching || tn.isLoading || (!tn.hasLoadedOnce && items.isEmpty() && tn.error == null)
                ForumUiState(
                    source = src,
                    items = items,
                    isLoading = loading && items.isEmpty(),
                    isRefreshing = loading && items.isNotEmpty(),
                    isSwitchRefresh = switching,
                    isLoadingMore = tn.isLoadingMore,
                    hasMore = tn.hasMore,
                    newThreadsCount = aux.newThreadsBySource[src] ?: 0,
                    refreshFeedback = aux.refreshFeedbackBySource[src],
                    error = if (switching) null else tn.error,
                    challengeFailure = if (switching) null else tn.challengeFailure,
                    challengeState = ch,
                    referenceDate = aux.referenceDate,
                    autoLoadMorePaused = tn.autoLoadMorePaused && tn.hasMore && !loading && !tn.isLoadingMore && tn.error == null,
                    scrollResetToken = aux.scrollResetToken,
                )
            }
            is ForumListSource.Forum -> {
                val q = requireNotNull(query)
                combine(threadListRepository.observeThreadList(q), auxState, siteAccessGateway.challengeState) { load, aux, ch ->
                    // 切换时直接显示目标查询的缓存。跨账号仍须等新账号的首次请求成功。
                    val switching = aux.switchRefreshingSource == src
                    val staleUidCache = aux.uidGeneration > 0 && aux.queryUidGenerations[q] != aux.uidGeneration
                    val items = if (staleUidCache) emptyList() else load.items
                    val error = if (switching) null else load.error
                    val unsettled = staleUidCache || (load.fetchedPage == 0 && load.stopReason == null)
                    val loading = switching || load.isLoading || (unsettled && items.isEmpty() && error == null)
                    val loadingMore = !switching && (load.isLoadingMore || q in aux.activeLoadMoreQueries)
                    val hasMore = !staleUidCache && load.hasMore
                    ForumUiState(
                        source = src,
                        sortByPostTime = load.query.sortByPostTime ?: (q.sortByPostTime == true),
                        items = items,
                        stickyCollapsed = src.fid in aux.collapsedStickyForums,
                        isLoading = loading && items.isEmpty(),
                        isRefreshing = loading && items.isNotEmpty(),
                        isSwitchRefresh = switching,
                        isLoadingMore = loadingMore,
                        hasMore = hasMore,
                        newThreadsCount = aux.newThreadsBySource[src] ?: 0,
                        refreshFeedback = aux.refreshFeedbackBySource[src],
                        error = error?.let(UiErrorMapper::map),
                        challengeFailure = (error as? ThreadListError.ChallengeRequired)?.let {
                            if (it.rejected) ChallengeFailureKind.Rejected else ChallengeFailureKind.Incomplete
                        },
                        challengeState = ch,
                        selectedTypeId = q.typeId,
                        referenceDate = aux.referenceDate,
                        autoLoadMorePaused = hasMore && !loading && !loadingMore && error == null &&
                            load.stopReason == ThreadListBackfillStopReason.SAFETY_LIMIT_REACHED,
                        scrollResetToken = aux.scrollResetToken,
                    )
                }
            }
        }
    }.combine(latestSettings) { state, settings ->
        state.copy(
            followedForums = settings.followedForums,
            refreshOnForumSwitch = settings.refreshOnForumSwitch,
            threadListTime = settings.threadListTime,
            showTodayInThreadList = settings.showTodayInThreadList,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), ForumUiState(isLoading = true, referenceDate = todayProvider()))

    init {
        viewModelScope.launch {
            var previousSource: ForumListSource? = null
            selection.collect { (src, query) ->
                val sourceChanged = previousSource != null && previousSource != src
                previousSource = src
                startRefresh(src, query, AccessPriority.UserBlocking, sourceChanged = sourceChanged)
            }
        }
        viewModelScope.launch {
            var prevKey: AuthSessionKey? = null
            combine(authRepository.currentAccount, authRepository.authState) { account, state ->
                AuthSessionKey(account?.uid, account?.lastLoginAt, authRepository.sessionEpoch, state is AuthState.SignedIn, state is AuthState.SessionExpired)
            }.distinctUntilChanged().collect { key ->
                val prev = prevKey
                prevKey = key
                if (prev == null) return@collect
                val uidChanged = key.uid != prev.uid
                val sameAccountRecovered = !uidChanged && key.uid != null && (
                    key.lastLoginAt != prev.lastLoginAt || key.sessionEpoch != prev.sessionEpoch ||
                        (key.isSignedIn && prev.isSessionExpired) ||
                        (key.isSignedIn && !prev.isSignedIn && uiState.value.error?.action == UiErrorAction.Login)
                    )
                if (uidChanged || sameAccountRecovered) {
                    resetForAuthChange(uidChanged = uidChanged)
                    refreshInternal(AccessPriority.UserBlocking, computeDiff = false)
                }
            }
        }
    }

    fun toggleStickyThreads(forum: ForumListSource.Forum) {
        if (activeSource.value != forum) return
        auxState.update { state ->
            val collapsed = state.collapsedStickyForums
            state.copy(collapsedStickyForums = if (forum.fid in collapsed) collapsed - forum.fid else collapsed + forum.fid)
        }
    }

    fun bindSource(source: ForumListSource) {
        if (activeSource.value != source) {
            syncReferenceDate()
            if (latestSettings.value.refreshOnForumSwitch) {
                auxState.update {
                    it.copy(
                        scrollResetToken = it.scrollResetToken + 1L,
                        newThreadsBySource = it.newThreadsBySource - source,
                        refreshFeedbackBySource = it.refreshFeedbackBySource - source,
                    )
                }
            }
            activeSource.value = source
        }
    }

    internal fun armSwipeHandoff(targetSource: ForumListSource, enterFromSign: Float) { pendingSwipeHandoff = ForumSwipeHandoff(targetSource, enterFromSign) }
    internal fun consumeSwipeHandoff(source: ForumListSource): Float? = pendingSwipeHandoff?.also { pendingSwipeHandoff = null }?.takeIf { it.targetSource == source }?.enterFromSign
    internal fun clearSwipeHandoff() { pendingSwipeHandoff = null }

    fun setSortByPostTime(sortByPostTime: Boolean) {
        val src = activeSource.value as? ForumListSource.Forum ?: return
        clearNewThreadsCount(src)
        // 排序和分类只更改选择，统一由 selection 发起一次请求。
        viewModelScope.launch { settingsRepository.setSortByPostTime(src.fid, sortByPostTime) }
    }

    /** Buy & Sell（`fid=6`）分类筛选：仅对 `fid=6` 生效，其他版块/今日新帖直接忽略且不透传 `typeId`。 */
    fun selectTypeId(typeId: String?) {
        val src = activeSource.value as? ForumListSource.Forum ?: return
        if (src.fid != BUY_AND_SELL_FID) return
        val normalized = typeId?.trim()?.takeIf { it.isNotEmpty() }
        if (buyAndSellTypeId.value == normalized) return
        clearNewThreadsCount(src)
        buyAndSellTypeId.value = normalized
    }

    fun refresh(priority: AccessPriority = AccessPriority.UserBlocking) = refreshInternal(priority, computeDiff = true)

    /** 重复手势不重启在途请求。发帖成功后的强制更新仍可直接调用 refresh。 */
    internal fun refreshIfIdle() {
        val current = uiState.value
        if (current.source == activeSource.value && !current.isRefreshing && !current.isLoading && activeRefreshJob?.isActive != true) {
            refresh()
        }
    }

    fun loadMore(priority: AccessPriority = AccessPriority.UserBlocking) {
        val cur = uiState.value
        if (cur.source != activeSource.value || cur.isLoading || cur.isRefreshing || cur.isLoadingMore || !cur.hasMore) return
        when (val src = activeSource.value) {
            ForumListSource.TodayNew -> {
                val tn = todayNewState.value
                if (tn.isLoading || tn.isLoadingMore || !tn.hasMore) return
                activeRefreshJob = viewModelScope.launch { loadTodayNew(tn.page + 1, true, priority, emptyList()) }
            }
            is ForumListSource.Forum -> {
                val q = forumQuery(src.fid)
                auxState.update { it.copy(activeLoadMoreQueries = it.activeLoadMoreQueries + q) }
                viewModelScope.launch {
                    try {
                        threadListRepository.loadMore(q, priority = priority)
                    } finally {
                        auxState.update { it.copy(activeLoadMoreQueries = it.activeLoadMoreQueries - q) }
                    }
                }
            }
        }
    }

    fun retry(priority: AccessPriority = AccessPriority.UserBlocking) = refreshInternal(priority, computeDiff = false)

    fun dismissNewThreadsPill() = clearNewThreadsCount(activeSource.value)

    fun dismissRefreshFeedback() {
        val src = activeSource.value
        auxState.update { it.copy(refreshFeedbackBySource = it.refreshFeedbackBySource - src) }
    }

    private fun refreshInternal(priority: AccessPriority, computeDiff: Boolean) {
        val src = activeSource.value
        val query = (src as? ForumListSource.Forum)?.let { forumQuery(it.fid) }
        val previous = if (computeDiff) uiState.value.takeIf { it.source == src }?.items.orEmpty() else emptyList()
        startRefresh(src, query, priority, previous)
    }

    private fun startRefresh(
        src: ForumListSource,
        query: ThreadListQuery?,
        priority: AccessPriority,
        previous: List<ThreadListItem> = emptyList(),
        sourceChanged: Boolean = false,
    ) {
        // 即使目标已有缓存且关闭了自动刷新，也要让出刷新任务，允许在当前版块手动刷新。
        activeRefreshJob?.cancel()
        val switching = sourceChanged && latestSettings.value.refreshOnForumSwitch
        val hasPreviousResult = query in completedQueries
        auxState.update { it.copy(switchRefreshingSource = src.takeIf { switching }) }
        if (sourceChanged && !switching && hasPreviousResult) return

        activeRefreshJob = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val notifyOnFallback = switching && hasPreviousResult
                when (src) {
                    ForumListSource.TodayNew -> loadTodayNew(1, false, priority, previous, notifyOnFallback)
                    is ForumListSource.Forum -> executeForumRefresh(src, requireNotNull(query), priority, previous, notifyOnFallback)
                }
                currentCoroutineContext().ensureActive()
                completedQueries.add(query)
            } finally {
                // 取消时由下一次刷新接管标记，旧任务不得清除同一版块的新状态。
                if (switching && isActive) auxState.update { it.copy(switchRefreshingSource = null) }
            }
        }
    }

    private suspend fun executeForumRefresh(
        src: ForumListSource.Forum,
        query: ThreadListQuery,
        priority: AccessPriority,
        diffPrevious: List<ThreadListItem>,
        emitErrorOnCachedFallback: Boolean,
    ) {
        syncReferenceDate()
        val snap = auxState.value
        val result = threadListRepository.refresh(query, priority = priority)
        currentCoroutineContext().ensureActive()
        if (auxState.value.authGeneration != snap.authGeneration) return
        when (result) {
            is ThreadListBatchResult -> {
                val newCount = computeTopNewThreadsCount(diffPrevious, result.items)
                val feedback = if (diffPrevious.isNotEmpty()) ForumRefreshFeedback(++refreshFeedbackSeq, newCount) else null
                auxState.update {
                    it.copy(
                        queryUidGenerations = it.queryUidGenerations + (query to snap.uidGeneration),
                        newThreadsBySource = it.newThreadsBySource + (src to newCount),
                        refreshFeedbackBySource = if (feedback != null) it.refreshFeedbackBySource + (src to feedback) else it.refreshFeedbackBySource - src,
                    )
                }
            }
            is ThreadListError -> {
                if ((diffPrevious.isNotEmpty() || emitErrorOnCachedFallback) && result !is ThreadListError.AuthRequired) {
                    _refreshErrors.tryEmit(UiErrorMapper.map(result))
                }
            }
        }
    }

    private var todayNewLoadToken = 0L

    private suspend fun loadTodayNew(
        page: Int,
        append: Boolean,
        priority: AccessPriority,
        diffPrevious: List<ThreadListItem>,
        emitErrorOnCachedFallback: Boolean = false,
    ) {
        syncReferenceDate()
        val gen = auxState.value.authGeneration
        val token = ++todayNewLoadToken
        val prevVisibleCount = if (append) todayNewItems.first().size else 0
        todayNewState.update { it.copy(isLoading = !append, isLoadingMore = append, error = null, challengeFailure = null, autoLoadMorePaused = false) }
        val reqSearchId = if (append) todayNewState.value.searchId else null
        try {
            val res = searchRepository.getNewPosts(page = page, searchId = reqSearchId, priority = priority)
            currentCoroutineContext().ensureActive()
            if (token != todayNewLoadToken || auxState.value.authGeneration != gen) return
            when (res) {
                is SearchResult.Success -> {
                    val receivedOn = todayProvider()
                    val mapped = res.items.mapNotNull { it.toThreadSummary()?.withAbsoluteDates(receivedOn) }
                    val merged = if (append) (todayNewState.value.rawThreads + mapped).distinctBy(ThreadSummary::tid) else mapped
                    val afterVisibleCount = if (append) threadListRepository.observeFiltered(flowOf(merged)).first().size else 0
                    todayNewState.update { cur ->
                        val stalledAppend = append && res.hasNextPage && (merged.size <= cur.rawThreads.size || afterVisibleCount <= prevVisibleCount)
                        cur.copy(rawThreads = merged, page = res.page, searchId = if (append) (res.searchId ?: cur.searchId) else res.searchId, hasMore = res.hasNextPage, hasLoadedOnce = true, isLoading = false, isLoadingMore = false, autoLoadMorePaused = stalledAppend)
                    }
                    if (!append) {
                        val newCount = if (diffPrevious.isEmpty()) 0 else computeTopNewThreadsCount(diffPrevious, todayNewItems.first())
                        val feedback = if (diffPrevious.isNotEmpty()) ForumRefreshFeedback(++refreshFeedbackSeq, newCount) else null
                        auxState.update {
                            it.copy(
                                newThreadsBySource = it.newThreadsBySource + (ForumListSource.TodayNew to newCount),
                                refreshFeedbackBySource = if (feedback != null) it.refreshFeedbackBySource + (ForumListSource.TodayNew to feedback) else it.refreshFeedbackBySource - ForumListSource.TodayNew,
                            )
                        }
                    }
                }
                is SearchError -> {
                    val mappedErr = UiErrorMapper.map(res)
                    val cf = (res as? SearchError.ChallengeRequired)?.let { if (it.rejected) ChallengeFailureKind.Rejected else ChallengeFailureKind.Incomplete }
                    todayNewState.update { it.copy(hasLoadedOnce = true, isLoading = false, isLoadingMore = false, error = mappedErr, challengeFailure = cf, autoLoadMorePaused = false) }
                    if (!append && (diffPrevious.isNotEmpty() || emitErrorOnCachedFallback) && res !is SearchError.AuthRequired) _refreshErrors.tryEmit(mappedErr)
                }
            }
        } finally {
            if (token == todayNewLoadToken) {
                todayNewState.update { if (it.isLoading || it.isLoadingMore) it.copy(isLoading = false, isLoadingMore = false) else it }
            }
        }
    }

    private fun resetForAuthChange(uidChanged: Boolean) {
        activeRefreshJob?.cancel()
        pendingSwipeHandoff = null
        _authGeneration.value += 1
        completedQueries.clear()
        if (uidChanged) todayNewState.value = TodayNewState()
        auxState.update {
            it.copy(
                newThreadsBySource = emptyMap(),
                refreshFeedbackBySource = emptyMap(),
                switchRefreshingSource = null,
                authGeneration = it.authGeneration + 1,
                uidGeneration = if (uidChanged) it.uidGeneration + 1 else it.uidGeneration,
                queryUidGenerations = if (uidChanged) emptyMap() else it.queryUidGenerations,
                activeLoadMoreQueries = emptySet(),
                collapsedStickyForums = if (uidChanged) emptySet() else it.collapsedStickyForums,
            )
        }
    }

    internal fun syncReferenceDate() {
        val today = todayProvider()
        auxState.update { if (it.referenceDate == today) it else it.copy(referenceDate = today) }
    }

    private fun clearNewThreadsCount(src: ForumListSource) =
        auxState.update { if ((it.newThreadsBySource[src] ?: 0) == 0) it else it.copy(newThreadsBySource = it.newThreadsBySource - src) }

    private fun forumQuery(
        fid: Int,
        sortByPostTime: Boolean = latestSettings.value.isSortByPostTime(fid),
        bsTypeId: String? = buyAndSellTypeId.value,
    ) = ThreadListQuery(
        fid = fid,
        sortByPostTime = sortByPostTime,
        typeId = if (fid == BUY_AND_SELL_FID) bsTypeId else null,
    )
}

internal fun computeTopNewThreadsCount(previousItems: List<ThreadListItem>, updatedItems: List<ThreadListItem>): Int {
    if (previousItems.isEmpty() || updatedItems.isEmpty()) return 0
    val prevTids = previousItems.mapTo(HashSet(previousItems.size)) { it.tid }
    val anchorTid = previousItems.firstOrNull { !it.summary.isSticky }?.tid ?: previousItems.first().tid
    var count = 0
    for (item in updatedItems) {
        if (item.tid == anchorTid) break
        if (item.tid !in prevTids) count++
    }
    return count
}

private fun SearchItem.toThreadSummary(): ThreadSummary? = tid?.takeIf(String::isNotBlank)?.let {
    ThreadSummary(
        tid = it, title = title, titleColor = titleColor, typeName = forumName,
        isSticky = false, isNew = false, isPoll = false,
        author = author.orEmpty(), authorId = authorUid.orEmpty(), avatarUrl = avatarUrl,
        timeCreate = time.orEmpty(), timeUpdate = lastPostTime, lastPostAuthor = "",
        replyCountText = replyCount?.toString().orEmpty(), viewCountText = viewCount?.toString().orEmpty(),
        withPic = hasImage, maxPage = 1, isTitleBold = isTitleBold,
    )
}
