package net.jejer.hipda.feature.threaddetail

import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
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
import net.jejer.hipda.data.local.ReadingPositionEntity
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.data.network.access.ChallengeState
import net.jejer.hipda.data.network.access.SiteAccessGateway
import net.jejer.hipda.data.post.PostRepository
import net.jejer.hipda.data.post.PostSubmitRequest
import net.jejer.hipda.data.post.PostSubmitResult
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.BlacklistDisplayMode
import net.jejer.hipda.data.settings.SettingsRepository
import net.jejer.hipda.data.settings.ThreadTopBarAction
import net.jejer.hipda.data.threaddetail.*
import net.jejer.hipda.feature.common.ThreadNavArgs
import net.jejer.hipda.feature.common.UiError
import net.jejer.hipda.feature.common.UiErrorAction
import net.jejer.hipda.feature.common.UiErrorMapper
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
data class HighlightedFloor(val postId: String, val tokenId: Long, val isNewReplyBoundary: Boolean = false)

@Immutable
data class ThreadDetailNotice(val id: Long, val error: UiError, val retryRefresh: Boolean = false)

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
    val ownerUid: String,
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
    val newReplyPostIds: Set<String> = emptySet(),
    val firstNewReplyPostId: String? = null,
    val countKnown: Boolean = true,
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
    val forumName: String? = null,
    val currentUserUid: String? = null,
    val highlightedFloor: HighlightedFloor? = null,
    val isPollSubmitting: Boolean = false,
    val pollError: UiError? = null,
    val notice: ThreadDetailNotice? = null,
    val isFavorited: Boolean = false,
    val isAttention: Boolean = false,
    val forumServer: String = AppSettings.DEFAULT_FORUM_SERVER,
    val blacklistDisplayMode: BlacklistDisplayMode = BlacklistDisplayMode.MARK,
    val snackbarEvent: ThreadDetailSnackbarEvent? = null,
    val snackbarResetSeq: Long = 0L,
    val deleteDialog: FloorDeleteDialogState? = null,
    val isThreadDeleted: Boolean = false,
    val refreshFeedback: ThreadRefreshFeedback? = null,
    val newReplyPostIds: Set<String> = emptySet(),
    val replyCheck: ReplyCheckState = ReplyCheckState.Idle,
    val latestFirst: Boolean = false,
    val replyTotal: Int? = null,
    val replyDelta: Int = 0,
    val canReturn: Boolean = false,
    val modeLoading: Boolean = false,
    val switchingTo: ReadingOrder? = null,
    val failedOrder: ReadingOrder? = null,
    val awaitingContent: Boolean = false,
    val landingPid: String? = null,
    val revealedBlockedPids: Set<String> = emptySet(),
) {
    val hasPreviousPage: Boolean get() = floors.isNotEmpty() && (if (latestFirst) lastLoadedPage < lastPage else firstLoadedPage > 1)
    val hasNextPage: Boolean get() = floors.isNotEmpty() && (if (latestFirst) firstLoadedPage > 1 else lastLoadedPage < lastPage)
    val showPrependHeader: Boolean get() = floors.isNotEmpty() && (isPrepending || prependError != null)
    val isLoggedIn: Boolean get() = !currentUserUid.isNullOrBlank()
}

private data class PendingPageJump(val page: Int, val toEnd: Boolean)

private data class DetailMetaState(
    val tid: String = "",
    val fid: Int = 0,
    val title: String = "",
    val forumName: String? = null,
    val threadAuthorId: String? = null,
    val threadAuthorName: String? = null,
    val page: Int = 1,
    val requestedPage: Int = 1,
    val requestedPid: String? = null,
    val firstLoadedPage: Int = 1,
    val lastLoadedPage: Int = 1,
    val lastPage: Int = 1,
    val filter: ThreadDetailFilterUi = ThreadDetailFilterUi.All,
    val rawFloors: List<PostFloor> = emptyList(),
    val independentFirst: PostFloor? = null,
    val requestedOrder: ReadingOrder? = null,
    val isLoading: Boolean = false,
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
    val forumServer: String = AppSettings.DEFAULT_FORUM_SERVER,
    val blacklistDisplayMode: BlacklistDisplayMode = BlacklistDisplayMode.MARK,
    val snackbarEvent: ThreadDetailSnackbarEvent? = null,
    val snackbarResetSeq: Long = 0L,
    val deleteDialog: FloorDeleteDialogState? = null,
    val isThreadDeleted: Boolean = false,
    val refreshFeedback: ThreadRefreshFeedback? = null,
    val newReplyPostIds: Set<String> = emptySet(),
    val replyCheck: ReplyCheckState = ReplyCheckState.Idle,
    val latestFirst: Boolean = false,
    val replyTotal: Int? = null,
    val replyDelta: Int = 0,
    val canReturn: Boolean = false,
    val modeLoading: Boolean = false,
    val failedOrder: ReadingOrder? = null,
    val awaitingContent: Boolean = false,
    val pendingLanding: HighlightedFloor? = null,
    val revealedBlockedPids: Set<String> = emptySet(),
)

