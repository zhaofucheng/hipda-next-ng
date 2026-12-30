package net.jejer.hipda.feature.app

import net.jejer.hipda.data.favorite.FavoriteKind
import net.jejer.hipda.data.favorite.FavoriteMutationResult
import net.jejer.hipda.data.favorite.FavoriteRepository
import net.jejer.hipda.data.user.BlacklistRepository
import net.jejer.hipda.data.user.UserRemarkStore
import android.content.Intent
import android.os.SystemClock
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import net.jejer.hipda.BuildConfig
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.ReadingDividerStyle
import net.jejer.hipda.data.settings.DarkBackground
import net.jejer.hipda.data.settings.DirectConnectMode
import net.jejer.hipda.data.settings.HapticFeedbackLevel
import net.jejer.hipda.data.settings.LightBackground
import net.jejer.hipda.data.settings.PaneSplit
import net.jejer.hipda.data.settings.ScreenOrientationMode
import net.jejer.hipda.data.settings.SettingsRepository
import net.jejer.hipda.data.settings.ThemeMode
import net.jejer.hipda.data.threaddetail.ThreadDetailFilter
import net.jejer.hipda.data.threaddetail.ThreadDetailLoadResult
import net.jejer.hipda.data.threaddetail.ThreadDetailRepository
import net.jejer.hipda.data.threaddetail.ThreadPreviewDigest
import net.jejer.hipda.data.update.UpdateController
import net.jejer.hipda.feature.common.ForumListSource
import net.jejer.hipda.feature.common.ForumReselectCommand
import net.jejer.hipda.feature.common.LoginOverlayMode
import net.jejer.hipda.feature.common.SettingsGroup
import net.jejer.hipda.feature.common.SmsConversationArgs
import net.jejer.hipda.feature.common.ThreadNavArgs
import net.jejer.hipda.feature.routing.DeepLinkTarget
import net.jejer.hipda.feature.routing.parseIncomingIntent
import net.jejer.hipda.service.NotificationScheduler
import net.jejer.hipda.ui.shell.ShellDestination
import net.jejer.hipda.ui.shell.ShellPaneLayoutMode
import net.jejer.hipda.ui.shell.ShellSidebarEntry
import net.jejer.hipda.ui.shell.mapDestinationToSidebarEntry
import net.jejer.hipda.ui.shell.resolveDefaultMessageEntry
import net.jejer.hipda.ui.shell.toShellDestination

/** 已选中「论坛」列表态双击触发刷新的最大时间窗口（毫秒）。 */
const val FORUM_RESELECT_DOUBLE_TAP_WINDOW_MS: Long = 400L

/** 外部链接/站内跳转异步解析失败或无法识别时发给宿主 Snackbar 的反馈事件。 */
sealed interface DeepLinkFeedbackEvent {
    data class UnsupportedUrl(val url: String) : DeepLinkFeedbackEvent
    data object PostResolveFailed : DeepLinkFeedbackEvent
    data object LastPageFallback : DeepLinkFeedbackEvent
}

/** 按 `tid` 隔离托管的 [ViewModelStoreOwner]，显式实现 [HasDefaultViewModelProviderFactory] 支持 `hiltViewModel()`。 */
class ThreadScopedViewModelStoreOwner(
    val tid: String,
    override val viewModelStore: ViewModelStore,
    override val defaultViewModelProviderFactory: ViewModelProvider.Factory,
    override val defaultViewModelCreationExtras: CreationExtras = CreationExtras.Empty,
) : ViewModelStoreOwner, HasDefaultViewModelProviderFactory

