package net.jejer.hipda.feature.threaddetail

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import net.jejer.hipda.R
import net.jejer.hipda.data.account.SavedAccount
import net.jejer.hipda.data.auth.AuthRepository
import net.jejer.hipda.data.auth.AuthState
import net.jejer.hipda.data.favorite.FavoriteError
import net.jejer.hipda.data.favorite.FavoriteKind
import net.jejer.hipda.data.favorite.FavoriteMutationResult
import net.jejer.hipda.data.favorite.FavoriteRepository
import net.jejer.hipda.data.local.DraftKey
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.data.network.access.ChallengeState
import net.jejer.hipda.data.network.access.SiteAccessGateway
import net.jejer.hipda.data.post.PostRepository
import net.jejer.hipda.data.post.PostSubmitRequest
import net.jejer.hipda.data.post.PostSubmitResult
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.BlacklistDisplayMode
import net.jejer.hipda.data.settings.SettingsRepository
import net.jejer.hipda.data.threaddetail.*
import net.jejer.hipda.feature.common.ThreadNavArgs
import net.jejer.hipda.feature.common.UiError
import net.jejer.hipda.feature.common.UiErrorAction
import net.jejer.hipda.feature.common.UiErrorMapper
import net.jejer.hipda.feature.threaddetail.chrome.PositionStack
import net.jejer.hipda.feature.threaddetail.chrome.ReadingPositionAnchor
import net.jejer.hipda.feature.threaddetail.chrome.ReadingPositionController
import net.jejer.hipda.feature.threaddetail.chrome.ReadingPositionSnapshot
import net.jejer.hipda.feature.threaddetail.chrome.toReadingFilterTriple
import net.jejer.hipda.feature.threaddetail.chrome.toSnapshot
import net.jejer.hipda.feature.threaddetail.chrome.toThreadDetailFilterUi
import net.jejer.hipda.feature.threaddetail.interact.FloorWarningLoadState
import net.jejer.hipda.feature.threaddetail.interact.fetchFloorWarning
import net.jejer.hipda.parser.threaddetail.PostFloor
import net.jejer.hipda.parser.threaddetail.ThreadDetailPage
import net.jejer.hipda.parser.threaddetail.ThreadPoll
import net.jejer.hipda.ui.challenge.ChallengeFailureKind

/** 帖子详情只看过滤态（支持 `只看楼主` 与 `只看此人`）。 */
@Immutable
sealed interface ThreadDetailFilterUi {
    data object All : ThreadDetailFilterUi
    @Immutable data class AuthorOnly(val authorId: String? = null) : ThreadDetailFilterUi
    @Immutable data class UserOnly(val uid: String, val username: String) : ThreadDetailFilterUi

    fun toRepositoryFilter(): ThreadDetailFilter = when (this) {
        All -> ThreadDetailFilter.All
        is AuthorOnly -> ThreadDetailFilter.AuthorOnly(authorId)
        is UserOnly -> ThreadDetailFilter.UserOnly(uid)
    }
}

@Immutable
data class PendingScrollTarget(
    val id: Long,
    val postId: String?,
    val scrollOffset: Int = 0,
    val highlightPostId: String? = null,
    val smooth: Boolean = false,
    val alignToEnd: Boolean = false,
    val startOfPage: Int? = null,
)

@Immutable
data class HighlightedFloor(val postId: String, val tokenId: Long)

@Immutable
data class ThreadDetailNotice(val id: Long, val error: UiError)

@Immutable
sealed interface ThreadDetailSnackbarEvent {
    val id: Long

    @Immutable
    data class FavoriteUndoable(
        override val id: Long,
        val tokenId: Long,
        val kind: FavoriteKind,
        val tid: String,
        val added: Boolean,
    ) : ThreadDetailSnackbarEvent
}

private data class FavoriteUndoToken(
    val id: Long,
    val kind: FavoriteKind,
    val tid: String,
    val previousActive: Boolean,
    val targetActive: Boolean,
)

@Immutable data class FloorDeleteError(val uiError: UiError? = null, val cooldownMessageSeconds: Int? = null, val customMessage: String? = null)
@Immutable data class FloorDeleteDialogState(val floor: PostFloor, val isDeleting: Boolean = false, val error: FloorDeleteError? = null)

@Immutable
data class ThreadRefreshFeedback(
    val id: Long,
    val newRepliesCount: Int,
    val hasLaterPages: Boolean = false,
)

enum class ReplyCheckState { Idle, Checking, Cooldown }

private data class ThreadRefreshSnapshot(
    val floorIds: Set<String>,
    val maxFloor: Int,
    val lastPage: Int,
)

@Immutable
data class ThreadDetailUiState(
    val tid: String = "",
    val title: String = "",
    val threadAuthorId: String? = null,
    val threadAuthorName: String? = null,
    val page: Int = 1,
    val lastPage: Int = 1,
    val filter: ThreadDetailFilterUi = ThreadDetailFilterUi.All,
    val floors: List<ThreadDetailFloorItem> = emptyList(),
    val isLoading: Boolean = false,
    val isPrefetchResolving: Boolean = false,
    val error: UiError? = null,
    val challengeFailure: ChallengeFailureKind? = null,
    val challengeState: ChallengeState = ChallengeState.Idle,
    val pendingScroll: PendingScrollTarget? = null,
    val firstLoadedPage: Int = 1,
    val lastLoadedPage: Int = 1,
    val isPrepending: Boolean = false,
    val isAppending: Boolean = false,
    val prependError: UiError? = null,
    val appendError: UiError? = null,
    val prependGeneration: Long = 0L,
    val resetEpoch: Long = 0L,
    val fid: Int = 0,
    val currentUserUid: String? = null,
    val highlightedFloor: HighlightedFloor? = null,
    val isPollSubmitting: Boolean = false,
    val pollError: UiError? = null,
    val notice: ThreadDetailNotice? = null,
    val isFavorited: Boolean = false,
    val isAttention: Boolean = false,
    val canPopPositionStack: Boolean = false,
    val forumServer: String = AppSettings.DEFAULT_FORUM_SERVER,
    val blacklistDisplayMode: BlacklistDisplayMode = BlacklistDisplayMode.HIDE,
    val snackbarEvent: ThreadDetailSnackbarEvent? = null,
    val snackbarResetSeq: Long = 0L,
    val deleteDialog: FloorDeleteDialogState? = null,
    val isThreadDeleted: Boolean = false,
    val refreshFeedback: ThreadRefreshFeedback? = null,
    val replyCheck: ReplyCheckState = ReplyCheckState.Idle,
    val revealedBlockedPids: Set<String> = emptySet(),
) {
    val hasPreviousPage: Boolean get() = floors.isNotEmpty() && firstLoadedPage > 1
    val hasNextPage: Boolean get() = floors.isNotEmpty() && lastLoadedPage < lastPage
    val showPrependHeader: Boolean get() = floors.isNotEmpty() && (isPrepending || prependError != null)
    val isLoggedIn: Boolean get() = !currentUserUid.isNullOrBlank()
}

private data class FilterReturnAnchor(val page: Int, val postId: String?, val scrollOffset: Int)

private data class DetailMetaState(
    val tid: String = "",
    val fid: Int = 0,
    val title: String = "",
    val forumName: String? = null,
    val threadAuthorId: String? = null,
    val threadAuthorName: String? = null,
    val page: Int = 1,
    val requestedPage: Int = 1,
    val firstLoadedPage: Int = 1,
    val lastLoadedPage: Int = 1,
    val lastPage: Int = 1,
    val filter: ThreadDetailFilterUi = ThreadDetailFilterUi.All,
    val rawFloors: List<PostFloor> = emptyList(),
    val isLoading: Boolean = false,
    val isPrefetchResolving: Boolean = false,
    val isPrepending: Boolean = false,
    val isAppending: Boolean = false,
    val isAuthRequired: Boolean = false,
    val error: UiError? = null,
    val prependError: UiError? = null,
    val appendError: UiError? = null,
    val challengeFailure: ChallengeFailureKind? = null,
    val pendingScroll: PendingScrollTarget? = null,
    val prependGeneration: Long = 0L,
    val resetEpoch: Long = 0L,
    val currentUserUid: String? = null,
    val highlightedFloor: HighlightedFloor? = null,
    val isPollSubmitting: Boolean = false,
    val pollError: UiError? = null,
    val notice: ThreadDetailNotice? = null,
    val isFavorited: Boolean = false,
    val isAttention: Boolean = false,
    val canPopPositionStack: Boolean = false,
    val forumServer: String = AppSettings.DEFAULT_FORUM_SERVER,
    val blacklistDisplayMode: BlacklistDisplayMode = BlacklistDisplayMode.HIDE,
    val snackbarEvent: ThreadDetailSnackbarEvent? = null,
    val snackbarResetSeq: Long = 0L,
    val deleteDialog: FloorDeleteDialogState? = null,
    val isThreadDeleted: Boolean = false,
    val refreshFeedback: ThreadRefreshFeedback? = null,
    val replyCheck: ReplyCheckState = ReplyCheckState.Idle,
    val revealedBlockedPids: Set<String> = emptySet(),
)

/**
 * 帖子详情 ViewModel（按 `tid` 托管保活；支持双向连续加载、单飞防重、头尾独立错误重试、
 * 本页/跨页精确跳楼与高亮、`只看楼主`/`只看此人` 过滤、1 楼投票提交刷新、带首轮恢复门闩的阅读位置记忆、
 * 返回位置栈、收藏/关注可撤销切换、编辑后原地刷新楼层、删除本人楼层与登录自动重载，并保留 2/3/4/5 参兼容构造）。
 */
