package net.jejer.hipda.feature.forum

import net.jejer.hipda.ui.shell.ForumMetadataRegistry
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import net.jejer.hipda.R
import net.jejer.hipda.data.auth.AuthRepository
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
data class ForumRefreshBatch(val id: Long, val newTids: Set<String>, val showFeedback: Boolean = true)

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
    val refreshBatch: ForumRefreshBatch? = null,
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
    val forumServer: String = AppSettings.DEFAULT_FORUM_SERVER,
    val sessionGeneration: Int = 0,
    val periodHours: Int = 24,
    val refreshError: Boolean = false,
) {
    val newThreadsCount: Int get() = refreshBatch?.takeIf { it.showFeedback }?.newTids?.size ?: 0
}

private data class TodayNewState(
    val hours: Int = 24,
    val rawThreads: List<ThreadSummary> = emptyList(),
    val page: Int = 0,
    val searchId: String? = null,
    val hasMore: Boolean = false,
    val hasLoadedOnce: Boolean = false,
    val refreshError: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val error: UiError? = null,
    val challengeFailure: ChallengeFailureKind? = null,
    val appendBaseline: Int? = null,
    val refreshBaseline: List<ThreadListItem>? = null,
)

private data class ForumSelection(val source: ForumListSource, val query: ThreadListQuery?, val server: String, val hours: Int)

private data class ForumAuxState(
    val server: String,
    // 与列表缓存同键，null 对应新帖。胶囊消失后仍保留该次刷新的未读标记。
    val batches: Map<ThreadListQuery?, ForumRefreshBatch> = emptyMap(),
    val switchRefreshingSource: ForumListSource? = null,
    val interrupted: UiError? = null,
    val scrollResetToken: Long = 0L,
    val authGeneration: Int = 0,
    // 首次切号或切服后，只展示在当前环境中已成功加载的查询。
    val readyQueries: Set<ThreadListQuery>? = null,
    val loadingMoreQuery: ThreadListQuery? = null,
    val collapsedStickyForums: Set<Int> = emptySet(),
    val referenceDate: LocalDate = LocalDate.ofEpochDay(0),
)

