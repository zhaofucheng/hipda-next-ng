package net.jejer.hipda.feature.search

import net.jejer.hipda.ui.shell.ForumMetadataRegistry
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.jejer.hipda.data.auth.AuthRepository
import net.jejer.hipda.data.network.access.*
import net.jejer.hipda.data.search.*
import net.jejer.hipda.data.settings.*
import net.jejer.hipda.data.user.BlacklistRepository
import net.jejer.hipda.feature.common.*
import net.jejer.hipda.feature.mine.*
import net.jejer.hipda.parser.search.SearchItem

enum class SearchFilterPanel { Forum, Filter }

/** 单次删除最近搜索生成的独立撤销令牌（按前驱锚点与原序秩恢复，不依赖裸下标）。 */
@Immutable
data class SearchHistoryUndoToken(val id: Long, val query: String, val anchorQuery: String?)

@Immutable
data class SearchUiState(
    val query: String = "",
    val author: String = "",
    val selectedForumId: Int? = null,
    val fullText: Boolean = false,
    val sortOrder: SearchSortOrder = SearchSortOrder.LAST_POST,
    val timeRange: SearchTimeRange = SearchTimeRange.ALL,
    val digestOnly: Boolean = false,
    val expandedPanel: SearchFilterPanel? = null,
    val resolvedLink: ResolvedForumLink? = null,
    val forumServer: String = AppSettings.DEFAULT_FORUM_SERVER,
    val followedForums: List<Int> = AppSettings.DEFAULT_FOLLOWED_FORUMS,
    val recentHistory: List<String> = emptyList(),
    val hasSubmitted: Boolean = false,
    val submittedQuery: String? = null,
    val submittedAuthor: String? = null,
    val searchId: String? = null,
    val totalCount: Int? = null,
    val isTruncatedTo1000: Boolean = false,
    val results: PagedTabState<SearchItem> = PagedTabState(),
    val challengeState: ChallengeState = ChallengeState.Idle,
    val blockedUsernames: Set<String> = emptySet(),
    val blacklistDisplayMode: BlacklistDisplayMode = BlacklistDisplayMode.MARK,
    val sessionGeneration: Long = 0,
) {
    val activeAdvancedFilterCount: Int
        get() {
            var count = 0
            if (timeRange != SearchTimeRange.ALL) count++
            if (author.isNotBlank()) count++
            if (!fullText) {
                if (sortOrder != SearchSortOrder.LAST_POST) count++
                if (digestOnly) count++
            }
            return count
        }

    val hasActiveFilters: Boolean
        get() = selectedForumId != null || activeAdvancedFilterCount > 0
}

sealed interface SearchSnackbarEvent {
    data class HistoryDeleted(val token: SearchHistoryUndoToken) : SearchSnackbarEvent
    data class HistoryCleared(val id: Long, val snapshot: List<String>) : SearchSnackbarEvent
    data class RefreshError(val id: Long, val error: UiError) : SearchSnackbarEvent
}