@HiltViewModel
class ThreadDetailViewModel(
    private val threadDetailRepository: ThreadDetailRepository,
    private val siteAccessGateway: SiteAccessGateway,
) : ViewModel() {

    private var authRepository: AuthRepository? = null
    private var favoriteRepository: FavoriteRepository? = null
    private var settingsRepository: SettingsRepository? = null
    private var postRepository: PostRepository? = null

    constructor(
        threadDetailRepository: ThreadDetailRepository,
        siteAccessGateway: SiteAccessGateway,
        authRepository: AuthRepository?,
        favoriteRepository: FavoriteRepository? = null,
        settingsRepository: SettingsRepository? = null,
    ) : this(threadDetailRepository, siteAccessGateway) {
        initOptionalRepositories(authRepository, favoriteRepository, settingsRepository, null)
    }

    constructor(
        threadDetailRepository: ThreadDetailRepository,
        siteAccessGateway: SiteAccessGateway,
        authRepository: AuthRepository?,
        postRepository: PostRepository?,
    ) : this(threadDetailRepository, siteAccessGateway) {
        initOptionalRepositories(authRepository, null, null, postRepository)
    }

    @Inject
    constructor(
        threadDetailRepository: ThreadDetailRepository,
        siteAccessGateway: SiteAccessGateway,
        authRepository: AuthRepository,
        favoriteRepository: FavoriteRepository,
        settingsRepository: SettingsRepository,
        postRepository: PostRepository,
    ) : this(threadDetailRepository, siteAccessGateway) {
        initOptionalRepositories(authRepository, favoriteRepository, settingsRepository, postRepository)
    }

    private var boundTid: String? = null
    private var boundTargetPid: String? = null
    private var boundListFingerprint: String? = null
    private var pendingReplyCount: Int? = null
    private var boundOpenLastPage: Boolean = false
    private var boundNavSeq: Long = 0L
    private var bindJob: Job? = null
    private var loadJob: Job? = null
    private var revalidateJob: Job? = null
    private var prependJob: Job? = null
    private var appendJob: Job? = null
    private var pendingPageJump: Pair<Int, ReadingPositionAnchor?>? = null
    private var replyCheckJob: Job? = null
    private val readingPrefetch = ReadingPagePrefetch(viewModelScope)
    private val prefetchEnabled = MutableStateFlow(true)
    private var pollJob: Job? = null
    private var favoriteJob: Job? = null
    private var attentionJob: Job? = null
    private var deleteJob: Job? = null
    private var editRefreshJob: Job? = null
    private var preFilterAnchor: FilterReturnAnchor? = null
    private var latestObservedAnchor: ReadingPositionAnchor? = null
    private var pendingHydrationSnapshot: ReadingPositionSnapshot? = null
    private val positionStack = PositionStack()
    private val readingPositionController = ReadingPositionController(
        scope = viewModelScope,
        savePosition = { s ->
            threadDetailRepository.saveReadingPosition(s.tid, s.page, s.postId, s.offsetPx, s.filterMode, s.filterUid, s.filterUserName)
        },
    )
    private var scrollTokenSeq: Long = 0L
    private var noticeSeq: Long = 0L
    private var snackbarSeq: Long = 0L
    private var snackbarResetSeq: Long = 0L
    private var undoTokenSeq: Long = 0L
    private var activeUndoToken: FavoriteUndoToken? = null
    private var authVersion: Long = 0L
    private var sessionGeneration: Long = 0L
    private val inFlightPages = HashSet<Pair<Long, Int>>()

    private val metaState = MutableStateFlow(DetailMetaState())
    private val observedFloors: Flow<List<ThreadDetailFloorItem>> =
        threadDetailRepository.observeFloors(metaState.map { it.rawFloors }.distinctUntilChanged())

    val uiState: StateFlow<ThreadDetailUiState> = combine(metaState, observedFloors, siteAccessGateway.challengeState) { m, floors, challenge ->
        val synced = floors.size == m.rawFloors.size &&
            floors.firstOrNull()?.postId == m.rawFloors.firstOrNull()?.postId &&
            floors.lastOrNull()?.postId == m.rawFloors.lastOrNull()?.postId
        if (!synced) return@combine null
        val visibleFloors = if (m.blacklistDisplayMode == BlacklistDisplayMode.HIDE && floors.isNotEmpty()) {
            val filtered = floors.filterNot {
                it.isAuthorBlocked && it.floor.floor != 1 && it.postId !in m.revealedBlockedPids
            }
            // 若当前页全部为黑名单楼层，保留首条紧凑提示，避免误触空态并保持上下翻页锚点正常
            filtered.ifEmpty { floors.take(1) }
        } else {
            floors
        }
        ThreadDetailUiState(
            tid = m.tid, title = m.title, threadAuthorId = m.threadAuthorId, threadAuthorName = m.threadAuthorName,
            page = m.page, lastPage = m.lastPage, filter = m.filter, floors = visibleFloors,
            isLoading = m.isLoading, isPrefetchResolving = m.isPrefetchResolving, error = m.error, challengeFailure = m.challengeFailure, challengeState = challenge,
            pendingScroll = m.pendingScroll, firstLoadedPage = m.firstLoadedPage, lastLoadedPage = m.lastLoadedPage,
            isPrepending = m.isPrepending, isAppending = m.isAppending, prependError = m.prependError,
            appendError = m.appendError, prependGeneration = m.prependGeneration, resetEpoch = m.resetEpoch,
            fid = m.fid, currentUserUid = m.currentUserUid, highlightedFloor = m.highlightedFloor,
            isPollSubmitting = m.isPollSubmitting, pollError = m.pollError, notice = m.notice,
            isFavorited = m.isFavorited, isAttention = m.isAttention,
            canPopPositionStack = m.canPopPositionStack, forumServer = m.forumServer,
            blacklistDisplayMode = m.blacklistDisplayMode,
            snackbarEvent = m.snackbarEvent, snackbarResetSeq = m.snackbarResetSeq,
            deleteDialog = m.deleteDialog, isThreadDeleted = m.isThreadDeleted,
            refreshFeedback = m.refreshFeedback, replyCheck = m.replyCheck,
        )
    }.filterNotNull().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), ThreadDetailUiState())

    private fun initOptionalRepositories(
        authRepo: AuthRepository?,
        favRepo: FavoriteRepository?,
        settingsRepo: SettingsRepository?,
        postRepo: PostRepository?,
    ) {
        authRepo?.let { auth ->
            authRepository = auth
            metaState.update { it.copy(currentUserUid = resolveAuthUid(auth.currentAccount.value, auth.authState.value)) }
            observeAuthRecovery(auth)
        }
        favRepo?.let { favoriteRepository = it; attachFavoriteRepository(it) }
        settingsRepo?.let {
            settingsRepository = it
            prefetchEnabled.value = false
            attachSettingsRepository(it)
        }
        postRepo?.let { postRepository = it }
    }

    override fun onCleared() {
        readingPositionController.flushIfHydrated()
        super.onCleared()
    }

    fun bindArgs(
        args: ThreadNavArgs,
        currentAnchorProvider: (() -> ReadingPositionAnchor?)? = null,
    ) {
        val incomingPid = args.targetPid?.trim()?.takeIf { it.isNotEmpty() }
        if (boundTid == args.tid) {
            val isNewNavEvent = args.navSeq != 0L && args.navSeq != boundNavSeq
            when {
                incomingPid != null && (incomingPid != boundTargetPid || isNewNavEvent) -> {
                    boundTargetPid = incomingPid
                    boundOpenLastPage = args.openLastPage
                    boundNavSeq = args.navSeq
                    bindJob?.cancel(); bindJob = null
                    jumpToFloor(
                        targetPid = incomingPid,
                        targetTid = args.tid,
                        fromAnchor = currentAnchorProvider?.invoke(),
                    )
                }
                incomingPid == null && args.openLastPage && (!boundOpenLastPage || isNewNavEvent) -> {
                    boundTargetPid = null
                    boundOpenLastPage = true
                    boundNavSeq = args.navSeq
                    bindJob?.cancel(); bindJob = null
                    jumpToLastPage(fromAnchor = currentAnchorProvider?.invoke())
                }
                else -> {
                    if (incomingPid == null) boundTargetPid = null
                    if (!args.openLastPage) boundOpenLastPage = false
                    boundNavSeq = args.navSeq
                }
            }
            return
        }
        val isRebind = boundTid != null
        // 切换帖子前仅在旧会话已完成首轮恢复时补写未落盘进度（B4-E4 ①）
        readingPositionController.flushIfHydrated()
        boundTid = args.tid
        boundTargetPid = incomingPid
        boundListFingerprint = args.listFingerprint
        pendingReplyCount = args.replyCountAtOpen
        boundOpenLastPage = args.openLastPage
        boundNavSeq = args.navSeq
        preFilterAnchor = null
        latestObservedAnchor = null
        pendingHydrationSnapshot = null
        positionStack.clear()
        bindJob?.cancel(); bindJob = null
        revalidateJob?.cancel(); revalidateJob = null
        cancelPagingJobs()
        pollJob?.cancel(); pollJob = null
        favoriteJob?.cancel(); favoriteJob = null
        attentionJob?.cancel(); attentionJob = null
        deleteJob?.cancel(); deleteJob = null
        editRefreshJob?.cancel(); editRefreshJob = null
        activeUndoToken = null
        readingPositionController.beginSession(args.tid)
        val nextEpoch = ++sessionGeneration
        val activeUid = authRepository?.let { resolveAuthUid(it.currentAccount.value, it.authState.value) }
        val initialFavorited = favoriteRepository?.isFavorite(args.tid) == true
        val initialAttention = favoriteRepository?.isAttention(args.tid) == true
        val isRestoredInitialBind = !isRebind && args.navSeq == 0L
        val canUsePage1Cache = !isRestoredInitialBind && incomingPid == null && !args.openLastPage && !args.authorOnly
        val cachedPage1 = if (canUsePage1Cache) {
            threadDetailRepository.peekCachedPage1(args.tid, args.listFingerprint)
        } else {
            null
        }
        val cachedReadingPos = if (cachedPage1 != null) {
            threadDetailRepository.peekReadingPosition(args.tid)
        } else {
            CachedReadingPosition.Unknown
        }
        val canInstantShowPage1 = cachedPage1 != null && when (cachedReadingPos) {
            CachedReadingPosition.KnownEmpty -> true
            is CachedReadingPosition.Hit -> cachedReadingPos.entity.page <= 1 &&
                cachedReadingPos.entity.filterMode == net.jejer.hipda.data.local.ReadingFilterMode.NONE
            CachedReadingPosition.Unknown -> true
        }
        if (cachedPage1 != null && canInstantShowPage1) {
            val res = cachedPage1.result
            val floors = res.page.floors
            val opUid = resolveAuthorUid(res, floors)
            val opName = floors.firstOrNull { it.floor == 1 }?.author?.takeIf { it.isNotBlank() }
            val resolvedPage = res.pageNumber.coerceAtLeast(1)
            val resolvedLastPage = res.lastPage.coerceAtLeast(resolvedPage)
            val knownScroll = (cachedReadingPos as? CachedReadingPosition.Hit)?.entity
                ?.takeIf { it.page <= 1 && it.pid.isNotBlank() }
                ?.let { PendingScrollTarget(++scrollTokenSeq, it.pid, it.offsetPx.coerceAtLeast(0)) }
            metaState.update { prev ->
                DetailMetaState(
                    tid = args.tid,
                    fid = res.fid.takeIf { f -> f > 0 } ?: args.fid,
                    title = res.title.ifBlank { args.title },
                    forumName = args.forumName ?: res.forumName,
                    threadAuthorId = opUid,
                    threadAuthorName = opName ?: args.author?.takeIf { it.isNotBlank() },
                    page = resolvedPage,
                    requestedPage = resolvedPage,
                    firstLoadedPage = resolvedPage,
                    lastLoadedPage = resolvedPage,
                    lastPage = resolvedLastPage,
                    filter = ThreadDetailFilterUi.All,
                    rawFloors = floors,
                    isLoading = false,
                    isPrefetchResolving = false,
                    pendingScroll = knownScroll,
                    prependGeneration = prev.prependGeneration,
                    resetEpoch = nextEpoch,
                    currentUserUid = resolvePageUserUid(res) ?: activeUid,
                    isFavorited = initialFavorited,
                    isAttention = initialAttention,
                    canPopPositionStack = false,
                    forumServer = prev.forumServer,
                    blacklistDisplayMode = prev.blacklistDisplayMode,
                )
            }
            if (cachedReadingPos != CachedReadingPosition.Unknown) {
                if (cachedReadingPos is CachedReadingPosition.Hit) {
                    pendingHydrationSnapshot = cachedReadingPos.entity.toSnapshot()
                }
                markHydratedIfNeeded(args.tid)
                recordOpenedThread(res, args.forumName)
                if (cachedPage1.isStaleForRevalidate) {
                    launchSilentPage1Revalidation(args.tid, args.forumName, args.listFingerprint, nextEpoch)
                }
            } else {
                // 冷启动尚未知阅读位：首帧先零白屏呈现第 1 页缓存，后台查 Room，仅在确实停留在其它页/过滤态时才跳转
                bindJob = viewModelScope.launch {
                    val saved = threadDetailRepository.getReadingPosition(args.tid)
                    if (nextEpoch != sessionGeneration) return@launch
                    if (saved != null && (saved.page > 1 || saved.filterMode != net.jejer.hipda.data.local.ReadingFilterMode.NONE)) {
                        val savedSnapshot = saved.toSnapshot()
                        pendingHydrationSnapshot = savedSnapshot
                        val restoredFilter = saved.toThreadDetailFilterUi()
                        val restoreAnchor = FilterReturnAnchor(
                            page = saved.page.coerceAtLeast(1),
                            postId = saved.pid.takeIf { it.isNotBlank() },
                            scrollOffset = saved.offsetPx.coerceAtLeast(0),
                        )
                        loadInternal(
                            page = restoreAnchor.page,
                            filter = restoredFilter,
                            priority = AccessPriority.UserBlocking,
                            scrollToTop = false,
                            restoreAnchor = restoreAnchor,
                        )
                    } else {
                        if (saved != null) {
                            pendingHydrationSnapshot = saved.toSnapshot()
                            if (saved.pid.isNotBlank()) {
                                metaState.update { cur ->
                                    if (cur.resetEpoch != nextEpoch) cur
                                    else cur.copy(pendingScroll = PendingScrollTarget(++scrollTokenSeq, saved.pid, saved.offsetPx.coerceAtLeast(0)))
                                }
                            }
                        }
                        markHydratedIfNeeded(args.tid)
                        recordOpenedThread(res, args.forumName)
                        if (cachedPage1.isStaleForRevalidate) {
                            launchSilentPage1Revalidation(args.tid, args.forumName, args.listFingerprint, nextEpoch)
                        }
                    }
                }
            }
            return
        }
        val hasCachedPage1 = canUsePage1Cache && threadDetailRepository.hasFreshPrefetch(args.tid)
        metaState.update { prev ->
            DetailMetaState(
                tid = args.tid, fid = args.fid, title = args.title, forumName = args.forumName,
                threadAuthorName = args.author?.takeIf { it.isNotBlank() },
                isLoading = true, isPrefetchResolving = hasCachedPage1,
                prependGeneration = prev.prependGeneration, resetEpoch = nextEpoch,
                currentUserUid = activeUid,
                isFavorited = initialFavorited,
                isAttention = initialAttention,
                canPopPositionStack = false,
                forumServer = prev.forumServer,
                blacklistDisplayMode = prev.blacklistDisplayMode,
            )
        }
        if (!isRestoredInitialBind && incomingPid != null) {
            loadByPostIdInternal(incomingPid, highlight = true)
        } else if (!isRestoredInitialBind && args.openLastPage) {
            loadLastPageInternal()
        } else if (!isRestoredInitialBind && args.authorOnly) {
            loadInternal(
                page = 1,
                filter = ThreadDetailFilterUi.AuthorOnly(authorId = null),
                priority = AccessPriority.UserBlocking,
                scrollToTop = true,
            )
        } else {
            bindJob = viewModelScope.launch {
                val saved = threadDetailRepository.getReadingPosition(args.tid)
                if (nextEpoch != sessionGeneration) return@launch
                if (saved != null) {
                    val savedSnapshot = saved.toSnapshot()
                    pendingHydrationSnapshot = savedSnapshot
                    val restoredFilter = saved.toThreadDetailFilterUi()
                    val restoreAnchor = FilterReturnAnchor(
                        page = saved.page.coerceAtLeast(1),
                        postId = saved.pid.takeIf { it.isNotBlank() },
                        scrollOffset = saved.offsetPx.coerceAtLeast(0),
                    )
                    loadInternal(
                        page = restoreAnchor.page,
                        filter = restoredFilter,
                        priority = AccessPriority.UserBlocking,
                        scrollToTop = false,
                        restoreAnchor = restoreAnchor,
                    )
                } else if (incomingPid != null) {
                    loadByPostIdInternal(incomingPid, highlight = true)
                } else if (args.openLastPage) {
                    loadLastPageInternal()
                } else {
                    loadInternal(
                        page = 1,
                        filter = ThreadDetailFilterUi.All,
                        priority = AccessPriority.UserBlocking,
                        scrollToTop = isRebind,
                    )
                }
            }
        }
    }

    fun loadPage(page: Int, priority: AccessPriority = AccessPriority.UserBlocking) =
        loadInternal(page, metaState.value.filter, priority, scrollToTop = true)

    fun retry(priority: AccessPriority = AccessPriority.UserBlocking) =
        loadInternal(metaState.value.requestedPage, metaState.value.filter, priority)

    fun loadPreviousPage(priority: AccessPriority = AccessPriority.UserBlocking) =
        launchDirectionalPage(prepend = true, isRetry = false, priority = priority)

    fun loadNextPage(priority: AccessPriority = AccessPriority.UserBlocking) =
        launchDirectionalPage(prepend = false, isRetry = false, priority = priority)

    /** 只有可见的正文才启动预读，离开页面或应用进入后台即释放。 */
    internal suspend fun prefetchWhileReading(tid: String) {
        try {
            combine(uiState, prefetchEnabled) { state, enabled ->
                if (!enabled || state.tid != tid || !state.hasNextPage || state.isLoading ||
                    state.pendingScroll != null || state.isAppending || state.appendError != null ||
                    state.page != state.lastLoadedPage || state.challengeState !is ChallengeState.Idle
                ) null else Triple(state.resetEpoch, state.lastLoadedPage, state.lastPage)
            }.distinctUntilChanged().collect { if (it != null) prefetchReadingPages() }
        } finally {
            readingPrefetch.clear()
        }
    }

    internal fun prefetchReadingPages() {
        val cur = metaState.value
        if (!prefetchEnabled.value || cur.isLoading || cur.isAppending || cur.appendError != null ||
            cur.rawFloors.isEmpty() || cur.lastLoadedPage >= cur.lastPage || cur.pendingScroll != null
        ) return
        val filter = cur.filter.toRepositoryFilter()
        readingPrefetch.prepare(cur.lastLoadedPage + 1, cur.lastPage) { page ->
            threadDetailRepository.loadPage(
                tid = cur.tid, page = page, filter = filter,
                recordHistory = false, forumName = cur.forumName, priority = AccessPriority.BackgroundSilent,
            )
        }
    }

    /** 单次回拉已知末页。若有跨页新增，只更新总页数，后续仍由用户滚动触发加载。 */
    internal fun checkNewReplies() {
        val cur = metaState.value
        val tail = cur.rawFloors.lastOrNull() ?: return
        if (cur.lastLoadedPage != cur.lastPage || cur.isLoading || cur.isPrepending ||
            cur.isAppending || cur.error != null || cur.appendError != null || cur.prependError != null ||
            cur.pendingScroll != null || cur.replyCheck != ReplyCheckState.Idle
        ) return
        revalidateJob?.cancel()
        val generation = sessionGeneration
        metaState.update { it.copy(replyCheck = ReplyCheckState.Checking, refreshFeedback = null) }
        replyCheckJob = viewModelScope.launch {
            val result = threadDetailRepository.loadPageFresh(
                tid = cur.tid, page = cur.lastLoadedPage, filter = cur.filter.toRepositoryFilter(),
                recordHistory = false, forumName = cur.forumName, priority = AccessPriority.UserExplicit,
                bypassCache = true,
            )
            if (!isActive || generation != sessionGeneration) return@launch
            when (result) {
                is ThreadDetailError -> metaState.update {
                    it.copy(replyCheck = ReplyCheckState.Cooldown, notice = ThreadDetailNotice(++noticeSeq, UiErrorMapper.map(result)))
                }
                is ThreadDetailLoadResult.Success -> metaState.update { state ->
                    val incoming = result.page.floors
                    val ids = state.rawFloors.mapTo(HashSet()) { it.postId }
                    // 删楼后楼号可能复用，优先按原末楼 PID 判定新增区间。
                    val anchor = incoming.indexOfFirst { it.postId == tail.postId }
                    val added = incoming.filterIndexed { index, floor ->
                        (if (anchor >= 0) index > anchor else floor.floor > tail.floor) && ids.add(floor.postId)
                    }
                    state.copy(
                        rawFloors = if (added.isEmpty()) state.rawFloors else state.rawFloors + added,
                        lastPage = maxOf(state.lastPage, result.lastPage),
                        replyCheck = ReplyCheckState.Cooldown,
                        refreshFeedback = ThreadRefreshFeedback(++scrollTokenSeq, added.size, result.lastPage > state.lastPage),
                    )
                }
            }
            if (result is ThreadDetailLoadResult.Success) recordOpenedThread(result, cur.forumName)
            delay(2_500L)
            metaState.update { it.copy(replyCheck = ReplyCheckState.Idle) }
        }
    }

    fun retryPrepend(priority: AccessPriority = AccessPriority.UserExplicit) =
        launchDirectionalPage(prepend = true, isRetry = true, priority = priority)

    fun retryAppend(priority: AccessPriority = AccessPriority.UserExplicit) =
        launchDirectionalPage(prepend = false, isRetry = true, priority = priority)

    fun onVisiblePageChanged(visiblePage: Int) {
        metaState.update { cur ->
            val clamped = visiblePage.coerceIn(1, cur.lastPage.coerceAtLeast(1))
            if (cur.rawFloors.isEmpty() || cur.isLoading || clamped == cur.page) cur else cur.copy(page = clamped)
        }
    }

    /** 仅在首轮恢复完成且无待落地滚动时登记当前阅读锚点并驱动去抖保存（闭合 B4-E4 ①）。 */
    fun onReadingPositionChanged(page: Int, postId: String, scrollOffsetPx: Int) {
        val cur = metaState.value
        if (cur.tid.isBlank() || cur.isLoading || cur.pendingScroll != null || cur.rawFloors.isEmpty()) return
        val cleanPid = postId.trim()
        if (cleanPid.isEmpty()) return
        val clampedPage = page.coerceIn(1, cur.lastPage.coerceAtLeast(1))
        val clampedOffset = scrollOffsetPx.coerceAtLeast(0)
        latestObservedAnchor = ReadingPositionAnchor(
            page = clampedPage,
            postId = cleanPid,
            scrollOffsetPx = clampedOffset,
            filter = cur.filter,
        )
        val (filterMode, filterUid, filterUserName) = cur.filter.toReadingFilterTriple()
        readingPositionController.onPositionObserved(
            ReadingPositionSnapshot(
                tid = cur.tid,
                page = clampedPage,
                postId = cleanPid,
                offsetPx = clampedOffset,
                filterMode = filterMode,
                filterUid = filterUid,
                filterUserName = filterUserName,
            ),
        )
    }

    /** 离开帖子时立即刷盘未落盘的阅读进度（首轮恢复未完成时为安全空操作）。 */
    fun flushReadingPosition() {
        readingPositionController.flushIfHydrated()
    }

    /** 刷新当前页（保留当前页码、过滤态与阅读楼层锚点，失败时保留正文仅提示错误）。 */
    fun refreshCurrentPage(restoreAnchor: ReadingPositionAnchor? = null) {
        val cur = metaState.value
        if (cur.tid.isBlank()) return
        threadDetailRepository.invalidatePrefetchCache(cur.tid)
        val anchor = restoreAnchor ?: latestObservedAnchor
        val filterAnchor = anchor?.takeIf { !it.postId.isNullOrBlank() }?.let {
            FilterReturnAnchor(
                page = it.page.coerceIn(1, cur.lastPage.coerceAtLeast(1)),
                postId = it.postId,
                scrollOffset = it.scrollOffsetPx.coerceAtLeast(0),
            )
        }
        val targetPage = (filterAnchor?.page ?: cur.page).coerceAtLeast(1)
        val snapshot = if (cur.rawFloors.isNotEmpty()) {
            ThreadRefreshSnapshot(
                floorIds = cur.rawFloors.mapTo(HashSet(cur.rawFloors.size)) { it.postId },
                maxFloor = cur.rawFloors.maxOfOrNull { it.floor } ?: 0,
                lastPage = cur.lastPage,
            )
        } else {
            null
        }
        loadInternal(
            page = targetPage,
            filter = cur.filter,
            priority = AccessPriority.UserExplicit,
            scrollToTop = false,
            restoreAnchor = filterAnchor,
            keepExistingFloorsOnError = true,
            refreshSnapshot = snapshot,
            bypassCache = true,
        )
    }

    private fun launchSilentPage1Revalidation(
        tid: String,
        forumName: String?,
        listFingerprint: String?,
        expectedEpoch: Long,
    ) {
        revalidateJob?.cancel()
        revalidateJob = viewModelScope.launch {
            val res = threadDetailRepository.loadPageFresh(
                tid = tid,
                page = 1,
                filter = ThreadDetailFilter.All,
                recordHistory = false,
                forumName = forumName,
                priority = AccessPriority.BackgroundSilent,
                bypassCache = true,
                expectedFingerprint = listFingerprint,
            )
            if (expectedEpoch != sessionGeneration || res !is ThreadDetailLoadResult.Success) return@launch
            val freshFloors = res.page.floors
            if (freshFloors.isEmpty()) return@launch
            metaState.update { cur ->
                if (cur.resetEpoch != expectedEpoch || cur.tid != tid || cur.filter !is ThreadDetailFilterUi.All || cur.firstLoadedPage != 1) {
                    return@update cur
                }
                val freshByPid = freshFloors.associateBy { it.postId }
                val oldPage1 = cur.rawFloors.filter { it.page <= 1 }
                val oldMaxFloor = oldPage1.maxOfOrNull { it.floor } ?: 0
                val oldPids = oldPage1.mapTo(HashSet(oldPage1.size)) { it.postId }
                val newPage1Floors = freshFloors.filter { it.postId !in oldPids && it.floor > oldMaxFloor }
                val newRepliesCount = newPage1Floors.size
                val hasLaterPages = res.page.lastPage > cur.lastPage
                var anyEdited = false
                val replacedFloors = cur.rawFloors.map { existing ->
                    val fresh = freshByPid[existing.postId]
                    if (fresh != null && (fresh.blocks != existing.blocks || fresh.postStatus != existing.postStatus || fresh.isWarned != existing.isWarned)) {
                        anyEdited = true
                        fresh.copy(page = existing.page.takeIf { it > 0 } ?: fresh.page)
                    } else {
                        existing
                    }
                }
                // 单页静默追加（不引起当前视口跳动）；跨页时仅更新总页数并轻提示
                val shouldAppendInPlace = cur.lastLoadedPage == 1 && newPage1Floors.isNotEmpty()
                val updatedRawFloors = if (shouldAppendInPlace) {
                    replacedFloors + newPage1Floors.map { it.copy(page = 1) }
                } else {
                    replacedFloors
                }
                val nextTitle = if (res.title.isNotBlank() && res.title != cur.title) res.title else cur.title
                val feedback = if (newRepliesCount > 0 || hasLaterPages) {
                    ThreadRefreshFeedback(
                        id = ++scrollTokenSeq,
                        newRepliesCount = newRepliesCount,
                        hasLaterPages = hasLaterPages,
                    )
                } else {
                    cur.refreshFeedback
                }
                if (!anyEdited && !shouldAppendInPlace && nextTitle == cur.title && feedback == cur.refreshFeedback && res.page.lastPage <= cur.lastPage) {
                    cur
                } else {
                    cur.copy(
                        title = nextTitle,
                        lastPage = maxOf(cur.lastPage, res.page.lastPage).coerceAtLeast(1),
                        rawFloors = if (anyEdited || shouldAppendInPlace) updatedRawFloors else cur.rawFloors,
                        refreshFeedback = feedback,
                    )
                }
            }
        }
    }

    fun dismissRefreshFeedback() {
        metaState.update { if (it.refreshFeedback != null) it.copy(refreshFeedback = null) else it }
    }

    /** 跳到目标页首个可见楼层，连续阅读已加载的页面无需再次下载。 */
    fun jumpToPage(page: Int, fromAnchor: ReadingPositionAnchor? = null) {
        val cur = metaState.value
        if (cur.tid.isBlank() || cur.isLoading) return
        val target = page.coerceIn(1, cur.lastPage.coerceAtLeast(1))
        val anchor = fromAnchor ?: resolveCurrentAnchor(cur)
        when (target) {
            in cur.firstLoadedPage..cur.lastLoadedPage -> landOnLoadedPage(target, anchor)
            cur.firstLoadedPage - 1, cur.lastLoadedPage + 1 -> {
                // 与触底/触顶共用请求。等相邻页成功合入后才记录返回位置并跳转。
                pendingPageJump = target to anchor
                launchDirectionalPage(prepend = target < cur.firstLoadedPage, isRetry = true, priority = AccessPriority.UserBlocking)
            }
            else -> {
                pushCurrentAnchorForJump(anchor)
                loadInternal(
                    target, cur.filter, AccessPriority.UserBlocking, scrollToTop = true,
                    keepExistingFloorsOnError = true, usePrefetch = true,
                )
            }
        }
    }

    private fun landOnLoadedPage(target: Int, anchor: ReadingPositionAnchor?) {
        val firstPid = metaState.value.rawFloors.firstOrNull { it.page == target }?.postId ?: return
        if (anchor != null && (anchor.postId != firstPid || anchor.scrollOffsetPx != 0)) {
            pushCurrentAnchorForJump(anchor)
        }
        cancelPagingJobs(keepPrefetch = true)
        val token = ++scrollTokenSeq
        val nextEpoch = ++sessionGeneration
        metaState.update {
            it.copy(
                page = target,
                resetEpoch = nextEpoch,
                isPrepending = false,
                isAppending = false,
                prependError = null,
                appendError = null,
                pendingScroll = PendingScrollTarget(token, firstPid, startOfPage = target),
                highlightedFloor = null,
            )
        }
    }

    /** 查看新回复（按目标 `pid`、已有落地页或末页定位），跳前压入 [PositionStack]。 */
    fun jumpToNewReply(
        targetPid: String? = null,
        fromAnchor: ReadingPositionAnchor? = null,
        redirectedPage: ThreadDetailPage? = null,
    ) {
        val cur = metaState.value
        if (cur.tid.isBlank()) return
        threadDetailRepository.invalidatePrefetchCache(cur.tid)
        pushCurrentAnchorForJump(fromAnchor)
        val cleanPid = targetPid?.trim()?.takeIf { it.isNotEmpty() }
        val freshRedirect = redirectedPage?.takeIf { page ->
            page.floors.isNotEmpty() &&
                (cur.rawFloors.isEmpty() || cur.rawFloors.none { it.postId == page.floors.last().postId })
        }
        if (freshRedirect != null) {
            val resolvedPid = cleanPid?.takeIf { pid -> freshRedirect.floors.any { it.postId == pid } }
                ?: freshRedirect.floors.last().postId
            val token = ++scrollTokenSeq
            val res = ThreadDetailLoadResult.Success(
                page = freshRedirect,
                filter = ThreadDetailFilter.All,
                forumName = cur.forumName,
                threadAuthorId = cur.threadAuthorId ?: freshRedirect.floors.firstOrNull { it.floor == 1 }?.uid,
                targetPostId = resolvedPid,
            )
            preFilterAnchor = null
            cancelPagingJobs()
            loadJob?.cancel()
            ++sessionGeneration
            recordOpenedThread(res, cur.forumName)
            commitSinglePageSuccess(
                curTid = cur.tid,
                res = res,
                resolvedFilter = ThreadDetailFilterUi.All,
                pendingScroll = PendingScrollTarget(token, resolvedPid, 0, highlightPostId = resolvedPid),
                highlightedFloor = HighlightedFloor(resolvedPid, token),
            )
            return
        }
        if (cleanPid != null && cur.rawFloors.none { it.postId == cleanPid }) {
            loadByPostIdInternal(cleanPid, highlight = true)
        } else {
            loadLastPageInternal(highlightLast = true)
        }
    }

    /** 末页末尾附近回复成功：不压位置栈，直接合入新楼层（或刷新末页）并平滑滚至新楼。 */
    fun onReplySuccessAtTail(redirectedPage: ThreadDetailPage? = null, submittedPid: String? = null) {
        val cur = metaState.value
        if (cur.tid.isBlank()) return
        threadDetailRepository.invalidatePrefetchCache(cur.tid)
        val freshRedirect = redirectedPage?.takeIf { page ->
            page.floors.isNotEmpty() &&
                (cur.rawFloors.isEmpty() || cur.rawFloors.none { it.postId == page.floors.last().postId })
        }
        if (freshRedirect == null) {
            loadLastPageInternal(smoothScroll = true, highlightLast = true)
            return
        }
        val incoming = freshRedirect.floors
        recordOpenedThread(ThreadDetailLoadResult.Success(freshRedirect), cur.forumName)
        val targetPid = submittedPid?.takeIf { pid -> incoming.any { it.postId == pid } } ?: incoming.last().postId
        val token = ++scrollTokenSeq
        cancelPagingJobs()
        revalidateJob?.cancel(); revalidateJob = null
        loadJob?.cancel()
        val nextEpoch = ++sessionGeneration
        val wasFiltered = cur.filter !is ThreadDetailFilterUi.All
        if (wasFiltered) {
            preFilterAnchor = null
        }
        metaState.update { state ->
            val incomingPage = freshRedirect.page.coerceAtLeast(1)
            val mergedFloors = when {
                wasFiltered -> incoming
                incomingPage in state.firstLoadedPage..state.lastLoadedPage -> {
                    val incomingIds = incoming.mapTo(HashSet(incoming.size)) { it.postId }
                    val keptEarlier = state.rawFloors.filter { it.page < incomingPage && it.postId !in incomingIds }
                    keptEarlier + incoming
                }
                incomingPage == state.lastLoadedPage + 1 -> {
                    val existingIds = state.rawFloors.mapTo(HashSet(state.rawFloors.size + incoming.size)) { it.postId }
                    state.rawFloors + incoming.filter { existingIds.add(it.postId) }
                }
                else -> incoming
            }
            val nextFirst = if (!wasFiltered && incomingPage in state.firstLoadedPage..(state.lastLoadedPage + 1)) {
                state.firstLoadedPage
            } else {
                incomingPage
            }
            val nextLastPage = maxOf(state.lastPage, freshRedirect.lastPage, incomingPage).coerceAtLeast(1)
            state.copy(
                page = incomingPage,
                requestedPage = incomingPage,
                firstLoadedPage = nextFirst,
                lastLoadedPage = incomingPage,
                lastPage = nextLastPage,
                filter = if (wasFiltered) ThreadDetailFilterUi.All else state.filter,
                rawFloors = mergedFloors,
                isLoading = false,
                isPrepending = false,
                isAppending = false,
                prependError = null,
                appendError = null,
                resetEpoch = nextEpoch,
                pendingScroll = PendingScrollTarget(token, targetPid, 0, highlightPostId = targetPid, smooth = true),
                highlightedFloor = HighlightedFloor(targetPid, token),
            )
        }
    }

    /**
     * 系统返回优先从 [PositionStack] 出栈并经单一滚动权威恢复跳前锚点：
     * - 若目标页已在当前连续区间且过滤态一致，原地零网络定位回位；
     * - 否则重新加载目标页并在首帧测量前精确落位；
     * - 栈空时返回 `false`，交由外层（`E3` 多栏返回栈或单栏返回）继续处理。
     */
    fun popPosition(): Boolean {
        val anchor = positionStack.pop() ?: return false
        val cur = metaState.value
        val hasRemaining = positionStack.isNotEmpty
        val canRestoreInPlace = anchor.filter == cur.filter &&
            anchor.page in cur.firstLoadedPage..cur.lastLoadedPage &&
            (anchor.postId == null || cur.rawFloors.any { it.postId == anchor.postId })
        if (canRestoreInPlace) {
            cancelPagingJobs(keepPrefetch = true)
            val token = ++scrollTokenSeq
            val nextEpoch = ++sessionGeneration
            metaState.update {
                it.copy(
                    page = anchor.page.coerceIn(1, it.lastPage.coerceAtLeast(1)),
                    resetEpoch = nextEpoch,
                    isPrepending = false,
                    isAppending = false,
                    prependError = null,
                    appendError = null,
                    highlightedFloor = null,
                    pendingScroll = PendingScrollTarget(token, anchor.postId, anchor.scrollOffsetPx),
                    canPopPositionStack = hasRemaining,
                )
            }
        } else {
            metaState.update { it.copy(canPopPositionStack = hasRemaining) }
            loadInternal(
                page = anchor.page,
                filter = anchor.filter,
                priority = AccessPriority.UserBlocking,
                scrollToTop = anchor.postId == null && anchor.scrollOffsetPx == 0,
                restoreAnchor = FilterReturnAnchor(anchor.page, anchor.postId, anchor.scrollOffsetPx),
            )
        }
        return true
    }

    fun toggleAuthorOnly(anchorPostId: String? = null, anchorScrollOffset: Int = 0) {
        val cur = metaState.value
        if (cur.tid.isBlank()) return
        if (cur.filter is ThreadDetailFilterUi.AuthorOnly) {
            clearFilter()
            return
        }
        savePreFilterAnchorIfAll(cur, anchorPostId, anchorScrollOffset)
        loadInternal(1, ThreadDetailFilterUi.AuthorOnly(cur.threadAuthorId), AccessPriority.UserBlocking, scrollToTop = true)
    }

    fun filterByUser(uid: String, username: String, anchorPostId: String? = null, anchorScrollOffset: Int = 0) {
        val cur = metaState.value
        val cleanUid = uid.trim()
        if (cur.tid.isBlank() || cleanUid.isBlank()) return
        savePreFilterAnchorIfAll(cur, anchorPostId, anchorScrollOffset)
        loadInternal(1, ThreadDetailFilterUi.UserOnly(cleanUid, username.ifBlank { cleanUid }), AccessPriority.UserBlocking, scrollToTop = true)
    }

    fun clearFilter() {
        val cur = metaState.value
        if (cur.tid.isBlank() || cur.filter is ThreadDetailFilterUi.All) return
        val anchor = preFilterAnchor
        preFilterAnchor = null
        loadInternal(anchor?.page ?: 1, ThreadDetailFilterUi.All, AccessPriority.UserBlocking, scrollToTop = anchor == null, restoreAnchor = anchor)
    }

    /**
     * 本页或跨页精确跳楼（闭合 `R-BATCH5 B4-E2c` 与 `R-E2c S1-R2`）：
     * - 跳楼前将当前锚点压入 [PositionStack]；
     * - 本页分支在递增 `sessionGeneration` 时同步 [cancelPagingJobs] 并复位 `isPrepending`/`isAppending`，
     *   避免在途预取被世代抛弃后把连续加载永久锁死；
     * - 跨页分支调用 `D5.loadByPostId` 加载目标页并按稳定键 `floor:$targetPid` 滚入视口后高亮。
     */
    fun jumpToFloor(targetPid: String, targetTid: String? = null, fromAnchor: ReadingPositionAnchor? = null) {
        jumpToFloorInternal(targetPid, targetTid, fromAnchor, alignToEnd = false)
    }

    private fun jumpToFloorInternal(
        targetPid: String,
        targetTid: String?,
        fromAnchor: ReadingPositionAnchor?,
        alignToEnd: Boolean,
    ) {
        val cur = metaState.value
        val cleanPid = targetPid.trim()
        if (cur.tid.isBlank() || cleanPid.isBlank()) return
        if (cur.rawFloors.any { it.postId == cleanPid }) {
            val currentAnchor = fromAnchor ?: resolveCurrentAnchor(cur)
            if (currentAnchor != null && (alignToEnd || currentAnchor.postId != cleanPid || currentAnchor.scrollOffsetPx != 0)) {
                pushCurrentAnchorForJump(currentAnchor)
            }
            cancelPagingJobs(keepPrefetch = true)
            val token = ++scrollTokenSeq
            val nextEpoch = ++sessionGeneration
            metaState.update {
                it.copy(
                    resetEpoch = nextEpoch, isPrepending = false, isAppending = false,
                    prependError = null, appendError = null,
                    pendingScroll = PendingScrollTarget(token, cleanPid, 0, highlightPostId = cleanPid, alignToEnd = alignToEnd),
                    highlightedFloor = HighlightedFloor(cleanPid, token),
                    canPopPositionStack = positionStack.isNotEmpty,
                    revealedBlockedPids = it.revealedBlockedPids + cleanPid,
                )
            }
            return
        }
        val cleanTid = targetTid?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanTid != null && cleanTid != cur.tid) return
        pushCurrentAnchorForJump(fromAnchor)
        loadByPostIdInternal(cleanPid, highlight = true)
    }

    fun jumpToFirstFloor(fromAnchor: ReadingPositionAnchor? = null) = jumpToPage(1, fromAnchor)

    /** 单页或已加载区间内按楼层号原地跳转（匹配该楼层或最近的后续楼层，压入 [PositionStack] 并短暂高亮）。 */
    fun jumpToFloorNumber(targetFloor: Int, fromAnchor: ReadingPositionAnchor? = null) {
        val cur = metaState.value
        if (cur.tid.isBlank() || cur.rawFloors.isEmpty()) return
        val resolved = cur.rawFloors.firstOrNull { it.floor >= targetFloor } ?: cur.rawFloors.last()
        jumpToFloor(targetPid = resolved.postId, targetTid = cur.tid, fromAnchor = fromAnchor)
    }

    /** 同帖跳至末页末楼（先压入 [PositionStack]，经 `PrependAnchorController` 定位并高亮，覆盖 `R-M7-G1 S2`）。 */
    fun jumpToLastPage(fromAnchor: ReadingPositionAnchor? = null) {
        val cur = metaState.value
        if (cur.tid.isBlank()) return
        if (cur.lastLoadedPage >= cur.lastPage && cur.rawFloors.isNotEmpty()) {
            jumpToFloorInternal(cur.rawFloors.last().postId, cur.tid, fromAnchor, alignToEnd = true)
            return
        }
        pushCurrentAnchorForJump(fromAnchor)
        if (cur.filter !is ThreadDetailFilterUi.All) {
            loadInternal(cur.lastPage, cur.filter, AccessPriority.UserBlocking, scrollToLast = true, usePrefetch = true)
        } else {
            loadLastPageInternal(highlightLast = true, prefetchedPage = cur.lastPage)
        }
    }

    // 只保留阅读会话内的跨页预览，重新打开时依然按最新黑名单映射。
    private val previewFloors = object : LinkedHashMap<String, PostFloor>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PostFloor>): Boolean = size > 12
    }

    /** 只读预览，不切换详情区间，不写浏览记录或跳楼栈。 */
    internal suspend fun loadReplyPreview(pid: String, tid: String?): ThreadDetailFloorItem? {
        val cur = metaState.value
        if (pid.isBlank() || cur.tid.isBlank() || (!tid.isNullOrBlank() && tid != cur.tid)) return null
        val generation = sessionGeneration
        val floor = cur.rawFloors.firstOrNull { it.postId == pid } ?: previewFloors[pid] ?: run {
            val result = threadDetailRepository.loadByPostId(
                pid = pid, tid = cur.tid, recordHistory = false, forumName = cur.forumName,
                priority = AccessPriority.BackgroundSilent,
            ) as? ThreadDetailLoadResult.Success ?: return null
            val latest = metaState.value
            if (generation != sessionGeneration || result.tid != cur.tid ||
                latest.currentUserUid != cur.currentUserUid || latest.forumServer != cur.forumServer
            ) return null
            val found = result.page.findFloorByPostId(pid) ?: return null
            previewFloors[pid] = found
            found
        }
        return threadDetailRepository.mapFloorsWithBlacklist(listOf(floor)).firstOrNull()
    }

    /** 拉取被警告楼层对应的 `misc.php?action=viewwarning` 记录（经项目统一 [SiteAccessGateway]）。 */
    suspend fun loadFloorWarning(uid: String): FloorWarningLoadState {
        val cur = metaState.value
        return fetchFloorWarning(
            siteAccessGateway = siteAccessGateway,
            forumServer = cur.forumServer,
            tid = cur.tid,
            uid = uid,
        )
    }

    fun toggleFavorite() = toggleFavoriteKind(FavoriteKind.FAVORITE)

    fun toggleAttention() = toggleFavoriteKind(FavoriteKind.ATTENTION)

    /** 按独立撤销令牌恢复对应那一次收藏/关注操作；已确认或失效的旧令牌直接忽略。 */
    fun undoFavoriteMutation(tokenId: Long) {
        val token = activeUndoToken?.takeIf { it.id == tokenId } ?: return
        val cur = metaState.value
        if (cur.tid != token.tid || token.tid.isBlank()) return
        if (cur.currentUserUid.isNullOrBlank()) {
            activeUndoToken = null
            emitLoginNotice()
            return
        }
        enqueueFavoriteMutation(kind = token.kind, tid = token.tid, targetActive = token.previousActive, undoToken = null)
    }

    fun consumeSnackbarEvent(eventId: Long) {
        metaState.update { cur ->
            if (cur.snackbarEvent?.id == eventId) cur.copy(snackbarEvent = null) else cur
        }
    }

    fun consumePendingScroll(tokenId: Long) {
        metaState.update { cur ->
            val pending = cur.pendingScroll
            if (pending?.id != tokenId) {
                cur
            } else {
                cur.copy(pendingScroll = null)
            }
        }
    }

    fun onHighlightFinished(tokenId: Long) {
        metaState.update { cur ->
            if (cur.highlightedFloor?.tokenId == tokenId) cur.copy(highlightedFloor = null) else cur
        }
    }

    fun consumeNotice(noticeId: Long) {
        metaState.update { cur ->
            if (cur.notice?.id == noticeId) cur.copy(notice = null) else cur
        }
    }

    fun clearPollError() {
        metaState.update { if (it.pollError != null) it.copy(pollError = null) else it }
    }

    /** 编辑楼层成功后原地刷新该楼层内容（优先复用服务端跳转页，否则静默回拉），不重置阅读位置。 */
    fun onPostEdited(pid: String, page: Int? = null, redirectedPage: ThreadDetailPage? = null) {
        val cleanPid = pid.trim(); val cur = metaState.value
        if (cleanPid.isEmpty() || cur.tid.isBlank()) return
        readingPrefetch.clear()
        threadDetailRepository.invalidatePrefetchCache(cur.tid)
        redirectedPage?.floors?.firstOrNull { it.postId == cleanPid }?.let { applyEditedFloorInPlace(cleanPid, it, redirectedPage.title); return }
        val gen = sessionGeneration
        val targetPage = cur.rawFloors.firstOrNull { it.postId == cleanPid }?.page?.takeIf { it > 0 } ?: page?.takeIf { it > 0 } ?: cur.page
        editRefreshJob?.cancel()
        editRefreshJob = viewModelScope.launch {
            val fromPage = (threadDetailRepository.loadPageFresh(cur.tid, targetPage, cur.filter.toRepositoryFilter(), recordHistory = false, forumName = cur.forumName, priority = AccessPriority.UserBlocking, bypassCache = true) as? ThreadDetailLoadResult.Success)
                ?.let { ok -> ok.page.floors.firstOrNull { it.postId == cleanPid }?.let { it to ok.title } }
            if (gen != sessionGeneration) return@launch
            if (fromPage != null) { applyEditedFloorInPlace(cleanPid, fromPage.first, fromPage.second); return@launch }
            (threadDetailRepository.loadByPostId(cleanPid, cur.tid, recordHistory = false, forumName = cur.forumName, priority = AccessPriority.UserBlocking) as? ThreadDetailLoadResult.Success)
                ?.takeIf { gen == sessionGeneration }?.let { ok -> ok.page.floors.firstOrNull { it.postId == cleanPid }?.let { applyEditedFloorInPlace(cleanPid, it, ok.title) } }
        }
    }

    private fun applyEditedFloorInPlace(pid: String, updated: PostFloor, refreshedTitle: String) = metaState.update { s ->
        if (s.rawFloors.none { it.postId == pid }) s else s.copy(
            title = if (updated.floor == 1 && refreshedTitle.isNotBlank()) refreshedTitle else s.title,
            rawFloors = s.rawFloors.map { if (it.postId == pid) updated.copy(page = it.page.takeIf { p -> p > 0 } ?: updated.page) else it },
        )
    }

    /** 打开删除自己楼层的二次确认框（零网络请求）。 */
    fun requestDeleteFloor(floor: PostFloor) {
        val cur = metaState.value
        if (cur.tid.isBlank() || cur.deleteDialog?.isDeleting == true) return
        val liveUid = resolveLiveUserUid(cur.currentUserUid)
        if (liveUid.isNullOrBlank()) { emitLoginNotice(); return }
        if (liveUid == floor.uid) metaState.update { it.copy(currentUserUid = liveUid, deleteDialog = FloorDeleteDialogState(floor)) }
    }

    /** 取消或返回关闭删除确认框（删除进行中防误关；零网络请求）。 */
    fun dismissDeleteFloorDialog() {
        val dialog = metaState.value.deleteDialog ?: return
        if (!dialog.isDeleting) metaState.update { it.copy(deleteDialog = null) }
    }

    /** 确认删除自己楼层（不可撤销，严禁弹撤销 Snackbar；成功移除楼层保位/末页删空回上一页/整帖删除关闭，失败保留楼层原地提示）。 */
    fun confirmDeleteFloor() {
        val cur = metaState.value; val dialog = cur.deleteDialog ?: return
        if (dialog.isDeleting || deleteJob?.isActive == true || cur.tid.isBlank()) return
        val repo = postRepository ?: run { metaState.update { it.copy(deleteDialog = dialog.copy(error = FloorDeleteError(UiError(R.string.common_error_load_failed)))) }; return }
        val liveUid = resolveLiveUserUid(cur.currentUserUid)
        if (liveUid.isNullOrBlank() || liveUid != dialog.floor.uid) {
            metaState.update { it.copy(currentUserUid = liveUid, deleteDialog = null) }
            return
        }
        val floor = dialog.floor; val gen = sessionGeneration
        val req = PostSubmitRequest.DeletePost(cur.fid.coerceAtLeast(0), cur.tid, floor.postId, floor.page.takeIf { it > 0 } ?: cur.page.coerceAtLeast(1), draftKey = runCatching { DraftKey.edit(floor.postId.trim()) }.getOrNull())
        metaState.update { it.copy(deleteDialog = dialog.copy(isDeleting = true, error = null)) }
        deleteJob = viewModelScope.launch {
            val result = runCatching { repo.submitPost(req) }.onFailure { if (it is CancellationException) throw it }.getOrElse { PostSubmitResult.NetworkError(it.message.orEmpty(), it) }
            if (gen != sessionGeneration) return@launch
            if (result is PostSubmitResult.Success) {
                handleDeleteFloorSuccess(floor, result)
            } else {
                val err = mapDeleteFailure(result)
                metaState.update { s -> s.copy(deleteDialog = s.deleteDialog?.copy(isDeleting = false, error = err)) }
            }
        }
    }

    private fun handleDeleteFloorSuccess(floor: PostFloor, result: PostSubmitResult.Success) {
        previewFloors.clear()
        readingPrefetch.clear()
        cancelReplyCheck()
        threadDetailRepository.invalidatePrefetchCache(metaState.value.tid)
        if (result.threadDeleted) {
            metaState.update { it.copy(deleteDialog = null, isThreadDeleted = true) }
            return
        }
        val latest = metaState.value
        val remaining = latest.rawFloors.filterNot { it.postId == floor.postId }
        if (remaining.isEmpty()) {
            val redirected = result.redirectedPage?.takeIf { latest.filter is ThreadDetailFilterUi.All }
            val redirectedFloors = redirected?.floors?.filterNot { it.postId == floor.postId }.orEmpty()
            if (redirected != null && redirectedFloors.isNotEmpty()) {
                commitRedirectedPageAfterDelete(redirected, redirectedFloors)
                return
            }
            val currentPage = maxOf(latest.page, floor.page).coerceAtLeast(1)
            val fallbackPage = when {
                result.redirectedPage != null && result.redirectedPage.page in 1 until currentPage -> result.redirectedPage.page
                currentPage > 1 -> currentPage - 1
                latest.lastPage > 1 -> 1
                else -> null
            }
            if (fallbackPage != null) {
                metaState.update { it.copy(deleteDialog = null, highlightedFloor = null) }
                loadInternal(
                    page = fallbackPage,
                    filter = latest.filter,
                    priority = AccessPriority.UserBlocking,
                    scrollToLast = fallbackPage < currentPage,
                    bypassCache = true,
                )
            } else {
                metaState.update { it.copy(rawFloors = emptyList(), highlightedFloor = null, deleteDialog = null) }
            }
            return
        }
        val maxRemainingPage = remaining.maxOf { it.page }.coerceAtLeast(1)
        val emptiedTailPage = floor.page > 0 && floor.page == latest.lastLoadedPage && remaining.none { it.page == floor.page }
        metaState.update { s ->
            val nextLastLoaded = if (emptiedTailPage) minOf(s.lastLoadedPage, maxRemainingPage) else s.lastLoadedPage
            val serverLast = result.redirectedPage?.lastPage?.takeIf { it > 0 }
            val nextLastPage = when {
                serverLast != null -> maxOf(serverLast, nextLastLoaded)
                emptiedTailPage && s.lastLoadedPage >= s.lastPage -> maxRemainingPage
                else -> s.lastPage
            }
            s.copy(
                page = s.page.coerceAtMost(nextLastPage),
                lastLoadedPage = nextLastLoaded,
                lastPage = nextLastPage,
                rawFloors = remaining,
                highlightedFloor = s.highlightedFloor?.takeUnless { it.postId == floor.postId },
                deleteDialog = null,
            )
        }
    }

    private fun commitRedirectedPageAfterDelete(redirected: ThreadDetailPage, floors: List<PostFloor>) {
        val resolvedPage = redirected.page.coerceAtLeast(1)
        val resolvedLastPage = redirected.lastPage.coerceAtLeast(resolvedPage)
        val opUid = floors.firstOrNull { it.floor == 1 }?.uid?.takeIf { it.isNotBlank() }
        val opName = floors.firstOrNull { it.floor == 1 }?.author?.takeIf { it.isNotBlank() }
        val generation = ++sessionGeneration
        val scrollTarget = PendingScrollTarget(++scrollTokenSeq, floors.lastOrNull()?.postId, 0)
        cancelPagingJobs()
        revalidateJob?.cancel(); revalidateJob = null
        loadJob?.cancel()
        metaState.update { s ->
            s.copy(
                fid = redirected.fid.takeIf { it > 0 } ?: s.fid,
                title = redirected.title.ifBlank { s.title },
                threadAuthorId = opUid ?: s.threadAuthorId,
                threadAuthorName = opName ?: s.threadAuthorName,
                page = resolvedPage,
                requestedPage = resolvedPage,
                firstLoadedPage = resolvedPage,
                lastLoadedPage = resolvedPage,
                lastPage = resolvedLastPage,
                rawFloors = floors,
                isLoading = false,
                isPrepending = false,
                isAppending = false,
                isAuthRequired = false,
                error = null,
                prependError = null,
                appendError = null,
                challengeFailure = null,
                pendingScroll = scrollTarget,
                highlightedFloor = null,
                resetEpoch = generation,
                deleteDialog = null,
            )
        }
    }

    private fun mapDeleteFailure(result: PostSubmitResult): FloorDeleteError = when (result) {
        is PostSubmitResult.CooldownActive -> FloorDeleteError(cooldownMessageSeconds = result.remainingSeconds.coerceAtLeast(1))
        is PostSubmitResult.AuthRequired -> FloorDeleteError(UiErrorMapper.mapAuthRequired(result.reason))
        is PostSubmitResult.ChallengeRequired -> FloorDeleteError(UiError(if (result.rejected) R.string.challenge_status_rejected else R.string.challenge_status_incomplete, action = UiErrorAction.Reverify))
        PostSubmitResult.RealNameBindRequired -> FloorDeleteError(UiError(R.string.compose_error_real_name_required))
        is PostSubmitResult.SiteError -> FloorDeleteError(UiError(R.string.common_error_load_failed, result.message.trim().ifEmpty { null }), customMessage = result.message.trim().ifEmpty { null })
        is PostSubmitResult.NetworkError -> FloorDeleteError(UiError(R.string.common_error_network, result.message.trim().ifEmpty { null }))
        is PostSubmitResult.InvalidInput -> FloorDeleteError(UiError(R.string.common_error_load_failed, result.message.trim().ifEmpty { null }), customMessage = result.message.trim().ifEmpty { null })
        else -> FloorDeleteError(UiError(R.string.common_error_load_failed))
    }

    fun submitPollVote(poll: ThreadPoll, optionIds: List<String>) {
        val cur = metaState.value
        if (cur.tid.isBlank() || cur.isPollSubmitting || pollJob?.isActive == true) return
        if (cur.currentUserUid.isNullOrBlank()) {
            metaState.update { it.copy(pollError = UiError(R.string.thread_detail_login_to_operate, action = UiErrorAction.Login)) }
            return
        }
        val formhash = poll.formhash?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val maxChoices = poll.maxChoices.coerceAtLeast(1)
        val distinctIds = optionIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (distinctIds.isEmpty() || distinctIds.size > maxChoices) return

        val generation = sessionGeneration
        val fid = cur.fid
        val tid = cur.tid
        metaState.update { it.copy(isPollSubmitting = true, pollError = null) }
        pollJob = viewModelScope.launch {
            when (val res = threadDetailRepository.submitPollVote(fid, tid, formhash, distinctIds, maxChoices)) {
                is PollVoteResult.Success -> {
                    if (generation != sessionGeneration) return@launch
                    metaState.update { state ->
                        val refreshed = res.refreshedPage
                        val updatedFloors = mergeRefreshedPage1Floors(state.rawFloors, refreshed.floors, res.poll, state.filter)
                        state.copy(
                            fid = refreshed.fid.takeIf { it > 0 } ?: state.fid,
                            title = refreshed.title.ifBlank { state.title },
                            lastPage = if (state.filter is ThreadDetailFilterUi.All) {
                                maxOf(state.lastPage, refreshed.lastPage).coerceAtLeast(1)
                            } else {
                                state.lastPage
                            },
                            rawFloors = updatedFloors,
                            isPollSubmitting = false,
                            pollError = null,
                        )
                    }
                }
                is ThreadDetailError -> {
                    if (generation != sessionGeneration) return@launch
                    val mapped = UiErrorMapper.map(res)
                    val uiError = if (res is ThreadDetailError.AuthRequired) {
                        UiError(R.string.thread_detail_login_to_operate, mapped.details, UiErrorAction.Login)
                    } else {
                        mapped
                    }
                    metaState.update { it.copy(isPollSubmitting = false, pollError = uiError) }
                }
            }
        }
    }

    private fun savePreFilterAnchorIfAll(cur: DetailMetaState, anchorPostId: String?, anchorScrollOffset: Int) {
        if (cur.filter !is ThreadDetailFilterUi.All) return
        val anchorFloor = anchorPostId?.let { pid -> cur.rawFloors.firstOrNull { it.postId == pid } } ?: cur.rawFloors.firstOrNull()
        preFilterAnchor = FilterReturnAnchor(
            page = anchorFloor?.page ?: cur.page,
            postId = anchorPostId ?: anchorFloor?.postId,
            scrollOffset = anchorScrollOffset.coerceAtLeast(0),
        )
    }

    private fun mergeRefreshedPage1Floors(
        currentFloors: List<PostFloor>,
        refreshedPage1Floors: List<PostFloor>,
        refreshedPoll: ThreadPoll?,
        filter: ThreadDetailFilterUi,
    ): List<PostFloor> {
        val resolvedPoll = refreshedPoll ?: refreshedPage1Floors.firstOrNull { it.floor == 1 }?.poll
        // S1：只看楼主/只看此人激活态下投票刷新仅原地更新 1 楼的 poll，绝不混入全帖非目标作者楼层
        if (filter !is ThreadDetailFilterUi.All) {
            if (resolvedPoll == null) return currentFloors
            return currentFloors.map { if (it.floor == 1) it.copy(poll = resolvedPoll) else it }
        }
        if (refreshedPage1Floors.isEmpty()) {
            if (resolvedPoll == null) return currentFloors
            return currentFloors.map { if (it.floor == 1) it.copy(poll = resolvedPoll) else it }
        }
        val normalizedPage1 = if (resolvedPoll != null) {
            refreshedPage1Floors.map { if (it.floor == 1) it.copy(poll = resolvedPoll) else it }
        } else {
            refreshedPage1Floors
        }
        val laterPages = currentFloors.filter { it.page > 1 }
        if (laterPages.isEmpty()) return normalizedPage1
        val page1Ids = normalizedPage1.mapTo(HashSet(normalizedPage1.size)) { it.postId }
        return normalizedPage1 + laterPages.filter { it.postId !in page1Ids }
    }

    private fun cancelReplyCheck() {
        replyCheckJob?.cancel()
        replyCheckJob = null
        if (metaState.value.replyCheck != ReplyCheckState.Idle) {
            metaState.update { it.copy(replyCheck = ReplyCheckState.Idle) }
        }
    }

    private fun cancelPagingJobs(keepPrefetch: Boolean = false) {
        pendingPageJump = null
        previewFloors.clear()
        if (!keepPrefetch) readingPrefetch.clear()
        cancelReplyCheck()
        prependJob?.cancel(); prependJob = null
        appendJob?.cancel(); appendJob = null
        inFlightPages.clear()
    }

    private fun launchDirectionalPage(prepend: Boolean, isRetry: Boolean, priority: AccessPriority) {
        val cur = metaState.value
        if (cur.tid.isBlank() || cur.isLoading || cur.rawFloors.isEmpty()) return
        if (prepend && (cur.isPrepending || prependJob?.isActive == true || (!isRetry && cur.prependError != null))) return
        if (!prepend && (cur.isAppending || appendJob?.isActive == true || (!isRetry && cur.appendError != null))) return
        val targetPage = if (prepend) cur.firstLoadedPage - 1 else cur.lastLoadedPage + 1
        val generation = sessionGeneration
        val flightKey = generation to targetPage
        if (targetPage !in 1..cur.lastPage || targetPage in cur.firstLoadedPage..cur.lastLoadedPage || !inFlightPages.add(flightKey)) return

        val filterSnapshot = cur.filter
        metaState.update { if (prepend) it.copy(isPrepending = true, prependError = null) else it.copy(isAppending = true, appendError = null) }
        val job = viewModelScope.launch {
            try {
                val cached = if (prepend) null else readingPrefetch.take(targetPage)
                val res = cached ?: threadDetailRepository.loadPage(
                    cur.tid, targetPage, filterSnapshot.toRepositoryFilter(),
                    recordHistory = false, forumName = cur.forumName, priority = priority,
                )
                if (generation != sessionGeneration) return@launch
                when (res) {
                    is ThreadDetailLoadResult.Success -> {
                        mergeDirectionalSuccess(prepend, targetPage, res)
                        if (!prepend && !res.hasNextPage) recordOpenedThread(res, cur.forumName)
                        pendingPageJump?.takeIf { it.first == targetPage }?.let { (_, anchor) ->
                            landOnLoadedPage(res.pageNumber, anchor)
                        }
                    }
                    is ThreadDetailError -> UiErrorMapper.map(res).let { err ->
                        // 从底栏主动翻页时，失败行可能还在屏幕外。
                        val notice = if (pendingPageJump?.first == targetPage) ThreadDetailNotice(++noticeSeq, err) else null
                        metaState.update {
                            if (prepend) it.copy(isPrepending = false, prependError = err, notice = notice ?: it.notice)
                            else it.copy(isAppending = false, appendError = err, notice = notice ?: it.notice)
                        }
                    }
                }
            } finally {
                if (generation == sessionGeneration && pendingPageJump?.first == targetPage) pendingPageJump = null
                inFlightPages.remove(flightKey)
            }
        }
        if (prepend) prependJob = job else appendJob = job
    }

    private fun mergeDirectionalSuccess(prepend: Boolean, targetPage: Int, res: ThreadDetailLoadResult.Success) {
        metaState.update { cur ->
            val incoming = res.page.floors
            val existingIds = cur.rawFloors.mapTo(HashSet(cur.rawFloors.size + incoming.size)) { it.postId }
            val uniqueNew = incoming.filter { existingIds.add(it.postId) }
            val merged = when {
                uniqueNew.isEmpty() -> cur.rawFloors
                prepend -> uniqueNew + cur.rawFloors
                else -> cur.rawFloors + uniqueNew
            }
            val firstFloor = incoming.firstOrNull { it.floor == 1 }
            val opUid = res.threadAuthorId ?: (res.filter as? ThreadDetailFilter.AuthorOnly)?.authorId ?: firstFloor?.uid?.takeIf { it.isNotBlank() }
            val opName = firstFloor?.author?.takeIf { it.isNotBlank() }
            val resolvedLastPage = maxOf(cur.lastPage, res.lastPage).coerceAtLeast(1)
            val resolvedFid = res.fid.takeIf { it > 0 } ?: cur.fid
            val resolvedUserUid = resolvePageUserUid(res)
            if (prepend) {
                cur.copy(
                    fid = resolvedFid, title = res.title.ifBlank { cur.title },
                    threadAuthorId = opUid ?: cur.threadAuthorId, threadAuthorName = opName ?: cur.threadAuthorName,
                    firstLoadedPage = minOf(cur.firstLoadedPage, targetPage, res.pageNumber).coerceAtLeast(1), lastPage = resolvedLastPage,
                    rawFloors = merged, isPrepending = false, prependError = null, prependGeneration = cur.prependGeneration + 1L,
                    currentUserUid = resolvedUserUid,
                )
            } else {
                val clampedEnd = res.pageNumber < targetPage && res.pageNumber >= res.lastPage
                val nextLast = if (clampedEnd) res.lastPage.coerceAtLeast(cur.lastLoadedPage) else maxOf(cur.lastLoadedPage, targetPage, res.pageNumber)
                val finalLastPage = if (clampedEnd) res.lastPage.coerceAtLeast(1) else maxOf(resolvedLastPage, nextLast)
                cur.copy(
                    fid = resolvedFid, title = res.title.ifBlank { cur.title },
                    threadAuthorId = opUid ?: cur.threadAuthorId, threadAuthorName = opName ?: cur.threadAuthorName,
                    lastLoadedPage = nextLast.coerceAtMost(finalLastPage), lastPage = finalLastPage,
                    rawFloors = merged, isAppending = false, appendError = null, currentUserUid = resolvedUserUid,
                )
            }
        }
    }

    private fun observeAuthRecovery(auth: AuthRepository) {
        var prevAccount = auth.currentAccount.value
        var prevState = auth.authState.value
        var prevEpoch = auth.sessionEpoch
        viewModelScope.launch {
            combine(auth.currentAccount, auth.authState) { account, state -> account to state }
                .collect { (account, state) ->
                    val epoch = auth.sessionEpoch
                    val activeUid = resolveAuthUid(account, state)
                    if (account?.uid != prevAccount?.uid || epoch != prevEpoch || state != prevState) {
                        previewFloors.clear()
                        readingPrefetch.clear()
                        cancelReplyCheck()
                    }
                    val prevDialog = metaState.value.deleteDialog
                    if (prevDialog != null && (activeUid == null || activeUid != prevDialog.floor.uid)) {
                        deleteJob?.cancel()
                        deleteJob = null
                    }
                    metaState.update { cur ->
                        val nextPollErr = if (activeUid != null && cur.pollError?.action == UiErrorAction.Login) null else cur.pollError
                        val dialog = cur.deleteDialog
                        val nextDelDialog = when {
                            dialog == null -> null
                            activeUid == null || activeUid != dialog.floor.uid -> null
                            dialog.error?.uiError?.action == UiErrorAction.Login -> dialog.copy(error = null)
                            else -> dialog
                        }
                        if (cur.currentUserUid == activeUid && cur.pollError == nextPollErr && cur.deleteDialog == nextDelDialog) cur
                        else cur.copy(currentUserUid = activeUid, pollError = nextPollErr, deleteDialog = nextDelDialog)
                    }
                    val accountActivated = account != null &&
                        (account.uid != prevAccount?.uid || account.lastLoginAt != prevAccount?.lastLoginAt) &&
                        state !is AuthState.SessionExpired && state !is AuthState.Reauthenticating
                    val signedInTransition = state is AuthState.SignedIn && prevState !is AuthState.SignedIn
                    val epochAdvanced = account != null && epoch != prevEpoch &&
                        state !is AuthState.SignedOut && state !is AuthState.SessionExpired
                    prevAccount = account; prevState = state; prevEpoch = epoch
                    if (accountActivated || signedInTransition || epochAdvanced) {
                        authVersion += 1L
                        val cur = metaState.value
                        if (cur.tid.isNotBlank() && cur.isAuthRequired && !cur.isLoading) {
                            loadInternal(cur.requestedPage, cur.filter, AccessPriority.UserBlocking)
                        }
                    }
                }
        }
    }

    private fun loadByPostIdInternal(targetPid: String, highlight: Boolean) = launchSinglePageLoad(
        keepExistingFloorsOnError = true,
        fetch = { cur -> threadDetailRepository.loadByPostId(targetPid, cur.tid, recordHistory = false, forumName = cur.forumName, priority = AccessPriority.UserBlocking) },
        onSuccess = { cur, res ->
            val floors = res.page.floors
            val resolvedPid = res.targetPostId?.takeIf { pid -> floors.any { it.postId == pid } } ?: targetPid.takeIf { pid -> floors.any { it.postId == pid } }
            val token = ++scrollTokenSeq
            val immediateHighlight = if (highlight && resolvedPid != null) HighlightedFloor(resolvedPid, token) else null
            preFilterAnchor = null
            commitSinglePageSuccess(
                curTid = cur.tid, res = res, resolvedFilter = ThreadDetailFilterUi.All,
                pendingScroll = if (floors.isNotEmpty()) PendingScrollTarget(token, resolvedPid, 0, highlightPostId = immediateHighlight?.postId) else null,
                highlightedFloor = immediateHighlight,
                revealBlockedPid = resolvedPid,
            )
        },
    )

    private fun loadLastPageInternal(
        smoothScroll: Boolean = false,
        highlightLast: Boolean = false,
        prefetchedPage: Int? = null,
    ) = launchSinglePageLoad(
        prefetchedPage = prefetchedPage,
        keepExistingFloorsOnError = true,
        fetch = { cur -> threadDetailRepository.loadLastPage(cur.tid, recordHistory = false, forumName = cur.forumName, priority = AccessPriority.UserBlocking) },
        onSuccess = { cur, res ->
            val floors = res.page.floors
            val lastPid = floors.lastOrNull()?.postId
            val token = ++scrollTokenSeq
            val immediateHighlight = if (highlightLast && lastPid != null) HighlightedFloor(lastPid, token) else null
            commitSinglePageSuccess(
                curTid = cur.tid, res = res, resolvedFilter = ThreadDetailFilterUi.All,
                pendingScroll = if (floors.isNotEmpty()) {
                    PendingScrollTarget(token, lastPid, 0, highlightPostId = immediateHighlight?.postId, smooth = smoothScroll, alignToEnd = !smoothScroll)
                } else {
                    null
                },
                highlightedFloor = immediateHighlight,
            )
        },
    )

    private fun loadInternal(
        page: Int,
        filter: ThreadDetailFilterUi,
        priority: AccessPriority,
        scrollToTop: Boolean = false,
        scrollToLast: Boolean = false,
        restoreAnchor: FilterReturnAnchor? = null,
        authRetryAttempted: Boolean = false,
        keepExistingFloorsOnError: Boolean = false,
        refreshSnapshot: ThreadRefreshSnapshot? = null,
        bypassCache: Boolean = false,
        usePrefetch: Boolean = false,
    ) {
        val targetPage = page.coerceAtLeast(1)
        val startedAuthVersion = authVersion
        launchSinglePageLoad(
            requestedPage = targetPage,
            requestedFilter = filter,
            prefetchedPage = targetPage.takeIf { usePrefetch && !bypassCache && filter == metaState.value.filter },
            keepExistingFloorsOnError = keepExistingFloorsOnError,
            fetch = { cur ->
                threadDetailRepository.loadPageFresh(
                    tid = cur.tid,
                    page = targetPage,
                    filter = filter.toRepositoryFilter(),
                    recordHistory = false,
                    forumName = cur.forumName,
                    priority = priority,
                    bypassCache = bypassCache,
                    expectedFingerprint = if (targetPage == 1 && filter is ThreadDetailFilterUi.All) boundListFingerprint else null,
                )
            },
            onSuccess = { cur, res ->
                val floors = res.page.floors
                val opUid = resolveAuthorUid(res, floors)
                val resolvedFilter = if (filter is ThreadDetailFilterUi.AuthorOnly) ThreadDetailFilterUi.AuthorOnly(opUid ?: filter.authorId) else filter
                val scrollTarget = when {
                    floors.isEmpty() -> null
                    restoreAnchor != null -> PendingScrollTarget(++scrollTokenSeq, restoreAnchor.postId, restoreAnchor.scrollOffset)
                    scrollToLast -> PendingScrollTarget(++scrollTokenSeq, floors.lastOrNull()?.postId, alignToEnd = true)
                    scrollToTop -> PendingScrollTarget(++scrollTokenSeq, null, 0)
                    else -> null
                }
                commitSinglePageSuccess(cur.tid, res, resolvedFilter, scrollTarget)
                if (refreshSnapshot != null) {
                    val newReplies = floors.count { it.postId !in refreshSnapshot.floorIds && it.floor > refreshSnapshot.maxFloor }
                    val hasLaterPages = res.page.lastPage > refreshSnapshot.lastPage
                    val feedback = ThreadRefreshFeedback(
                        id = ++scrollTokenSeq,
                        newRepliesCount = newReplies,
                        hasLaterPages = hasLaterPages,
                    )
                    metaState.update { it.copy(refreshFeedback = feedback) }
                }
            },
            onAuthRetry = {
                if (!authRetryAttempted && authVersion != startedAuthVersion) {
                    loadInternal(targetPage, filter, priority, scrollToTop, scrollToLast, restoreAnchor, authRetryAttempted = true, keepExistingFloorsOnError = keepExistingFloorsOnError, refreshSnapshot = refreshSnapshot)
                    true
                } else {
                    false
                }
            },
        )
    }

    private fun recordOpenedThread(result: ThreadDetailLoadResult.Success, forumName: String?) {
        if (result.page.floors.isEmpty()) return
        threadDetailRepository.scheduleRecordBrowseHistory(result, forumName, pendingReplyCount)
        pendingReplyCount = null
    }

    private fun launchSinglePageLoad(
        requestedPage: Int? = null,
        requestedFilter: ThreadDetailFilterUi? = null,
        prefetchedPage: Int? = null,
        keepExistingFloorsOnError: Boolean,
        fetch: suspend (DetailMetaState) -> ThreadDetailLoadResult,
        onSuccess: (DetailMetaState, ThreadDetailLoadResult.Success) -> Unit,
        onAuthRetry: (() -> Boolean)? = null,
    ) {
        val cur = metaState.value
        if (cur.tid.isBlank()) return
        cancelPagingJobs(keepPrefetch = prefetchedPage != null)
        revalidateJob?.cancel(); revalidateJob = null
        loadJob?.cancel()
        val generation = ++sessionGeneration
        val resolvingPrefetch = requestedPage == 1 &&
            (requestedFilter ?: cur.filter) is ThreadDetailFilterUi.All &&
            threadDetailRepository.hasFreshPrefetch(cur.tid)
        metaState.update {
            it.copy(
                requestedPage = requestedPage ?: it.requestedPage,
                filter = requestedFilter ?: it.filter,
                isLoading = true, isPrefetchResolving = resolvingPrefetch, isPrepending = false, isAppending = false, isAuthRequired = false,
                error = if (keepExistingFloorsOnError && it.rawFloors.isNotEmpty()) it.error else null,
                prependError = null, appendError = null, challengeFailure = null,
                pendingScroll = null, highlightedFloor = null, resetEpoch = generation,
            )
        }
        loadJob = viewModelScope.launch {
            val cached = prefetchedPage?.let { readingPrefetch.take(it, requireLast = requestedPage == null) }
            when (val res = cached ?: fetch(cur)) {
                is ThreadDetailLoadResult.Success -> if (generation == sessionGeneration) {
                    onSuccess(cur, res)
                    recordOpenedThread(res, cur.forumName)
                }
                is ThreadDetailError -> {
                    if (generation != sessionGeneration) return@launch
                    if (res is ThreadDetailError.AuthRequired && onAuthRetry?.invoke() == true) return@launch
                    val mapped = UiErrorMapper.map(res)
                    val challengeFail = (res as? ThreadDetailError.ChallengeRequired)?.let { c ->
                        if (c.rejected) ChallengeFailureKind.Rejected else ChallengeFailureKind.Incomplete
                    }
                    metaState.update { state ->
                        if (keepExistingFloorsOnError && state.rawFloors.isNotEmpty()) {
                            state.copy(isLoading = false, isPrefetchResolving = false, notice = ThreadDetailNotice(++noticeSeq, mapped))
                        } else {
                            state.copy(
                                rawFloors = emptyList(), isLoading = false, isPrefetchResolving = false, isPrepending = false, isAppending = false,
                                isAuthRequired = res is ThreadDetailError.AuthRequired, error = mapped,
                                prependError = null, appendError = null, challengeFailure = challengeFail,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun resolveAuthorUid(res: ThreadDetailLoadResult.Success, floors: List<PostFloor>): String? =
        res.threadAuthorId ?: (res.filter as? ThreadDetailFilter.AuthorOnly)?.authorId ?: floors.firstOrNull { it.floor == 1 }?.uid?.takeIf { it.isNotBlank() }

    private fun commitSinglePageSuccess(
        curTid: String,
        res: ThreadDetailLoadResult.Success,
        resolvedFilter: ThreadDetailFilterUi,
        pendingScroll: PendingScrollTarget?,
        highlightedFloor: HighlightedFloor? = null,
        revealBlockedPid: String? = null,
    ) {
        val floors = res.page.floors
        val opUid = resolveAuthorUid(res, floors)
        val opName = floors.firstOrNull { it.floor == 1 }?.author?.takeIf { it.isNotBlank() }
        val resolvedPage = res.pageNumber.coerceAtLeast(1)
        val resolvedLastPage = res.lastPage.coerceAtLeast(resolvedPage)
        markHydratedIfNeeded(curTid)
        metaState.update {
            it.copy(
                fid = res.fid.takeIf { f -> f > 0 } ?: it.fid,
                title = res.title.ifBlank { it.title }, threadAuthorId = opUid ?: it.threadAuthorId, threadAuthorName = opName ?: it.threadAuthorName,
                page = resolvedPage, requestedPage = resolvedPage, firstLoadedPage = resolvedPage, lastLoadedPage = resolvedPage,
                lastPage = resolvedLastPage, filter = resolvedFilter, rawFloors = floors,
                isLoading = false, isPrefetchResolving = false, isPrepending = false, isAppending = false, isAuthRequired = false,
                error = null, prependError = null, appendError = null, challengeFailure = null,
                pendingScroll = pendingScroll, highlightedFloor = highlightedFloor, currentUserUid = resolvePageUserUid(res),
                revealedBlockedPids = if (revealBlockedPid != null) it.revealedBlockedPids + revealBlockedPid else it.revealedBlockedPids,
            )
        }
    }

    private fun attachFavoriteRepository(repo: FavoriteRepository) {
        viewModelScope.launch {
            combine(repo.favoriteTids, repo.attentionTids) { favs, atts -> favs to atts }
                .collect { (favs, atts) ->
                    metaState.update { cur ->
                        val nextFav = if (favoriteJob?.isActive == true) cur.isFavorited else (cur.tid.isNotBlank() && cur.tid in favs)
                        val nextAtt = if (attentionJob?.isActive == true) cur.isAttention else (cur.tid.isNotBlank() && cur.tid in atts)
                        if (cur.isFavorited == nextFav && cur.isAttention == nextAtt) cur else cur.copy(isFavorited = nextFav, isAttention = nextAtt)
                    }
                }
        }
    }

    private fun attachSettingsRepository(repo: SettingsRepository) {
        viewModelScope.launch {
            repo.settings
                .map { s -> Triple(s.forumServer.ifBlank { AppSettings.DEFAULT_FORUM_SERVER }, s.blacklistDisplayMode, s.threadPrefetchEnabled) }
                .distinctUntilChanged()
                .collect { (server, blacklistMode, enabled) ->
                    if (metaState.value.forumServer != server || !enabled) readingPrefetch.clear()
                    if (metaState.value.forumServer != server) {
                        previewFloors.clear()
                        cancelReplyCheck()
                    }
                    metaState.update { cur ->
                        if (cur.forumServer == server && cur.blacklistDisplayMode == blacklistMode) cur
                        else cur.copy(forumServer = server, blacklistDisplayMode = blacklistMode)
                    }
                    prefetchEnabled.value = enabled
                }
        }
    }

    private fun markHydratedIfNeeded(tid: String) {
        if (!readingPositionController.isHydrated) {
            readingPositionController.markHydrated(tid, pendingHydrationSnapshot)
            pendingHydrationSnapshot = null
        }
    }

    private fun resolveCurrentAnchor(cur: DetailMetaState): ReadingPositionAnchor? {
        if (cur.tid.isBlank() || cur.rawFloors.isEmpty()) return null
        return latestObservedAnchor?.takeIf { it.filter == cur.filter }
            ?: ReadingPositionAnchor(cur.page, cur.rawFloors.firstOrNull()?.postId, 0, cur.filter)
    }

    private fun pushCurrentAnchorForJump(explicitAnchor: ReadingPositionAnchor? = null) {
        val anchor = explicitAnchor ?: resolveCurrentAnchor(metaState.value) ?: return
        positionStack.push(anchor)
        metaState.update { it.copy(canPopPositionStack = positionStack.isNotEmpty) }
    }

    private fun toggleFavoriteKind(kind: FavoriteKind) {
        val cur = metaState.value
        val tid = cur.tid
        if (tid.isBlank()) return
        if (cur.currentUserUid.isNullOrBlank()) {
            emitLoginNotice()
            return
        }
        val previousActive = if (kind == FavoriteKind.FAVORITE) cur.isFavorited else cur.isAttention
        val targetActive = !previousActive
        val token = FavoriteUndoToken(++undoTokenSeq, kind, tid, previousActive, targetActive)
        enqueueFavoriteMutation(kind = kind, tid = tid, targetActive = targetActive, undoToken = token)
    }

    private fun enqueueFavoriteMutation(
        kind: FavoriteKind,
        tid: String,
        targetActive: Boolean,
        undoToken: FavoriteUndoToken?,
    ) {
        val repo = favoriteRepository ?: return
        // 发起新可撤销操作或执行撤销：替换当前有效令牌，旧操作即刻确认并立即关闭上一条 Snackbar
        activeUndoToken = undoToken
        val nextReset = ++snackbarResetSeq
        metaState.update { state ->
            state.copy(
                isFavorited = if (kind == FavoriteKind.FAVORITE) targetActive else state.isFavorited,
                isAttention = if (kind == FavoriteKind.ATTENTION) targetActive else state.isAttention,
                snackbarEvent = null,
                snackbarResetSeq = nextReset,
            )
        }
        val prevJob = if (kind == FavoriteKind.FAVORITE) favoriteJob else attentionJob
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            prevJob?.join()
            val res = if (targetActive) repo.add(kind, tid) else repo.remove(kind, tid)
            val thisJob = coroutineContext.job
            val isLatestForKind = if (kind == FavoriteKind.FAVORITE) favoriteJob === thisJob else attentionJob === thisJob
            val isCurrentToken = undoToken != null && activeUndoToken?.id == undoToken.id
            when (res) {
                is FavoriteMutationResult.Success -> {
                    if (isLatestForKind) syncFavoriteKindFromRepository(kind, tid)
                    if (isCurrentToken) {
                        metaState.update {
                            it.copy(
                                snackbarEvent = ThreadDetailSnackbarEvent.FavoriteUndoable(
                                    id = ++snackbarSeq, tokenId = undoToken.id, kind = kind, tid = tid, added = targetActive,
                                ),
                            )
                        }
                    }
                }
                is FavoriteError -> {
                    if (isCurrentToken) activeUndoToken = null
                    if (isLatestForKind) {
                        syncFavoriteKindFromRepository(kind, tid)
                        emitFavoriteError(res)
                    }
                }
            }
        }
        if (kind == FavoriteKind.FAVORITE) favoriteJob = job else attentionJob = job
        job.start()
    }

    private fun syncFavoriteKindFromRepository(kind: FavoriteKind, tid: String) {
        val repo = favoriteRepository ?: return
        metaState.update { cur ->
            if (cur.tid != tid) cur
            else when (kind) {
                FavoriteKind.FAVORITE -> cur.copy(isFavorited = repo.isFavorite(tid))
                FavoriteKind.ATTENTION -> cur.copy(isAttention = repo.isAttention(tid))
            }
        }
    }

    private fun emitLoginNotice() {
        metaState.update {
            it.copy(notice = ThreadDetailNotice(++noticeSeq, UiError(R.string.thread_detail_login_to_operate, action = UiErrorAction.Login)))
        }
    }

    private fun emitFavoriteError(error: FavoriteError) {
        val uiError = when (error) {
            is FavoriteError.AuthRequired -> UiError(R.string.thread_detail_login_to_operate, action = UiErrorAction.Login)
            is FavoriteError.NetworkError -> UiError(R.string.common_error_network, details = error.message.takeIf { it.isNotBlank() })
            is FavoriteError.ChallengeRequired -> UiError(
                if (error.rejected) R.string.challenge_status_rejected else R.string.challenge_status_incomplete,
            )
            is FavoriteError.SiteError -> UiError(R.string.common_error_load_failed, details = error.message.takeIf { it.isNotBlank() })
            is FavoriteError.InvalidPage -> UiError(R.string.common_error_load_failed, details = error.message.takeIf { it.isNotBlank() })
            is FavoriteError.InvalidInput -> UiError(R.string.common_error_load_failed, details = error.message.takeIf { it.isNotBlank() })
            is FavoriteError.StorageError -> UiError(R.string.common_error_load_failed, details = error.message.takeIf { it.isNotBlank() })
        }
        metaState.update { it.copy(notice = ThreadDetailNotice(++noticeSeq, uiError)) }
    }

    private fun resolvePageUserUid(res: ThreadDetailLoadResult.Success): String? {
        authRepository?.let { auth ->
            return resolveAuthUid(auth.currentAccount.value, auth.authState.value)
        }
        val session = res.page.meta.session
        return if (session.isLoggedIn) session.uid?.takeIf { it.isNotBlank() } else null
    }

    private fun resolveLiveUserUid(fallbackUid: String?): String? =
        authRepository?.let { resolveAuthUid(it.currentAccount.value, it.authState.value) } ?: fallbackUid

    private fun resolveAuthUid(account: SavedAccount?, state: AuthState): String? =
        if (account != null && state !is AuthState.SignedOut && state !is AuthState.SessionExpired) {
            account.uid.takeIf { it.isNotBlank() }
        } else {
            null
        }

    /**
     * 为帖子导出（Markdown / 原生矢量 PDF）按页顺序拉取整帖楼层（上限 [maxPages] 页，优先复用内存中已加载楼层，不污染浏览历史）。
     */
    suspend fun fetchAllPagesForExport(
        maxPages: Int = 30,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> },
    ): net.jejer.hipda.feature.threaddetail.export.ThreadExportFetchResult {
        val snap = metaState.value
        val tid = snap.tid
        if (tid.isBlank()) return net.jejer.hipda.feature.threaddetail.export.ThreadExportFetchResult(snap.rawFloors)
        val totalPages = snap.lastPage.coerceAtLeast(1)
        if (totalPages <= 1 || (snap.firstLoadedPage <= 1 && snap.lastLoadedPage >= totalPages && snap.rawFloors.isNotEmpty())) {
            return net.jejer.hipda.feature.threaddetail.export.ThreadExportFetchResult(snap.rawFloors)
        }
        val cap = minOf(totalPages, maxPages.coerceAtLeast(1))
        val repoFilter = snap.filter.toRepositoryFilter()
        val byPageLoaded = snap.rawFloors.groupBy { it.page }
        val collected = ArrayList<PostFloor>(cap * 50)
        val failedPages = ArrayList<Int>()
        val seenPids = HashSet<String>()
        for (p in 1..cap) {
            onProgress(p, cap)
            val cachedPageFloors = if (p in snap.firstLoadedPage..snap.lastLoadedPage) {
                byPageLoaded[p]?.takeIf { it.isNotEmpty() }
            } else {
                null
            }
            val pageFloors = cachedPageFloors ?: when (
                val res = threadDetailRepository.loadPage(
                    tid = tid,
                    page = p,
                    filter = repoFilter,
                    recordHistory = false,
                    forumName = snap.forumName,
                    priority = AccessPriority.UserBlocking,
                )
            ) {
                is ThreadDetailLoadResult.Success -> res.page.floors
                else -> {
                    failedPages.add(p)
                    emptyList()
                }
            }
            for (floor in pageFloors) {
                val key = floor.postId.ifBlank { "f_${p}_${floor.floor}" }
                if (seenPids.add(key)) {
                    collected.add(floor)
                }
            }
        }
        val finalFloors = if (collected.isNotEmpty()) collected.sortedBy { it.floor } else snap.rawFloors
        return net.jejer.hipda.feature.threaddetail.export.ThreadExportFetchResult(
            floors = finalFloors,
            failedPages = failedPages,
        )
    }
}
