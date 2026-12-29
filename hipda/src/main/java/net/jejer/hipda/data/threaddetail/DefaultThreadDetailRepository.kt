package net.jejer.hipda.data.threaddetail

import net.jejer.hipda.data.auth.readForumHtml
import net.jejer.hipda.data.post.PostSendSession
import net.jejer.hipda.data.network.gbkFormBody
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.jejer.hipda.data.auth.AuthRepository
import net.jejer.hipda.data.auth.AuthRequiredReason
import net.jejer.hipda.data.auth.ForumHtmlResponse
import net.jejer.hipda.data.auth.ForumHttpClient
import net.jejer.hipda.data.local.BrowseHistoryDao
import net.jejer.hipda.data.local.BrowseHistoryEntity
import net.jejer.hipda.data.local.ReadingFilterMode
import net.jejer.hipda.data.local.ReadingPositionDao
import net.jejer.hipda.data.local.ReadingPositionEntity
import net.jejer.hipda.data.message.NotifyRepository
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.SettingsRepository
import net.jejer.hipda.data.user.BlacklistRepository
import net.jejer.hipda.di.ApplicationScope
import net.jejer.hipda.parser.common.DiscuzPageMeta
import net.jejer.hipda.parser.common.DiscuzTextDecoder
import net.jejer.hipda.parser.common.DiscuzUrlHelper
import net.jejer.hipda.parser.common.firstMatch
import net.jejer.hipda.parser.threaddetail.PostFloor
import net.jejer.hipda.parser.threaddetail.ThreadDetailPage
import net.jejer.hipda.parser.threaddetail.ThreadDetailParser
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser

@Singleton
class DefaultThreadDetailRepository internal constructor(
    private val forumHttpClient: ForumHttpClient,
    private val authRepository: AuthRepository,
    private val settingsRepository: SettingsRepository,
    private val blacklistRepository: BlacklistRepository,
    private val browseHistoryDao: BrowseHistoryDao,
    private val readingPositionDao: ReadingPositionDao,
    private val notifyRepository: NotifyRepository,
    private val clock: () -> Long,
    private val maxBrowseHistory: Int,
    private val prefetchScope: CoroutineScope,
) : ThreadDetailRepository {

    private data class PrefetchCacheKey(
        val accountUid: String?,
        val forumServer: String?,
        val tid: String,
        val page: Int,
    )

    private val liveSettings = settingsRepository.settings as? StateFlow<AppSettings>

    private fun prefetchKey(tid: String, page: Int = 1) = PrefetchCacheKey(
        authRepository.currentAccount.value?.uid, liveSettings?.value?.forumServer?.trim(), tid, page,
    )

    private fun PrefetchCacheKey.isCurrent() =
        accountUid == authRepository.currentAccount.value?.uid && forumServer == liveSettings?.value?.forumServer?.trim()

    private data class PrefetchCacheEntry(
        val result: ThreadDetailLoadResult.Success,
        val cachedAtMs: Long,
        val listFingerprint: String? = null,
        val fromPrefetch: Boolean = false,
        val digest: ThreadPreviewDigest? = null,
    )

    private val readingPositionMutex = Mutex()
    private var readingPositionWriteCount = 0
    private val readingPositionCacheLock = Any()
    private val readingPositionCache = object : LinkedHashMap<String, Any>(MAX_READING_POSITION_CACHE_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Any>?): Boolean =
            size > MAX_READING_POSITION_CACHE_ENTRIES
    }
    private val prefetchCacheLock = Any()
    private val inFlightPrefetches = ConcurrentHashMap<PrefetchCacheKey, InFlightPrefetch>()
    private val _prefetchedTids = MutableStateFlow<Set<String>>(emptySet())
    override val prefetchedTids: StateFlow<Set<String>> = _prefetchedTids.asStateFlow()
    private val _previewDigests = MutableStateFlow<Map<String, ThreadPreviewDigest>>(emptyMap())
    override val previewDigests: StateFlow<Map<String, ThreadPreviewDigest>> = _previewDigests.asStateFlow()

    private val prefetchCache = object : LinkedHashMap<PrefetchCacheKey, PrefetchCacheEntry>(MAX_PREFETCH_CACHE_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<PrefetchCacheKey, PrefetchCacheEntry>?): Boolean =
            size > MAX_PREFETCH_CACHE_ENTRIES
    }

    private fun pruneExpiredPrefetchEntriesLocked(nowMs: Long) {
        val it = prefetchCache.entries.iterator()
        while (it.hasNext()) {
            if (nowMs - it.next().value.cachedAtMs > PREFETCH_CACHE_MAX_AGE_MS) {
                it.remove()
            }
        }
    }

    private fun syncPrefetchedTidsLocked(nowMs: Long = clock()) {
        val tids = HashSet<String>(prefetchCache.size)
        val digests = HashMap<String, ThreadPreviewDigest>(prefetchCache.size)
        for ((k, v) in prefetchCache.entries) {
            if (k.isCurrent() && nowMs - v.cachedAtMs <= PREFETCH_CACHE_MAX_AGE_MS) {
                tids.add(k.tid)
                v.digest?.let { digests[k.tid] = it }
            }
        }
        _prefetchedTids.value = tids
        _previewDigests.value = digests
    }

    private fun isFingerprintCompatible(cachedFingerprint: String?, expectedFingerprint: String?): Boolean {
        if (expectedFingerprint.isNullOrBlank() || cachedFingerprint.isNullOrBlank()) return true
        return cachedFingerprint == expectedFingerprint
    }

    private fun putPage1CacheEntryLocked(
        key: PrefetchCacheKey,
        result: ThreadDetailLoadResult.Success,
        listFingerprint: String?,
        digest: ThreadPreviewDigest?,
        fromPrefetch: Boolean,
        pruneExpired: Boolean = true,
    ) {
        if (!key.isCurrent()) return
        val storedAt = clock()
        if (pruneExpired) pruneExpiredPrefetchEntriesLocked(storedAt)
        val resolvedFingerprint = listFingerprint ?: prefetchCache[key]?.listFingerprint
        prefetchCache[key] = PrefetchCacheEntry(
            result = if (result.verifiedTailSince == null) result else result.copy(verifiedTailSince = null),
            cachedAtMs = storedAt,
            listFingerprint = resolvedFingerprint,
            fromPrefetch = fromPrefetch,
            digest = digest,
        )
        syncPrefetchedTidsLocked(storedAt)
    }

    private fun storePage1Cache(
        key: PrefetchCacheKey,
        result: ThreadDetailLoadResult.Success,
        listFingerprint: String?,
        fromPrefetch: Boolean = false,
    ) {
        // 在锁外完成摘要提取，确保 prefetchCacheLock 持有时间维持亚毫秒级
        val computedDigest = extractThreadPreviewDigest(result.page)
        synchronized(prefetchCacheLock) {
            putPage1CacheEntryLocked(
                key = key,
                result = result,
                listFingerprint = listFingerprint,
                digest = computedDigest,
                fromPrefetch = fromPrefetch,
            )
        }
    }

    override fun scheduleRecordBrowseHistory(result: ThreadDetailLoadResult.Success, forumName: String?, replyCountAtOpen: Int?) {
        val resolvedForumName = forumName?.trim().orEmpty().ifEmpty { result.forumName.orEmpty() }
        scheduleBrowseHistoryRecord(
            parsed = result.page,
            filter = result.filter,
            verifiedTailSince = result.verifiedTailSince,
            replyCountAtOpen = replyCountAtOpen,
            forumName = resolvedForumName,
            fallbackOpAuthor = null,
        )
    }

    private fun scheduleBrowseHistoryRecord(
        parsed: ThreadDetailPage,
        filter: ThreadDetailFilter,
        forumName: String,
        fallbackOpAuthor: String?,
        replyCountAtOpen: Int? = null,
        verifiedTailSince: Long? = null,
    ) {
        // 在调用顺序中进入历史互斥队列，避免旧请求晚于新一轮确认落库。
        prefetchScope.launch(start = CoroutineStart.UNDISPATCHED) {
            runCatching {
                recordBrowseHistoryIfValid(
                    parsed = parsed,
                    filter = filter,
                    forumName = forumName,
                    fallbackOpAuthor = fallbackOpAuthor,
                    freshPage = false,
                    verifiedTailSince = verifiedTailSince,
                    replyCountAtOpen = replyCountAtOpen,
                )
            }
        }
    }

    init {
        require(maxBrowseHistory >= 1) { "maxBrowseHistory must be >= 1" }
        prefetchScope.launch(start = CoroutineStart.UNDISPATCHED) {
            authRepository.currentAccount
                .map { it?.uid }
                .distinctUntilChanged()
                .drop(1)
                .collect { invalidateMatching { !it.isCurrent() } }
        }
        prefetchScope.launch(start = CoroutineStart.UNDISPATCHED) {
            settingsRepository.settings
                .map { it.forumServer.trim() }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    // A delayed change notification must not cancel work started for the new site.
                    // Cold flows have no synchronous server snapshot, so invalidate all in that case.
                    invalidateMatching { liveSettings == null || !it.isCurrent() }
                }
        }
    }

    @Inject
    constructor(
        forumHttpClient: ForumHttpClient,
        authRepository: AuthRepository,
        settingsRepository: SettingsRepository,
        blacklistRepository: BlacklistRepository,
        browseHistoryDao: BrowseHistoryDao,
        readingPositionDao: ReadingPositionDao,
        notifyRepository: NotifyRepository,
        @ApplicationScope prefetchScope: CoroutineScope,
    ) : this(
        forumHttpClient = forumHttpClient,
        authRepository = authRepository,
        settingsRepository = settingsRepository,
        blacklistRepository = blacklistRepository,
        browseHistoryDao = browseHistoryDao,
        readingPositionDao = readingPositionDao,
        notifyRepository = notifyRepository,
        clock = System::currentTimeMillis,
        maxBrowseHistory = DEFAULT_MAX_BROWSE_HISTORY,
        prefetchScope = prefetchScope,
    )

    override suspend fun loadPage(
        tid: String,
        page: Int,
        filter: ThreadDetailFilter,
        recordHistory: Boolean,
        forumName: String?,
        priority: AccessPriority,
    ): ThreadDetailLoadResult = loadPageFresh(
        tid = tid,
        page = page,
        filter = filter,
        recordHistory = recordHistory,
        forumName = forumName,
        priority = priority,
        bypassCache = false,
        expectedFingerprint = null,
    )

    override suspend fun loadPageFresh(
        tid: String,
        page: Int,
        filter: ThreadDetailFilter,
        recordHistory: Boolean,
        forumName: String?,
        priority: AccessPriority,
        bypassCache: Boolean,
        expectedFingerprint: String?,
    ): ThreadDetailLoadResult {
        val normalizedTid = validatePositiveId(tid)
            ?: return ThreadDetailError.InvalidInput("主题 ID 无效")
        if (page < 1) {
            return ThreadDetailError.InvalidInput("页码必须大于等于 1")
        }

        val pageKey = prefetchKey(normalizedTid, page)
        if (filter == ThreadDetailFilter.All && page == 1 && !bypassCache) {
            // loadPage 仅消费尚未打开过的预取结果（消费后保留在缓存供 bindArgs 秒开与预取去重，但后续直接调用 loadPage 会走权威网络）
            val unconsumedPrefetch = consumePrefetch(pageKey, expectedFingerprint)
            if (unconsumedPrefetch != null) {
                val resolvedForumName = forumName?.trim().orEmpty().ifEmpty { unconsumedPrefetch.forumName.orEmpty() }
                if (recordHistory) {
                    scheduleBrowseHistoryRecord(
                        parsed = unconsumedPrefetch.page,
                        filter = ThreadDetailFilter.All,
                        forumName = resolvedForumName,
                        fallbackOpAuthor = null,
                    )
                }
                return unconsumedPrefetch.copy(
                    forumName = resolvedForumName.ifEmpty { unconsumedPrefetch.forumName },
                )
            }
        }

        val requireAuth = isSignedIn()
        var discoveredOpAuthor: String? = null
        val resolvedFilter: ThreadDetailFilter
        val authorIdParam: String?

        when (filter) {
            ThreadDetailFilter.All -> {
                resolvedFilter = ThreadDetailFilter.All
                authorIdParam = null
            }

            is ThreadDetailFilter.UserOnly -> {
                val normalizedUid = validatePositiveId(filter.uid)
                    ?: return ThreadDetailError.InvalidInput("作者用户 ID 无效")
                resolvedFilter = ThreadDetailFilter.UserOnly(uid = normalizedUid)
                authorIdParam = normalizedUid
            }

            is ThreadDetailFilter.AuthorOnly -> {
                val providedAuthorId = filter.authorId
                if (providedAuthorId != null) {
                    val normalizedAuthorId = validatePositiveId(providedAuthorId)
                        ?: return ThreadDetailError.InvalidInput("楼主用户 ID 无效")
                    resolvedFilter = ThreadDetailFilter.AuthorOnly(authorId = normalizedAuthorId)
                    authorIdParam = normalizedAuthorId
                } else {
                    when (val discovery = resolveThreadAuthorFromPage1(normalizedTid, requireAuth, priority)) {
                        is AuthorDiscoveryResult.Found -> {
                            resolvedFilter = ThreadDetailFilter.AuthorOnly(authorId = discovery.uid)
                            authorIdParam = discovery.uid
                            discoveredOpAuthor = discovery.authorName
                        }

                        is AuthorDiscoveryResult.Failed -> return discovery.error
                    }
                }
            }
        }

        val loaded = fetchAndParseThreadPage(
            relativePath = buildViewThreadPath(
                tid = normalizedTid,
                page = page,
                authorId = authorIdParam,
            ),
            tidHint = normalizedTid,
            filter = resolvedFilter,
            knownThreadAuthorId = (resolvedFilter as? ThreadDetailFilter.AuthorOnly)?.authorId,
            fallbackOpAuthor = discoveredOpAuthor,
            targetPostId = null,
            recordHistory = recordHistory,
            forumName = forumName,
            requireAuth = requireAuth,
            priority = priority,
        )
        if (loaded is ThreadDetailLoadResult.Success && resolvedFilter == ThreadDetailFilter.All && page == 1) {
            storePage1Cache(pageKey, loaded, expectedFingerprint)
        }
        return loaded
    }

    override suspend fun loadLastPage(
        tid: String,
        recordHistory: Boolean,
        forumName: String?,
        priority: AccessPriority,
    ): ThreadDetailLoadResult {
        val normalizedTid = validatePositiveId(tid)
            ?: return ThreadDetailError.InvalidInput("主题 ID 无效")
        invalidatePrefetchCache(normalizedTid)

        return fetchAndParseThreadPage(
            relativePath = "$LAST_POST_PATH_PREFIX$normalizedTid",
            tidHint = normalizedTid,
            filter = ThreadDetailFilter.All,
            knownThreadAuthorId = null,
            fallbackOpAuthor = null,
            targetPostId = null,
            recordHistory = recordHistory,
            forumName = forumName,
            requireAuth = isSignedIn(),
            priority = priority,
        )
    }

    override suspend fun resolveLastPost(tid: String): ThreadDetailLoadResult = resolvePostPage {
        loadLastPage(tid, recordHistory = false)
    }

    // 末楼和跨帖定位已经跟随重定向并解析了目标页。只保留最近一次解析，供详情页按 tid + pid 认领一次。
    private class ResolvedPostPage(
        val result: ThreadDetailLoadResult.Success,
        val accountUid: String?,
        val sessionEpoch: Long,
        val forumServer: String,
        val resolvedAtMs: Long,
    )

    private val resolvedPostPage = AtomicReference<ResolvedPostPage?>()

    private suspend fun resolvePostPage(load: suspend () -> ThreadDetailLoadResult): ThreadDetailLoadResult {
        val server = settingsRepository.settings.first().forumServer
        val uid = authRepository.currentAccount.value?.uid
        val epoch = authRepository.sessionEpoch
        val result = load()
        if (result !is ThreadDetailLoadResult.Success || result.tid.isNullOrBlank()) return result
        val pid = result.targetPostId ?: result.page.floors.lastOrNull()?.postId ?: return result
        if (result.page.findFloorByPostId(pid) == null) return result
        currentCoroutineContext().ensureActive()
        val resolved = if (result.targetPostId == pid) result else result.copy(targetPostId = pid)
        resolvedPostPage.set(ResolvedPostPage(resolved, uid, epoch, server, clock()))
        return resolved
    }

    private suspend fun takeResolvedPostPage(tid: String, pid: String): ThreadDetailLoadResult.Success? {
        val pending = resolvedPostPage.get() ?: return null
        if (pending.result.tid != tid || pending.result.targetPostId != pid) return null
        if (!resolvedPostPage.compareAndSet(pending, null)) return null
        if (pending.forumServer != settingsRepository.settings.first().forumServer) return null
        if (pending.accountUid != authRepository.currentAccount.value?.uid || pending.sessionEpoch != authRepository.sessionEpoch) return null
        if (clock() - pending.resolvedAtMs !in 0L..POST_RESOLVE_MAX_AGE_MS) return null
        return pending.result
    }

    override suspend fun loadByPostId(
        pid: String,
        tid: String?,
        recordHistory: Boolean,
        forumName: String?,
        priority: AccessPriority,
    ): ThreadDetailLoadResult {
        val normalizedPid = validatePositiveId(pid)
            ?: return ThreadDetailError.InvalidInput("楼层 ID 无效")
        val normalizedTid = if (tid.isNullOrBlank()) {
            null
        } else {
            validatePositiveId(tid)
                ?: return ThreadDetailError.InvalidInput("主题 ID 无效")
        }
        if (normalizedTid != null) {
            val resolved = if (recordHistory) null else takeResolvedPostPage(normalizedTid, normalizedPid)
            invalidatePrefetchCache(normalizedTid)
            if (resolved != null) return resolved
        }

        val relativePath = if (normalizedTid != null) {
            "redirect.php?goto=findpost&pid=$normalizedPid&ptid=$normalizedTid"
        } else {
            "gotopost.php?pid=$normalizedPid"
        }

        suspend fun load() = fetchAndParseThreadPage(
            relativePath = relativePath,
            tidHint = normalizedTid,
            filter = ThreadDetailFilter.All,
            knownThreadAuthorId = null,
            fallbackOpAuthor = null,
            targetPostId = normalizedPid,
            recordHistory = recordHistory,
            forumName = forumName,
            requireAuth = isSignedIn(),
            priority = priority,
        )
        return if (normalizedTid == null && !recordHistory) resolvePostPage { load() } else load()
    }

    private inner class InFlightPrefetch(
        key: PrefetchCacheKey,
        forumName: String?,
        private var listFingerprint: String?,
    ) {
        var claimedByForeground = false
        @Volatile var invalidated = false

        fun tryJoinLocked(fingerprint: String?): Boolean {
            if (invalidated || !isFingerprintCompatible(listFingerprint, fingerprint)) return false
            if (listFingerprint.isNullOrBlank()) listFingerprint = fingerprint
            return true
        }

        private val requireAuthAtStart = isSignedIn()

        // 共享请求在完成前统一发布首页和摘要。滚动可能取消任意等待方，接手时不重复写入或续期。
        val deferred: Deferred<ThreadDetailLoadResult> = prefetchScope.async(start = CoroutineStart.LAZY) {
            val result = fetchAndParseThreadPage(
                relativePath = "viewthread.php?tid=${key.tid}&page=1",
                tidHint = key.tid,
                filter = ThreadDetailFilter.All,
                knownThreadAuthorId = null,
                fallbackOpAuthor = null,
                targetPostId = null,
                recordHistory = false,
                forumName = forumName,
                requireAuth = requireAuthAtStart,
                priority = AccessPriority.BackgroundSilent,
            )
            if (result is ThreadDetailLoadResult.Success && key.isCurrent() && !invalidated) {
                val digest = extractThreadPreviewDigest(result.page)
                synchronized(prefetchCacheLock) {
                    if (invalidated || !inFlightPrefetches.remove(key, this@InFlightPrefetch)) return@synchronized
                    // 预取只在缓存未命中时登记。期间独立完成的前台请求已写入更新的首页。
                    if (prefetchCache.containsKey(key)) {
                        invalidated = true
                        return@synchronized
                    }
                    putPage1CacheEntryLocked(
                        key = key,
                        result = result,
                        listFingerprint = listFingerprint,
                        digest = digest,
                        fromPrefetch = !claimedByForeground,
                        pruneExpired = !claimedByForeground,
                    )
                }
            }
            result
        }
    }

    private data class CachedReadLaterSnapshot(
        val snapshot: ReadLaterThreadSnapshot,
        val cachedAtMs: Long,
    )

    private val readLaterSnapshotCache = ConcurrentHashMap<PrefetchCacheKey, CachedReadLaterSnapshot>()

    override fun readReplyCounts(tids: List<String>): Flow<Map<String, Int?>> {
        val target = tids.mapNotNull(::validatePositiveId).toSet()
        if (target.isEmpty()) return kotlinx.coroutines.flow.flowOf(emptyMap())
        return browseHistoryDao.observeReadStates()
            .map { states -> states.filter { it.tid in target }.associate { it.tid to it.lastReadReplies } }
            .distinctUntilChanged()
    }

    override suspend fun refreshReadLaterSnapshot(
        tid: String,
        savedPage: Int,
        forumName: String?,
    ): ReadLaterRefreshResult {
        val normalizedTid = validatePositiveId(tid) ?: return ReadLaterRefreshResult.Skip
        val key = prefetchKey(normalizedTid, page = 0)
        if (!key.isCurrent()) return ReadLaterRefreshResult.AbortBatch
        val now = clock()
        readLaterSnapshotCache[key]?.let { cached ->
            if (now - cached.cachedAtMs in 0L until READ_LATER_SNAPSHOT_TTL_MS) {
                return ReadLaterRefreshResult.Updated(cached.snapshot)
            }
            readLaterSnapshotCache.remove(key, cached)
        }
        val result = fetchAndParseThreadPage(
            relativePath = "$LAST_POST_PATH_PREFIX$normalizedTid",
            tidHint = normalizedTid,
            filter = ThreadDetailFilter.All,
            knownThreadAuthorId = null,
            fallbackOpAuthor = null,
            targetPostId = null,
            recordHistory = false,
            forumName = forumName,
            requireAuth = isSignedIn(),
            priority = AccessPriority.BackgroundSilent,
        )
        return when (result) {
            is ThreadDetailLoadResult.Success -> {
                if (!key.isCurrent()) return ReadLaterRefreshResult.AbortBatch
                val totalReplies = if (result.page.page == result.page.lastPage) {
                    result.page.floors.maxOfOrNull { it.floor }?.takeIf { it > 0 }?.minus(1)
                } else {
                    null
                }
                val snapshot = ReadLaterThreadSnapshot(normalizedTid, totalReplies, result.page.lastPage)
                cacheReadLaterSnapshot(key, snapshot)
                ReadLaterRefreshResult.Updated(snapshot)
            }
            else -> when (classifyPrefetchResult(result)) {
                ThreadPrefetchOutcome.AbortBatch -> ReadLaterRefreshResult.AbortBatch
                ThreadPrefetchOutcome.SkipSingle,
                ThreadPrefetchOutcome.Prefetched,
                -> ReadLaterRefreshResult.Skip
            }
        }
    }

    private fun cacheReadLaterSnapshot(key: PrefetchCacheKey, snapshot: ReadLaterThreadSnapshot) {
        val now = clock()
        if (readLaterSnapshotCache.size >= MAX_PREFETCH_CACHE_ENTRIES) {
            readLaterSnapshotCache.entries.removeIf { now - it.value.cachedAtMs >= READ_LATER_SNAPSHOT_TTL_MS }
        }
        if (readLaterSnapshotCache.size >= MAX_PREFETCH_CACHE_ENTRIES) {
            val oldest = readLaterSnapshotCache.entries.minByOrNull { it.value.cachedAtMs }?.key
            if (oldest != null) readLaterSnapshotCache.remove(oldest)
        }
        readLaterSnapshotCache[key] = CachedReadLaterSnapshot(snapshot, now)
    }

    override suspend fun prefetchPage(
        tid: String,
        forumName: String?,
        listFingerprint: String?,
    ): ThreadPrefetchOutcome {
        val normalizedTid = validatePositiveId(tid) ?: return ThreadPrefetchOutcome.SkipSingle
        val key = prefetchKey(normalizedTid)
        var displacedToCancel: Deferred<ThreadDetailLoadResult>? = null
        val activeFlight = synchronized(prefetchCacheLock) {
            if (!key.isCurrent()) return ThreadPrefetchOutcome.AbortBatch
            val now = clock()
            pruneExpiredPrefetchEntriesLocked(now)
            val cached = prefetchCache[key]
            if (cached != null) {
                if (isFingerprintCompatible(cached.listFingerprint, listFingerprint)) return ThreadPrefetchOutcome.Prefetched
                prefetchCache.remove(key)
            }
            syncPrefetchedTidsLocked(now)
            val existing = inFlightPrefetches[key]
            if (existing != null && existing.tryJoinLocked(listFingerprint)) return@synchronized existing
            if (existing != null) {
                existing.invalidated = true
                if (!existing.claimedByForeground) displacedToCancel = existing.deferred
            }
            val flight = InFlightPrefetch(key, forumName, listFingerprint)
            inFlightPrefetches[key] = flight
            flight.deferred.invokeOnCompletion { inFlightPrefetches.remove(key, flight) }
            flight
        }
        displacedToCancel?.cancel()
        val result = try {
            activeFlight.deferred.await()
        } catch (e: CancellationException) {
            if (!currentCoroutineContext().isActive) throw e
            return ThreadPrefetchOutcome.SkipSingle
        }
        if (result is ThreadDetailLoadResult.Success) {
            if (!key.isCurrent()) return ThreadPrefetchOutcome.AbortBatch
            if (activeFlight.invalidated) return ThreadPrefetchOutcome.SkipSingle
        }
        return classifyPrefetchResult(result)
    }

    private fun classifyPrefetchResult(result: ThreadDetailLoadResult): ThreadPrefetchOutcome = when (result) {
        is ThreadDetailLoadResult.Success -> ThreadPrefetchOutcome.Prefetched
        is ThreadDetailError.ChallengeRequired,
        is ThreadDetailError.AuthRequired,
        is ThreadDetailError.NetworkError,
        -> ThreadPrefetchOutcome.AbortBatch
        is ThreadDetailError.SiteError,
        is ThreadDetailError.InvalidPage,
        is ThreadDetailError.InvalidInput,
        -> ThreadPrefetchOutcome.SkipSingle
    }

    override fun cancelUnclaimedPrefetchesExcept(activeTids: Set<String>) {
        val toCancel = ArrayList<Deferred<ThreadDetailLoadResult>>()
        synchronized(prefetchCacheLock) {
            val flightIt = inFlightPrefetches.entries.iterator()
            while (flightIt.hasNext()) {
                val entry = flightIt.next()
                val flight = entry.value
                if (entry.key.tid !in activeTids && !flight.claimedByForeground) {
                    flight.invalidated = true
                    if (inFlightPrefetches.remove(entry.key, flight)) {
                        toCancel.add(flight.deferred)
                    }
                }
            }
        }
        toCancel.forEach { it.cancel() }
    }

    override fun peekPrefetchedPage(tid: String): ThreadDetailLoadResult.Success? =
        peekCachedPage1(tid, expectedFingerprint = null)?.result

    override fun peekCachedPage1(tid: String, expectedFingerprint: String?): CachedPage1Snapshot? {
        val normalizedTid = validatePositiveId(tid) ?: return null
        val key = prefetchKey(normalizedTid)
        val now = clock()
        synchronized(prefetchCacheLock) {
            pruneExpiredPrefetchEntriesLocked(now)
            val entry = prefetchCache[key] ?: run {
                syncPrefetchedTidsLocked(now)
                return null
            }
            val age = now - entry.cachedAtMs
            if (isFingerprintCompatible(entry.listFingerprint, expectedFingerprint)) {
                return CachedPage1Snapshot(
                    result = entry.result,
                    isStaleForRevalidate = age > PREFETCH_CACHE_FRESH_MS,
                )
            }
            prefetchCache.remove(key)
            syncPrefetchedTidsLocked(now)
        }
        return null
    }

    override fun invalidatePrefetchCache(tid: String?) {
        val normalizedTid = if (tid == null) null else validatePositiveId(tid) ?: return
        val pending = resolvedPostPage.get()
        if (pending != null && (normalizedTid == null || pending.result.tid == normalizedTid)) {
            resolvedPostPage.compareAndSet(pending, null)
        }
        readLaterSnapshotCache.keys.removeIf { normalizedTid == null || it.tid == normalizedTid }
        invalidateMatching { normalizedTid == null || it.tid == normalizedTid }
    }

    private fun invalidateMatching(matches: (PrefetchCacheKey) -> Boolean) {
        val toCancel = ArrayList<Deferred<ThreadDetailLoadResult>>()
        synchronized(prefetchCacheLock) {
            prefetchCache.keys.removeAll(matches)
            syncPrefetchedTidsLocked()
            val flightIt = inFlightPrefetches.entries.iterator()
            while (flightIt.hasNext()) {
                val entry = flightIt.next()
                if (matches(entry.key)) {
                    entry.value.invalidated = true
                    if (inFlightPrefetches.remove(entry.key, entry.value)) {
                        toCancel.add(entry.value.deferred)
                    }
                }
            }
        }
        toCancel.forEach { it.cancel() }
    }

    private suspend fun consumePrefetch(
        key: PrefetchCacheKey,
        expectedFingerprint: String?,
    ): ThreadDetailLoadResult.Success? {
        // 命中缓存和认领在途请求必须在同一把锁内判断，避免恰好错过预取完成。
        val flight = synchronized(prefetchCacheLock) {
            if (!key.isCurrent()) return null
            val entry = prefetchCache[key]
            if (entry != null) {
                val now = clock()
                if (now - entry.cachedAtMs > PREFETCH_CACHE_MAX_AGE_MS ||
                    !isFingerprintCompatible(entry.listFingerprint, expectedFingerprint)
                ) {
                    prefetchCache.remove(key)
                    syncPrefetchedTidsLocked(now)
                } else {
                    if (!entry.fromPrefetch) return null
                    prefetchCache[key] = entry.copy(fromPrefetch = false)
                    return entry.result
                }
            }
            val existing = inFlightPrefetches[key] ?: return null
            if (!existing.tryJoinLocked(expectedFingerprint)) return null
            existing.claimedByForeground = true
            existing
        }
        val result = try {
            flight.deferred.await()
        } catch (e: CancellationException) {
            if (!currentCoroutineContext().isActive) throw e
            return null
        }
        if (!key.isCurrent() || flight.invalidated) return null
        return result as? ThreadDetailLoadResult.Success
    }

    override fun peekReadingPosition(tid: String): CachedReadingPosition {
        val normalizedTid = validatePositiveId(tid) ?: return CachedReadingPosition.KnownEmpty
        val cached = synchronized(readingPositionCacheLock) { readingPositionCache[normalizedTid] }
            ?: return CachedReadingPosition.Unknown
        return if (cached === READING_POSITION_EMPTY_SENTINEL) {
            CachedReadingPosition.KnownEmpty
        } else {
            CachedReadingPosition.Hit(cached as ReadingPositionEntity)
        }
    }

    override fun readingPositions(tids: List<String>) = readingPositionDao.observeByTids(tids)

    override suspend fun getReadingPosition(tid: String): ReadingPositionEntity? {
        val normalizedTid = validatePositiveId(tid) ?: return null
        return readingPositionMutex.withLock {
            readingPositionDao.get(normalizedTid).also { entity ->
                synchronized(readingPositionCacheLock) {
                    readingPositionCache[normalizedTid] = entity ?: READING_POSITION_EMPTY_SENTINEL
                }
            }
        }
    }

    override suspend fun saveReadingPosition(
        tid: String,
        page: Int,
        pid: String,
        offsetPx: Int,
        filterMode: ReadingFilterMode,
        filterUid: String?,
        filterUserName: String?,
    ) {
        val normalizedTid = validatePositiveId(tid) ?: return
        val normalizedFilterUid = if (filterMode == ReadingFilterMode.NONE) {
            null
        } else {
            filterUid?.trim()?.takeIf { it.isNotEmpty() }
        }
        val normalizedFilterUserName = if (filterMode == ReadingFilterMode.NONE) {
            null
        } else {
            filterUserName?.trim()?.takeIf { it.isNotEmpty() }
        }
        val entity = ReadingPositionEntity(
            tid = normalizedTid,
            page = page.coerceAtLeast(1),
            pid = pid.trim(),
            offsetPx = offsetPx.coerceAtLeast(0),
            filterMode = filterMode,
            filterUid = normalizedFilterUid,
            filterUserName = normalizedFilterUserName,
            updatedAt = clock(),
        )
        withContext(NonCancellable) {
            readingPositionMutex.withLock {
                readingPositionDao.upsert(entity)
                synchronized(readingPositionCacheLock) {
                    readingPositionCache[normalizedTid] = entity
                }
                if (++readingPositionWriteCount >= READING_POSITION_TRIM_INTERVAL) {
                    readingPositionWriteCount = 0
                    readingPositionDao.trimTo(MAX_READING_POSITIONS)
                }
            }
        }
    }

    override fun observeFloors(
        floorsFlow: Flow<List<PostFloor>>,
    ): Flow<List<ThreadDetailFloorItem>> = combine(
        floorsFlow,
        blacklistRepository.blockedUsernames,
    ) { floors, blocked ->
        mapFloorsInternal(floors, blocked)
    }.distinctUntilChanged()

    override fun observeVisibleFloors(
        floorsFlow: Flow<List<PostFloor>>,
    ): Flow<List<ThreadDetailFloorItem>> = observeFloors(floorsFlow)
        .map { items -> items.filterNot { it.isAuthorBlocked } }
        .distinctUntilChanged()

    override fun mapFloorsWithBlacklist(
        floors: List<PostFloor>,
        blockedUsernames: Set<String>?,
    ): List<ThreadDetailFloorItem> = mapFloorsInternal(
        floors = floors,
        blockedUsernames = blockedUsernames ?: blacklistRepository.blockedUsernames.value,
    )

    override fun filterBlockedFloors(
        floors: List<PostFloor>,
        blockedUsernames: Set<String>?,
    ): List<PostFloor> {
        val effectiveBlocked = blockedUsernames ?: blacklistRepository.blockedUsernames.value
        if (effectiveBlocked.isEmpty()) return floors
        return floors.filterNot { floor -> isAuthorBlocked(floor.author, effectiveBlocked) }
    }

    override suspend fun submitPollVote(
        fid: Int,
        tid: String,
        formhash: String,
        optionIds: List<String>,
        maxChoices: Int?,
        priority: AccessPriority,
    ): PollVoteResult {
        if (fid <= 0) {
            return ThreadDetailError.InvalidInput("版块 ID 无效")
        }
        val normalizedTid = validatePositiveId(tid)
            ?: return ThreadDetailError.InvalidInput("主题 ID 无效")
        val normalizedFormhash = formhash.trim()
        if (normalizedFormhash.isEmpty()) {
            return ThreadDetailError.InvalidInput("缺少投票令牌 formhash")
        }
        if (maxChoices != null && maxChoices < 1) {
            return ThreadDetailError.InvalidInput("最大可选数必须大于等于 1")
        }
        if (optionIds.isEmpty()) {
            return ThreadDetailError.InvalidInput("请至少选择一个投票选项")
        }
        val trimmedOptions = optionIds.map { it.trim() }
        if (trimmedOptions.any { it.isEmpty() }) {
            return ThreadDetailError.InvalidInput("投票选项 ID 无效")
        }
        val sortedOptionIds = trimmedOptions.distinct().sorted()
        if (maxChoices != null && sortedOptionIds.size > maxChoices) {
            return ThreadDetailError.InvalidInput("最多可选 $maxChoices 项")
        }
        val session = PostSendSession.capture(authRepository)
            ?: return ThreadDetailError.AuthRequired(
                reason = AuthRequiredReason.NOT_LOGGED_IN,
                message = "请先登录后再投票",
            )

        val fields = buildList(sortedOptionIds.size + 1) {
            add(FIELD_FORMHASH to normalizedFormhash)
            sortedOptionIds.forEach { optionId ->
                add(FIELD_POLL_ANSWERS to optionId)
            }
        }
        val forumServer = settingsRepository.settings.first().forumServer
        // AJAX 成功响应常缺少登录导航，不能触发自动重登后重放 POST。
        val outcome = try {
            forumHttpClient.postFormOnce(
                buildVotePollPath(fid, normalizedTid), session.bodyFor(authRepository, gbkFormBody(fields)),
                priority, PostSendSession.TIMEOUT,
            ).use { raw ->
                if (raw.isRedirect) null else {
                    val response = raw.readForumHtml()
                    withContext(Dispatchers.Default) {
                        val result = classifyPollVoteResponse(response)
                        val landed = (result as? PollVotePostOutcome.Succeeded)?.landedPageDoc
                        if (landed != null) {
                            val page = ThreadDetailParser.parse(
                                landed, normalizedTid, DiscuzUrlHelper.avatarBaseUrl(forumServer),
                                DiscuzUrlHelper.forumBaseUrl(forumServer), response.meta,
                            )
                            if (page.tid == normalizedTid && page.page == 1 && page.hasPostList && page.firstFloorPoll()?.confirmedVote() == true && page.meta.errorMessage == null &&
                                page.meta.session.isLoggedIn && session.isCurrent(authRepository) &&
                                page.meta.session.uid?.let { it == session.uid } != false
                            ) {
                                invalidatePrefetchCache(normalizedTid)
                                syncUnreadFromPageMeta(session.uid, page.meta)
                                return@withContext PollVotePostOutcome.Landed(page)
                            }
                        }
                        result.takeUnless { landed != null }
                    }
                }
            }
        } catch (e: IOException) {
            if (!session.writeStarted) return mapThreadDetailIoException(e)
            null
        }
        if (!session.isCurrent(authRepository)) return PollVoteResult.NeedsRefresh(false)
        if (outcome is PollVotePostOutcome.Landed) {
            return PollVoteResult.Success(outcome.page, outcome.page.firstFloorPoll())
        }
        if (outcome is PollVotePostOutcome.Failed) {
            when (val error = outcome.error) {
                is ThreadDetailError.InvalidPage -> Unit
                is ThreadDetailError.SiteError -> if (POLL_DEFINITE_ERRORS.any { it in error.message }) return error
                else -> return error
            }
        }
        invalidatePrefetchCache(normalizedTid)
        val refreshed = loadPageFresh(
            tid = normalizedTid, page = 1, filter = ThreadDetailFilter.All, recordHistory = false,
            priority = AccessPriority.BackgroundSilent, bypassCache = true,
        )
        val accepted = outcome as? PollVotePostOutcome.Succeeded
        if (refreshed is ThreadDetailLoadResult.Success && session.isCurrent(authRepository) &&
            refreshed.page.tid == normalizedTid && refreshed.page.page == 1 && refreshed.page.meta.session.isLoggedIn &&
            refreshed.page.meta.session.uid?.let { it == session.uid } != false
        ) {
            val poll = refreshed.poll
            val confirmed = poll?.confirmedVote() == true
            if (accepted != null || confirmed) return PollVoteResult.Success(refreshed.page, poll, accepted?.message.orEmpty())
        }
        return PollVoteResult.NeedsRefresh(accepted != null)
    }

    private fun net.jejer.hipda.parser.threaddetail.ThreadPoll.confirmedVote(): Boolean =
        formhash.isNullOrBlank() && listOfNotNull(footer, titleText).any { text -> VOTED_MARKERS.any { it in text } }

    private suspend fun resolveThreadAuthorFromPage1(
        tid: String,
        requireAuth: Boolean,
        priority: AccessPriority,
    ): AuthorDiscoveryResult {
        val response = try {
            forumHttpClient.getHtml(
                relativePath = buildViewThreadPath(tid = tid, page = 1, authorId = null),
                priority = priority,
                requireAuth = requireAuth,
            )
        } catch (e: IOException) {
            return AuthorDiscoveryResult.Failed(mapThreadDetailIoException(e))
        }

        return withContext(Dispatchers.Default) {
            val doc = response.parsedDocumentOrParse()
            val failure = inspectPageFailure(
                doc = doc,
                meta = response.meta,
                hasPostList = doc.select(POST_LIST_SELECTOR).size == 1,
                requireAuth = requireAuth,
            )
            if (failure != null) {
                return@withContext AuthorDiscoveryResult.Failed(failure)
            }

            val authorId = ThreadDetailParser.parseThreadAuthorId(doc)?.let(::validatePositiveId)
                ?: return@withContext AuthorDiscoveryResult.Failed(ThreadDetailError.InvalidPage("无法识别楼主用户 ID"))
            val authorName = extractFirstAuthorName(doc)
            AuthorDiscoveryResult.Found(uid = authorId, authorName = authorName)
        }
    }

    private suspend fun fetchAndParseThreadPage(
        relativePath: String,
        tidHint: String?,
        filter: ThreadDetailFilter,
        knownThreadAuthorId: String?,
        fallbackOpAuthor: String?,
        targetPostId: String?,
        recordHistory: Boolean,
        forumName: String?,
        requireAuth: Boolean,
        priority: AccessPriority,
    ): ThreadDetailLoadResult {
        val forumServer = settingsRepository.settings.first().forumServer
        val accountUidAtStart = authRepository.currentAccount.value?.uid
        val startedAt = clock()
        val response = try {
            forumHttpClient.getHtml(
                relativePath = relativePath,
                priority = priority,
                requireAuth = requireAuth,
            )
        } catch (e: IOException) {
            return mapThreadDetailIoException(e)
        }

        val (parsed, failure, resolvedForumName) = response.parseDocument { doc, meta ->
            val forumBaseUrl = DiscuzUrlHelper.forumBaseUrl(forumServer)
            val avatarBaseUrl = DiscuzUrlHelper.avatarBaseUrl(forumServer)
            val effectiveTidHint = tidHint
                ?: extractTidFromUrl(response.url)
                ?: extractTidFromHeadScript(doc)
            val parsedPage = ThreadDetailParser.parse(
                doc = doc,
                tid = effectiveTidHint,
                avatarBaseUrl = avatarBaseUrl,
                forumBaseUrl = forumBaseUrl,
                meta = meta,
            )
            val pageFailure = inspectPageFailure(
                doc = doc,
                meta = parsedPage.meta,
                hasPostList = parsedPage.hasPostList,
                requireAuth = requireAuth,
            )
            val navForumName = if (pageFailure == null) {
                forumName?.trim()?.takeIf { it.isNotEmpty() } ?: extractForumNameFromNav(doc)
            } else {
                null
            }
            Triple(parsedPage, pageFailure, navForumName)
        }
        if (failure != null) {
            return failure
        }
        syncUnreadFromPageMeta(accountUidAtStart, parsed.meta)

        val resolvedThreadAuthorId = knownThreadAuthorId
            ?: parsed.floors.firstOrNull { it.floor == 1 }?.uid?.let(::validatePositiveId)

        if (recordHistory) {
            recordBrowseHistoryIfValid(
                parsed = parsed,
                filter = filter,
                forumName = resolvedForumName.orEmpty(),
                fallbackOpAuthor = fallbackOpAuthor,
                freshPage = true,
            )
        }

        return ThreadDetailLoadResult.Success(
            page = parsed,
            filter = filter,
            threadAuthorId = resolvedThreadAuthorId,
            forumName = resolvedForumName,
            targetPostId = targetPostId,
            verifiedTailSince = startedAt.takeIf {
                priority != AccessPriority.BackgroundSilent && filter == ThreadDetailFilter.All && parsed.page == parsed.lastPage
            },
        )
    }

    private val historyMutex = Mutex()

    private suspend fun recordBrowseHistoryIfValid(
        parsed: ThreadDetailPage,
        filter: ThreadDetailFilter,
        forumName: String,
        fallbackOpAuthor: String?,
        freshPage: Boolean,
        replyCountAtOpen: Int? = null,
        verifiedTailSince: Long? = null,
    ): Unit = historyMutex.withLock {
        val validTid = parsed.tid?.let(::validatePositiveId) ?: return
        val normalizedTitle = parsed.title.trim()
        if (normalizedTitle.isEmpty()) return

        val verifiedOpAuthor = parsed.floors
            .firstOrNull { it.floor == 1 }
            ?.author
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: if (filter is ThreadDetailFilter.AuthorOnly) {
                fallbackOpAuthor?.trim()?.takeIf { it.isNotEmpty() }
                    ?: parsed.floors.firstOrNull()?.author?.trim()?.takeIf { it.isNotEmpty() }
            } else {
                null
            }

        val existing = browseHistoryDao.get(validTid)
        // Only an unfiltered last page reveals a total. Never infer it from a partial page.
        val atEnd = if (filter == ThreadDetailFilter.All && parsed.page == parsed.lastPage) {
            parsed.floors.maxOfOrNull { it.floor }?.takeIf { it > 0 }?.minus(1)
        } else null
        // 旧列表或缓存页会比已读记录更早。只允许直接拉取的末页确认删楼后的总数。
        // 带入有效计数时只确认这一批。更晚进入的回复不能被连续翻页一并消费。
        val verified = verifiedTailSince != null && (existing == null || existing.lastVisitedAt < verifiedTailSince) &&
            (replyCountAtOpen == null || replyCountAtOpen == atEnd)
        val replies = if ((freshPage || verified) && atEnd != null) atEnd else {
            listOfNotNull(existing?.lastReadReplies, replyCountAtOpen ?: atEnd).maxOrNull()
        }
        val author = verifiedOpAuthor ?: existing?.author?.trim().orEmpty()
        val effectiveForumName = forumName.ifEmpty { existing?.forumName.orEmpty() }
        val fidString = if (parsed.fid > 0) parsed.fid.toString() else existing?.fid.orEmpty()

        browseHistoryDao.upsert(
            BrowseHistoryEntity(
                tid = validTid,
                title = normalizedTitle,
                fid = fidString,
                forumName = effectiveForumName,
                author = author,
                lastVisitedAt = clock(),
                lastReadReplies = replies,
            ),
        )
        browseHistoryDao.trimTo(maxBrowseHistory)
    }

    private fun inspectPageFailure(
        doc: Document,
        meta: DiscuzPageMeta,
        hasPostList: Boolean,
        requireAuth: Boolean,
    ): ThreadDetailError? {
        val alertError = meta.errorMessage?.trim()?.takeIf { it.isNotEmpty() }
        if (alertError != null) {
            return classifyPageMessageError(
                message = alertError,
                doc = doc,
                isLoggedIn = meta.session.isLoggedIn,
                requireAuth = requireAuth,
            )
        }

        if (!hasPostList) {
            val alertInfo = extractAlertInfo(doc)
            if (alertInfo != null) {
                return classifyPageMessageError(
                    message = alertInfo,
                    doc = doc,
                    isLoggedIn = meta.session.isLoggedIn,
                    requireAuth = requireAuth,
                )
            }
            if (!requireAuth && !meta.session.isLoggedIn && hasLoginForm(doc)) {
                return ThreadDetailError.AuthRequired(
                    reason = AuthRequiredReason.NOT_LOGGED_IN,
                    message = "请先登录后查看该主题",
                )
            }
            return ThreadDetailError.InvalidPage("帖子详情页面解析失败")
        }

        return null
    }

    private fun classifyPageMessageError(
        message: String,
        doc: Element,
        isLoggedIn: Boolean,
        requireAuth: Boolean,
    ): ThreadDetailError {
        if (!requireAuth && !isLoggedIn && (hasLoginForm(doc) || isAuthRequiredMessage(message))) {
            return ThreadDetailError.AuthRequired(
                reason = AuthRequiredReason.NOT_LOGGED_IN,
                message = message,
            )
        }
        return ThreadDetailError.SiteError(message)
    }

    private fun classifyPollVoteResponse(response: ForumHtmlResponse): PollVotePostOutcome {
        val rawBody = response.html
        if (rawBody.isBlank()) {
            return PollVotePostOutcome.Failed(ThreadDetailError.InvalidPage("投票响应为空"))
        }

        if (rawBody.contains("<root", ignoreCase = true)) {
            val xmlDoc = Jsoup.parse(rawBody, "", Parser.xmlParser())
            val rootEl = xmlDoc.select("root").lastOrNull()
            if (rootEl != null) {
                return classifyPollVoteXmlRoot(rootEl.text())
            }
        }

        val doc = response.parsedDocumentOrParse()
        val checkLoginForm = !response.meta.session.isLoggedIn
        val alertError = response.meta.errorMessage?.trim()?.takeIf { it.isNotEmpty() }
        if (alertError != null) {
            return classifyPollErrorMessage(alertError, doc, checkLoginForm)
        }

        val alertInfo = extractAlertInfo(doc)
        if (alertInfo != null) {
            return if (isPollVoteSuccessMessage(alertInfo)) {
                PollVotePostOutcome.Succeeded(message = alertInfo)
            } else {
                classifyPollErrorMessage(alertInfo, doc, checkLoginForm)
            }
        }

        if (doc.select(POST_LIST_SELECTOR).size == 1) {
            return if (response.meta.session.isLoggedIn) {
                PollVotePostOutcome.Succeeded(
                    message = "",
                    landedPageDoc = doc,
                )
            } else {
                PollVotePostOutcome.Failed(
                    ThreadDetailError.AuthRequired(
                        reason = AuthRequiredReason.SESSION_STILL_UNAUTHENTICATED,
                        message = "登录已失效，请重新登录后再投票",
                    ),
                )
            }
        }

        if (checkLoginForm && hasLoginForm(doc)) {
            return PollVotePostOutcome.Failed(
                ThreadDetailError.AuthRequired(
                    reason = AuthRequiredReason.SESSION_STILL_UNAUTHENTICATED,
                    message = "请先登录后再投票",
                ),
            )
        }

        return PollVotePostOutcome.Failed(ThreadDetailError.InvalidPage("投票响应页面无法识别"))
    }

    private fun classifyPollVoteXmlRoot(rawInner: String): PollVotePostOutcome {
        val fragment = Jsoup.parseBodyFragment(rawInner)

        val alertError = fragment.firstMatch("div.alert_error")?.let(::cleanElementText)
        if (alertError != null) {
            return classifyPollErrorMessage(alertError, fragment, checkLoginForm = true)
        }

        val alertInfo = extractAlertInfo(fragment)
        if (alertInfo != null) {
            return if (isPollVoteSuccessMessage(alertInfo)) {
                PollVotePostOutcome.Succeeded(message = alertInfo)
            } else {
                classifyPollErrorMessage(alertInfo, fragment, checkLoginForm = true)
            }
        }

        val visibleText = cleanElementText(fragment.body()).orEmpty()
        if (isPollVoteSuccessMessage(visibleText)) {
            return PollVotePostOutcome.Succeeded(message = visibleText)
        }
        if (visibleText.isNotEmpty()) {
            return classifyPollErrorMessage(visibleText, fragment, checkLoginForm = true)
        }

        val hasQuickForwardRedirect =
            (rawInner.contains("viewthread.php", ignoreCase = true) && rawInner.contains("location", ignoreCase = true)) ||
                rawInner.contains("succeedhandle_", ignoreCase = true)
        return if (hasQuickForwardRedirect) {
            PollVotePostOutcome.Succeeded(message = "")
        } else {
            PollVotePostOutcome.Failed(ThreadDetailError.InvalidPage("投票响应内容为空"))
        }
    }

    private fun classifyPollErrorMessage(
        message: String,
        container: Element,
        checkLoginForm: Boolean,
    ): PollVotePostOutcome.Failed = if (isAuthRequiredMessage(message) || (checkLoginForm && hasLoginForm(container))) {
        PollVotePostOutcome.Failed(
            ThreadDetailError.AuthRequired(
                reason = AuthRequiredReason.SESSION_STILL_UNAUTHENTICATED,
                message = message,
            ),
        )
    } else {
        PollVotePostOutcome.Failed(ThreadDetailError.SiteError(message))
    }

    private fun syncUnreadFromPageMeta(accountUidAtStart: String?, meta: DiscuzPageMeta) {
        if (accountUidAtStart != null && authRepository.currentAccount.value?.uid == accountUidAtStart &&
            meta.session.isLoggedIn && (meta.session.uid == null || meta.session.uid == accountUidAtStart)
        ) notifyRepository.updateFromPageMeta(meta.promptCounts)
    }

    private fun isSignedIn(): Boolean = authRepository.currentAccount.value != null

    private fun mapFloorsInternal(
        floors: List<PostFloor>,
        blockedUsernames: Set<String>,
    ): List<ThreadDetailFloorItem> = floors.map { floor ->
        ThreadDetailFloorItem(
            floor = floor,
            isAuthorBlocked = isAuthorBlocked(floor.author, blockedUsernames),
        )
    }

    private fun isAuthorBlocked(
        author: String,
        blockedUsernames: Set<String>,
    ): Boolean {
        if (blockedUsernames.isEmpty()) return false
        val normalized = author.trim()
        return normalized.isNotEmpty() && normalized in blockedUsernames
    }

    private fun ThreadDetailPage.firstFloorPoll() =
        floors.firstOrNull { it.floor == 1 }?.poll

    private sealed interface AuthorDiscoveryResult {
        data class Found(val uid: String, val authorName: String?) : AuthorDiscoveryResult
        data class Failed(val error: ThreadDetailError) : AuthorDiscoveryResult
    }

    private sealed interface PollVotePostOutcome {
        data class Landed(val page: ThreadDetailPage) : PollVotePostOutcome
        data class Succeeded(
            val message: String,
            val landedPageDoc: Document? = null,
        ) : PollVotePostOutcome

        data class Failed(val error: ThreadDetailError) : PollVotePostOutcome
    }

    companion object {
        private const val POST_RESOLVE_MAX_AGE_MS = 10_000L
        const val DEFAULT_MAX_BROWSE_HISTORY: Int = 500
        private const val MAX_PREFETCH_CACHE_ENTRIES: Int = 40
        private const val MAX_READING_POSITION_CACHE_ENTRIES: Int = 200
        private const val MAX_READING_POSITIONS: Int = 2000
        private const val READING_POSITION_TRIM_INTERVAL: Int = 32
        private const val PREFETCH_CACHE_FRESH_MS: Long = 90_000L
        private const val PREFETCH_CACHE_MAX_AGE_MS: Long = 300_000L
        private const val READ_LATER_SNAPSHOT_TTL_MS: Long = 60_000L
        private val READING_POSITION_EMPTY_SENTINEL = Any()

        private const val POST_LIST_SELECTOR = "div#wrap div#postlist"
        private const val LAST_POST_PATH_PREFIX = "redirect.php?goto=lastpost&from=fastpost&tid="
        private const val FIELD_FORMHASH = "formhash"
        private const val FIELD_POLL_ANSWERS = "pollanswers[]"

        private val AUTH_REQUIRED_MARKERS = listOf(
            "尚未登录",
            "未登录",
            "请先登录",
            "请登录",
            "没有登录",
            "登录后",
            "用户组(游客)",
            "游客无法",
        )

        private val POLL_SUCCESS_MARKERS = listOf(
            "投票已经提交",
            "投票已提交",
            "投票成功",
        )

        private val VOTED_MARKERS = listOf("您已投票", "您已参与投票", "您已经参与过投票", "您已经投过票", "您已投过票")
        private val POLL_DEFINITE_ERRORS = listOf(
            "失败",
            "错误",
            "无效",
            "禁止投票",
            "不能投票",
            "无权投票",
            "无权参与",
            "没有权限投票",
            "已经投过",
            "已投过",
            "已参与过",
            "重复投票",
            "过期",
            "已结束",
            "已经关闭",
            "已关闭",
            "最多只能选择",
            "请选择",
        )

        private val HEAD_SCRIPT_TID_REGEX = Regex("""\btid\s*=\s*parseInt\(\s*['"](\d+)['"]\s*\)""")

        internal fun validatePositiveId(raw: String?): String? {
            val trimmed = raw?.trim() ?: return null
            if (trimmed.isEmpty() || !trimmed.all { it in '0'..'9' }) return null
            val numeric = trimmed.toLongOrNull() ?: return null
            return if (numeric > 0L) trimmed else null
        }

        internal fun buildViewThreadPath(
            tid: String,
            page: Int,
            authorId: String?,
        ): String = if (authorId != null) {
            "viewthread.php?tid=$tid&page=$page&authorid=$authorId"
        } else {
            "viewthread.php?tid=$tid&page=$page"
        }

        internal fun buildVotePollPath(fid: Int, tid: String): String =
            "misc.php?action=votepoll&fid=$fid&tid=$tid&pollsubmit=yes&quickforward=yes&inajax=1"

        internal fun extractTidFromUrl(url: String?): String? {
            if (url.isNullOrBlank()) return null
            val candidate = DiscuzUrlHelper.extractQueryParam(url, "tid")
                ?: DiscuzUrlHelper.extractQueryParam(url, "ptid")
            return validatePositiveId(candidate)
        }

        internal fun extractTidFromHeadScript(doc: Document): String? {
            for (script in doc.head().select("script")) {
                val data = script.data()
                if (data.isEmpty()) continue
                val match = HEAD_SCRIPT_TID_REGEX.find(data) ?: continue
                val candidate = validatePositiveId(match.groupValues[1])
                if (candidate != null) return candidate
            }
            return null
        }

        private fun extractForumNameFromNav(doc: Document): String? {
            val navEl = doc.firstMatch("div#nav") ?: return null
            for (link in navEl.select("a")) {
                val href = link.attr("href")
                if (href.indexOf("fid=") > 0) {
                    val text = DiscuzTextDecoder.decodeDoubleEscapedEntities(link.text()).trim()
                    if (text.isNotEmpty()) return text
                }
            }
            return null
        }

        private fun extractFirstAuthorName(doc: Document): String? {
            val anchor = doc.firstMatch("td.postauthor div.postinfo a") ?: return null
            return DiscuzTextDecoder.decodeDoubleEscapedEntities(anchor.text()).trim().ifEmpty { null }
        }

        private fun extractAlertInfo(container: Element): String? {
            val infoEl = container.firstMatch("div.alert_info") ?: return null
            return cleanElementText(infoEl)
        }

        private fun cleanElementText(element: Element): String? {
            val cloned = element.clone()
            cloned.select("script, style, a").remove()
            val decoded = DiscuzTextDecoder.decodeDoubleEscapedEntities(cloned.text()).trim()
            return decoded.ifEmpty { null }
        }

        private fun hasLoginForm(container: Element): Boolean =
            container.select("form[name=login], form#loginform, input[name=loginsubmit]").isNotEmpty()

        private fun isAuthRequiredMessage(message: String): Boolean =
            message.isNotEmpty() && AUTH_REQUIRED_MARKERS.any { marker -> message.contains(marker) }

        private fun isPollVoteSuccessMessage(message: String): Boolean {
            if (message.isEmpty()) return false
            if (isAuthRequiredMessage(message)) return false
            if (POLL_DEFINITE_ERRORS.any { marker -> message.contains(marker) }) return false
            if (message.startsWith("对不起") || message.startsWith("抱歉")) return false
            return POLL_SUCCESS_MARKERS.any { marker -> message.contains(marker) }
        }
    }
}