/**
 * 帖子详情 ViewModel（按 `tid` 托管保活；支持双向连续加载、单飞防重、头尾独立错误重试、
 * 本页/跨页精确跳楼与高亮、`只看楼主`/`只看此人` 过滤、1 楼投票提交刷新、带首轮恢复门闩的阅读位置记忆、
 * 收藏/关注可撤销切换、编辑后原地刷新楼层、删除本人楼层与登录自动重载，并保留 2/3/4/5 参兼容构造）。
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
    private var pendingReplyNavigation: ThreadNavArgs? = null
    private var boundListFingerprint: String? = null
    private var pendingReplyCount: Int? = null
    private var estimatedCount = false
    private var chasingOnOpen = false
    private var previousReading: ReadingPositionAnchor? = null
    private var pendingHistory: ThreadDetailLoadResult.Success? = null
    private var currentPageResult: ThreadDetailLoadResult.Success? = null
    private var removeOnDisplay: (() -> Unit)? = null
    private var boundOpenLastPage: Boolean = false
    private var boundNavSeq: Long = 0L
    private var bindJob: Job? = null
    private var loadJob: Job? = null
    private var revalidateJob: Job? = null
    private var prependJob: Job? = null
    private var appendJob: Job? = null
    private var pendingPageJump: PendingPageJump? = null
    private var replyCheckJob: Job? = null
    private val readingPrefetch = ReadingPagePrefetch(viewModelScope)
    private val prefetchEnabled = MutableStateFlow(true)
    private var pollJob: Job? = null
    private var favoriteJob: Job? = null
    private var attentionJob: Job? = null
    private var deleteJob: Job? = null
    private var editRefreshJob: Job? = null
    private var preFilterAnchor: ReadingPositionAnchor? = null
    private var latestObservedAnchor: ReadingPositionAnchor? = null
    private var pendingHydrationSnapshot: ReadingPositionSnapshot? = null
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
        threadDetailRepository.observeFloors(metaState.map { Triple(it.rawFloors, it.latestFirst, it.independentFirst) }
            .distinctUntilChanged().map { (raw, latest, op) -> if (latest) displayLatest(raw, op) else raw })

    val uiState: StateFlow<ThreadDetailUiState> = combine(metaState, observedFloors, siteAccessGateway.challengeState) { m, floors, challenge ->
        val extra = m.latestFirst && m.independentFirst != null && m.firstLoadedPage > 1
        val synced = if (m.latestFirst) {
            floors.size == m.rawFloors.size + (if (extra) 1 else 0) &&
                floors.getOrNull(if (extra || m.rawFloors.firstOrNull()?.floor == 1) 1 else 0)?.postId ==
                m.rawFloors.lastOrNull()?.takeIf { it.floor != 1 }?.postId
        } else floors.size == m.rawFloors.size &&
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
            latestFirst = m.latestFirst, replyTotal = m.replyTotal, replyDelta = m.replyDelta,
            canReturn = m.canReturn, modeLoading = m.modeLoading, failedOrder = m.failedOrder,
            switchingTo = m.requestedOrder.takeIf { m.modeLoading },
            awaitingContent = m.awaitingContent, landingPid = m.pendingLanding?.postId,
            tid = m.tid, title = m.title, threadAuthorId = m.threadAuthorId, threadAuthorName = m.threadAuthorName,
            page = m.page, lastPage = m.lastPage, filter = m.filter, floors = visibleFloors,
            isLoading = m.isLoading, error = m.error, challengeFailure = m.challengeFailure, challengeState = challenge,
            pendingScroll = m.pendingScroll, firstLoadedPage = m.firstLoadedPage, lastLoadedPage = m.lastLoadedPage,
            isPrepending = m.isPrepending, isAppending = m.isAppending, prependError = m.prependError,
            appendError = m.appendError, prependGeneration = m.prependGeneration, resetEpoch = m.resetEpoch,
            fid = m.fid, forumName = m.forumName, currentUserUid = m.currentUserUid, highlightedFloor = m.highlightedFloor,
            isPollSubmitting = m.isPollSubmitting, pollError = m.pollError, notice = m.notice,
            isFavorited = m.isFavorited, isAttention = m.isAttention,
            forumServer = m.forumServer,
            blacklistDisplayMode = m.blacklistDisplayMode,
            snackbarEvent = m.snackbarEvent, snackbarResetSeq = m.snackbarResetSeq,
            deleteDialog = m.deleteDialog, isThreadDeleted = m.isThreadDeleted,
            refreshFeedback = m.refreshFeedback, newReplyPostIds = m.newReplyPostIds, replyCheck = m.replyCheck,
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
    }

    fun bindArgs(args: ThreadNavArgs) {
        val incomingPid = args.targetPid?.trim()?.takeIf { it.isNotEmpty() }
        if (boundTid == args.tid) {
            val isNewNavEvent = args.navSeq != 0L && args.navSeq != boundNavSeq
            if (isNewNavEvent) {
                pendingReplyNavigation = null
                chasingOnOpen = args.openNewReplies && args.replyDelta() > 0 && metaState.value.rawFloors.isEmpty()
                boundListFingerprint = args.listFingerprint
                if (metaState.value.modeLoading) {
                    loadJob?.cancel()
                    sessionGeneration++
                    metaState.update { it.copy(modeLoading = false, isLoading = false, pendingLanding = null, awaitingContent = false) }
                }
                if (args.replyCountAtOpen != null) {
                    pendingReplyCount = args.replyCountAtOpen
                    estimatedCount = args.estimatedReplyCount
                    metaState.update { it.copy(replyTotal = pendingReplyCount.takeUnless { estimatedCount }, replyDelta = args.replyDelta()) }
                }
            }
            when {
                isNewNavEvent && args.openNewReplies && args.replyDelta() > 0 -> {
                    boundNavSeq = args.navSeq
                    boundTargetPid = null
                    boundOpenLastPage = false
                    openNewReplies()
                }
                isNewNavEvent && args.authorOnly && incomingPid == null && !args.openLastPage -> {
                    boundNavSeq = args.navSeq
                    boundTargetPid = null
                    boundOpenLastPage = false
                    switchOrder(ReadingOrder.Author)
                }
                isNewNavEvent && args.openFirstFloor -> {
                    boundNavSeq = args.navSeq
                    boundTargetPid = null
                    boundOpenLastPage = false
                    openFirstFloor()
                }
                isNewNavEvent && args.replyAuthorUid != null -> {
                    boundTargetPid = incomingPid
                    boundOpenLastPage = false
                    boundNavSeq = args.navSeq
                    bindJob?.cancel(); bindJob = null
                    openSubmittedReply(args)
                }
                incomingPid != null && (incomingPid != boundTargetPid || isNewNavEvent) -> {
                    boundTargetPid = incomingPid
                    boundOpenLastPage = args.openLastPage
                    boundNavSeq = args.navSeq
                    bindJob?.cancel(); bindJob = null
                    jumpToFloor(incomingPid, args.tid)
                }
                incomingPid == null && args.openLastPage && (!boundOpenLastPage || isNewNavEvent) -> {
                    boundTargetPid = null
                    boundOpenLastPage = true
                    boundNavSeq = args.navSeq
                    bindJob?.cancel(); bindJob = null
                    jumpToLastPage()
                }
                else -> {
                    if (incomingPid == null) boundTargetPid = null
                    if (!args.openLastPage) boundOpenLastPage = false
                    boundNavSeq = args.navSeq
                    if (isNewNavEvent && metaState.value.rawFloors.isEmpty() && !metaState.value.isLoading) {
                        loadInternal(1, ThreadDetailFilterUi.All, AccessPriority.UserBlocking)
                    }
                }
            }
            return
        }
        val isRebind = boundTid != null
        // 切换帖子前仅在旧会话已完成首轮恢复时补写未落盘进度（B4-E4 ①）
        readingPositionController.flushIfHydrated()
        boundTid = args.tid
        pendingReplyNavigation = null
        boundTargetPid = incomingPid
        boundListFingerprint = args.listFingerprint
        pendingReplyCount = args.replyCountAtOpen
        estimatedCount = args.estimatedReplyCount
        chasingOnOpen = args.openNewReplies && args.replyDelta() > 0
        previousReading = null
        currentPageResult = null
        pendingHistory = null
        removeOnDisplay = net.jejer.hipda.data.readlater.ReadLaterStore.run {
            if (autoRemoveOnOpen.value) removalForCurrent(args.tid) else null
        }
        boundOpenLastPage = args.openLastPage
        boundNavSeq = args.navSeq
        preFilterAnchor = null
        latestObservedAnchor = null
        pendingHydrationSnapshot = null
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
        val canUsePage1Cache = !chasingOnOpen && !isRestoredInitialBind && !args.openFirstFloor && args.replyAuthorUid == null && incomingPid == null && !args.openLastPage && !args.authorOnly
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
                    replyTotal = pendingReplyCount.takeUnless { estimatedCount }, replyDelta = args.replyDelta(),
                    tid = args.tid,
                    fid = res.fid.takeIf { f -> f > 0 } ?: args.fid,
                    title = res.title.ifBlank { args.title },
                    forumName = res.forumName ?: args.forumName,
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
                    pendingScroll = knownScroll,
                    prependGeneration = prev.prependGeneration,
                    resetEpoch = nextEpoch,
                    currentUserUid = resolvePageUserUid(res) ?: activeUid,
                    isFavorited = initialFavorited,
                    isAttention = initialAttention,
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
                        restoreReadingPosition(saved)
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
        // 只有上面的可用快照能直接展示。仍在途的预取由仓库合并，等待时按正常加载处理。
        metaState.update { prev ->
            DetailMetaState(
                replyTotal = pendingReplyCount.takeUnless { estimatedCount }, replyDelta = args.replyDelta(),
                tid = args.tid, fid = args.fid, title = args.title, forumName = args.forumName,
                threadAuthorName = args.author?.takeIf { it.isNotBlank() },
                isLoading = true,
                prependGeneration = prev.prependGeneration, resetEpoch = nextEpoch,
                currentUserUid = activeUid,
                isFavorited = initialFavorited,
                isAttention = initialAttention,
                forumServer = prev.forumServer,
                blacklistDisplayMode = prev.blacklistDisplayMode,
            )
        }
        if (chasingOnOpen) {
            openNewReplies()
        } else if (!isRestoredInitialBind && args.openFirstFloor) {
            openFirstFloor()
        } else if (!isRestoredInitialBind && args.replyAuthorUid != null) {
            openSubmittedReply(args)
        } else if (!isRestoredInitialBind && incomingPid != null) {
            loadByPostIdInternal(incomingPid)
        } else if (!isRestoredInitialBind && args.openLastPage) {
            loadLastPageInternal()
        } else {
            bindJob = viewModelScope.launch {
                val saved = threadDetailRepository.getReadingPosition(args.tid)
                if (nextEpoch != sessionGeneration) return@launch
                if (!isRestoredInitialBind && args.authorOnly) {
                    // 从速览直接筛选时，退出仍回到原全帖位置。筛选页码不能当作全帖页码。
                    preFilterAnchor = saved?.takeIf { it.toThreadDetailFilterUi() == ThreadDetailFilterUi.All }
                        ?.toReadingAnchor()
                    loadInternal(
                        page = 1,
                        filter = ThreadDetailFilterUi.AuthorOnly(authorId = null),
                        priority = AccessPriority.UserBlocking,
                        scrollToTop = true,
                    )
                } else if (saved != null) {
                    restoreReadingPosition(saved)
                } else if (incomingPid != null) {
                    loadByPostIdInternal(incomingPid)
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

    // 更新入口要看到楼主刚发布的附件，不能命中旧预读或恢复到末页。
    private fun openFirstFloor() {
        bindJob?.cancel()
        bindJob = null
        preFilterAnchor = null
        boundListFingerprint = null
        threadDetailRepository.invalidatePrefetchCache(metaState.value.tid)
        loadInternal(1, ThreadDetailFilterUi.All, AccessPriority.UserBlocking, scrollToTop = true, bypassCache = true)
    }

    private fun ReadingPositionEntity.toReadingAnchor() = ReadingPositionAnchor(
        page = page.coerceAtLeast(1),
        postId = pid.trim().takeIf { it.isNotEmpty() },
        scrollOffsetPx = offsetPx.coerceAtLeast(0),
        filter = toThreadDetailFilterUi(),
    )

    private fun restoreReadingPosition(saved: ReadingPositionEntity) {
        pendingHydrationSnapshot = saved.toSnapshot()
        val anchor = saved.toReadingAnchor()
        loadInternal(
            page = anchor.page,
            filter = anchor.filter,
            priority = AccessPriority.UserBlocking,
            restoreAnchor = anchor,
        )
    }

    fun loadPage(page: Int, priority: AccessPriority = AccessPriority.UserBlocking) =
        loadInternal(page, metaState.value.filter, priority, scrollToTop = true)

    fun retry(priority: AccessPriority = AccessPriority.UserBlocking) {
        val cur = metaState.value
        val reply = pendingReplyNavigation
        if (cur.rawFloors.isEmpty()) {
            if (chasingOnOpen) return openNewReplies()
            if (reply != null) return openSubmittedReply(reply)
            cur.requestedPid?.let { return loadByPostIdInternal(it) }
        }
        val restore = pendingHydrationSnapshot?.takeIf { it.page == cur.requestedPage }?.let {
            ReadingPositionAnchor(it.page, it.postId.takeIf(String::isNotBlank), it.offsetPx, cur.filter)
        }
        loadInternal(cur.requestedPage, cur.filter, priority, restoreAnchor = restore)
    }

    fun loadPreviousPage(priority: AccessPriority = AccessPriority.UserBlocking) =
        launchDirectionalPage(prepend = true, isRetry = false, priority = priority)

    fun loadNextPage(priority: AccessPriority = AccessPriority.UserBlocking) =
        launchDirectionalPage(prepend = false, isRetry = false, priority = priority)

    /** 只有可见的正文才启动预读，离开页面或应用进入后台即释放。 */
    internal suspend fun prefetchWhileReading(tid: String, changingConfiguration: () -> Boolean = { false }) {
        try {
            combine(uiState, prefetchEnabled) { state, enabled ->
                if (!enabled || state.tid != tid || !state.hasNextPage || state.isLoading ||
                    state.pendingScroll != null || state.isAppending || state.appendError != null ||
                    state.page != (if (state.latestFirst) state.firstLoadedPage else state.lastLoadedPage) || state.challengeState !is ChallengeState.Idle
                ) null else Triple(state.resetEpoch, if (state.latestFirst) state.firstLoadedPage else state.lastLoadedPage, state.lastPage)
            }.distinctUntilChanged().collect { if (it != null) prefetchReadingPages() }
        } finally {
            // 配置重建沿用同一帖的 ViewModel，交给新页面复用有时效的相邻页和末页。
            if (!changingConfiguration()) readingPrefetch.clear()
        }
    }

    internal fun prefetchReadingPages() {
        val cur = metaState.value
        if (!prefetchEnabled.value || cur.isLoading || cur.isAppending || cur.appendError != null ||
            cur.rawFloors.isEmpty() || (if (cur.latestFirst) cur.firstLoadedPage <= 1 else cur.lastLoadedPage >= cur.lastPage) || cur.pendingScroll != null
        ) return
        val filter = cur.filter.toRepositoryFilter()
        val next = if (cur.latestFirst) cur.firstLoadedPage - 1 else cur.lastLoadedPage + 1
        readingPrefetch.prepare(next, if (cur.latestFirst) null else cur.lastPage) { page ->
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
        if (cur.latestFirst || cur.lastLoadedPage != cur.lastPage || cur.isLoading || cur.isPrepending ||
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
                    val addedIds = added.mapTo(LinkedHashSet()) { it.postId }
                    state.copy(
                        rawFloors = if (added.isEmpty()) state.rawFloors else state.rawFloors + added,
                        lastPage = maxOf(state.lastPage, result.lastPage),
                        replyCheck = ReplyCheckState.Cooldown,
                        refreshFeedback = ThreadRefreshFeedback(
                            id = ++scrollTokenSeq,
                            newRepliesCount = added.size,
                            hasLaterPages = result.lastPage > state.lastPage,
                            newReplyPostIds = addedIds,
                            firstNewReplyPostId = added.firstOrNull()?.postId,
                        ),
                        newReplyPostIds = if (addedIds.isNotEmpty()) addedIds else state.newReplyPostIds,
                    )
                }
            }
            if (result is ThreadDetailLoadResult.Success && !result.hasNextPage) {
                // 主动检查允许更新历史，仍保留本次点击快照供尚未使用的文内入口。
                currentPageResult = result
                threadDetailRepository.scheduleRecordBrowseHistory(result, cur.forumName, null)
            }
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
        if (cur.latestFirst || cur.pendingLanding != null || cur.modeLoading) return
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
        if (cur.tid.isBlank() || cur.isLoading) return
        threadDetailRepository.invalidatePrefetchCache(cur.tid)
        if (cur.latestFirst) {
            switchOrder(ReadingOrder.Latest, restoreAnchor, refresh = true)
            return
        }
        val filterAnchor = (restoreAnchor ?: latestObservedAnchor)
            ?.takeIf { it.filter == cur.filter && !it.postId.isNullOrBlank() }
            ?.let { it.copy(page = it.page.coerceIn(1, cur.lastPage.coerceAtLeast(1)), scrollOffsetPx = it.scrollOffsetPx.coerceAtLeast(0)) }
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
                    val addedIds = if (shouldAppendInPlace) newPage1Floors.mapTo(LinkedHashSet()) { it.postId } else emptySet()
                    ThreadRefreshFeedback(
                        id = ++scrollTokenSeq,
                        newRepliesCount = newRepliesCount,
                        hasLaterPages = hasLaterPages,
                        newReplyPostIds = addedIds,
                        firstNewReplyPostId = if (shouldAppendInPlace) newPage1Floors.firstOrNull()?.postId else null,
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
                        newReplyPostIds = if (shouldAppendInPlace && newPage1Floors.isNotEmpty()) {
                            newPage1Floors.mapTo(LinkedHashSet()) { it.postId }
                        } else {
                            cur.newReplyPostIds
                        },
                    )
                }
            }
        }
    }

    private fun publishRefresh(added: List<PostFloor>, laterPages: Boolean = false, countKnown: Boolean = true) {
        val ids = added.mapTo(LinkedHashSet()) { it.postId }
        val feedback = ThreadRefreshFeedback(
            id = ++scrollTokenSeq, newRepliesCount = ids.size, hasLaterPages = laterPages,
            newReplyPostIds = ids, firstNewReplyPostId = ids.firstOrNull(), countKnown = countKnown,
        )
        metaState.update { it.copy(refreshFeedback = feedback, newReplyPostIds = ids) }
    }

    fun dismissRefreshFeedback() {
        metaState.update { if (it.refreshFeedback != null) it.copy(refreshFeedback = null) else it }
    }

    /** 跳到目标页首个可见楼层，连续阅读已加载的页面无需再次下载。 */
    fun jumpToPage(page: Int) = navigateToPage(page, toEnd = false)

    private fun navigateToPage(page: Int, toEnd: Boolean) {
        val cur = metaState.value
        if (cur.tid.isBlank() || cur.isLoading) return
        val target = page.coerceIn(1, cur.lastPage.coerceAtLeast(1))
        val appendingTarget = cur.isAppending && target == cur.lastLoadedPage + 1
        when {
            target in cur.firstLoadedPage..cur.lastLoadedPage -> landOnLoadedPage(target, toEnd)
            // 正序全文的末页由服务器校准，正在追加末页时复用本次请求。
            toEnd && !cur.latestFirst && cur.filter is ThreadDetailFilterUi.All && !appendingTarget ->
                loadLastPageInternal(highlightLast = true, prefetchedPage = target)
            target == cur.firstLoadedPage - 1 || target == cur.lastLoadedPage + 1 -> {
                // 与触底、触顶共用请求，相邻页合入后再定位。
                pendingPageJump = PendingPageJump(target, toEnd)
                launchDirectionalPage(prepend = (target < cur.firstLoadedPage) != cur.latestFirst, isRetry = true, priority = AccessPriority.UserBlocking)
            }
            else -> loadInternal(
                target, cur.filter, AccessPriority.UserBlocking, scrollToTop = !toEnd, scrollToLast = toEnd, isPageJump = true,
            )
        }
    }

    private fun landOnLoadedPage(target: Int, toEnd: Boolean) {
        val state = metaState.value
        if (target !in state.firstLoadedPage..state.lastLoadedPage) return
        if (toEnd) {
            // 倒序的屏幕末端是最早的可见回复，不能按原始楼层末项或固定 PID 跳转。
            val last = if (state.latestFirst) null else state.rawFloors.lastOrNull()?.postId
            landInPlace(target, PendingScrollTarget(++scrollTokenSeq, last, highlightPostId = last, alignToEnd = true))
            return
        }
        val firstPid = if (state.latestFirst) {
            state.rawFloors.lastOrNull { it.page == target && it.floor != 1 }
        } else state.rawFloors.firstOrNull { it.page == target }
        if (firstPid != null) landInPlace(target, PendingScrollTarget(++scrollTokenSeq, firstPid.postId, startOfPage = target))
    }

    /** 翻页和跳楼共用原地定位，避免旧请求结束后覆盖当前阅读位置。 */
    private fun landInPlace(page: Int, scroll: PendingScrollTarget) {
        loadJob?.cancel()
        cancelPagingJobs(keepPrefetch = true)
        val nextEpoch = ++sessionGeneration
        val highlight = scroll.highlightPostId?.let { HighlightedFloor(it, scroll.id) }
        metaState.update {
            it.copy(
                page = page.coerceIn(1, it.lastPage.coerceAtLeast(1)),
                resetEpoch = nextEpoch,
                isLoading = false, isPollSubmitting = false, modeLoading = false,
                isPrepending = false, isAppending = false,
                prependError = null, appendError = null,
                pendingScroll = scroll,
                awaitingContent = it.awaitingContent && it.pendingLanding == null,
                pendingLanding = null,
                highlightedFloor = highlight,
                revealedBlockedPids = if (highlight != null) it.revealedBlockedPids + highlight.postId else it.revealedBlockedPids,
            )
        }
    }

    private fun openSubmittedReply(args: ThreadNavArgs) {
        pendingReplyNavigation = args
        jumpToNewReply(args.targetPid, args.targetPage, authorUid = args.replyAuthorUid)
    }

    /** 回执已确认。独立读取新楼，不使用发送前的预加载页，刷新失败保留正在阅读的内容。 */
    fun jumpToNewReply(
        targetPid: String? = null,
        targetPage: Int? = null,
        atTail: Boolean = false,
        authorUid: String? = null,
    ) {
        val pid = targetPid?.trim()?.takeIf { it.isNotEmpty() }
        launchSinglePageLoad(
            keepExistingFloorsOnError = true,
            fetch = { cur ->
                if (pid == null) {
                    threadDetailRepository.loadLastPage(cur.tid, recordHistory = false, forumName = cur.forumName)
                } else {
                    val page = targetPage?.let {
                        threadDetailRepository.loadPageFresh(cur.tid, it, recordHistory = false, forumName = cur.forumName, bypassCache = true)
                    }
                    // 删除或并发回帖可能改变页码。仅在已取到的页缺少目标时重新按楼层定位。
                    if (page == null || (page is ThreadDetailLoadResult.Success && page.page.findFloorByPostId(pid) == null)) {
                        threadDetailRepository.loadByPostId(pid, cur.tid, recordHistory = false, forumName = cur.forumName)
                    } else page
                }
            },
            onSuccess = { cur, res ->
                pendingReplyNavigation = null
                val floors = res.page.floors
                val exact = pid?.let(res.page::findFloorByPostId)?.takeIf { authorUid == null || it.uid == authorUid }
                // 没有楼层号时只滚到该账号在末页的最后一条；无法确认时不高亮其他人的回复。
                val own = if (pid == null && authorUid != null) floors.lastOrNull { it.uid == authorUid } else null
                val target = exact ?: own ?: floors.lastOrNull()
                val token = ++scrollTokenSeq
                preFilterAnchor = null
                commitSinglePageSuccess(
                    curTid = cur.tid, res = res, resolvedFilter = ThreadDetailFilterUi.All,
                    pendingScroll = target?.let { PendingScrollTarget(token, it.postId, 0, highlightPostId = exact?.postId, smooth = atTail, alignToEnd = !atTail && exact == null && own == null) },
                    highlightedFloor = exact?.let { HighlightedFloor(it.postId, token) },
                    revealBlockedPid = exact?.postId,
                    keepEarlierPages = atTail,
                )
            },
        )
    }

    internal fun openNewReplies() {
        val cur = metaState.value
        val total = pendingReplyCount ?: return
        if (cur.replyDelta <= 0 || (cur.modeLoading && cur.requestedOrder == null)) return
        bindJob?.cancel()
        val canReuse = cur.filter == ThreadDetailFilterUi.All
        val cached = currentPageResult?.takeIf { canReuse && it.filter == ThreadDetailFilter.All && it.tid == cur.tid }
            ?.let { result ->
                val candidate = cur.rawFloors.firstOrNull { it.floor == total - cur.replyDelta + 2 }
                if (candidate == null || candidate.page == result.pageNumber) result else result.copy(
                    page = result.page.copy(
                        page = candidate.page, lastPage = cur.lastPage,
                        floors = cur.rawFloors.filter { it.page == candidate.page },
                    ),
                    verifiedTailSince = null,
                )
            }
        var origin = if (cur.latestFirst) preFilterAnchor else latestObservedAnchor
        var landing: ReplyLanding? = null
        launchSinglePageLoad(
            keepExistingFloorsOnError = true, chase = true, reusePrefetch = canReuse,
            fetch = {
                if (origin == null) {
                    origin = threadDetailRepository.getReadingPosition(cur.tid)?.toReadingAnchor()
                }
                var failure: ThreadDetailError? = null
                landing = threadDetailRepository.findNewReplies(
                    cur.tid, cur.forumName, total, cur.replyDelta, estimatedCount, cached,
                    readingPrefetch.takeIf { canReuse },
                ) { failure = it }
                landing?.page ?: failure ?: ThreadDetailError.InvalidPage("未找到可查看的新增回复")
            },
            onSuccess = { _, result ->
                val match = checkNotNull(landing)
                val pid = match.target.postId
                val token = ++scrollTokenSeq
                previousReading = origin?.takeUnless { it.postId == pid && it.scrollOffsetPx == 0 && it.filter == ThreadDetailFilterUi.All }
                preFilterAnchor = null
                commitSinglePageSuccess(
                    cur.tid, result, ThreadDetailFilterUi.All,
                    PendingScrollTarget(token, pid, highlightPostId = pid),
                    pendingLanding = HighlightedFloor(pid, token, isNewReplyBoundary = true),
                )
            },
        )
    }

    internal fun returnToPreviousReading() {
        val anchor = previousReading ?: return
        launchSinglePageLoad(
            keepExistingFloorsOnError = true,
            fetch = { cur ->
                threadDetailRepository.loadPage(
                    cur.tid, anchor.page, anchor.filter.toRepositoryFilter(), recordHistory = false, forumName = cur.forumName,
                )
            },
            onSuccess = { cur, page ->
                commitSinglePageSuccess(
                    cur.tid, page, anchor.filter,
                    PendingScrollTarget(++scrollTokenSeq, anchor.postId, anchor.scrollOffsetPx),
                )
                previousReading = null
                metaState.update { it.copy(canReturn = false) }
            },
        )
    }

    /** 分段与菜单共享取数。切换成功前维持旧窗口、筛选和可见锚点。 */
    internal fun switchOrder(
        order: ReadingOrder,
        anchor: ReadingPositionAnchor? = latestObservedAnchor,
        refresh: Boolean = false,
    ) {
        val cur = metaState.value
        if (cur.tid.isBlank() || (cur.modeLoading && cur.requestedOrder == order)) return
        val current = when {
            cur.latestFirst -> ReadingOrder.Latest
            cur.filter is ThreadDetailFilterUi.AuthorOnly -> ReadingOrder.Author
            else -> ReadingOrder.Default
        }
        if (current == order && !refresh && cur.filter !is ThreadDetailFilterUi.UserOnly) {
            if (cur.modeLoading) {
                loadJob?.cancel()
                sessionGeneration++
                metaState.update { it.copy(modeLoading = false, isLoading = false) }
            }
            return
        }
        bindJob?.cancel()
        val saved = if (current == ReadingOrder.Default && cur.filter == ThreadDetailFilterUi.All) anchor else preFilterAnchor
        var first = cur.rawFloors.firstOrNull { it.floor == 1 } ?: cur.independentFirst
        val atFirst = anchor?.postId != null && anchor.postId == first?.postId
        val filter = if (order == ReadingOrder.Author) {
            ThreadDetailFilterUi.AuthorOnly(cur.threadAuthorId ?: first?.uid?.takeIf { it.isNotBlank() })
        } else ThreadDetailFilterUi.All
        val reverse = order == ReadingOrder.Latest
        val restore = when {
            order == ReadingOrder.Default -> saved
            atFirst || refresh -> anchor
            else -> null
        }
        val target = if (order == ReadingOrder.Default) restore?.page ?: 1 else 1
        val reuse = !refresh && cur.filter == ThreadDetailFilterUi.All && reverse
        // 单页帖的两种顺序共用原始升序楼层，切回默认时不再联网，也不回滚已更新的投票。
        val cachedTail = currentPageResult?.takeIf {
            it.tid == cur.tid && it.filter == ThreadDetailFilter.All && !it.hasNextPage && it.pageNumber == cur.lastPage
        }?.let { result ->
            if (cur.lastPage == 1 && cur.rawFloors.isNotEmpty()) result.copy(page = result.page.copy(floors = cur.rawFloors))
            else result
        }
        val reusableTail = cachedTail?.takeIf {
            reuse && (cur.replyTotal == null || (it.page.floors.lastOrNull()?.floor ?: 0) > cur.replyTotal)
        }
        launchSinglePageLoad(
            keepExistingFloorsOnError = true, order = order, reusePrefetch = reuse, refresh = refresh,
            fetch = fetch@{
                if (reverse) {
                    // 末页解析会清理首页缓存，先保留普通切序仍可复用的首楼。
                    if (first == null && !refresh) {
                        first = threadDetailRepository.peekCachedPage1(cur.tid, boundListFingerprint)
                            ?.takeUnless { it.isStaleForRevalidate }?.result?.page?.floors?.firstOrNull { it.floor == 1 }
                    }
                    val preloaded = if (reuse && reusableTail == null) readingPrefetch.take(cur.lastPage, requireLast = true) else null
                    val tail = reusableTail ?: preloaded?.takeIf {
                        cur.replyTotal == null || (it.page.floors.lastOrNull()?.floor ?: 0) > cur.replyTotal
                    } ?: threadDetailRepository.loadLastPage(cur.tid, recordHistory = false, forumName = cur.forumName)
                    // 中途续读不额外取首页。仅显式进入整帖倒序且首楼不在本地时补一次。
                    if (first == null && tail is ThreadDetailLoadResult.Success && tail.pageNumber > 1) {
                        val head = threadDetailRepository.loadPageFresh(
                            cur.tid, 1, recordHistory = false, forumName = cur.forumName,
                            bypassCache = refresh, expectedFingerprint = boundListFingerprint,
                        )
                        if (head is ThreadDetailError) return@fetch head
                        first = (head as ThreadDetailLoadResult.Success).takeIf { it.tid == cur.tid && it.pageNumber == 1 }
                            ?.page?.floors?.firstOrNull { it.floor == 1 }
                            ?: return@fetch ThreadDetailError.InvalidPage("未找到主题首楼")
                    }
                    tail
                } else if (!refresh && order == ReadingOrder.Default && cur.latestFirst &&
                    target == 1 && cur.lastPage == 1 && cachedTail != null
                ) {
                    cachedTail
                } else {
                    if (order == ReadingOrder.Default && target == 1 && cur.filter is ThreadDetailFilterUi.AuthorOnly) {
                        // 已消费过的普通首页仅在仍新鲜且包含原阅读位置时可复用。
                        val cached = threadDetailRepository.peekCachedPage1(cur.tid, boundListFingerprint)
                            ?.takeUnless { it.isStaleForRevalidate }?.result
                        if (cached != null && cached.tid == cur.tid && cached.filter == ThreadDetailFilter.All &&
                            cached.pageNumber == 1 && cached.page.floors.isNotEmpty() &&
                            (restore?.postId == null || cached.page.floors.any { it.postId == restore.postId })
                        ) return@fetch cached
                    }
                    threadDetailRepository.loadPageFresh(
                        cur.tid, target, filter.toRepositoryFilter(), recordHistory = false, forumName = cur.forumName,
                        priority = AccessPriority.UserBlocking, bypassCache = false,
                        expectedFingerprint = if (target == 1 && filter == ThreadDetailFilterUi.All) boundListFingerprint else null,
                    )
                }
            },
            onSuccess = { _, result ->
                preFilterAnchor = if (order == ReadingOrder.Default) null else saved
                val page = result.page
                val op = if (reverse && page.page > 1) first else null
                val matching = restore?.takeIf { original ->
                    original.postId == op?.postId || page.floors.any { it.postId == original.postId }
                }
                val start = matching?.postId ?: if (reverse && !atFirst) {
                    page.floors.lastOrNull { it.floor != 1 }?.postId
                } else null
                val scroll = if (page.floors.isEmpty() || (refresh && matching == null)) null else PendingScrollTarget(
                    ++scrollTokenSeq, start, matching?.scrollOffsetPx ?: 0,
                )
                commitSinglePageSuccess(
                    cur.tid, result, filter, scroll, latest = reverse, independentFirst = op,
                    keepEarlierPages = refresh && reverse,
                )
                if (refresh && reverse) {
                    val previousLast = cur.rawFloors.lastOrNull()?.floor ?: 0
                    val known = previousLast > 0 && cur.lastLoadedPage == cur.lastPage &&
                        page.floors.any { it.floor == previousLast }
                    val added = if (known) page.floors.filter { it.floor > previousLast } else emptyList()
                    publishRefresh(added, countKnown = known)
                }
            },
        )
    }

    fun toggleAuthorOnly(anchorPostId: String? = null, anchorScrollOffset: Int = 0) {
        val cur = metaState.value
        if (cur.tid.isBlank()) return
        if (cur.filter is ThreadDetailFilterUi.AuthorOnly) {
            clearFilter()
            return
        }
        savePreFilterAnchorIfAll(cur, anchorPostId, anchorScrollOffset)
        switchOrder(ReadingOrder.Author, if (cur.latestFirst) latestObservedAnchor else preFilterAnchor)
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
        if (cur.filter is ThreadDetailFilterUi.AuthorOnly) {
            switchOrder(ReadingOrder.Default)
            return
        }
        val anchor = preFilterAnchor
        preFilterAnchor = null
        loadInternal(anchor?.page ?: 1, ThreadDetailFilterUi.All, AccessPriority.UserBlocking, scrollToTop = anchor == null, restoreAnchor = anchor)
    }

    /**
     * 本页或跨页精确跳楼（闭合 `R-BATCH5 B4-E2c` 与 `R-E2c S1-R2`）：
     * - 本页分支在递增 `sessionGeneration` 时同步 [cancelPagingJobs] 并复位 `isPrepending`/`isAppending`，
     *   避免在途预取被世代抛弃后把连续加载永久锁死；
     * - 跨页分支调用 `D5.loadByPostId` 加载目标页并按稳定键 `floor:$targetPid` 滚入视口后高亮。
     */
    fun jumpToFloor(targetPid: String, targetTid: String? = null) {
        val cur = metaState.value
        val cleanPid = targetPid.trim()
        if (cur.tid.isBlank() || cleanPid.isBlank() || (!targetTid.isNullOrBlank() && targetTid.trim() != cur.tid)) return
        if (cur.latestFirst) {
            loadByPostIdInternal(cleanPid)
            return
        }
        val loaded = cur.rawFloors.firstOrNull { it.postId == cleanPid }
        if (loaded != null) {
            landInPlace(
                loaded.page,
                PendingScrollTarget(++scrollTokenSeq, cleanPid, highlightPostId = cleanPid),
            )
            return
        }
        loadByPostIdInternal(cleanPid)
    }

    fun jumpToFirstFloor() {
        val state = metaState.value
        if (state.latestFirst && (state.independentFirst != null || state.firstLoadedPage == 1)) {
            landInPlace(state.lastLoadedPage, PendingScrollTarget(++scrollTokenSeq, null))
        } else if (state.latestFirst) {
            loadInternal(1, ThreadDetailFilterUi.All, AccessPriority.UserBlocking, scrollToTop = true)
        } else jumpToPage(1)
    }

    /** 单页或已加载区间内按楼层号原地跳转（匹配该楼层或最近的后续楼层并短暂高亮）。 */
    fun jumpToFloorNumber(targetFloor: Int) {
        val cur = metaState.value
        if (cur.tid.isBlank() || cur.rawFloors.isEmpty()) return
        val resolved = cur.rawFloors.firstOrNull { it.floor >= targetFloor } ?: cur.rawFloors.last()
        jumpToFloor(targetPid = resolved.postId, targetTid = cur.tid)
    }

    /** 跳页面板的「最新回复」始终指向最新一条，不随阅读方向改变。 */
    fun jumpToLastPage() {
        val cur = metaState.value
        if (cur.latestFirst) jumpToPage(cur.lastPage) else jumpToReadingEnd()
    }

    /** 按阅读顺序到达屏幕末端，保留当前筛选。 */
    fun jumpToReadingEnd() {
        val cur = metaState.value
        navigateToPage(if (cur.latestFirst) 1 else cur.lastPage, toEnd = true)
    }

    // 只保留阅读会话内的跨页预览，重新打开时依然按最新黑名单映射。
    private val previewFloors = object : LinkedHashMap<String, PostFloor>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PostFloor>): Boolean = size > 12
    }

    /** 只读预览，不切换详情区间，不写浏览记录。 */
    internal suspend fun loadReplyPreview(pid: String, tid: String?): ThreadDetailFloorItem? {
        val cur = metaState.value
        if (pid.isBlank() || cur.tid.isBlank() || (!tid.isNullOrBlank() && tid != cur.tid)) return null
        val generation = sessionGeneration
        val floor = cur.independentFirst?.takeIf { it.postId == pid }
            ?: cur.rawFloors.firstOrNull { it.postId == pid } ?: previewFloors[pid] ?: run {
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
        if (cur.tid != token.tid || token.tid.isBlank() || cur.currentUserUid != token.ownerUid) return
        enqueueFavoriteMutation(kind = token.kind, tid = token.tid, targetActive = token.previousActive, undoToken = null)
    }

    internal fun expireFavoriteUndo(tokenId: Long) {
        if (activeUndoToken?.id == tokenId) activeUndoToken = null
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

    internal fun finishReplyBoundary() {
        metaState.value.highlightedFloor?.takeIf { it.isNewReplyBoundary }?.let { onHighlightFinished(it.tokenId) }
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
        currentPageResult = null
        threadDetailRepository.invalidatePrefetchCache(cur.tid)
        redirectedPage?.floors?.firstOrNull { it.postId == cleanPid }?.let { applyEditedFloorInPlace(cleanPid, it, redirectedPage.title); return }
        val gen = sessionGeneration
        val targetPage = if (cur.independentFirst?.postId == cleanPid) 1
        else cur.rawFloors.firstOrNull { it.postId == cleanPid }?.page?.takeIf { it > 0 } ?: page?.takeIf { it > 0 } ?: cur.page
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
        if (s.independentFirst?.postId == pid) {
            s.copy(independentFirst = updated, title = refreshedTitle.ifBlank { s.title })
        } else if (s.rawFloors.none { it.postId == pid }) s else s.copy(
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
        currentPageResult = null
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
                is PollVoteResult.NeedsRefresh -> {
                    if (generation != sessionGeneration) return@launch
                    val message = if (res.accepted) R.string.poll_refresh_needed else R.string.poll_unconfirmed
                    metaState.update { it.copy(isPollSubmitting = false, pollError = UiError(message)) }
                }
                is PollVoteResult.Success -> {
                    if (generation != sessionGeneration) return@launch
                    metaState.update { state ->
                        val refreshed = res.refreshedPage
                        if (state.latestFirst && state.firstLoadedPage > 1) {
                            val poll = res.poll ?: refreshed.floors.firstOrNull { it.floor == 1 }?.poll
                            return@update state.copy(
                                independentFirst = state.independentFirst?.let { it.copy(poll = poll ?: it.poll) },
                                isPollSubmitting = false, pollError = null,
                            )
                        }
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
                    } else if (res is ThreadDetailError.SiteError) {
                        UiError(R.string.poll_failure, res.message.trim().take(200))
                    } else {
                        mapped
                    }
                    metaState.update { it.copy(isPollSubmitting = false, pollError = uiError) }
                }
            }
        }
    }

    private fun savePreFilterAnchorIfAll(cur: DetailMetaState, anchorPostId: String?, anchorScrollOffset: Int) {
        if (cur.latestFirst || cur.filter !is ThreadDetailFilterUi.All) return
        val anchorFloor = anchorPostId?.let { pid -> cur.rawFloors.firstOrNull { it.postId == pid } } ?: cur.rawFloors.firstOrNull()
        preFilterAnchor = ReadingPositionAnchor(
            page = anchorFloor?.page ?: cur.page,
            postId = anchorPostId ?: anchorFloor?.postId,
            scrollOffsetPx = anchorScrollOffset.coerceAtLeast(0),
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
        val towardsLower = prepend != cur.latestFirst
        val targetPage = if (towardsLower) cur.firstLoadedPage - 1 else cur.lastLoadedPage + 1
        val generation = sessionGeneration
        val flightKey = generation to targetPage
        if (targetPage !in 1..cur.lastPage || targetPage in cur.firstLoadedPage..cur.lastLoadedPage || !inFlightPages.add(flightKey)) return

        val filterSnapshot = cur.filter
        metaState.update { if (prepend) it.copy(isPrepending = true, prependError = null) else it.copy(isAppending = true, appendError = null) }
        val job = viewModelScope.launch {
            try {
                val cached = readingPrefetch.take(targetPage)
                val res = cached ?: threadDetailRepository.loadPage(
                    cur.tid, targetPage, filterSnapshot.toRepositoryFilter(),
                    recordHistory = false, forumName = cur.forumName, priority = priority,
                )
                if (generation != sessionGeneration) return@launch
                when (res) {
                    is ThreadDetailLoadResult.Success -> {
                        if (res.tid != cur.tid || (cur.latestFirst && res.pageNumber != targetPage)) {
                            val error = UiError(R.string.common_error_load_failed)
                            metaState.update {
                                if (prepend) it.copy(isPrepending = false, prependError = error)
                                else it.copy(isAppending = false, appendError = error)
                            }
                            return@launch
                        }
                        mergeDirectionalSuccess(prepend, targetPage, res)
                        if (!res.hasNextPage) currentPageResult = res
                        if (!prepend && !cur.latestFirst && !res.hasNextPage && pendingReplyCount == null && !chasingOnOpen) {
                            threadDetailRepository.scheduleRecordBrowseHistory(res, cur.forumName, null)
                        }
                        pendingPageJump?.takeIf { it.page == targetPage }?.let { jump ->
                            if (jump.toEnd && !cur.latestFirst && res.hasNextPage) jumpToReadingEnd()
                            else landOnLoadedPage(res.pageNumber, jump.toEnd)
                        }
                    }
                    is ThreadDetailError -> UiErrorMapper.map(res).let { err ->
                        // 从底栏主动翻页时，失败行可能还在屏幕外。
                        val notice = if (pendingPageJump?.page == targetPage) ThreadDetailNotice(++noticeSeq, err) else null
                        metaState.update {
                            if (prepend) it.copy(isPrepending = false, prependError = err, notice = notice ?: it.notice)
                            else it.copy(isAppending = false, appendError = err, notice = notice ?: it.notice)
                        }
                    }
                }
            } finally {
                if (generation == sessionGeneration && pendingPageJump?.page == targetPage) pendingPageJump = null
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
            if (cur.latestFirst && uniqueNew.isEmpty()) {
                val error = UiError(R.string.common_error_load_failed)
                return@update if (prepend) cur.copy(isPrepending = false, prependError = error)
                else cur.copy(isAppending = false, appendError = error)
            }
            val merged = when {
                uniqueNew.isEmpty() -> cur.rawFloors
                prepend != cur.latestFirst -> uniqueNew + cur.rawFloors
                else -> cur.rawFloors + uniqueNew
            }
            val firstFloor = incoming.firstOrNull { it.floor == 1 }
            val opUid = resolveAuthorUid(res, res.page.floors)
            val opName = firstFloor?.author?.takeIf { it.isNotBlank() }
            val resolvedLastPage = maxOf(cur.lastPage, res.lastPage).coerceAtLeast(1)
            val resolvedFid = res.fid.takeIf { it > 0 } ?: cur.fid
            val resolvedUserUid = resolvePageUserUid(res)
            if (cur.latestFirst) {
                cur.copy(
                    firstLoadedPage = minOf(cur.firstLoadedPage, res.pageNumber),
                    lastLoadedPage = maxOf(cur.lastLoadedPage, res.pageNumber),
                    lastPage = resolvedLastPage, rawFloors = merged,
                    independentFirst = cur.independentFirst.takeUnless { res.pageNumber == 1 },
                    isPrepending = if (prepend) false else cur.isPrepending,
                    isAppending = if (prepend) cur.isAppending else false,
                    prependGeneration = cur.prependGeneration + if (prepend) 1 else 0,
                )
            } else if (prepend) {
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
                    if (account?.uid != prevAccount?.uid) {
                        val current = metaState.value
                        activeUndoToken = null
                        if (prevAccount != null) {
                            cancelPagingJobs()
                            revalidateJob?.cancel()
                            if (current.isLoading) {
                                loadJob?.cancel()
                                sessionGeneration++
                            }
                        }
                        // 仅保留访客登录前尚未打开的追更目标，不跨账号沿用阅读进度。
                        val resumeChase = prevAccount == null && current.rawFloors.isEmpty() && chasingOnOpen &&
                            (current.isLoading || current.isAuthRequired)
                        pendingHistory = null
                        if (!resumeChase) pendingReplyCount = null
                        currentPageResult = null
                        previousReading = null
                        removeOnDisplay = null
                        chasingOnOpen = resumeChase
                        metaState.update {
                            it.copy(
                                replyDelta = if (resumeChase) it.replyDelta else 0,
                                canReturn = false, awaitingContent = false, pendingLanding = null,
                                isLoading = it.isLoading && prevAccount == null,
                                isPrepending = false, isAppending = false,
                                snackbarEvent = null, snackbarResetSeq = ++snackbarResetSeq,
                            )
                        }
                        if (current.tid.isNotBlank() && !resumeChase && (current.latestFirst || current.modeLoading ||
                                (prevAccount != null && account != null))
                        ) {
                            preFilterAnchor = null
                            bindJob?.cancel()
                            metaState.update { it.copy(rawFloors = emptyList(), independentFirst = null, latestFirst = false) }
                            loadInternal(1, ThreadDetailFilterUi.All, AccessPriority.UserBlocking, scrollToTop = true, bypassCache = true)
                        }
                    }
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
                            retry()
                        }
                    }
                }
        }
    }

    private fun loadByPostIdInternal(targetPid: String) = launchSinglePageLoad(
        requestedPid = targetPid,
        keepExistingFloorsOnError = true,
        fetch = { cur -> threadDetailRepository.loadByPostId(targetPid, cur.tid, recordHistory = false, forumName = cur.forumName, priority = AccessPriority.UserBlocking) },
        onSuccess = { cur, res ->
            val floors = res.page.floors
            val resolvedPid = res.targetPostId?.takeIf { pid -> floors.any { it.postId == pid } } ?: targetPid.takeIf { pid -> floors.any { it.postId == pid } }
            val token = ++scrollTokenSeq
            val immediateHighlight = resolvedPid?.let { HighlightedFloor(it, token) }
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
                    PendingScrollTarget(token, lastPid, 0, highlightPostId = immediateHighlight?.postId, alignToEnd = true)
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
        restoreAnchor: ReadingPositionAnchor? = null,
        keepExistingFloorsOnError: Boolean = false,
        refreshSnapshot: ThreadRefreshSnapshot? = null,
        bypassCache: Boolean = false,
        isPageJump: Boolean = false,
    ) {
        val targetPage = page.coerceAtLeast(1)
        launchSinglePageLoad(
            requestedPage = targetPage,
            requestedFilter = filter,
            refresh = refreshSnapshot != null,
            prefetchedPage = targetPage.takeIf { isPageJump && !bypassCache && filter == metaState.value.filter },
            keepExistingFloorsOnError = keepExistingFloorsOnError || isPageJump,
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
                val reverse = isPageJump && cur.latestFirst
                val scrollTarget = when {
                    floors.isEmpty() -> null
                    restoreAnchor != null -> PendingScrollTarget(++scrollTokenSeq, restoreAnchor.postId, restoreAnchor.scrollOffsetPx)
                    scrollToLast -> PendingScrollTarget(++scrollTokenSeq, if (reverse) null else floors.last().postId, alignToEnd = true)
                    reverse -> PendingScrollTarget(++scrollTokenSeq, null, startOfPage = res.pageNumber)
                    scrollToTop -> PendingScrollTarget(++scrollTokenSeq, null, 0)
                    else -> null
                }
                commitSinglePageSuccess(
                    cur.tid, res, filter, scrollTarget,
                    latest = reverse,
                    independentFirst = if (reverse && res.pageNumber > 1) {
                        cur.independentFirst ?: cur.rawFloors.firstOrNull { it.floor == 1 }
                    } else null,
                )
                if (refreshSnapshot != null) {
                    val addedFloors = floors.filter { it.postId !in refreshSnapshot.floorIds && it.floor > refreshSnapshot.maxFloor }
                    publishRefresh(addedFloors, laterPages = res.page.lastPage > refreshSnapshot.lastPage)
                }
            },
        )
    }

    private fun recordOpenedThread(result: ThreadDetailLoadResult.Success, forumName: String?) {
        if (result.page.floors.isEmpty() || result.tid != metaState.value.tid) return
        currentPageResult = result
        pendingHistory = result.copy(forumName = result.forumName ?: forumName)
        metaState.update { it.copy(awaitingContent = true) }
    }

    /** 由真实可见楼层确认，不能把滚动命令消费、预读或仅有标题当作阅读成功。 */
    internal fun confirmVisible(tid: String, epoch: Long, visiblePids: Set<String>, landingTopVisible: Boolean = true) {
        val state = metaState.value
        val page = pendingHistory ?: return
        val landing = state.pendingLanding
        if (state.tid != tid || state.resetEpoch != epoch || state.isLoading || state.pendingScroll != null ||
            state.latestFirst || !state.awaitingContent || (landing != null && landing.postId !in visiblePids) ||
            page.page.floors.none { it.postId in visiblePids }) return
        pendingHistory = null
        threadDetailRepository.scheduleRecordBrowseHistory(page, page.forumName, pendingReplyCount)
        if (landing != null) chasingOnOpen = false
        metaState.update {
            if (landing == null) it.copy(awaitingContent = false)
            else it.copy(
                awaitingContent = false, pendingLanding = null, replyDelta = 0,
                highlightedFloor = if (landingTopVisible) landing else landing.copy(isNewReplyBoundary = false),
            )
        }
        removeOnDisplay?.invoke()
        removeOnDisplay = null
    }

    private fun launchSinglePageLoad(
        requestedPage: Int? = null,
        requestedPid: String? = null,
        requestedFilter: ThreadDetailFilterUi? = null,
        prefetchedPage: Int? = null,
        keepExistingFloorsOnError: Boolean,
        fetch: suspend (DetailMetaState) -> ThreadDetailLoadResult,
        onSuccess: (DetailMetaState, ThreadDetailLoadResult.Success) -> Unit,
        order: ReadingOrder? = null,
        chase: Boolean = false,
        reusePrefetch: Boolean = false,
        refresh: Boolean = false,
    ) {
        val cur = metaState.value
        if (cur.tid.isBlank()) return
        cancelPagingJobs(keepPrefetch = prefetchedPage != null || reusePrefetch)
        revalidateJob?.cancel(); revalidateJob = null
        loadJob?.cancel()
        val generation = ++sessionGeneration
        metaState.update {
            it.copy(
                requestedPage = requestedPage ?: it.requestedPage,
                requestedPid = requestedPid,
                filter = requestedFilter ?: it.filter,
                modeLoading = (order != null && !refresh) || chase, requestedOrder = order, failedOrder = null, isPollSubmitting = false,
                refreshFeedback = null, notice = null,
                awaitingContent = false, pendingLanding = null,
                isLoading = true, isPrepending = false, isAppending = false, isAuthRequired = false,
                error = if (keepExistingFloorsOnError && it.rawFloors.isNotEmpty()) it.error else null,
                prependError = null, appendError = null, challengeFailure = null,
                pendingScroll = null,
                highlightedFloor = it.highlightedFloor?.takeIf { marker -> keepExistingFloorsOnError && marker.isNewReplyBoundary },
                resetEpoch = generation,
            )
        }
        loadJob = viewModelScope.launch {
            val startedAuthVersion = authVersion
            val cached = prefetchedPage?.let { readingPrefetch.take(it, requireLast = requestedPage == null) }
            var response = cached ?: fetch(cur)
            if (generation != sessionGeneration) return@launch
            // 访客请求途中恢复了登录，沿用原入口补取一次，保留指定楼层、追更和阅读位置。
            if (response is ThreadDetailError.AuthRequired && authVersion != startedAuthVersion) {
                response = fetch(cur)
                if (generation != sessionGeneration) return@launch
            }
            val res = if (response is ThreadDetailLoadResult.Success &&
                (response.tid != cur.tid || (order == ReadingOrder.Latest && (response.hasNextPage || response.page.floors.isEmpty())) ||
                    (cur.latestFirst && requestedPage != null && requestedPage != response.pageNumber && response.hasNextPage))
            ) ThreadDetailError.InvalidPage("未返回目标主题页") else response
            when (res) {
                is ThreadDetailLoadResult.Success -> {
                    onSuccess(cur, res)
                    currentPageResult = res
                    if (order == null && !metaState.value.latestFirst) recordOpenedThread(res, cur.forumName)
                }
                is ThreadDetailError -> {
                    val mapped = UiErrorMapper.map(res)
                    val challengeFail = (res as? ThreadDetailError.ChallengeRequired)?.let { c ->
                        if (c.rejected) ChallengeFailureKind.Rejected else ChallengeFailureKind.Incomplete
                    }
                    metaState.update { state ->
                        if (keepExistingFloorsOnError && state.rawFloors.isNotEmpty()) {
                            state.copy(isLoading = false, modeLoading = false, failedOrder = order.takeUnless { refresh },
                            notice = ThreadDetailNotice(++noticeSeq, mapped, retryRefresh = refresh))
                        } else {
                            state.copy(
                                rawFloors = emptyList(), isLoading = false, modeLoading = false, isPrepending = false, isAppending = false,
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
        res.threadAuthorId?.takeIf(String::isNotBlank)
            ?: (res.filter as? ThreadDetailFilter.AuthorOnly)?.authorId?.takeIf(String::isNotBlank)
            ?: floors.firstOrNull { it.floor == 1 }?.uid?.takeIf(String::isNotBlank)

    private fun commitSinglePageSuccess(
        curTid: String,
        res: ThreadDetailLoadResult.Success,
        resolvedFilter: ThreadDetailFilterUi,
        pendingScroll: PendingScrollTarget?,
        highlightedFloor: HighlightedFloor? = null,
        revealBlockedPid: String? = null,
        keepEarlierPages: Boolean = false,
        latest: Boolean = false,
        independentFirst: PostFloor? = null,
        pendingLanding: HighlightedFloor? = null,
    ) {
        val floors = res.page.floors
        val opUid = resolveAuthorUid(res, floors)
            ?: independentFirst?.takeIf { it.floor == 1 }?.uid?.takeIf { it.isNotBlank() }
        val appliedFilter = if (resolvedFilter is ThreadDetailFilterUi.AuthorOnly && opUid != null) {
            ThreadDetailFilterUi.AuthorOnly(opUid)
        } else resolvedFilter
        val opName = (floors.firstOrNull { it.floor == 1 } ?: independentFirst)?.author?.takeIf { it.isNotBlank() }
        val resolvedPage = res.pageNumber.coerceAtLeast(1)
        val resolvedLastPage = res.lastPage.coerceAtLeast(resolvedPage)
        markHydratedIfNeeded(curTid)
        metaState.update {
            val keepEarlier = keepEarlierPages && it.filter is ThreadDetailFilterUi.All &&
                resolvedPage in (it.firstLoadedPage + 1)..(it.lastLoadedPage + 1)
            val visibleFloors = if (keepEarlier) {
                val incomingIds = floors.mapTo(HashSet()) { floor -> floor.postId }
                it.rawFloors.filter { floor -> floor.page < resolvedPage && floor.postId !in incomingIds } + floors
            } else floors
            it.copy(
                fid = res.fid.takeIf { f -> f > 0 } ?: it.fid, forumName = res.forumName ?: it.forumName,
                title = res.title.ifBlank { it.title }, threadAuthorId = opUid ?: it.threadAuthorId, threadAuthorName = opName ?: it.threadAuthorName,
                page = resolvedPage, requestedPage = resolvedPage, requestedPid = null, lastLoadedPage = resolvedPage,
                firstLoadedPage = if (keepEarlier) it.firstLoadedPage else resolvedPage,
                lastPage = resolvedLastPage, filter = appliedFilter, rawFloors = visibleFloors, pollError = null,
                latestFirst = latest,
                independentFirst = independentFirst.takeUnless { _ -> keepEarlier && it.firstLoadedPage == 1 },
                modeLoading = false, failedOrder = null,
                isLoading = false, isPrepending = false, isAppending = false, isAuthRequired = false,
                error = null, prependError = null, appendError = null, challengeFailure = null,
                // 追更目标和滚动令牌同一次提交，首帧就能按追更落点测量。
                pendingScroll = pendingScroll, highlightedFloor = highlightedFloor, currentUserUid = resolvePageUserUid(res),
                pendingLanding = pendingLanding,
                canReturn = if (pendingLanding != null) previousReading != null else it.canReturn,
                notice = if (pendingLanding != null) null else it.notice,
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

    private val _threadTopBarPinnedActions = MutableStateFlow(ThreadTopBarAction.DEFAULT_PINNED)
    val threadTopBarPinnedActions: StateFlow<List<ThreadTopBarAction>> = _threadTopBarPinnedActions.asStateFlow()

    fun toggleThreadTopBarPinnedAction(action: ThreadTopBarAction): Boolean {
        val current = _threadTopBarPinnedActions.value
        val next = if (action in current) {
            current - action
        } else {
            if (current.size >= ThreadTopBarAction.MAX_PINNED_COUNT) return false
            current + action
        }
        _threadTopBarPinnedActions.value = next
        val repo = settingsRepository
        if (repo != null) {
            viewModelScope.launch {
                try {
                    repo.setThreadTopBarPinnedActions(next)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
        }
        return true
    }

    private fun attachSettingsRepository(repo: SettingsRepository) {
        viewModelScope.launch {
            repo.settings
                .map { s -> s.threadTopBarPinnedActions }
                .distinctUntilChanged()
                .collect { pinned -> _threadTopBarPinnedActions.value = pinned }
        }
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
        val token = FavoriteUndoToken(++undoTokenSeq, kind, tid, cur.currentUserUid, previousActive, targetActive)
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
        activeUndoToken = null
        val nextReset = ++snackbarResetSeq
        metaState.update { state ->
            state.copy(
                isFavorited = if (kind == FavoriteKind.FAVORITE) targetActive else state.isFavorited,
                isAttention = if (kind == FavoriteKind.ATTENTION) targetActive else state.isAttention,
                snackbarEvent = null,
                snackbarResetSeq = nextReset,
            )
        }
        val owner = metaState.value.currentUserUid ?: return
        val prevJob = if (kind == FavoriteKind.FAVORITE) favoriteJob else attentionJob
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            prevJob?.join()
            if (metaState.value.currentUserUid != owner || metaState.value.tid != tid) return@launch
            val res = if (targetActive) repo.add(kind, tid) else repo.remove(kind, tid)
            if (metaState.value.currentUserUid != owner || metaState.value.tid != tid) return@launch
            val thisJob = coroutineContext.job
            val isLatestForKind = if (kind == FavoriteKind.FAVORITE) favoriteJob === thisJob else attentionJob === thisJob
            val isCurrentToken = undoToken != null && nextReset == snackbarResetSeq
            when (res) {
                is FavoriteMutationResult.Success -> {
                    if (isLatestForKind) syncFavoriteKindFromRepository(kind, tid)
                    if (isCurrentToken && !res.alreadyApplied) {
                        activeUndoToken = undoToken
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

    /** 搜索与导出共享已有楼层和无历史读取。筛选页不能冒充普通页。 */
    private suspend fun readExtraPage(
        snap: DetailMetaState,
        page: Int,
        filter: ThreadDetailFilter,
        cached: List<PostFloor>?,
        priority: AccessPriority,
    ): Pair<List<PostFloor>, Int>? {
        if (cached != null && cached.isNotEmpty()) return cached to snap.lastPage
        val preloaded = if (filter == ThreadDetailFilter.All && snap.filter == ThreadDetailFilterUi.All) {
            readingPrefetch.peek(page)
        } else null
        val loaded = preloaded ?: threadDetailRepository.loadPage(
            tid = snap.tid, page = page, filter = filter, recordHistory = false, forumName = snap.forumName, priority = priority,
        ) as? ThreadDetailLoadResult.Success ?: return null
        if (loaded.page.tid != snap.tid || loaded.pageNumber != page) return null
        return loaded.page.floors to loaded.lastPage
    }

    internal suspend fun scanThread(search: ThreadSearch) {
        val snap = metaState.value
        val generation = sessionGeneration
        val keyword = search.query
        val all = snap.filter == ThreadDetailFilterUi.All
        val cached = if (all) snap.rawFloors.groupBy { it.page } else emptyMap()
        if (search.total == 0) search.total = if (all) snap.lastPage.coerceAtLeast(1) else 1
        suspend fun scan(page: Int): Boolean {
            if (!search.running || keyword != search.query) return false
            if (page in search.done) return true
            val result = readExtraPage(snap, page, ThreadDetailFilter.All, cached[page], AccessPriority.BackgroundSilent)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (generation != sessionGeneration || !search.running || keyword != search.query) return false
            if (result == null) {
                search.failedPage = page
                return false
            }
            if (!all && page == 1) search.total = result.second.coerceAtLeast(1)
            val matches = withContext(Dispatchers.Default) {
                threadDetailRepository.filterBlockedFloors(result.first).mapNotNull { findThreadHit(it, keyword) }
            }
            if (!search.running || keyword != search.query || generation != sessionGeneration) return false
            search.append(page, matches)
            return true
        }
        for (page in cached.keys.sorted()) if (page in 1..search.total && !scan(page)) return
        var page = 1
        while (page <= search.total) {
            if (!scan(page)) return
            page++
        }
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
        val generation = sessionGeneration
        for (p in 1..cap) {
            if (generation != sessionGeneration) throw CancellationException("阅读会话已改变")
            onProgress(p, cap)
            val cachedPageFloors = if (p in snap.firstLoadedPage..snap.lastLoadedPage) {
                byPageLoaded[p]?.takeIf { it.isNotEmpty() }
            } else {
                null
            }
            val pageFloors = readExtraPage(snap, p, repoFilter, cachedPageFloors, AccessPriority.UserBlocking)?.first
            if (generation != sessionGeneration) throw CancellationException("阅读会话已改变")
            if (pageFloors.isNullOrEmpty()) {
                failedPages.add(p)
                continue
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