/**
 * 论坛/新帖列表 ViewModel：显式 `sortByPostTime` 持久化（R-D4 S1）、账号水合/重登恢复与跨号按 `uid` 世代屏蔽旧缓存（B4-E1 ① / R-E0 R2-S1 / R-E1 S3）、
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

    private val buyAndSellTypeId = MutableStateFlow<String?>(null)
    private val latestSettings = settingsRepository.settings as? StateFlow<AppSettings>
        ?: settingsRepository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    private val activeSource = MutableStateFlow<ForumListSource>(
        ForumListSource.Forum(ForumMetadataRegistry.followed(latestSettings.value, authRepository.currentAccount.value?.uid).firstOrNull() ?: AppSettings.DEFAULT_FOLLOWED_FORUMS.first()),
    )
    // null 代表新帖。只记录已经返回结果的查询，取消的首屏请求下次进入时必须重试。
    private val completedQueries = HashSet<ThreadListQuery?>()
    private val todayNewState = MutableStateFlow(TodayNewState())
    private val newPostHours = MutableStateFlow(24)
    private val hotPeriod = MutableStateFlow(HotPeriod.DAY)
    private val auxState = MutableStateFlow(ForumAuxState(server = latestSettings.value.threadListServer, referenceDate = todayProvider()))
    private val _refreshErrors = MutableSharedFlow<UiError>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private var activeRefreshJob: Job? = null
    private var pendingSwipeHandoff: ForumSwipeHandoff? = null
    private var refreshFeedbackSeq: Long = 0L
    private var lastPulseBatchId = 0L
    private val _authGeneration = MutableStateFlow(0)

    val refreshErrors: SharedFlow<UiError> = _refreshErrors.asSharedFlow()
    internal val authGeneration: StateFlow<Int> = _authGeneration.asStateFlow()

    // 只有当前来源的时段参与查询。外观及触感设置不会重新订阅列表和已读记录。
    private val selection = combine(activeSource, latestSettings, buyAndSellTypeId, newPostHours, hotPeriod) { src, settings, typeId, hours, hot ->
        val query = forumQuery(src, settings, typeId, hot)
        val period = if (src == ForumListSource.TodayNew) hours else query?.hotPeriod?.hours ?: 24
        ForumSelection(src, query, settings.threadListServer, period)
    }.distinctUntilChanged()

    // 先清空上个会话的新帖和分页信息，再订阅新列表。迟到的过滤结果保留原会话身份。
    private val displaySelection = combine(
        selection,
        auxState.map { it.server to it.authGeneration }.distinctUntilChanged(),
    ) { selected, session ->
        if (selected.server == session.first) selected to session.second else null
    }.filterNotNull()

    val uiState: StateFlow<ForumUiState> = displaySelection.flatMapLatest { (selected, generation) ->
        val (src, query, server) = selected
        when (src) {
            ForumListSource.TodayNew -> {
                val window = todayNewState.filter { it.hours == selected.hours }
                val filtered = threadListRepository.observeFilteredBatches(window.map { it.rawThreads }.distinctUntilChanged())
                combine(window, filtered, auxState, siteAccessGateway.challengeState) { tn, batch, aux, ch ->
                    if (tn.rawThreads != batch.raw) return@combine null
                    val items = batch.items
                    // 同一批可见行同时用于刷新差量、补页判断和展示。阅读进度变化不重播刷新。
                    val previous = tn.refreshBaseline
                    if (previous != null && generation == _authGeneration.value &&
                        todayNewState.compareAndSet(tn, tn.copy(refreshBaseline = null))
                    ) {
                        recordRefresh(null, previous, items)
                    }
                    val switching = aux.switchRefreshingSource == src
                    val error = if (switching) null else tn.error ?: aux.interrupted
                    val loading = switching || tn.isLoading || (!tn.hasLoadedOnce && items.isEmpty() && error == null)
                    ForumUiState(
                        source = src,
                        periodHours = selected.hours,
                        forumServer = server,
                        sessionGeneration = generation,
                        items = items,
                        isLoading = loading && items.isEmpty(),
                        isRefreshing = loading && items.isNotEmpty(),
                        isSwitchRefresh = switching,
                        isLoadingMore = tn.isLoadingMore,
                        hasMore = tn.hasMore,
                        refreshBatch = aux.batches[null],
                        error = error,
                        refreshError = tn.refreshError,
                        challengeFailure = if (switching) null else tn.challengeFailure,
                        challengeState = ch,
                        referenceDate = aux.referenceDate,
                        autoLoadMorePaused = tn.appendBaseline != null && items.size <= tn.appendBaseline &&
                            tn.hasMore && !loading && !tn.isLoadingMore && tn.error == null,
                        scrollResetToken = aux.scrollResetToken,
                    )
                }.filterNotNull()
            }
            is ForumListSource.Forum, ForumListSource.HotDay -> {
                val q = requireNotNull(query)
                val list = threadListRepository.observeThreadList(q).onEach { load ->
                    // 切回旧版块或从后台重新订阅时，仓库可能已淘汰曾经完成的查询。
                    if (load.fetchedPage == 0 && load.stopReason == null && load.error == null &&
                        load.items.isEmpty() && !load.isLoading && !load.isLoadingMore &&
                        generation == _authGeneration.value && src == activeSource.value && q == forumQuery(src) &&
                        activeRefreshJob?.isActive != true && completedQueries.remove(q)
                    ) {
                        startRefresh(src, q, AccessPriority.UserBlocking)
                    }
                }
                combine(list, auxState, siteAccessGateway.challengeState) { load, aux, ch ->
                    val switching = aux.switchRefreshingSource == src
                    val wrongServer = aux.server != server || (load.forumServer != null && load.forumServer != server)
                    val staleCache = wrongServer || aux.readyQueries?.contains(q) == false
                    val items = if (staleCache) emptyList() else load.items
                    val error = if (switching || wrongServer) null else load.error?.let(UiErrorMapper::map) ?: aux.interrupted
                    val unsettled = staleCache || (load.fetchedPage == 0 && load.stopReason == null)
                    val loading = switching || load.isLoading || (unsettled && items.isEmpty() && error == null)
                    val loadingMore = !switching && !staleCache && (load.isLoadingMore || q == aux.loadingMoreQuery)
                    val hasMore = !staleCache && load.hasMore
                    ForumUiState(
                        source = src,
                        periodHours = selected.hours,
                        forumServer = server,
                        sessionGeneration = generation,
                        sortByPostTime = load.query.sortByPostTime ?: (q.sortByPostTime == true),
                        items = items,
                        stickyCollapsed = src is ForumListSource.Forum && src.fid in aux.collapsedStickyForums,
                        isLoading = loading && items.isEmpty(),
                        isRefreshing = loading && items.isNotEmpty(),
                        isSwitchRefresh = switching,
                        isLoadingMore = loadingMore,
                        hasMore = hasMore,
                        refreshBatch = aux.batches[q],
                        error = error,
                        refreshError = load.refreshError,
                        challengeFailure = (load.error as? ThreadListError.ChallengeRequired)?.takeIf { error != null }?.let {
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
        if (state.forumServer != settings.threadListServer || state.sessionGeneration != _authGeneration.value) {
            return@combine ForumUiState(
                source = state.source,
                periodHours = state.periodHours,
                isLoading = true,
                forumServer = settings.threadListServer,
                sessionGeneration = _authGeneration.value,
                referenceDate = state.referenceDate,
            )
        }
        // 从速览进入详情或在其他入口阅读时，Room 的已读回流同样会消费标记。
        val tids = state.refreshBatch?.newTids.orEmpty()
        if (tids.isNotEmpty()) {
            state.items.forEach { if (it.isVisited && it.tid in tids) onThreadOpened(it.tid) }
        }
        state.copy(
            followedForums = ForumMetadataRegistry.followed(settings, authRepository.currentAccount.value?.uid),
            refreshOnForumSwitch = settings.refreshOnForumSwitch,
            threadListTime = settings.threadListTime,
            showTodayInThreadList = settings.showTodayInThreadList,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), ForumUiState(isLoading = true, referenceDate = todayProvider()))

    init {
        viewModelScope.launch {
            // 先拿到查询和登录状态的同一份基线，再发首刷。恢复账号和切版不再各发一次。
            var previous: ForumSelection? = null
            var previousAuth: AuthSessionKey? = null
            selection.combine(authRepository.sessionKeys()) { selected, auth -> selected to auth }.collect { (selected, auth) ->
                val (src, query, server, hours) = selected
                val prior = previous
                val prev = previousAuth
                previous = selected
                previousAuth = auth
                val uidChanged = prev != null && auth.uid != prev.uid
                val recovered = prev != null && auth.recoveredFrom(prev) { uiState.value.error?.action == UiErrorAction.Login }
                val invalidate = uidChanged || server != auxState.value.server
                if (invalidate || recovered) resetSession(clearCache = invalidate)
                else if (selected == prior) return@collect
                if (src == ForumListSource.TodayNew && todayNewState.value.hours != hours) {
                    // 每个搜索 ID 只适用于产生它的时段。切换时丢弃旧分页和刷新标记。
                    todayNewLoadToken++
                    todayNewState.value = TodayNewState(hours = hours)
                    completedQueries.remove(null)
                    auxState.update { it.copy(batches = it.batches.minus(null)) }
                }
                val sourceChanged = prior != null && prior.source != src
                startRefresh(src, query, AccessPriority.UserBlocking, sourceChanged = sourceChanged)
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
                auxState.update { it.copy(scrollResetToken = it.scrollResetToken + 1L) }
            }
            activeSource.value = source
        }
    }

    internal fun armSwipeHandoff(targetSource: ForumListSource, enterFromSign: Float) { pendingSwipeHandoff = ForumSwipeHandoff(targetSource, enterFromSign) }
    internal fun consumeSwipeHandoff(source: ForumListSource): Float? = pendingSwipeHandoff?.also { pendingSwipeHandoff = null }?.takeIf { it.targetSource == source }?.enterFromSign
    internal fun clearSwipeHandoff() { pendingSwipeHandoff = null }

    internal fun selectedPeriodHours(source: ForumListSource): Int = when (source) {
        ForumListSource.TodayNew -> newPostHours.value
        ForumListSource.HotDay -> hotPeriod.value.hours
        is ForumListSource.Forum -> 24
    }

    internal fun selectPeriod(source: ForumListSource, hours: Int) {
        if (source != activeSource.value) return
        when (source) {
            ForumListSource.TodayNew -> if (hours in NewPostHours) newPostHours.value = hours
            ForumListSource.HotDay -> hotPeriod.value = HotPeriod.entries.firstOrNull { it.hours == hours } ?: return
            is ForumListSource.Forum -> Unit
        }
    }

    fun setSortByPostTime(sortByPostTime: Boolean) {
        val src = activeSource.value as? ForumListSource.Forum ?: return
        // 排序和分类只更改选择，统一由 selection 发起一次请求。
        viewModelScope.launch { settingsRepository.setSortByPostTime(src.fid, sortByPostTime) }
    }

    /** Buy & Sell（`fid=6`）分类筛选：仅对 `fid=6` 生效，其他版块/新帖直接忽略且不透传 `typeId`。 */
    fun selectTypeId(typeId: String?) {
        val src = activeSource.value as? ForumListSource.Forum ?: return
        if (src.fid != BUY_AND_SELL_FID) return
        val normalized = typeId?.trim()?.takeIf { it.isNotEmpty() }
        if (buyAndSellTypeId.value == normalized) return
        buyAndSellTypeId.value = normalized
    }

    fun refresh(priority: AccessPriority = AccessPriority.UserBlocking) = refreshInternal(priority, computeDiff = true)

    /** 重复手势不重启在途请求。发帖成功后的强制更新仍可直接调用 refresh。 */
    internal fun refreshIfIdle() {
        // UI 加载态还包含未收到首帧数据的占位，不能据此拒绝用户重试。
        if (activeRefreshJob?.isActive != true && uiState.value.matchesSelection()) refresh()
    }

    fun loadMore(priority: AccessPriority = AccessPriority.UserBlocking) {
        val cur = uiState.value
        if (!cur.matchesSelection() || cur.isLoading || cur.isRefreshing || cur.isLoadingMore || !cur.hasMore || activeRefreshJob?.isActive == true) return
        when (val src = activeSource.value) {
            ForumListSource.TodayNew -> {
                val tn = todayNewState.value
                if (tn.isLoading || tn.isLoadingMore || !tn.hasMore) return
                activeRefreshJob = viewModelScope.launch { loadTodayNew(tn.page + 1, true, priority, emptyList()) }
            }
            is ForumListSource.Forum, ForumListSource.HotDay -> {
                val q = requireNotNull(forumQuery(src))
                auxState.update { it.copy(loadingMoreQuery = q) }
                activeRefreshJob = viewModelScope.launch {
                    try {
                        threadListRepository.loadMore(q, priority = priority)
                    } finally {
                        if (isActive) auxState.update { it.copy(loadingMoreQuery = null) }
                    }
                }
            }
        }
    }

    fun retry(priority: AccessPriority = AccessPriority.UserBlocking) {
        if (activeRefreshJob?.isActive == true) return
        val current = uiState.value
        if (current.error != null && !current.refreshError && current.hasMore) {
            loadMore(priority)
        } else {
            refreshInternal(priority, computeDiff = false)
        }
    }

    // 批次号在本 ViewModel 内递增，列表重挂载或切回缓存版块都不能重播旧批次。
    internal fun claimNewThreadPulse(batchId: Long): Boolean {
        if (batchId <= lastPulseBatchId) return false
        lastPulseBatchId = batchId
        return true
    }

    fun dismissNewThreadsPill(batchId: Long? = uiState.value.refreshBatch?.id) {
        if (batchId == null) return
        auxState.update { state ->
            val batch = state.batches.entries.firstOrNull { it.value.id == batchId } ?: return@update state
            state.copy(batches = state.batches + (batch.key to batch.value.copy(showFeedback = false)))
        }
    }

    internal fun onThreadOpened(tid: String) {
        auxState.update { state ->
            if (state.batches.values.none { tid in it.newTids }) return@update state
            state.copy(batches = state.batches.mapValues { (_, batch) ->
                if (tid !in batch.newTids) batch else batch.copy(
                    newTids = batch.newTids - tid,
                    showFeedback = batch.showFeedback && batch.newTids.size > 1,
                )
            })
        }
    }

    private fun recordRefresh(query: ThreadListQuery?, previous: List<ThreadListItem>, updated: List<ThreadListItem>) {
        val batch = if (previous.isEmpty()) null else ForumRefreshBatch(++refreshFeedbackSeq, topNewThreadTids(previous, updated))
        auxState.update { state ->
            state.copy(batches = if (batch == null) state.batches - query else state.batches + (query to batch))
        }
    }

    internal fun isCurrentSession(state: ForumUiState): Boolean =
        state.forumServer == latestSettings.value.threadListServer && state.sessionGeneration == _authGeneration.value

    private fun ForumUiState.matchesSelection(): Boolean {
        if (source != activeSource.value || !isCurrentSession(this)) return false
        return when (val src = source) {
            ForumListSource.TodayNew, ForumListSource.HotDay -> periodHours == selectedPeriodHours(src)
            is ForumListSource.Forum -> forumQuery(src) == ThreadListQuery(src.fid, sortByPostTime, selectedTypeId)
        }
    }

    private fun refreshInternal(priority: AccessPriority, computeDiff: Boolean) {
        val src = activeSource.value
        val query = forumQuery(src)
        val previous = if (computeDiff) uiState.value.takeIf { it.matchesSelection() }?.items.orEmpty() else emptyList()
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
        auxState.update { it.copy(switchRefreshingSource = src.takeIf { switching }, loadingMoreQuery = null, interrupted = null) }
        if (sourceChanged && !switching && hasPreviousResult) return

        activeRefreshJob = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val notifyOnFallback = switching && hasPreviousResult
                val owner = authRepository.currentAccount.value?.uid
                val hours = selectedPeriodHours(src)
                for (attempt in 0..1) {
                    try {
                        when (src) {
                            ForumListSource.TodayNew -> loadTodayNew(1, false, priority, previous, notifyOnFallback)
                            is ForumListSource.Forum, ForumListSource.HotDay ->
                                executeForumRefresh(requireNotNull(query), priority, previous, notifyOnFallback)
                        }
                        currentCoroutineContext().ensureActive()
                        completedQueries.add(query)
                        break
                    } catch (_: CancellationException) {
                        // 已切版、切号或退出时由新任务接管。只有当前首屏的底层请求单独中断时补一次。
                        currentCoroutineContext().ensureActive()
                        if (src != activeSource.value || owner != authRepository.currentAccount.value?.uid ||
                            auxState.value.server != latestSettings.value.threadListServer ||
                            query != forumQuery(src) || hours != selectedPeriodHours(src)
                        ) return@launch
                        if (!hasPreviousResult && attempt == 0) continue
                        auxState.update { it.copy(interrupted = UiError(R.string.common_error_load_failed, action = UiErrorAction.Retry)) }
                        break
                    }
                }
            } finally {
                // 取消时由下一次刷新接管标记，旧任务不得清除同一版块的新状态。
                if (switching && isActive) auxState.update { it.copy(switchRefreshingSource = null) }
            }
        }
    }

    private suspend fun executeForumRefresh(
        query: ThreadListQuery,
        priority: AccessPriority,
        diffPrevious: List<ThreadListItem>,
        emitErrorOnCachedFallback: Boolean,
    ) {
        syncReferenceDate()
        val snap = auxState.value
        val result = threadListRepository.refresh(query, priority = priority)
        currentCoroutineContext().ensureActive()
        if (auxState.value.authGeneration != snap.authGeneration || snap.server != latestSettings.value.threadListServer) return
        when (result) {
            is ThreadListBatchResult -> {
                auxState.update { it.copy(readyQueries = it.readyQueries?.plus(query)) }
                if (result.partialError == null) recordRefresh(query, diffPrevious, result.items)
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
        val snap = auxState.value
        val hours = todayNewState.value.hours
        val token = ++todayNewLoadToken
        fun isCurrent() = hours == newPostHours.value && token == todayNewLoadToken && auxState.value.authGeneration == snap.authGeneration &&
            latestSettings.value.threadListServer == snap.server
        val prevVisibleCount = if (append) uiState.value.items.size else 0
        todayNewState.update { it.copy(isLoading = !append, isLoadingMore = append, error = null, refreshError = false, challengeFailure = null, appendBaseline = null, refreshBaseline = null) }
        val reqSearchId = if (append) todayNewState.value.searchId else null
        try {
            val res = searchRepository.getNewPosts(page = page, searchId = reqSearchId, priority = priority, hours = hours)
            currentCoroutineContext().ensureActive()
            if (!isCurrent()) return
            when (res) {
                is SearchResult.Success -> {
                    val receivedOn = todayProvider()
                    val mapped = res.items.mapNotNull { it.toThreadSummary()?.withAbsoluteDates(receivedOn) }
                    val merged = (if (append) todayNewState.value.rawThreads + mapped else mapped).distinctBy(ThreadSummary::tid)
                    todayNewState.update { cur ->
                        cur.copy(
                            rawThreads = merged, page = res.page,
                            searchId = if (append) res.searchId ?: cur.searchId else res.searchId,
                            hasMore = res.hasNextPage, hasLoadedOnce = true, isLoading = false, isLoadingMore = false,
                            appendBaseline = prevVisibleCount.takeIf { append && res.hasNextPage },
                            refreshBaseline = diffPrevious.takeUnless { append },
                        )
                    }
                }
                is SearchError -> {
                    val mappedErr = UiErrorMapper.map(res)
                    val cf = (res as? SearchError.ChallengeRequired)?.let { if (it.rejected) ChallengeFailureKind.Rejected else ChallengeFailureKind.Incomplete }
                    todayNewState.update { it.copy(hasLoadedOnce = true, isLoading = false, isLoadingMore = false, error = mappedErr, refreshError = !append, challengeFailure = cf) }
                    if (!append && (diffPrevious.isNotEmpty() || emitErrorOnCachedFallback) && res !is SearchError.AuthRequired) _refreshErrors.tryEmit(mappedErr)
                }
            }
        } finally {
            if (token == todayNewLoadToken) {
                todayNewState.update { if (it.isLoading || it.isLoadingMore) it.copy(isLoading = false, isLoadingMore = false) else it }
            }
        }
    }

    private fun resetSession(clearCache: Boolean) {
        activeRefreshJob?.cancel()
        todayNewLoadToken++
        pendingSwipeHandoff = null
        _authGeneration.value += 1
        completedQueries.clear()
        val invalidate = clearCache || auxState.value.server != latestSettings.value.threadListServer
        if (invalidate) todayNewState.value = TodayNewState(hours = newPostHours.value)
        auxState.update {
            it.copy(
                batches = emptyMap(),
                switchRefreshingSource = null,
                authGeneration = it.authGeneration + 1,
                server = latestSettings.value.threadListServer,
                readyQueries = if (invalidate) emptySet() else it.readyQueries,
                loadingMoreQuery = null,
                collapsedStickyForums = if (invalidate) emptySet() else it.collapsedStickyForums,
            )
        }
    }

    internal fun syncReferenceDate() {
        val today = todayProvider()
        auxState.update { if (it.referenceDate == today) it else it.copy(referenceDate = today) }
    }

    private fun forumQuery(
        source: ForumListSource,
        settings: AppSettings = latestSettings.value,
        bsTypeId: String? = buyAndSellTypeId.value,
        hot: HotPeriod = hotPeriod.value,
    ): ThreadListQuery? = when (source) {
        ForumListSource.TodayNew -> null
        ForumListSource.HotDay -> ThreadListQuery(ForumListSource.HotDay.fid, sortByPostTime = false, hotPeriod = hot)
        is ForumListSource.Forum -> ThreadListQuery(
            fid = source.fid,
            sortByPostTime = settings.isSortByPostTime(source.fid),
            typeId = if (source.fid == BUY_AND_SELL_FID) bsTypeId else null,
        )
    }
}

/** 沿用旧首个普通帖作为锚点。被顶起的旧帖、置顶和已读帖不计入本批。 */
internal fun topNewThreadTids(previous: List<ThreadListItem>, updated: List<ThreadListItem>): Set<String> {
    if (previous.isEmpty() || updated.isEmpty()) return emptySet()
    val previousTids = previous.mapTo(HashSet(previous.size)) { it.tid }
    val anchor = previous.firstOrNull { !it.summary.isSticky }?.tid
    return buildSet {
        for (item in updated) {
            if (item.summary.isSticky) continue
            if (item.tid == anchor) break
            if (!item.isVisited && item.tid !in previousTids) add(item.tid)
        }
    }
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
