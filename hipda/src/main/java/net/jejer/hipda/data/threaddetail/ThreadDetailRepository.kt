package net.jejer.hipda.data.threaddetail

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import net.jejer.hipda.data.local.ReadingFilterMode
import net.jejer.hipda.data.local.ReadingPositionEntity
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.parser.threaddetail.PostFloor

/** 后台预取单帖结果：区分成功、单帖跳过（如已删/无权限）与整批中止（断网/验证/掉登录）。 */
enum class ThreadPrefetchOutcome {
    Prefetched,
    SkipSingle,
    AbortBatch,
}

/** 第 1 页内存热缓存非阻塞读取快照（支持 SWR 软新鲜期静默校验）。 */
data class CachedPage1Snapshot(
    val result: ThreadDetailLoadResult.Success,
    val isStaleForRevalidate: Boolean,
)

/** 稍后待读浮窗轻量刷新快照（不写入浏览历史或已读进度）。 */
data class ReadLaterThreadSnapshot(
    val tid: String,
    val totalReplies: Int?,
    val lastPage: Int,
)

/** 稍后待读单帖刷新结果：区分成功更新、单帖跳过与整批中止。 */
sealed interface ReadLaterRefreshResult {
    data class Updated(val snapshot: ReadLaterThreadSnapshot) : ReadLaterRefreshResult
    data object Skip : ReadLaterRefreshResult
    data object AbortBatch : ReadLaterRefreshResult
}

/** 阅读进度内存镜像读取状态（区分已知空、命中与冷启动未知）。 */
sealed interface CachedReadingPosition {
    data object Unknown : CachedReadingPosition
    data object KnownEmpty : CachedReadingPosition
    data class Hit(val entity: ReadingPositionEntity) : CachedReadingPosition
}

/**
 * Repository for loading thread detail pages, maintaining browse history and reading positions,
 * reactively applying blacklist floor masking/filtering, and submitting first-floor poll votes.
 */
interface ThreadDetailRepository {

    /**
     * Loads a thread page via `viewthread.php?tid={tid}&page={page}[&authorid={uid}]`.
     *
     * When [filter] is [ThreadDetailFilter.AuthorOnly] with `authorId == null`, fetches page 1
     * first to discover the OP UID via `ThreadDetailParser.parseThreadAuthorId`, then requests
     * the filtered page.
     */
    suspend fun loadPage(
        tid: String,
        page: Int = 1,
        filter: ThreadDetailFilter = ThreadDetailFilter.All,
        recordHistory: Boolean = true,
        forumName: String? = null,
        priority: AccessPriority = AccessPriority.UserBlocking,
    ): ThreadDetailLoadResult

    /** 支持显式跳过缓存与列表指纹校验的重载（保留 6 参主签名兼容既有调用方与测试替身）。 */
    suspend fun loadPageFresh(
        tid: String,
        page: Int = 1,
        filter: ThreadDetailFilter = ThreadDetailFilter.All,
        recordHistory: Boolean = true,
        forumName: String? = null,
        priority: AccessPriority = AccessPriority.UserBlocking,
        bypassCache: Boolean = false,
        expectedFingerprint: String? = null,
    ): ThreadDetailLoadResult = loadPage(tid, page, filter, recordHistory, forumName, priority)

    /**
     * Loads the last page of [tid] via `redirect.php?goto=lastpost&from=fastpost&tid={tid}`.
     */
    suspend fun loadLastPage(
        tid: String,
        recordHistory: Boolean = true,
        forumName: String? = null,
        priority: AccessPriority = AccessPriority.UserBlocking,
    ): ThreadDetailLoadResult

    /** 导航先解析末楼。详情页接手后再记浏览历史。 */
    suspend fun resolveLastPost(tid: String): ThreadDetailLoadResult = loadLastPage(tid, recordHistory = false)

    /**
     * Locates and loads the page containing [pid]:
     * - When [tid] is provided: `redirect.php?goto=findpost&pid={pid}&ptid={tid}`;
     * - When [tid] is `null` or blank: `gotopost.php?pid={pid}`.
     */
    suspend fun loadByPostId(
        pid: String,
        tid: String? = null,
        recordHistory: Boolean = true,
        forumName: String? = null,
        priority: AccessPriority = AccessPriority.UserBlocking,
    ): ThreadDetailLoadResult

    fun readingPositions(tids: List<String>): Flow<List<ReadingPositionEntity>> = kotlinx.coroutines.flow.flowOf(emptyList())

    /** 读取指定帖子的已读回复数基准，供稍后待读浮窗计算 `+N` 新回复。 */
    fun readReplyCounts(tids: List<String>): Flow<Map<String, Int?>> =
        kotlinx.coroutines.flow.flowOf(emptyMap())

    /** 轻量刷新稍后待读条目以获取最新总回复数和末页数（不记录浏览历史，不驱逐首页缓存）。 */
    suspend fun refreshReadLaterSnapshot(
        tid: String,
        savedPage: Int,
        forumName: String? = null,
    ): ReadLaterRefreshResult = ReadLaterRefreshResult.Skip

