package net.jejer.hipda.data.threadlist

import java.io.IOException
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.jejer.hipda.data.auth.AuthRepository
import net.jejer.hipda.data.auth.AuthRequiredReason
import net.jejer.hipda.data.auth.ForumHtmlResponse
import net.jejer.hipda.data.auth.ForumHttpClient
import net.jejer.hipda.data.auth.isGuestAuthRequiredMessage
import net.jejer.hipda.data.local.BrowseHistoryDao
import net.jejer.hipda.data.message.NotifyRepository
import net.jejer.hipda.data.message.UnreadRevision
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.BlacklistDisplayMode
import net.jejer.hipda.data.settings.SettingsRepository
import net.jejer.hipda.data.user.BlacklistRepository
import net.jejer.hipda.parser.common.DiscuzPageMeta
import net.jejer.hipda.parser.common.DiscuzSessionInfo
import net.jejer.hipda.parser.common.DiscuzUrlHelper
import net.jejer.hipda.parser.common.PromptCounts
import net.jejer.hipda.parser.threadlist.ThreadListPage
import net.jejer.hipda.parser.threadlist.ThreadListParser
import net.jejer.hipda.parser.threadlist.ThreadSummary

@Singleton
class DefaultThreadListRepository @Inject constructor(
    private val forumHttpClient: ForumHttpClient,
    private val authRepository: AuthRepository,
    private val settingsRepository: SettingsRepository,
    private val blacklistRepository: BlacklistRepository,
    private val browseHistoryDao: BrowseHistoryDao,
    private val notifyRepository: NotifyRepository,
) : ThreadListRepository {

    // 切服、切号时整组更换缓存及互斥锁。旧请求即使迟到，也只能访问已脱离的旧实例。
    private class ListCache(val server: String, val uid: String?) {
        private val entries = LinkedHashMap<ThreadListQuery, QueryCacheEntry>(MAX_LIST_CACHE_ENTRIES, 0.75f, true)

        // 观察者与进行中的请求共用同一条目。清理时不能拆开它们的状态流和互斥锁。
        private suspend fun <T> withEntry(query: ThreadListQuery, block: suspend (QueryCacheEntry) -> T): T {
            val entry = synchronized(this) {
                entries.getOrPut(query) { QueryCacheEntry(server) }.also {
                    it.users++
                    trim(MAX_LIST_CACHE_ENTRIES)
                }
            }
            return try {
                block(entry)
            } finally {
                synchronized(this) {
                    entry.users--
                    trim(MAX_LIST_CACHE_ENTRIES)
                }
            }
        }

        fun observe(query: ThreadListQuery): Flow<RawThreadListCache> = flow {
            withEntry(query) { emitAll(it.state) }
        }

        suspend fun <T> withLockedEntry(query: ThreadListQuery, block: suspend (QueryCacheEntry) -> T): T =
            withEntry(query) { entry -> entry.mutex.withLock { block(entry) } }

        @Synchronized
        fun trim(limit: Int) {
            if (entries.size <= limit) return
            val iterator = entries.values.iterator()
            while (entries.size > limit && iterator.hasNext()) {
                if (iterator.next().users == 0) iterator.remove()
            }
        }
    }

    @Synchronized
    fun trimMemory() {
        activeCache?.trim(0)
    }

    private val liveSettings = settingsRepository.settings as? StateFlow<AppSettings>
    private var activeCache: ListCache? = null

    @Synchronized
    private fun cacheFor(observedServer: String): ListCache {
        // 热流的收集通知可能晚于新请求，始终以当前值为准。
        val server = liveSettings?.value?.threadListServer ?: observedServer
        val uid = authRepository.currentAccount.value?.uid
        return activeCache?.takeIf { it.server == server && it.uid == uid }
            ?: ListCache(server, uid).also { activeCache = it }
    }

    private suspend fun currentCache(): ListCache =
        cacheFor((liveSettings?.value ?: settingsRepository.settings.first()).threadListServer)

    private suspend fun ListCache.ensureCurrent() {
        currentCoroutineContext().ensureActive()
        if (this !== currentCache()) throw CancellationException("Forum or account changed")
    }

    private val caches = combine(
        settingsRepository.settings.map { it.threadListServer }.distinctUntilChanged(),
        authRepository.currentAccount.map { it?.uid }.distinctUntilChanged(),
    ) { server, _ -> cacheFor(server) }.distinctUntilChanged()

    private val showStickyFlow: Flow<Boolean> = settingsRepository.settings
        .map { it.showStickyThreads }
        .distinctUntilChanged()

    private val hideBlockedFlow: Flow<Boolean> = settingsRepository.settings
        .map { it.blacklistDisplayMode == BlacklistDisplayMode.HIDE }
        .distinctUntilChanged()

    private val readRepliesFlow = browseHistoryDao.observeReadStates()
        .map { history -> history.associate { it.tid.trim() to it.lastReadReplies } }
        .distinctUntilChanged()

    override suspend fun loadPage(
        query: ThreadListQuery,
        startPage: Int,
        existingTids: Set<String>,
        minVisibleItems: Int,
        maxAutoBackfillPages: Int,
        priority: AccessPriority,
    ): ThreadListLoadResult {
        val validated = validateInputs(
            query = query,
            startPage = startPage,
            minVisibleItems = minVisibleItems,
            maxAutoBackfillPages = maxAutoBackfillPages,
        ) ?: return invalidInputError(query, startPage, minVisibleItems, maxAutoBackfillPages)

        return loadPageInternal(
            cache = currentCache(),
            query = validated.canonicalQuery,
            normalizedTypeId = validated.normalizedTypeId,
            startPage = startPage,
            existingTids = existingTids,
            minVisibleItems = minVisibleItems,
            maxAutoBackfillPages = maxAutoBackfillPages,
            priority = priority,
        )
    }

    override suspend fun refresh(
        query: ThreadListQuery,
        minVisibleItems: Int,
        maxAutoBackfillPages: Int,
        priority: AccessPriority,
    ) = loadCached(query, minVisibleItems, maxAutoBackfillPages, priority, append = false)

    override suspend fun loadMore(
        query: ThreadListQuery,
        minVisibleItems: Int,
        maxAutoBackfillPages: Int,
        priority: AccessPriority,
    ) = loadCached(query, minVisibleItems, maxAutoBackfillPages, priority, append = true)

    private suspend fun loadCached(
        query: ThreadListQuery,
        minVisibleItems: Int,
        maxAutoBackfillPages: Int,
        priority: AccessPriority,
        append: Boolean,
    ): ThreadListLoadResult {
        val validated = validateInputs(
            query = query,
            startPage = 1,
            minVisibleItems = minVisibleItems,
            maxAutoBackfillPages = maxAutoBackfillPages,
        ) ?: return invalidInputError(query, 1, minVisibleItems, maxAutoBackfillPages)

        val cache = currentCache()
        return cache.withLockedEntry(validated.canonicalQuery) { entry ->
            cache.ensureCurrent()
            val current = entry.state.value
            if (append && current.fetchedPage > 0 && !current.hasMore) {
                val settings = settingsRepository.settings.first()
                val resolvedSort = validated.canonicalQuery.sortByPostTime
                    ?: settings.isSortByPostTime(validated.canonicalQuery.fid)
                return@withLockedEntry ThreadListBatchResult(
                    query = validated.canonicalQuery,
                    resolvedSortByPostTime = resolvedSort,
                    rawThreads = emptyList(),
                    items = emptyList(),
                    fetchedPage = current.fetchedPage,
                    lastPage = current.lastPage,
                    hasMore = false,
                    pagesFetchedInBatch = 0,
                    meta = current.meta ?: EMPTY_PAGE_META,
                    stopReason = current.stopReason ?: ThreadListBackfillStopReason.REACHED_LAST_PAGE,
                )
            }

            val startPage = if (append) current.fetchedPage + 1 else 1
            val existingTids = if (startPage == 1) {
                emptySet()
            } else {
                current.rawThreads.mapTo(LinkedHashSet(current.rawThreads.size)) { it.tid }
            }

            entry.state.update {
                if (startPage == 1) {
                    it.copy(isLoading = true, isLoadingMore = false, error = null)
                } else {
                    it.copy(isLoadingMore = true, error = null)
                }
            }
            try {
                val result = loadPageInternal(
                    cache = cache,
                    query = validated.canonicalQuery,
                    normalizedTypeId = validated.normalizedTypeId,
                    startPage = startPage,
                    existingTids = existingTids,
                    minVisibleItems = minVisibleItems,
                    maxAutoBackfillPages = maxAutoBackfillPages,
                    priority = priority,
                )
                cache.ensureCurrent()
                when (result) {
                    is ThreadListBatchResult -> {
                        val mergedRaw = if (startPage == 1) {
                            result.rawThreads
                        } else {
                            current.rawThreads + result.rawThreads
                        }
                        entry.state.value = RawThreadListCache(
                            forumServer = cache.server,
                            rawThreads = mergedRaw,
                            fetchedPage = result.fetchedPage,
                            lastPage = result.lastPage,
                            hasMore = result.hasMore,
                            pagesFetchedInBatch = result.pagesFetchedInBatch,
                            meta = result.meta,
                            isLoading = false,
                            isLoadingMore = false,
                            error = result.partialError,
                            stopReason = result.stopReason,
                        )
                    }

                    is ThreadListError -> {
                        entry.state.update {
                            it.copy(isLoading = false, isLoadingMore = false, error = result, refreshError = startPage == 1)
                        }
                    }
                }
                result
            } finally {
                entry.state.update {
                    if (it.isLoading || it.isLoadingMore) {
                        it.copy(isLoading = false, isLoadingMore = false)
                    } else {
                        it
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeThreadList(query: ThreadListQuery): Flow<ThreadListLoadState> {
        val canonical = canonicalizeQuery(query)
        return combine(
            caches.flatMapLatest { cache -> cache.observe(canonical) },
            showStickyFlow,
            hideBlockedFlow,
            blacklistRepository.blockedUsernames,
            readRepliesFlow,
        ) { cached, showSticky, hideBlocked, blocked, visited ->
            ThreadListLoadState(
                query = canonical,
                forumServer = cached.forumServer,
                items = filterAndMapThreads(
                    rawThreads = cached.rawThreads,
                    showStickyThreads = showSticky,
                    blockedUsernames = blocked,
                    readReplies = visited,
                    hideBlocked = hideBlocked,
                ),
                fetchedPage = cached.fetchedPage,
                lastPage = cached.lastPage,
                hasMore = cached.hasMore,
                pagesFetchedInBatch = cached.pagesFetchedInBatch,
                meta = cached.meta,
                isLoading = cached.isLoading,
                isLoadingMore = cached.isLoadingMore,
                error = cached.error,
                refreshError = cached.error != null && cached.refreshError,
                stopReason = cached.stopReason,
            )
        }.distinctUntilChanged()
    }

    override fun observeFiltered(rawThreads: Flow<List<ThreadSummary>>): Flow<List<ThreadListItem>> =
        observeFilteredBatches(rawThreads).map { it.items }.distinctUntilChanged()

    override fun observeFilteredBatches(rawThreads: Flow<List<ThreadSummary>>): Flow<FilteredThreadBatch> =
        combine(
            rawThreads,
            showStickyFlow,
            hideBlockedFlow,
            blacklistRepository.blockedUsernames,
            readRepliesFlow,
        ) { threads, showSticky, hideBlocked, blocked, visited ->
            val items = filterAndMapThreads(
                rawThreads = threads,
                showStickyThreads = showSticky,
                blockedUsernames = blocked,
                readReplies = visited,
                hideBlocked = hideBlocked,
            )
            FilteredThreadBatch(threads, items)
        }.distinctUntilChanged()

    private suspend fun loadPageInternal(
        cache: ListCache,
        query: ThreadListQuery,
        normalizedTypeId: String?,
        startPage: Int,
        existingTids: Set<String>,
        minVisibleItems: Int,
        maxAutoBackfillPages: Int,
        priority: AccessPriority,
    ): ThreadListLoadResult = coroutineScope {
        val initialSettings = liveSettings?.value ?: settingsRepository.settings.first()
        val resolvedSortByPostTime = query.sortByPostTime ?: initialSettings.isSortByPostTime(query.fid)
        val showStickyThreads = initialSettings.showStickyThreads
        val hideBlocked = initialSettings.blacklistDisplayMode == BlacklistDisplayMode.HIDE
        val avatarBaseUrl = DiscuzUrlHelper.avatarBaseUrl(cache.server)
        val blockedUsernames = blacklistRepository.blockedUsernames.value
        // 阅读记录只参与行数据组装，与首个 HTTP 请求并行，补页时继续复用同一份结果。
        val readStates = async(Dispatchers.Default) { readRepliesFlow.first() }

        val seenTids = existingTids.mapNotNullTo(LinkedHashSet()) { it.trim().takeIf(String::isNotEmpty) }
        val collectedRawThreads = mutableListOf<ThreadSummary>()
        val collectedVisibleItems = mutableListOf<ThreadListItem>()

        var currentPage = startPage
        var fetchedPage = startPage - 1
        var lastPage = startPage
        var pagesFetchedInBatch = 0
        var lastMeta: DiscuzPageMeta? = null
        var verifiedForumId: Int? = null
        var stopReason = ThreadListBackfillStopReason.TARGET_REACHED
        var partialError: ThreadListError? = null

        while (pagesFetchedInBatch < maxAutoBackfillPages) {
            val relativePath = buildThreadListPath(
                hotPeriod = query.hotPeriod,
                fid = query.fid,
                page = currentPage,
                typeId = normalizedTypeId,
                sortByPostTime = resolvedSortByPostTime,
            )
            cache.ensureCurrent()
            val unreadRevision = notifyRepository.unreadRevision()
            val response = try {
                forumHttpClient.getHtml(
                    relativePath = relativePath,
                    priority = priority,
                    requireAuth = cache.uid != null,
                )
            } catch (e: IOException) {
                cache.ensureCurrent()
                val error = mapThreadListIoException(e)
                if (pagesFetchedInBatch > 0 && collectedVisibleItems.isNotEmpty()) {
                    partialError = error
                    stopReason = ThreadListBackfillStopReason.PARTIAL_ERROR
                    break
                }
                readStates.cancel()
                return@coroutineScope error
            }

            val (parsed, matchesQuery) = response.parseDocument { doc, meta ->
                val matches = query.hotPeriod == null || (
                    doc.select("a.order_active").any { it.text().trim() == "热门" || it.attr("href").contains("orderby=heats") } &&
                        doc.select("li.current").any { it.text().trim() == query.hotPeriod.siteLabel }
                    )
                val page = ThreadListParser.parse(doc, avatarBaseUrl, meta)
                if (pagesFetchedInBatch == 0 && meta.session.isLoggedIn && meta.errorMessage == null &&
                    response.url.substringBefore('?').endsWith("forumdisplay.php") &&
                    (page.hasThreadRows || doc.getElementById("threadlist") != null)
                ) {
                    verifiedForumId = DiscuzUrlHelper.extractQueryParam(response.url, "fid")?.toIntOrNull()
                }
                page to matches
            }
            cache.ensureCurrent()
            val pageError = classifyPageError(response, parsed)
                ?: if (!matchesQuery) ThreadListError.SiteError("论坛未返回所选时段的热帖，请重试") else null
            if (pageError != null) {
                if (pagesFetchedInBatch > 0 && collectedVisibleItems.isNotEmpty()) {
                    partialError = pageError
                    stopReason = ThreadListBackfillStopReason.PARTIAL_ERROR
                    break
                }
                readStates.cancel()
                return@coroutineScope pageError
            }
            syncUnreadFromPageMeta(cache.uid, parsed.meta, unreadRevision)

            pagesFetchedInBatch++
            fetchedPage = currentPage
            lastPage = parsed.lastPage
            lastMeta = parsed.meta

            if (!parsed.hasThreadRows || parsed.threads.isEmpty()) {
                readStates.cancel()
                stopReason = ThreadListBackfillStopReason.EMPTY_PAGE
                break
            }

            val readReplies = readStates.await()
            val receivedOn = LocalDate.now()
            for (raw in parsed.threads) {
                val summary = raw.uniqueThread(seenTids)?.withAbsoluteDates(receivedOn) ?: continue
                collectedRawThreads.add(summary)
                summary.visibleItem(showStickyThreads, blockedUsernames, readReplies, hideBlocked)?.let(collectedVisibleItems::add)
            }

            if (collectedVisibleItems.size >= minVisibleItems) {
                stopReason = ThreadListBackfillStopReason.TARGET_REACHED
                break
            }

            if (currentPage >= parsed.lastPage) {
                stopReason = ThreadListBackfillStopReason.REACHED_LAST_PAGE
                break
            }

            if (pagesFetchedInBatch >= maxAutoBackfillPages) {
                stopReason = ThreadListBackfillStopReason.SAFETY_LIMIT_REACHED
                break
            }

            currentPage++
        }

        val hasMore = when (stopReason) {
            ThreadListBackfillStopReason.REACHED_LAST_PAGE,
            ThreadListBackfillStopReason.EMPTY_PAGE,
            -> false

            ThreadListBackfillStopReason.TARGET_REACHED,
            ThreadListBackfillStopReason.SAFETY_LIMIT_REACHED,
            ThreadListBackfillStopReason.PARTIAL_ERROR,
            -> fetchedPage < lastPage
        }

        cache.ensureCurrent()
        ThreadListBatchResult(
            query = query,
            resolvedSortByPostTime = resolvedSortByPostTime,
            rawThreads = collectedRawThreads,
            items = collectedVisibleItems,
            fetchedPage = fetchedPage,
            lastPage = lastPage,
            hasMore = hasMore,
            pagesFetchedInBatch = pagesFetchedInBatch,
            meta = lastMeta ?: EMPTY_PAGE_META,
            stopReason = stopReason,
            partialError = partialError,
            verifiedForumId = verifiedForumId,
        )
    }

    private fun syncUnreadFromPageMeta(accountUidAtStart: String?, meta: DiscuzPageMeta, revision: UnreadRevision?) {
        if (accountUidAtStart != null && authRepository.currentAccount.value?.uid == accountUidAtStart &&
            meta.session.isLoggedIn && (meta.session.uid == null || meta.session.uid == accountUidAtStart)
        ) notifyRepository.updateFromPageMeta(meta.promptCounts, revision, meta.hasCompleteNotifyCounts)
    }

    private fun classifyPageError(
        response: ForumHtmlResponse,
        parsed: ThreadListPage,
    ): ThreadListError? {
        val siteError = parsed.meta.errorMessage
        if (siteError != null) {
            val trimmed = siteError.trim()
            if (!parsed.meta.session.isLoggedIn && isGuestAuthRequiredMessage(trimmed)) {
                return ThreadListError.AuthRequired(
                    reason = AuthRequiredReason.NOT_LOGGED_IN,
                    message = trimmed.ifEmpty { "需要登录后查看该版块" },
                )
            }
            return ThreadListError.SiteError(trimmed.ifEmpty { "加载帖子列表失败" })
        }

        if (!parsed.meta.session.isLoggedIn && !parsed.hasThreadRows && parsed.threads.isEmpty()) {
            if (response.isLoginRedirectOrFormPage()) {
                return ThreadListError.AuthRequired(
                    reason = AuthRequiredReason.NOT_LOGGED_IN,
                    message = "需要登录后查看该版块",
                )
            }
        }
        return null
    }

    private data class ValidatedInputs(
        val canonicalQuery: ThreadListQuery,
        val normalizedTypeId: String?,
    )

    private class QueryCacheEntry(server: String) {
        var users = 0
        val mutex = Mutex()
        val state = MutableStateFlow(RawThreadListCache(forumServer = server))
    }

    private data class RawThreadListCache(
        val forumServer: String,
        val rawThreads: List<ThreadSummary> = emptyList(),
        val fetchedPage: Int = 0,
        val lastPage: Int = 0,
        val hasMore: Boolean = false,
        val pagesFetchedInBatch: Int = 0,
        val meta: DiscuzPageMeta? = null,
        val isLoading: Boolean = false,
        val isLoadingMore: Boolean = false,
        val error: ThreadListError? = null,
        val refreshError: Boolean = false,
        val stopReason: ThreadListBackfillStopReason? = null,
    )

    internal companion object {
        private const val MAX_LIST_CACHE_ENTRIES = 24
        private const val THREAD_LIST_PATH_PREFIX = "forumdisplay.php?fid="

        private val EMPTY_PAGE_META = DiscuzPageMeta(
            session = DiscuzSessionInfo(isLoggedIn = false, uid = null, username = null),
            formhash = null,
            errorMessage = null,
            promptCounts = PromptCounts(),
        )

        private fun canonicalizeQuery(query: ThreadListQuery): ThreadListQuery =
            query.copy(typeId = query.typeId?.trim()?.takeIf { it.isNotEmpty() })

        private fun validateInputs(
            query: ThreadListQuery,
            startPage: Int,
            minVisibleItems: Int,
            maxAutoBackfillPages: Int,
        ): ValidatedInputs? {
            if (query.fid <= 0 || startPage < 1 || minVisibleItems < 1 || maxAutoBackfillPages < 1) {
                return null
            }
            val rawTypeId = query.typeId?.trim()?.takeIf { it.isNotEmpty() }
            if (rawTypeId != null && !isValidThreadId(rawTypeId)) {
                return null
            }
            return ValidatedInputs(
                canonicalQuery = query.copy(typeId = rawTypeId),
                normalizedTypeId = rawTypeId,
            )
        }

        private fun invalidInputError(
            query: ThreadListQuery,
            startPage: Int,
            minVisibleItems: Int,
            maxAutoBackfillPages: Int,
        ): ThreadListError.InvalidInput = when {
            query.fid <= 0 -> ThreadListError.InvalidInput("版块 ID 无效")
            startPage < 1 -> ThreadListError.InvalidInput("页码必须大于等于 1")
            minVisibleItems < 1 -> ThreadListError.InvalidInput("每批最少可见条数必须大于等于 1")
            maxAutoBackfillPages < 1 -> ThreadListError.InvalidInput("自动补页上限必须大于等于 1")
            else -> ThreadListError.InvalidInput("主题分类 ID 无效")
        }

        internal fun isValidThreadId(id: String?): Boolean {
            val trimmed = id?.trim() ?: return false
            return DiscuzUrlHelper.isValidId(trimmed) && trimmed.all { it in '0'..'9' }
        }

        private fun ThreadSummary.uniqueThread(seenTids: MutableSet<String>): ThreadSummary? {
            val id = tid.trim()
            if (!isValidThreadId(id) || !seenTids.add(id)) return null
            return if (id == tid) this else copy(tid = id)
        }

        private fun ThreadSummary.visibleItem(
            showStickyThreads: Boolean,
            blockedUsernames: Set<String>,
            readReplies: Map<String, Int?>,
            hideBlocked: Boolean,
        ): ThreadListItem? {
            if (!showStickyThreads && isSticky) return null
            val blocked = blockedUsernames.isNotEmpty() && author.trim().let { it.isNotEmpty() && it in blockedUsernames }
            if (blocked && hideBlocked) return null
            return ThreadListItem(
                summary = this,
                isVisited = tid in readReplies,
                lastReadReplies = readReplies[tid],
                isAuthorBlocked = blocked,
            )
        }

        internal fun filterAndMapThreads(
            rawThreads: List<ThreadSummary>,
            showStickyThreads: Boolean,
            blockedUsernames: Set<String>,
            readReplies: Map<String, Int?>,
            hideBlocked: Boolean = true,
        ): List<ThreadListItem> {
            if (rawThreads.isEmpty()) return emptyList()
            val seenTids = HashSet<String>(rawThreads.size)
            return buildList(rawThreads.size) {
                for (raw in rawThreads) {
                    val summary = raw.uniqueThread(seenTids) ?: continue
                    summary.visibleItem(showStickyThreads, blockedUsernames, readReplies, hideBlocked)?.let(::add)
                }
            }
        }

        internal fun buildThreadListPath(
            fid: Int,
            page: Int,
            typeId: String?,
            sortByPostTime: Boolean,
            hotPeriod: HotPeriod?,
        ): String = buildString {
            append(THREAD_LIST_PATH_PREFIX)
            append(fid)
            if (hotPeriod != null) append("&orderby=heats&filter=").append(hotPeriod.hours * 3600)
            if (hotPeriod == null || page > 1) append("&page=").append(page)
            if (!typeId.isNullOrBlank()) {
                append("&filter=type&typeid=")
                append(typeId.trim())
            }
            if (sortByPostTime) {
                append("&orderby=dateline")
            }
        }
    }
}