/** Activity 级宿主 ViewModel：托管按 `tid` 隔离的 [ViewModelStore]、单一导航状态源 [NextAppState]、5 级返回栈、冷启通知调度、版本更新提示、深链路由与分栏偏好持久化。 */
@HiltViewModel
class NextAppHostViewModel internal constructor(
    private val settingsRepository: SettingsRepository?,
    private val threadDetailRepository: ThreadDetailRepository?,
    private val notificationScheduler: NotificationScheduler?,
    private val releaseNotesPromptStore: ReleaseNotesPromptStore?,
    private val currentVersionCode: Int,
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
    internal val updateController: UpdateController? = null,
    internal val remarks: UserRemarkStore? = null,
    private val postUpdateRecommendDelayMs: Long = 5 * 60_000L,
    private val featureTipStore: FeatureTipStore? = null,
    private val favoriteRepository: FavoriteRepository? = null,
    internal val blockedUsernames: StateFlow<Set<String>>? = null,
) : ViewModel() {

    @Inject
    constructor(
        settingsRepository: SettingsRepository,
        threadDetailRepository: ThreadDetailRepository,
        notificationScheduler: NotificationScheduler,
        releaseNotesPromptStore: ReleaseNotesPromptStore,
        updateController: UpdateController,
        remarks: UserRemarkStore,
        featureTipStore: FeatureTipStore,
        favoriteRepository: FavoriteRepository,
        blacklistRepository: BlacklistRepository,
    ) : this(
        settingsRepository = settingsRepository,
        threadDetailRepository = threadDetailRepository,
        notificationScheduler = notificationScheduler,
        releaseNotesPromptStore = releaseNotesPromptStore,
        currentVersionCode = BuildConfig.VERSION_CODE,
        updateController = updateController,
        remarks = remarks,
        featureTipStore = featureTipStore,
        favoriteRepository = favoriteRepository,
        blockedUsernames = blacklistRepository.blockedUsernames,
    )

    constructor(
        settingsRepository: SettingsRepository,
        threadDetailRepository: ThreadDetailRepository,
    ) : this(settingsRepository, threadDetailRepository, null, null, BuildConfig.VERSION_CODE)

    constructor(settingsRepository: SettingsRepository) : this(settingsRepository, null, null, null, BuildConfig.VERSION_CODE)

    constructor() : this(null, null, null, null, BuildConfig.VERSION_CODE)

    private val threadStores = LinkedHashMap<String, ViewModelStore>()
    private val mountedThreadCounts = HashMap<String, Int>()
    private var hasUserSelectedForum = false
    private var hasMutatedState = false
    private var releaseNotesPromptDismissed = false
    private var deepLinkResolveJob: Job? = null
    private data class LastPageRequest(val tid: String, val inDetail: Boolean, val clearOverlay: Boolean)
    private var resolvingLastPage: LastPageRequest? = null
    private var deepLinkResolveGen: Long = 0L
    private var threadNavSeq: Long = 0L
    private var nextUserProfileNavId: Long = 0L
    private var lastForumReselectMs: Long? = null
    private var lastAccountUid: Any? = Unit

    private val _state = MutableStateFlow(NextAppState())
    val state: StateFlow<NextAppState> = _state.asStateFlow()

    private val _showReleaseNotesPrompt = MutableStateFlow(false)
    val showReleaseNotesPrompt: StateFlow<Boolean> = _showReleaseNotesPrompt.asStateFlow()

    internal val settingsIssue = settingsRepository?.readIssue
    internal fun handleSettingsIssue() { settingsRepository?.acknowledgeIssue() }

    private val _showPostUpdateRecommendPrompt = MutableStateFlow(false)
    val showPostUpdateRecommendPrompt: StateFlow<Boolean> = _showPostUpdateRecommendPrompt.asStateFlow()

    private val _resetState = MutableStateFlow(ResetState.Hidden)
    internal val resetState = _resetState.asStateFlow()

    internal enum class ResetState { Hidden, Confirm, Saving, Failed, RetryIcon, Done }

    internal fun requestReset() {
        _resetState.compareAndSet(ResetState.Hidden, ResetState.Confirm)
    }

    internal fun closeReset() {
        val state = _resetState.value
        if (state == ResetState.Saving) return
        _resetState.value = ResetState.Hidden
        if (_showReleaseNotesPrompt.value && (state == ResetState.Done || state == ResetState.RetryIcon)) {
            dismissReleaseNotesPrompt()
        }
    }

    internal fun confirmReset(context: android.content.Context) {
        val repo = settingsRepository ?: return
        val state = _resetState.value
        if (state != ResetState.Confirm && state != ResetState.Failed && state != ResetState.RetryIcon) return
        if (!_resetState.compareAndSet(state, ResetState.Saving)) return
        val app = context.applicationContext
        viewModelScope.launch {
            try {
                if (state != ResetState.RetryIcon) {
                    val defaults = repo.restoreDefaults()
                    net.jejer.hipda.data.readlater.ReadLaterStore.resetPreferences(app)
                    notificationScheduler?.syncSchedule(defaults.notificationsEnabled, defaults.notificationPollIntervalMinutes, true)
                }
                val applied = withContext(Dispatchers.IO) {
                    val icons = net.jejer.hipda.feature.settings.AppIconManager
                    val classic = net.jejer.hipda.feature.settings.AppLauncherIcon.CLASSIC
                    icons.currentIcon(app) == classic || icons.applyIcon(app, classic)
                }
                _resetState.value = if (applied) ResetState.Done else ResetState.RetryIcon
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _resetState.value = ResetState.Failed
            }
        }
    }

    private val _seenFeatureTips = MutableStateFlow<Set<FeatureTip>?>(null)
    val seenFeatureTips: StateFlow<Set<FeatureTip>?> = _seenFeatureTips.asStateFlow()

    internal val threadRelations = favoriteRepository?.activeSnapshot
    internal suspend fun warmThreadRelations(uid: String) {
        favoriteRepository?.warmEmptyLists(uid)
    }
    private val pendingRelations = mutableSetOf<Pair<String, FavoriteKind>>()

    // 同一帖子可分别操作关注与收藏，各自防重复点击。
    suspend fun toggleThreadRelation(tid: String, kind: FavoriteKind): Pair<Boolean, FavoriteMutationResult>? {
        val repo = favoriteRepository ?: return null
        val cleanTid = tid.trim()
        val key = cleanTid to kind
        if (cleanTid.isEmpty() || !pendingRelations.add(key)) return null
        return try {
            val added = when (kind) {
                FavoriteKind.FAVORITE -> !repo.isFavorite(cleanTid)
                FavoriteKind.ATTENTION -> !repo.isAttention(cleanTid)
            }
            added to if (added) repo.add(kind, cleanTid) else repo.remove(kind, cleanTid)
        } finally {
            pendingRelations.remove(key)
        }
    }

    private val _pendingIntents = MutableStateFlow<List<Intent>>(emptyList())
    internal val pendingIntents: StateFlow<List<Intent>> = _pendingIntents.asStateFlow()

    /** 搜索聚焦请求号：单调递增、从不复用，`_pendingSearchFocusRequest` 只保存最后一次签发的号。 */
    private var searchFocusRequestSeq = 0L
    private val _pendingSearchFocusRequest = MutableStateFlow(0L)

    /** 待认领的搜索聚焦请求号，`0L` 表示没有待认领请求；旋转/返回/跨断点重挂都不会签发新请求。 */
    val pendingSearchFocusRequest: StateFlow<Long> = _pendingSearchFocusRequest.asStateFlow()

    // 只跟随当前定位任务，进程重建不恢复未完成的请求。
    internal class FailedPage(val target: DeepLinkTarget.Thread, val inDetail: Boolean)
    private val _failedPage = MutableStateFlow<FailedPage?>(null)
    internal val failedPage = _failedPage.asStateFlow()

    internal fun dismissFailedPage(failure: FailedPage) {
        _failedPage.compareAndSet(failure, null)
    }

    internal fun openFailedPage(failure: FailedPage, retry: Boolean) {
        if (!_failedPage.compareAndSet(failure, null)) return
        val target = if (retry) failure.target else DeepLinkTarget.Thread(failure.target.tid)
        applyThreadLinkTarget(target, failure.inDetail)
    }

    private val _resolvingPostId = MutableStateFlow<String?>(null)
    internal val resolvingPostId: StateFlow<String?> = _resolvingPostId.asStateFlow()

    private val _deepLinkFeedback = MutableSharedFlow<DeepLinkFeedbackEvent>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val deepLinkFeedback: SharedFlow<DeepLinkFeedbackEvent> = _deepLinkFeedback.asSharedFlow()

    private val _forumReselectCommands = MutableSharedFlow<ForumReselectCommand>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val forumReselectCommands: SharedFlow<ForumReselectCommand> = _forumReselectCommands.asSharedFlow()

    private var delayedRecommendJob: Job? = null

    private fun schedulePostUpdateRecommendPrompt() {
        if (delayedRecommendJob?.isActive == true || _showPostUpdateRecommendPrompt.value) return
        delayedRecommendJob = viewModelScope.launch {
            if (postUpdateRecommendDelayMs > 0L) delay(postUpdateRecommendDelayMs)
            _showPostUpdateRecommendPrompt.value = true
        }
    }

    init {
        featureTipStore?.let { store ->
            viewModelScope.launch {
                val loaded = try {
                    store.loadSeenTips()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptySet()
                }
                _seenFeatureTips.update { current -> loaded + current.orEmpty() }
            }
        }
        updateController?.autoCheckOnLaunch()
        notificationScheduler?.let { scheduler ->
            viewModelScope.launch {
                try {
                    scheduler.syncFromSettings()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
        }
        releaseNotesPromptStore?.let { store ->
            if (currentVersionCode > 0) {
                viewModelScope.launch {
                    val lastSeen = try {
                        store.getLastSeenVersionCode()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        currentVersionCode
                    }
                    val hasPendingRecommend = try {
                        store.hasPendingPostUpdateRecommend()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        false
                    }
                    when {
                        lastSeen <= 0 -> {
                            try {
                                store.setPendingPostUpdateRecommend(false)
                                store.setLastSeenVersionCode(currentVersionCode)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                            }
                        }
                        !releaseNotesPromptDismissed && lastSeen != currentVersionCode -> {
                            _showReleaseNotesPrompt.value = true
                        }
                        hasPendingRecommend -> {
                            schedulePostUpdateRecommendPrompt()
                        }
                    }
                }
            }
        }
    }

    /** 标记指定场景提示为已读并异步持久化，立即隐藏提示条。 */
    fun markFeatureTipSeen(tip: FeatureTip) {
        _seenFeatureTips.update { (it ?: emptySet()) + tip }
        featureTipStore?.let { store ->
            viewModelScope.launch {
                try {
                    store.markSeen(tip)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
        }
    }

    /** 关闭冷启动更新记录提示并立即持久化当前 `versionCode`，随后弹出一次性推荐提示。 */
    fun dismissReleaseNotesPrompt() {
        val wasUpgradeNoticeVisible = _showReleaseNotesPrompt.value
        releaseNotesPromptDismissed = true
        _showReleaseNotesPrompt.value = false
        if (wasUpgradeNoticeVisible) {
            schedulePostUpdateRecommendPrompt()
        }
        val store = releaseNotesPromptStore ?: return
        if (currentVersionCode <= 0) return
        viewModelScope.launch {
            try {
                if (wasUpgradeNoticeVisible) {
                    store.setPendingPostUpdateRecommend(true)
                }
                store.setLastSeenVersionCode(currentVersionCode)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    /** 用户确认「已知悉」后关闭一次性升级推荐弹窗，不再重复弹出。 */
    fun dismissPostUpdateRecommendPrompt() {
        delayedRecommendJob?.cancel()
        delayedRecommendJob = null
        _showPostUpdateRecommendPrompt.value = false
        val store = releaseNotesPromptStore ?: return
        viewModelScope.launch {
            try {
                store.setPendingPostUpdateRecommend(false)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    internal fun onThreadMounted(tid: String) {
        mountedThreadCounts[tid] = (mountedThreadCounts[tid] ?: 0) + 1
    }

    internal fun onThreadDisposed(tid: String) {
        val next = (mountedThreadCounts[tid] ?: 0) - 1
        if (next <= 0) {
            mountedThreadCounts.remove(tid)
            if (tid !in _state.value.activeThreadTids()) releaseThreadStore(tid)
        } else {
            mountedThreadCounts[tid] = next
        }
    }

    fun viewModelStoreOwnerForThread(
        tid: String,
        defaultViewModelProviderFactory: ViewModelProvider.Factory,
        defaultViewModelCreationExtras: CreationExtras = CreationExtras.Empty,
    ): ThreadScopedViewModelStoreOwner = ThreadScopedViewModelStoreOwner(
        tid = tid,
        viewModelStore = threadStores.getOrPut(tid) { ViewModelStore() },
        defaultViewModelProviderFactory = defaultViewModelProviderFactory,
        defaultViewModelCreationExtras = defaultViewModelCreationExtras,
    )

    fun releaseThreadStore(tid: String) {
        threadStores.remove(tid)?.clear()
    }

    /** 仅在进程回收重建出全新 ViewModel 实例时，从 `rememberSaveable` 恢复导航与阅读状态。 */
    fun restoreSavedStateIfFresh(restored: NextAppState) {
        if (hasMutatedState || restored == _state.value) return
        hasMutatedState = true
        if (restored.activeForumSource != ForumListSource.Forum(restored.defaultForumFid)) hasUserSelectedForum = true
        restored.detailDrilldownStack.filterIsInstance<DetailDrilldownEntry.UserProfile>().maxOfOrNull { it.navId }?.let { nextUserProfileNavId = maxOf(nextUserProfileNavId, it + 1L) }
        commitNavigationState { restored }
    }

    private var previousFollowedForums: List<Int>? = null

    fun syncDefaultForum(followedForums: List<Int>) {
        val previous = previousFollowedForums
        previousFollowedForums = followedForums
        val defaultFid = followedForums.firstOrNull() ?: NextAppState.DEFAULT_FORUM_FID
        commitNavigationState { cur ->
            val withDefault = if (cur.defaultForumFid == defaultFid) cur else cur.copy(defaultForumFid = defaultFid)
            val preferred = ForumListSource.Forum(defaultFid)
            val fid = (cur.activeForumSource as? ForumListSource.Forum)?.fid
            val removed = fid != null && previous?.contains(fid) == true && fid !in followedForums
            if (withDefault.activeForumSource == preferred || (!removed && (hasUserSelectedForum || previous != null))) {
                withDefault
            } else {
                withDefault.copy(
                    activeForumSource = preferred,
                    selectedSidebarEntry = if (withDefault.selectedDestination == ShellDestination.Forum) {
                        preferred.toSidebarEntry()
                    } else {
                        withDefault.selectedSidebarEntry
                    },
                )
            }
        }
    }

    fun syncAccountUid(uid: String?) {
        if (lastAccountUid !== Unit && lastAccountUid != uid) {
            // 冷启动从访客恢复账号时保留已消费的帖子链接。退出或切号仍取消旧账号的跳转。
            if (lastAccountUid != null) cancelDeepLinkResolve() else _failedPage.value = null
            lastForumReselectMs = null
        }
        lastAccountUid = uid
    }

    fun openMessagesDestination(smsUnreadCount: Int, notifyUnreadCount: Int) {
        cancelDeepLinkResolve()
        hasMutatedState = true
        updateReleasingStaleThreads { cur ->
            val changed = cur.selectedDestination != ShellDestination.Messages
            val targetEntry = if (changed) resolveDefaultMessageEntry(notifyUnreadCount, smsUnreadCount) else cur.activeMessageEntry
            cur.copy(selectedDestination = ShellDestination.Messages, selectedSidebarEntry = targetEntry, activeMessageEntry = targetEntry, hingeShowingMineMenu = false).clearDetailIf(changed)
        }
    }

    fun selectDestination(destination: ShellDestination, layoutMode: ShellPaneLayoutMode = ShellPaneLayoutMode.SinglePane) {
        cancelDeepLinkResolve()
        hasMutatedState = true
        if (destination == ShellDestination.Forum && _state.value.selectedDestination == ShellDestination.Forum) {
            handleForumReselect(layoutMode)
            return
        }
        updateReleasingStaleThreads { cur ->
            val changed = cur.selectedDestination != destination
            val mappedEntry = mapDestinationToSidebarEntry(
                destination = destination,
                activeForumEntry = cur.activeForumSource.toSidebarEntry(),
                activeMessageEntry = cur.activeMessageEntry,
                activeMineSubPage = if (destination == ShellDestination.Mine) null else cur.activeMineSubPage,
                lastVisitedMineEntry = cur.lastVisitedMineEntry,
            )
            cur.copy(
                selectedDestination = destination,
                selectedSidebarEntry = mappedEntry,
                activeMineSubPage = if (destination == ShellDestination.Mine) null else cur.activeMineSubPage,
                hingeShowingMineMenu = destination == ShellDestination.Mine,
            ).clearDetailIf(changed)
        }
        if (destination == ShellDestination.Search) requestSearchFocus()
    }

    fun selectSidebarEntry(
        entry: ShellSidebarEntry,
        layoutMode: ShellPaneLayoutMode = ShellPaneLayoutMode.CompactThreePane,
        refreshOnReselect: Boolean = false,
    ) {
        cancelDeepLinkResolve()
        hasMutatedState = true
        val nextSource = entry.toForumListSourceOrNull()
        if (nextSource != null) hasUserSelectedForum = true
        val current = _state.value
        if (nextSource != null && current.selectedDestination == ShellDestination.Forum && current.selectedSidebarEntry == entry) {
            handleForumReselect(layoutMode, forceRefresh = refreshOnReselect)
            return
        }
        updateReleasingStaleThreads { cur ->
            val changed = cur.selectedSidebarEntry != entry || cur.selectedDestination != entry.toShellDestination()
            val isMineEntry = entry.isMineGroupChild || entry == ShellSidebarEntry.Settings
            cur.copy(
                selectedDestination = entry.toShellDestination(),
                selectedSidebarEntry = entry,
                activeForumSource = nextSource ?: cur.activeForumSource,
                activeMessageEntry = if (entry == ShellSidebarEntry.Sms || entry == ShellSidebarEntry.Notify) entry else cur.activeMessageEntry,
                lastVisitedMineEntry = if (isMineEntry) entry else cur.lastVisitedMineEntry,
                activeMineSubPage = if (isMineEntry) entry else null,
                hingeShowingMineMenu = false,
            ).clearDetailIf(changed || layoutMode == ShellPaneLayoutMode.SidebarSinglePane)
        }
        if (entry == ShellSidebarEntry.Search) requestSearchFocus()
    }

    private fun handleForumReselect(layoutMode: ShellPaneLayoutMode, forceRefresh: Boolean = false) {
        if (!layoutMode.isThreePane && _state.value.hasDetailContent) {
            updateReleasingStaleThreads { it.clearDetailIf(true) }
            return
        }
        if (forceRefresh) {
            lastForumReselectMs = null
            _forumReselectCommands.tryEmit(ForumReselectCommand.ScrollToTopAndRefresh)
            return
        }
        val now = clockMs()
        val prev = lastForumReselectMs
        if (prev != null && now >= prev && now - prev <= FORUM_RESELECT_DOUBLE_TAP_WINDOW_MS) {
            lastForumReselectMs = null
            _forumReselectCommands.tryEmit(ForumReselectCommand.ScrollToTopAndRefresh)
        } else {
            lastForumReselectMs = now
            _forumReselectCommands.tryEmit(ForumReselectCommand.ScrollToTop)
        }
    }

    fun selectForumSource(source: ForumListSource) {
        cancelDeepLinkResolve()
        hasMutatedState = true
        hasUserSelectedForum = true
        updateReleasingStaleThreads { cur ->
            val changed = cur.activeForumSource != source || cur.selectedDestination != ShellDestination.Forum
            cur.copy(
                selectedDestination = ShellDestination.Forum,
                selectedSidebarEntry = source.toSidebarEntry(),
                activeForumSource = source,
                activeMineSubPage = null,
                hingeShowingMineMenu = false,
            ).clearDetailIf(changed)
        }
    }

    fun openManageForums() {
        if (state.value.detailDrilldownStack.lastOrNull() == DetailDrilldownEntry.ManageForums) return
        cancelDeepLinkResolve()
        hasMutatedState = true
        updateReleasingStaleThreads { cur ->
            cur.copy(detailDrilldownStack = cur.detailDrilldownStack.pushDrilldownCapped(DetailDrilldownEntry.ManageForums))
        }
    }

    fun returnToMineMenu(keepSubListInRightPane: Boolean = false) {
        cancelDeepLinkResolve()
        hasMutatedState = true
        updateReleasingStaleThreads { cur ->
            cur.copy(
                selectedDestination = ShellDestination.Mine,
                activeMineSubPage = if (keepSubListInRightPane && cur.selectedSidebarEntry.isMineGroupChild) cur.selectedSidebarEntry else null,
                hingeShowingMineMenu = true,
            ).clearDetailIf(true)
        }
    }

    /** 中栏点击帖子只替换右栏根帖子并清空下钻栈，绝不压栈；`openLastPage == true` 复用末页解析链路。 */
    fun openThread(args: ThreadNavArgs) {
        if (args.tid.isBlank() && !args.targetPid.isNullOrBlank()) {
            openThreadByPostId(args, inDetail = false)
            return
        }
        if (args.openLastPage) {
            openThreadLastPage(args, clearOverlay = false, inDetail = false)
            return
        }
        cancelDeepLinkResolve()
        commitOpenThread(args)
    }

    /** 详情内打开帖子（资料页「TA 的帖子」等）：压入右栏下钻栈，同帖截栈定位，空右栏退化为替换；`openLastPage == true` 复用末页解析链路。 */
    fun openThreadInDetail(args: ThreadNavArgs) {
        if (args.tid.isBlank() && !args.targetPid.isNullOrBlank()) {
            openThreadByPostId(args, inDetail = true)
            return
        }
        if (args.openLastPage) {
            openThreadLastPage(args, clearOverlay = false, inDetail = true)
            return
        }
        cancelDeepLinkResolve()
        commitThreadInDetail(args)
    }

    private fun openThreadByPostId(args: ThreadNavArgs, inDetail: Boolean, clearOverlay: Boolean = false) {
        val pid = args.targetPid?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val repo = threadDetailRepository
        if (repo == null) {
            _deepLinkFeedback.tryEmit(DeepLinkFeedbackEvent.PostResolveFailed)
            return
        }
        resolveThreadTargetAsync(fallbackArgs = null, inDetail = inDetail, clearOverlay = clearOverlay, postId = pid) {
            val res = repo.loadByPostId(
                pid,
                tid = null,
                recordHistory = false,
                forumName = args.forumName,
                priority = AccessPriority.UserBlocking,
            )
            val ok = res as? ThreadDetailLoadResult.Success ?: return@resolveThreadTargetAsync null
            val resolvedTid = ok.tid?.takeIf { it.isNotBlank() } ?: return@resolveThreadTargetAsync null
            args.copy(
                tid = resolvedTid,
                title = ok.title.ifBlank { args.title },
                fid = if (ok.fid > 0) ok.fid else args.fid,
                forumName = ok.forumName ?: args.forumName,
                targetPid = ok.targetPostId?.takeIf { it.isNotBlank() } ?: pid,
            )
        }
    }

    private fun commitThread(args: ThreadNavArgs, inDetail: Boolean) {
        if (inDetail) commitThreadInDetail(args) else commitOpenThread(args)
    }

    private fun commitOpenThread(args: ThreadNavArgs) {
        hasMutatedState = true
        val stampedArgs = args.copy(openLastPage = false, navSeq = ++threadNavSeq)
        updateReleasingStaleThreads { cur ->
            cur.copy(selectedThread = stampedArgs, selectedSmsConversation = null, detailDrilldownStack = emptyList(), hingeShowingMineMenu = false)
        }
    }

    private fun commitThreadInDetail(args: ThreadNavArgs) {
        hasMutatedState = true
        val seq = ++threadNavSeq
        updateReleasingStaleThreads { cur -> applyDetailThreadDrilldown(cur, args, seq) }
    }

    private fun openThreadLastPage(args: ThreadNavArgs, clearOverlay: Boolean, inDetail: Boolean) {
        val fallback = args.copy(targetPid = null, openLastPage = false)
        val repo = threadDetailRepository
        resolveThreadTargetAsync(fallbackArgs = fallback, inDetail = inDetail, clearOverlay = clearOverlay) {
            val res = repo?.resolveLastPost(args.tid)
            (res as? ThreadDetailLoadResult.Success)?.let { ok ->
                fallback.copy(
                    title = ok.title.ifBlank { args.title },
                    fid = if (ok.fid > 0) ok.fid else args.fid,
                    forumName = ok.forumName ?: args.forumName,
                    targetPid = ok.page.floors.lastOrNull()?.postId?.takeIf { it.isNotBlank() } ?: return@resolveThreadTargetAsync null,
                )
            }
        }
    }

    /** 中栏短消息列表点开对话，替换右栏根内容并清空下钻栈。 */
    fun openSmsConversation(args: SmsConversationArgs) {
        cancelDeepLinkResolve()
        hasMutatedState = true
        updateReleasingStaleThreads { cur ->
            val previous = cur.selectedSmsConversation
            val next = if (previous != null && previous.uid == args.uid) args.copy(reselect = previous.reselect + 1) else args
            cur.copy(selectedThread = null, selectedSmsConversation = next, detailDrilldownStack = emptyList(), hingeShowingMineMenu = false)
        }
    }

    /** 接收 Activity 传入的 Intent 排队等待 `settings.forumServer` 就绪后一次性消费（旋转不重复触发）。 */
    fun submitIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val copy = Intent(intent)
        _pendingIntents.update { it + copy }
    }

    /** 原子取出待处理 Intent 列表并按 [forumServer] 解析消费；非法/非深链 Intent 静默忽略且不污染状态。 */
    fun consumePendingIntents(forumServer: String) {
        val batch = _pendingIntents.getAndUpdate { emptyList() }
        for (intent in batch) {
            val target = parseIncomingIntent(intent, forumServer) ?: continue
            applyDeepLink(target)
        }
    }

    /** 统一应用外部链接、桌面快捷方式与系统通知解析结果。 */
    fun applyDeepLink(target: DeepLinkTarget) {
        lastForumReselectMs = null
        when (target) {
            DeepLinkTarget.TodayNew -> {
                selectForumSource(ForumListSource.TodayNew)
                clearDetailAndOverlay()
            }
            DeepLinkTarget.Search -> {
                selectSidebarEntry(ShellSidebarEntry.Search)
                clearDetailAndOverlay()
            }
            DeepLinkTarget.Sms -> {
                selectSidebarEntry(ShellSidebarEntry.Sms)
                clearDetailAndOverlay()
            }
            DeepLinkTarget.Notify -> {
                selectSidebarEntry(ShellSidebarEntry.Notify)
                clearDetailAndOverlay()
            }
            DeepLinkTarget.Favorites -> {
                selectSidebarEntry(ShellSidebarEntry.FavoritesAndAttention)
                clearDetailAndOverlay()
            }
            is DeepLinkTarget.SmsConversation -> {
                cancelDeepLinkResolve()
                hasMutatedState = true
                updateReleasingStaleThreads { cur ->
                    cur.copy(
                        selectedDestination = ShellDestination.Messages,
                        selectedSidebarEntry = ShellSidebarEntry.Sms,
                        activeMessageEntry = ShellSidebarEntry.Sms,
                        activeMineSubPage = null,
                        hingeShowingMineMenu = false,
                        selectedThread = null,
                        selectedSmsConversation = SmsConversationArgs(target.uid, ""),
                        isSettingsDetailOpen = false,
                        detailDrilldownStack = emptyList(),
                        isFullScreenReading = false,
                        loginOverlayMode = null,
                    )
                }
            }
            is DeepLinkTarget.Forum -> {
                selectForumSource(ForumListSource.Forum(target.fid))
                clearDetailAndOverlay()
            }
            is DeepLinkTarget.Thread,
            is DeepLinkTarget.ThreadLastPage,
            is DeepLinkTarget.Post,
            -> applyThreadLinkTarget(target, inDetail = false)
            is DeepLinkTarget.User -> {
                cancelDeepLinkResolve()
                hasMutatedState = true
                val navId = nextUserProfileNavId++
                updateReleasingStaleThreads { cur ->
                    cur.copy(
                        selectedThread = null,
                        selectedSmsConversation = null,
                        isSettingsDetailOpen = false,
                        isFullScreenReading = false,
                        loginOverlayMode = null,
                        detailDrilldownStack = listOf(DetailDrilldownEntry.UserProfile(target.uid, "", navId = navId)),
                    )
                }
            }
            is DeepLinkTarget.UnsupportedUrl -> {
                cancelDeepLinkResolve()
                _deepLinkFeedback.tryEmit(DeepLinkFeedbackEvent.UnsupportedUrl(target.url))
            }
        }
    }

    /** 详情内站内链接（仅处理 `Thread`/`ThreadLastPage`/`Post`），复用异步解析并以右栏下钻语义提交。 */
    fun applyInDetailLink(target: DeepLinkTarget) {
        if (target !is DeepLinkTarget.Thread && target !is DeepLinkTarget.ThreadLastPage && target !is DeepLinkTarget.Post) return
        lastForumReselectMs = null
        applyThreadLinkTarget(target, inDetail = true)
    }

    private fun applyThreadLinkTarget(target: DeepLinkTarget, inDetail: Boolean) {
        val openImmediate: (ThreadNavArgs) -> Unit = if (inDetail) ::openThreadInDetail else ::openThread
        when (target) {
            is DeepLinkTarget.Thread -> {
                if (target.page > 1 && threadDetailRepository != null) {
                    resolveThreadTargetAsync(fallbackArgs = null, inDetail = inDetail, pageTarget = target) {
                        val res = threadDetailRepository.loadPage(target.tid, target.page, recordHistory = false, priority = AccessPriority.UserBlocking)
                        (res as? ThreadDetailLoadResult.Success)?.let { ok ->
                            ThreadNavArgs(
                                tid = target.tid,
                                title = ok.title,
                                fid = ok.fid,
                                forumName = ok.forumName,
                                targetPid = ok.page.takeIf { it.page == target.page }?.floors?.firstOrNull()?.postId
                                    ?.takeIf { it.isNotBlank() } ?: return@resolveThreadTargetAsync null,
                            )
                        }
                    }
                } else {
                    openImmediate(ThreadNavArgs(tid = target.tid))
                    clearOverlayIfOpen()
                }
            }
            is DeepLinkTarget.ThreadLastPage -> {
                openThreadLastPage(ThreadNavArgs(tid = target.tid, openLastPage = true), clearOverlay = true, inDetail = inDetail)
            }
            is DeepLinkTarget.Post -> {
                val explicitTid = target.tid?.takeIf { it.isNotBlank() }
                if (explicitTid != null) {
                    openImmediate(ThreadNavArgs(tid = explicitTid, targetPid = target.pid))
                    clearOverlayIfOpen()
                } else {
                    openThreadByPostId(ThreadNavArgs(tid = "", targetPid = target.pid), inDetail, clearOverlay = true)
                }
            }
            else -> Unit
        }
    }

    private fun resolveThreadTargetAsync(
        fallbackArgs: ThreadNavArgs?,
        inDetail: Boolean,
        clearOverlay: Boolean = true,
        postId: String? = null,
        pageTarget: DeepLinkTarget.Thread? = null,
        resolver: suspend () -> ThreadNavArgs?,
    ) {
        if (postId != null && postId == _resolvingPostId.value) return
        val lastPage = fallbackArgs?.let { LastPageRequest(it.tid, inDetail, clearOverlay) }
        if (lastPage != null && lastPage == resolvingLastPage && deepLinkResolveJob?.isActive == true) return
        cancelDeepLinkResolve()
        resolvingLastPage = lastPage
        hasMutatedState = true
        val gen = deepLinkResolveGen
        _resolvingPostId.value = postId
        deepLinkResolveJob = viewModelScope.launch {
            val resolved = try {
                resolver()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                if (gen == deepLinkResolveGen) _resolvingPostId.value = null
            }
            if (gen != deepLinkResolveGen) return@launch
            when {
                resolved != null -> {
                    commitThread(resolved, inDetail)
                    if (clearOverlay) clearOverlayIfOpen()
                }
                fallbackArgs != null -> {
                    commitThread(fallbackArgs, inDetail)
                    if (clearOverlay) clearOverlayIfOpen()
                    _deepLinkFeedback.tryEmit(DeepLinkFeedbackEvent.LastPageFallback)
                }
                pageTarget != null -> _failedPage.value = FailedPage(pageTarget, inDetail)
                else -> _deepLinkFeedback.tryEmit(DeepLinkFeedbackEvent.PostResolveFailed)
            }
        }
    }

    private fun cancelDeepLinkResolve() {
        deepLinkResolveGen++
        _failedPage.value = null
        deepLinkResolveJob?.cancel()
        deepLinkResolveJob = null
        resolvingLastPage = null
        _resolvingPostId.value = null
    }

    private fun clearDetailAndOverlay() {
        updateReleasingStaleThreads { cur ->
            cur.clearDetailIf(true).copy(loginOverlayMode = null)
        }
    }

    private fun clearOverlayIfOpen() {
        if (_state.value.loginOverlayMode != null) {
            commitNavigationState { it.copy(loginOverlayMode = null) }
        }
    }

    fun selectSettingsGroup(group: SettingsGroup, openDetailInSinglePane: Boolean = false) {
        hasMutatedState = true
        cancelDeepLinkResolve()
        updateReleasingStaleThreads { cur ->
            // 分栏中从反馈帖切换设置分组时，右栏应回到所选设置。
            cur.clearDetailIf(cur.selectedSidebarEntry == ShellSidebarEntry.Settings)
                .copy(selectedSettingsGroup = group, isSettingsDetailOpen = openDetailInSinglePane)
        }
    }

    fun closeThread() {
        cancelDeepLinkResolve()
        hasMutatedState = true
        updateReleasingStaleThreads { it.clearDetailIf(true) }
    }

    fun pushUserProfile(uid: String, username: String, openThreadsTab: Boolean = false) {
        cancelDeepLinkResolve()
        hasMutatedState = true
        val navId = nextUserProfileNavId++
        updateReleasingStaleThreads { cur ->
            cur.copy(detailDrilldownStack = cur.detailDrilldownStack.pushDrilldownCapped(DetailDrilldownEntry.UserProfile(uid, username, openThreadsTab, navId)))
        }
    }

    fun pushSmsConversation(args: SmsConversationArgs) {
        cancelDeepLinkResolve()
        hasMutatedState = true
        updateReleasingStaleThreads { cur ->
            cur.copy(detailDrilldownStack = cur.detailDrilldownStack.pushDrilldownCapped(DetailDrilldownEntry.SmsConversation(args)))
        }
    }

    fun popDetailDrilldown() {
        cancelDeepLinkResolve()
        hasMutatedState = true
        updateReleasingStaleThreads { cur ->
            if (cur.detailDrilldownStack.isEmpty()) cur else cur.copy(detailDrilldownStack = cur.detailDrilldownStack.dropLast(1))
        }
    }

    fun toggleFullScreenReading() {
        hasMutatedState = true
        commitNavigationState { cur ->
            if (!cur.hasDetailContent) cur.copy(isFullScreenReading = false) else cur.copy(isFullScreenReading = !cur.isFullScreenReading)
        }
    }

    fun exitFullScreenReading() {
        if (!_state.value.isFullScreenReading) return
        hasMutatedState = true
        commitNavigationState { it.copy(isFullScreenReading = false) }
    }

    /** 搜索页是否真的在屏幕上：搜索目的地且没有帖子、短消息对话或资料下钻盖住它。 */
    private fun NextAppState.showsSearchPane(): Boolean =
        selectedDestination == ShellDestination.Search && selectedThread == null &&
            selectedSmsConversation == null && detailDrilldownStack.isEmpty()

    /**
     * 所有导航状态写入的唯一出口：写入后若搜索页已不在屏幕上（切目的地、开帖、会话、资料下钻），
     * 同步作废尚未认领的聚焦请求，避免返回搜索页时补弹键盘；签发和作废因此不会被 StateFlow 合并错过。
     */
    private fun commitNavigationState(transform: (NextAppState) -> NextAppState): NextAppState {
        val next = _state.updateAndGet(transform)
        if (!next.showsSearchPane()) _pendingSearchFocusRequest.value = 0L
        return next
    }

    /** 签发一个聚焦请求：搜索页此刻不在屏幕上就不签发（例如三栏中栏未显示）。 */
    private fun requestSearchFocus() {
        if (!_state.value.showsSearchPane()) return
        _pendingSearchFocusRequest.value = ++searchFocusRequestSeq
    }

    /** 认领当前请求：只有最后一次签发、且仍待认领的号能认领成功，旧持有者不会清掉新请求。 */
    fun consumeSearchFocusRequest(token: Long): Boolean {
        if (token <= 0L || token != _pendingSearchFocusRequest.value) return false
        _pendingSearchFocusRequest.value = 0L
        return true
    }

    /** 按五级优先级处理返回事件；返回 `false` 表示应交还系统退出。 */
    fun handleBack(
        layoutMode: ShellPaneLayoutMode,
        isSidebarNav: Boolean = layoutMode == ShellPaneLayoutMode.SidebarSinglePane,
    ): Boolean {
        val action = resolveMultiPaneBackAction(_state.value, layoutMode, isSidebarNav)
        cancelDeepLinkResolve()
        if (action == MultiPaneBackAction.PassToSystem) return false
        hasMutatedState = true
        updateReleasingStaleThreads { cur -> applyMultiPaneBackAction(cur, action) }
        return true
    }

    fun openLoginOverlay(mode: LoginOverlayMode = LoginOverlayMode.Login) {
        cancelDeepLinkResolve()
        hasMutatedState = true
        commitNavigationState { it.copy(loginOverlayMode = mode) }
    }

    fun dismissLoginOverlay() {
        hasMutatedState = true
        commitNavigationState { it.copy(loginOverlayMode = null) }
    }

    fun persistPaneSplit(isLandscape: Boolean, split: PaneSplit) {
        val repo = settingsRepository ?: return
        viewModelScope.launch {
            if (isLandscape) repo.setPaneSplitLandscape(split) else repo.setPaneSplitPortrait(split)
        }
    }

    fun persistPaneMiddleWidth(isLandscape: Boolean, widthDp: Int) {
        val repo = settingsRepository ?: return
        viewModelScope.launch {
            if (isLandscape) repo.setPaneMiddleWidthLandscapeDp(widthDp) else repo.setPaneMiddleWidthPortraitDp(widthDp)
        }
    }

    fun persistSidebarQuickTogglesExpanded(expanded: Boolean) {
        val repo = settingsRepository ?: return
        viewModelScope.launch { repo.setSidebarQuickTogglesExpanded(expanded) }
    }

    fun persistSidebarCollapsed(isLandscape: Boolean, collapsed: Boolean) {
        val repo = settingsRepository ?: return
        viewModelScope.launch {
            if (isLandscape) repo.setSidebarCollapsedLandscape(collapsed) else repo.setSidebarCollapsedPortrait(collapsed)
        }
    }

    internal fun readingPositions(tids: List<String>) = threadDetailRepository?.readingPositions(tids)
        ?: kotlinx.coroutines.flow.flowOf(emptyList())

    internal fun readReplyCounts(tids: List<String>) = threadDetailRepository?.readReplyCounts(tids)
        ?: kotlinx.coroutines.flow.flowOf(emptyMap())

    internal suspend fun refreshReadLaterSnapshot(
        tid: String,
        savedPage: Int,
        forumName: String?,
    ): net.jejer.hipda.data.threaddetail.ReadLaterRefreshResult {
        val repo = threadDetailRepository ?: return net.jejer.hipda.data.threaddetail.ReadLaterRefreshResult.Skip
        return withContext(Dispatchers.IO) { repo.refreshReadLaterSnapshot(tid, savedPage, forumName) }
    }

    /** 轻量后台预取单帖首页纯 HTML（在 IO 线程执行、不记历史、按三态结果区分单帖跳过与整批中止）。 */
    suspend fun prefetchThread(tid: String, forumName: String?, listFingerprint: String? = null): net.jejer.hipda.data.threaddetail.ThreadPrefetchOutcome {
        val repo = threadDetailRepository ?: return net.jejer.hipda.data.threaddetail.ThreadPrefetchOutcome.SkipSingle
        return withContext(Dispatchers.IO) { repo.prefetchPage(tid, forumName, listFingerprint) }
    }

    /** 取消滑出当前可视中心 8 帖目标集合且未被前台认领的在途预加载任务。 */
    fun syncPrefetchTargets(activeTids: Set<String>) {
        threadDetailRepository?.cancelUnclaimedPrefetchesExcept(activeTids)
    }

    /** 非阻塞同步读取第 1 页热缓存（供长按速览 0ms 瞬出）。 */
    fun peekCachedThreadPage1(tid: String, listFingerprint: String? = null): ThreadDetailLoadResult.Success? =
        threadDetailRepository?.peekCachedPage1(tid, listFingerprint)?.result

    /** 列表长按速览：优先 0ms 读取内存预加载缓存（含指纹校验，不污染已读历史），未命中则轻量拉取第 1 页。 */
    suspend fun loadThreadPreview(tid: String, forumName: String?, listFingerprint: String? = null): ThreadDetailLoadResult? {
        val repo = threadDetailRepository ?: return null
        return withContext(Dispatchers.IO) {
            repo.peekCachedPage1(tid, listFingerprint)?.result ?: repo.loadPageFresh(
                tid = tid,
                page = 1,
                filter = ThreadDetailFilter.All,
                recordHistory = false,
                forumName = forumName,
                priority = AccessPriority.UserBlocking,
                bypassCache = false,
                expectedFingerprint = listFingerprint,
            )
        }
    }

    val prefetchedTidsFlow: StateFlow<Set<String>>
        get() = threadDetailRepository?.prefetchedTids ?: EmptyPrefetchedTidsFlow

    val previewDigestsFlow: StateFlow<Map<String, ThreadPreviewDigest>>
        get() = threadDetailRepository?.previewDigests ?: EmptyPreviewDigestsFlow

    fun persistFloatingControls(scale: Int, transparency: Int, toolbarGapDp: Int) {
        viewModelScope.launch { settingsRepository?.setFloatingControls(scale, transparency, toolbarGapDp) }
    }

    fun persistTitleFontSizeSp(sizeSp: Int) {
        val repo = settingsRepository ?: return
        viewModelScope.launch { repo.setTitleFontSizeSp(sizeSp) }
    }

    fun persistBodyFontSizeSp(sizeSp: Int) {
        val repo = settingsRepository ?: return
        viewModelScope.launch { repo.setBodyFontSizeSp(sizeSp) }
    }

    fun persistLinkedFontSizeSp(sizeSp: Int) {
        val repo = settingsRepository ?: return
        viewModelScope.launch { repo.setLinkedFontSizeSp(sizeSp) }
    }

    fun persistLinkTitleBodyFontSize(linked: Boolean) {
        val repo = settingsRepository ?: return
        viewModelScope.launch { repo.setLinkTitleBodyFontSize(linked) }
    }

    fun persistReadingDividerStyle(style: ReadingDividerStyle) {
        viewModelScope.launch { settingsRepository?.setReadingDividerStyle(style) }
    }

    fun persistLineHeightMultiplier(multiplier: Float) {
        val repo = settingsRepository ?: return
        viewModelScope.launch { repo.setLineHeightMultiplier(multiplier) }
    }

    fun persistResetTypographyDefaults() {
        val repo = settingsRepository ?: return
        viewModelScope.launch { repo.resetTypographyDefaults() }
    }

    fun persistReadingFontId(fontId: String) {
        val repo = settingsRepository ?: return
        viewModelScope.launch { repo.setReadingFontId(fontId) }
    }

    fun persistForumListPreviewExpanded(expanded: Boolean) {
        val repo = settingsRepository ?: return
        viewModelScope.launch { repo.setForumListPreviewExpanded(expanded) }
    }

    fun persistForumSwitchStyle(style: net.jejer.hipda.data.settings.ForumSwitchStyle) {
        val repo = settingsRepository ?: return
        viewModelScope.launch { repo.setForumSwitchStyle(style) }
    }

    fun persistThemeMode(mode: ThemeMode) {
        val repo = settingsRepository ?: return
        viewModelScope.launch { repo.setThemeMode(mode) }
    }

    fun persistLightBackground(background: LightBackground) {
        val repo = settingsRepository ?: return
        viewModelScope.launch { repo.setLightBackground(background) }
    }

    fun persistDarkBackground(background: DarkBackground) {
        val repo = settingsRepository ?: return
        viewModelScope.launch { repo.setDarkBackground(background) }
    }

    fun persistThemeSeed(seed: String) {
        val repo = settingsRepository ?: return
        viewModelScope.launch { repo.setThemeSeed(seed) }
    }

    fun persistNavBarTinted(enabled: Boolean) {
        val repo = settingsRepository ?: return
        viewModelScope.launch { repo.setNavBarTinted(enabled) }
    }

    fun persistEInkModeEnabled(enabled: Boolean) {
        val repo = settingsRepository ?: return
        viewModelScope.launch { repo.setEInkModeEnabled(enabled) }
    }

    fun persistScreenOrientation(mode: ScreenOrientationMode) {
        val repo = settingsRepository ?: return
        viewModelScope.launch { repo.setScreenOrientation(mode) }
    }

    fun persistLandscapeCompactThreePane(enabled: Boolean) {
        val repo = settingsRepository ?: return
        viewModelScope.launch { repo.setLandscapeCompactThreePane(enabled) }
    }

    fun persistFloatingRefreshEnabled(enabled: Boolean) {
        val repo = settingsRepository ?: return
        viewModelScope.launch { repo.setFloatingRefreshEnabled(enabled) }
    }

    fun persistFloatingPagingEnabled(enabled: Boolean) {
        val repo = settingsRepository ?: return
        viewModelScope.launch { repo.setFloatingPagingEnabled(enabled) }
    }

    fun persistVolumeKeyPagingEnabled(enabled: Boolean) {
        val repo = settingsRepository ?: return
        viewModelScope.launch { repo.setVolumeKeyPagingEnabled(enabled) }
    }

    fun persistHapticFeedbackLevel(level: HapticFeedbackLevel) {
        val repo = settingsRepository ?: return
        viewModelScope.launch { repo.setHapticFeedbackLevel(level) }
    }

    fun persistFloatingRefreshDock(xRatio: Float, yRatio: Float) {
        val repo = settingsRepository ?: return
        viewModelScope.launch {
            repo.setFloatingRefreshDock(xRatio, yRatio)
        }
    }

    fun persistDirectConnectMode(mode: DirectConnectMode) {
        val repo = settingsRepository ?: return
        viewModelScope.launch {
            repo.setDirectConnectMode(mode)
        }
    }

    fun persistClearDohSelection(settings: AppSettings) {
        val repo = settingsRepository ?: return
        viewModelScope.launch {
            repo.setDoh(settings.doh.select(null), settings.forumServer)
        }
    }

    private fun updateReleasingStaleThreads(transform: (NextAppState) -> NextAppState) {
        lastForumReselectMs = null
        var staleTids: Set<String> = emptySet()
        commitNavigationState { cur ->
            val next = transform(cur)
            staleTids = cur.activeThreadTids() - next.activeThreadTids()
            next
        }
        staleTids.forEach { tid ->
            if ((mountedThreadCounts[tid] ?: 0) == 0) releaseThreadStore(tid)
        }
    }

    override fun onCleared() {
        delayedRecommendJob?.cancel()
        cancelDeepLinkResolve()
        threadStores.values.toList().also { threadStores.clear() }.forEach(ViewModelStore::clear)
    }
}

private val EmptyPrefetchedTidsFlow: StateFlow<Set<String>> = MutableStateFlow(emptySet())
private val EmptyPreviewDigestsFlow: StateFlow<Map<String, ThreadPreviewDigest>> = MutableStateFlow(emptyMap())

private fun NextAppState.clearDetailIf(condition: Boolean): NextAppState =
    if (condition) {
        copy(selectedThread = null, selectedSmsConversation = null, isSettingsDetailOpen = false, detailDrilldownStack = emptyList(), isFullScreenReading = false)
    } else {
        this
    }

internal fun ForumListSource.toSidebarEntry(): ShellSidebarEntry = when (this) {
    ForumListSource.HotDay -> ShellSidebarEntry.HotDay
    ForumListSource.TodayNew -> ShellSidebarEntry.TodayNew
    is ForumListSource.Forum -> ShellSidebarEntry.Forum(fid)
}

internal fun ShellSidebarEntry.toForumListSourceOrNull(): ForumListSource? = when (this) {
    ShellSidebarEntry.HotDay -> ForumListSource.HotDay
    ShellSidebarEntry.TodayNew -> ForumListSource.TodayNew
    is ShellSidebarEntry.Forum -> ForumListSource.Forum(fid)
    else -> null
}