/** 搜索页 ViewModel：实时站内链接识别、基于撤销令牌的最近搜索恢复、标题/全文切换、紧凑筛选与分页加载。 */
class SearchViewModel(
    private val searchRepository: SearchRepository,
    settingsRepository: SettingsRepository,
    private val authRepository: AuthRepository,
    siteAccessGateway: SiteAccessGateway,
    blacklistRepository: BlacklistRepository? = null,
) : ViewModel() {

    private val state = MutableStateFlow(SearchUiState())
    private val _snackbarEvents = MutableSharedFlow<SearchSnackbarEvent>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val historyMutex = Mutex()
    private val historyRanks = HashMap<String, Int>()
    private val undoManager = UndoTokenManager<SearchHistoryUndoToken>()
    private var latestHistory: List<String> = emptyList()
    private var activeJob: Job? = null
    private var requestGen = 0L
    private var sessionUid = authRepository.currentAccount.value?.uid

    val snackbarEvents: SharedFlow<SearchSnackbarEvent> = _snackbarEvents.asSharedFlow()

    private val blockedFlow: StateFlow<Set<String>> = blacklistRepository?.blockedUsernames
        ?: MutableStateFlow(emptySet())

    val uiState: StateFlow<SearchUiState> = combine(
        state, searchRepository.searchHistory, settingsRepository.settings, siteAccessGateway.challengeState, blockedFlow,
    ) { s, history, settings, challenge, blocked ->
        syncHistoryRanks(history)
        latestHistory = history
        val filteredResults = if (settings.blacklistDisplayMode == BlacklistDisplayMode.HIDE && blocked.isNotEmpty()) {
            s.results.copy(items = s.results.items.filterNot { item -> item.author?.trim() in blocked })
        } else {
            s.results
        }
        s.copy(
            resolvedLink = resolveAllowedForumLink(s.query, settings.forumServer),
            forumServer = settings.forumServer,
            followedForums = ForumMetadataRegistry.followed(settings, authRepository.currentAccount.value?.uid),
            recentHistory = history,
            challengeState = challenge,
            results = filteredResults,
            blockedUsernames = blocked,
            blacklistDisplayMode = settings.blacklistDisplayMode,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L, replayExpirationMillis = 0), SearchUiState())

    init {
        viewModelScope.observeAuthSession(authRepository) { uid ->
            val previous = sessionUid
            sessionUid = uid
            val retryLogin = uid != null && (previous == null || previous == uid) &&
                state.value.hasSubmitted && state.value.results.error?.action == UiErrorAction.Login
            when {
                retryLogin -> executeRequest(1, append = false, isRefresh = false, priority = AccessPriority.UserBlocking)
                previous != uid -> resetToInitialState(clearInput = true)
            }
        }
    }

    fun onQueryChange(newQuery: String) {
        state.update { it.copy(query = newQuery) }
        if (newQuery.isBlank() && state.value.author.isBlank() && state.value.hasSubmitted) resetToInitialState()
    }

    fun clearQuery() {
        state.update { it.copy(query = "") }
        if (state.value.author.isBlank()) resetToInitialState()
    }

    fun togglePanel(panel: SearchFilterPanel) =
        state.update { it.copy(expandedPanel = if (it.expandedPanel == panel) null else panel) }

    fun closePanel() =
        state.update { it.copy(expandedPanel = null) }

    fun selectForum(fid: Int?) {
        state.update { it.copy(selectedForumId = fid, expandedPanel = null) }
        if (state.value.hasSubmitted) submitSearch()
    }

    fun selectFullText(fullText: Boolean) {
        if (state.value.fullText == fullText) return
        state.update { it.copy(fullText = fullText) }
        if (state.value.hasSubmitted) {
            submitSearch()
        }
    }

    fun switchToFullTextAndSearch() {
        state.update { it.copy(fullText = true, expandedPanel = null) }
        submitSearch()
    }

    fun selectSortOrder(sortOrder: SearchSortOrder) {
        state.update { it.copy(sortOrder = sortOrder) }
        if (state.value.hasSubmitted && !state.value.fullText) submitSearch()
    }

    fun selectTimeRange(timeRange: SearchTimeRange) {
        state.update { it.copy(timeRange = timeRange) }
        if (state.value.hasSubmitted) submitSearch()
    }

    fun toggleDigestOnly() {
        state.update { it.copy(digestOnly = !it.digestOnly) }
        if (state.value.hasSubmitted && !state.value.fullText) submitSearch()
    }

    fun onAuthorChange(author: String) {
        state.update { it.copy(author = author) }
        if (author.isBlank() && state.value.query.isBlank() && state.value.hasSubmitted) resetToInitialState()
    }

    fun submitHistoryQuery(historyQuery: String) {
        state.update { it.copy(query = historyQuery, expandedPanel = null) }
        submitSearch()
    }

    fun submitSearch(priority: AccessPriority = AccessPriority.UserBlocking) {
        if (state.value.query.isBlank() && state.value.author.isBlank()) return
        state.update { it.copy(expandedPanel = null, submittedQuery = it.query, submittedAuthor = it.author) }
        executeRequest(1, append = false, isRefresh = false, priority = priority)
    }

    fun refresh(priority: AccessPriority = AccessPriority.UserBlocking) {
        val s = state.value
        if (s.hasSubmitted) {
            executeRequest(1, append = false, isRefresh = s.results.items.isNotEmpty(), priority = priority)
        }
    }

    fun loadMore(priority: AccessPriority = AccessPriority.UserBlocking) {
        val s = state.value
        val r = s.results
        if (s.hasSubmitted && !r.isLoading && !r.isRefreshing && !r.isLoadingMore && r.hasMore) {
            executeRequest(r.page + 1, append = true, isRefresh = false, priority = priority)
        }
    }

    fun retry(priority: AccessPriority = AccessPriority.UserBlocking) {
        val s = state.value
        if (!s.hasSubmitted) return
        if (s.results.error != null && s.results.hasMore) loadMore(priority)
        else executeRequest(1, append = false, isRefresh = false, priority = priority)
    }

    fun clearAdvancedFilters() {
        state.update {
            it.copy(
                sortOrder = SearchSortOrder.LAST_POST,
                timeRange = SearchTimeRange.ALL,
                digestOnly = false,
                author = "",
            )
        }
        val s = state.value
        if (s.hasSubmitted) {
            if (s.query.isNotBlank()) submitSearch() else resetToInitialState()
        }
    }

    fun clearFiltersAndRetry() {
        state.update {
            it.copy(
                selectedForumId = null,
                sortOrder = SearchSortOrder.LAST_POST,
                timeRange = SearchTimeRange.ALL,
                digestOnly = false,
                author = "",
                expandedPanel = null,
            )
        }
        if (state.value.query.isNotBlank()) submitSearch() else resetToInitialState()
    }

    fun deleteHistory(query: String) {
        val snapshot = latestHistory.ifEmpty { uiState.value.recentHistory }
        val idx = snapshot.indexOf(query).takeIf { it >= 0 } ?: return
        syncHistoryRanks(snapshot)
        latestHistory = snapshot.filterNot { it == query }
        val id = undoManager.nextId()
        val token = SearchHistoryUndoToken(id, query, if (idx > 0) snapshot[idx - 1] else null)
        undoManager.issue(token, id)
        _snackbarEvents.tryEmit(SearchSnackbarEvent.HistoryDeleted(token))
        viewModelScope.launch { historyMutex.withLock { searchRepository.removeSearchHistory(query) } }
    }

    fun clearAllHistory() {
        val snapshot = latestHistory.ifEmpty { uiState.value.recentHistory }
        if (snapshot.isEmpty()) return
        val id = undoManager.invalidate()
        latestHistory = emptyList()
        historyRanks.clear()
        _snackbarEvents.tryEmit(SearchSnackbarEvent.HistoryCleared(id, snapshot))
        viewModelScope.launch { historyMutex.withLock { searchRepository.clearSearchHistory() } }
    }

    fun undoClearAllHistory(snapshot: List<String>) {
        if (snapshot.isEmpty()) return
        latestHistory = snapshot
        viewModelScope.launch {
            historyMutex.withLock {
                snapshot.forEachIndexed { idx, q ->
                    searchRepository.restoreSearchHistory(q, idx)
                }
            }
        }
    }

    fun undoDeleteHistory(tokenId: Long) {
        val token = undoManager.consume(tokenId) ?: return
        val ranksSnapshot = HashMap(historyRanks)
        viewModelScope.launch {
            historyMutex.withLock {
                val restored = insertByAnchor(searchRepository.searchHistory.first(), token.query, token.anchorQuery, { it }, ranksSnapshot)
                latestHistory = restored
                searchRepository.restoreSearchHistory(token.query, restored.indexOf(token.query))
            }
        }
    }

    fun expireHistoryUndo(tokenId: Long) = undoManager.expire(tokenId)

    private fun syncHistoryRanks(history: List<String>) {
        if (!undoManager.hasActiveToken) {
            historyRanks.clear()
            history.forEachIndexed { i, q -> historyRanks[q] = i }
        } else {
            var nextRank = (historyRanks.values.maxOrNull() ?: -1) + 1
            history.forEach { q -> if (q !in historyRanks) historyRanks[q] = nextRank++ }
        }
    }

    private fun resetToInitialState(clearInput: Boolean = false) {
        activeJob?.cancel()
        requestGen++
        state.update {
            if (clearInput) return@update SearchUiState(sessionGeneration = it.sessionGeneration + 1)
            it.copy(
                hasSubmitted = false,
                submittedQuery = null,
                submittedAuthor = null,
                searchId = null,
                totalCount = null,
                isTruncatedTo1000 = false,
                results = PagedTabState(),
            )
        }
    }

    private fun executeRequest(page: Int, append: Boolean, isRefresh: Boolean, priority: AccessPriority) {
        val s = state.value
        // 没有 searchid 的页面也要按原条件翻页、刷新或重试，不能混入输入框中的草稿。
        val query = s.submittedQuery.orEmpty()
        val author = s.submittedAuthor.orEmpty()
        val reqSearchId = if (append) s.searchId else null
        val owner = authRepository.currentAccount.value?.uid
        if (owner != sessionUid) return
        activeJob?.cancel()
        val gen = ++requestGen
        state.update { cur ->
            cur.copy(
                hasSubmitted = true,
                totalCount = if (append || isRefresh) cur.totalCount else null,
                isTruncatedTo1000 = if (append || isRefresh) cur.isTruncatedTo1000 else false,
                results = (if (append || isRefresh) cur.results else PagedTabState()).markLoading(append, isRefresh),
            )
        }
        activeJob = viewModelScope.launch {
            val res = searchRepository.search(
                query = query,
                author = author,
                forumId = s.selectedForumId,
                fullText = s.fullText,
                page = page,
                searchId = reqSearchId,
                priority = priority,
                recordHistory = !append,
                sortOrder = s.sortOrder,
                timeRange = s.timeRange,
                digestOnly = s.digestOnly,
            )
            if (gen != requestGen || owner != authRepository.currentAccount.value?.uid) return@launch
            when (res) {
                is SearchResult.Success -> state.update { cur ->
                    val merged = (if (append) cur.results.items + res.items else res.items)
                        .distinctBy { "${it.tid.orEmpty()}:${it.pid.orEmpty()}:${it.title}" }
                    cur.copy(
                        hasSubmitted = true,
                        searchId = if (append) (res.searchId ?: cur.searchId) else res.searchId,
                        totalCount = if (append) (res.searchPage.totalCount ?: cur.totalCount) else res.searchPage.totalCount,
                        isTruncatedTo1000 = if (append) (res.searchPage.isTruncatedTo1000 || cur.isTruncatedTo1000) else res.searchPage.isTruncatedTo1000,
                        results = cur.results.markSuccess(merged, res.page, res.hasNextPage),
                    )
                }
                is SearchError -> {
                    val mapped = UiErrorMapper.map(res)
                    val cf = (res as? SearchError.ChallengeRequired)?.let { challengeKind(it.rejected) }
                    val keep = isRefresh && state.value.results.items.isNotEmpty()
                    state.update { it.copy(hasSubmitted = true, results = it.results.markError(keep, mapped, cf)) }
                    if (keep && res !is SearchError.AuthRequired) {
                        _snackbarEvents.tryEmit(SearchSnackbarEvent.RefreshError(undoManager.invalidate(), mapped))
                    }
                }
            }
        }
    }
}