    /** Reads the saved reading position for [tid], or `null` if none exists or [tid] is invalid. */
    suspend fun getReadingPosition(tid: String): ReadingPositionEntity?

    /** Saves the current reading position and active filter state for [tid]. */
    suspend fun saveReadingPosition(
        tid: String,
        page: Int,
        pid: String,
        offsetPx: Int,
        filterMode: ReadingFilterMode = ReadingFilterMode.NONE,
        filterUid: String? = null,
        filterUserName: String? = null,
    )

    /**
     * Reactively combines [floorsFlow] with `BlacklistRepository.blockedUsernames` to recalculate
     * [ThreadDetailFloorItem.isAuthorBlocked] immediately with zero network requests.
     */
    fun observeFloors(
        floorsFlow: Flow<List<PostFloor>>,
    ): Flow<List<ThreadDetailFloorItem>>

    /**
     * Reactively combines [floorsFlow] with `BlacklistRepository.blockedUsernames` and omits
     * floors authored by blocked users with zero network requests.
     */
    fun observeVisibleFloors(
        floorsFlow: Flow<List<PostFloor>>,
    ): Flow<List<ThreadDetailFloorItem>>

    /**
     * Synchronously maps [floors] to [ThreadDetailFloorItem] using [blockedUsernames] (or the
     * current `BlacklistRepository.blockedUsernames` snapshot when `null`).
     */
    fun mapFloorsWithBlacklist(
        floors: List<PostFloor>,
        blockedUsernames: Set<String>? = null,
    ): List<ThreadDetailFloorItem>

    /**
     * Synchronously filters out floors authored by users in [blockedUsernames] (or the current
     * `BlacklistRepository.blockedUsernames` snapshot when `null`).
     */
    fun filterBlockedFloors(
        floors: List<PostFloor>,
        blockedUsernames: Set<String>? = null,
    ): List<PostFloor>

    /**
     * Submits a first-floor poll vote (`POST misc.php?action=votepoll&...&inajax=1`) using GBK
     * form fields with deduplicated, lexicographically sorted `pollanswers[]`, then automatically
     * refreshes page 1 to return the updated `ThreadDetailPage` and `ThreadPoll`.
     */
    suspend fun submitPollVote(
        fid: Int,
        tid: String,
        formhash: String,
        optionIds: List<String>,
        maxChoices: Int? = null,
        priority: AccessPriority = AccessPriority.UserBlocking,
    ): PollVoteResult

    /** 后台异步记录浏览历史（供命中内存缓存秒开路径调用，避免阻塞首帧）。 */
    fun scheduleRecordBrowseHistory(result: ThreadDetailLoadResult.Success, forumName: String?, replyCountAtOpen: Int? = null) {}

    /** 非阻塞读取阅读进度内存镜像，用于进帖首帧 0ms 判断是否可直接展示第 1 页缓存。 */
    fun peekReadingPosition(tid: String): CachedReadingPosition = CachedReadingPosition.Unknown

    /** 轻量后台预取首页纯 HTML（不记历史、遇单帖异常跳过，遇验证/断网/掉登录中止整批）。 */
    suspend fun prefetchPage(
        tid: String,
        forumName: String? = null,
        listFingerprint: String? = null,
    ): ThreadPrefetchOutcome = ThreadPrefetchOutcome.SkipSingle

    /** 取消滑出当前可视目标集合且未被前台认领的在途预加载任务，节省流量与解析算力。 */
    fun cancelUnclaimedPrefetchesExcept(activeTids: Set<String>) {}

    /** 当前内存预取热缓存中存活的主题 `tid` 集合（供列表行轻量就绪标记订阅）。 */
    val prefetchedTids: StateFlow<Set<String>>
        get() = EMPTY_PREFETCHED_TIDS

    /** 当前内存预取热缓存中存活的主题首页摘要映射（供列表页局部订阅展开预览）。 */
    val previewDigests: StateFlow<Map<String, ThreadPreviewDigest>>
        get() = EMPTY_PREVIEW_DIGESTS

    /** 非破坏性读取预取缓存中的首页结果（供列表长按 0ms 速览预览，不移除缓存以便随后进帖依然秒开）。 */
    fun peekPrefetchedPage(tid: String): ThreadDetailLoadResult.Success? = null

    /** 非破坏性读取第 1 页缓存快照（含 SWR 过期校验标记与列表指纹校验）。 */
    fun peekCachedPage1(tid: String, expectedFingerprint: String? = null): CachedPage1Snapshot? =
        peekPrefetchedPage(tid)?.let { CachedPage1Snapshot(it, isStaleForRevalidate = false) }

    /** 主动刷新或写操作后失效指定帖子（或全量）预取热缓存。 */
    fun invalidatePrefetchCache(tid: String? = null) {}

    companion object {
        private val EMPTY_PREFETCHED_TIDS: StateFlow<Set<String>> = MutableStateFlow(emptySet())
        private val EMPTY_PREVIEW_DIGESTS: StateFlow<Map<String, ThreadPreviewDigest>> = MutableStateFlow(emptyMap())
    }
}
