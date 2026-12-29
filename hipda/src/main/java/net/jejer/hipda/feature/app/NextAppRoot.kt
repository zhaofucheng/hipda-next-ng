package net.jejer.hipda.feature.app

import net.jejer.hipda.feature.common.LocalRemarks
import net.jejer.hipda.feature.common.rememberRemarks
import net.jejer.hipda.feature.common.RemarkDialog
import net.jejer.hipda.data.settings.ShellLayoutMode
import net.jejer.hipda.feature.common.ReaderButtons
import android.Manifest
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.ImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.jejer.hipda.data.settings.HapticAction
import net.jejer.hipda.R
import net.jejer.hipda.data.account.SavedAccount
import net.jejer.hipda.data.favorite.FavoriteError
import net.jejer.hipda.data.favorite.FavoriteMutationResult
import net.jejer.hipda.data.network.ForumDoh
import net.jejer.hipda.data.network.NetworkAdvisory
import net.jejer.hipda.data.network.NetworkQuickAction
import net.jejer.hipda.data.network.forumResponses
import net.jejer.hipda.data.network.networkHealthAdvisor
import net.jejer.hipda.data.network.resolveNetworkSuggestion
import net.jejer.hipda.data.readlater.ReadLaterStore
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.SettingsIssue
import net.jejer.hipda.data.settings.DirectConnectMode
import net.jejer.hipda.data.settings.ForumSwitchStyle
import net.jejer.hipda.data.settings.HapticFeedbackLevel
import net.jejer.hipda.data.settings.ScreenOrientationMode
import net.jejer.hipda.data.settings.ThemeMode
import net.jejer.hipda.feature.common.AttachmentDownloadHandler
import net.jejer.hipda.feature.common.FeatureTipController
import net.jejer.hipda.feature.common.FloatingRefreshConfig
import net.jejer.hipda.feature.common.ForumListSource
import net.jejer.hipda.feature.common.HiThemeSettingsAdapter
import net.jejer.hipda.feature.common.HiUnreadPulsePill
import net.jejer.hipda.feature.common.ImageViewerBoundsRegistry
import net.jejer.hipda.feature.common.LocalAutoHideTopBarOnScroll
import net.jejer.hipda.feature.common.LocalFeatureTipController
import net.jejer.hipda.feature.common.LocalFloatingRefreshConfig
import net.jejer.hipda.feature.common.LocalReadingTypographyController
import net.jejer.hipda.feature.common.LocalThreadPrefetchConfig
import net.jejer.hipda.feature.common.ImageViewerLaunchArgs
import net.jejer.hipda.feature.common.ImageViewerRenderer
import net.jejer.hipda.feature.common.LocalAttachmentDownloadHandler
import net.jejer.hipda.feature.common.LocalHiImageLoader
import net.jejer.hipda.feature.common.LocalImageViewerBoundsRegistry
import net.jejer.hipda.feature.common.LocalPaneSnackbarController
import net.jejer.hipda.feature.common.LocalPostLinkDispatcher
import net.jejer.hipda.feature.common.LoginOverlayMode
import net.jejer.hipda.feature.common.LoginOverlayRenderer
import net.jejer.hipda.feature.common.MessagesPaneRenderer
import net.jejer.hipda.feature.common.PaneSnackbarTarget
import net.jejer.hipda.feature.common.ReadingTypographyController
import net.jejer.hipda.feature.common.SafeLinkPolicy
import net.jejer.hipda.feature.common.SearchMinePaneRenderer
import net.jejer.hipda.feature.common.SettingsGroup
import net.jejer.hipda.feature.common.SettingsProfilePaneRenderer
import net.jejer.hipda.feature.common.ThreadNavArgs
import net.jejer.hipda.feature.common.ThreadPrefetchConfig
import net.jejer.hipda.feature.common.accountAvatarUrl
import net.jejer.hipda.feature.compose.FullEditorPlacement
import net.jejer.hipda.feature.compose.FullEditorRequest
import net.jejer.hipda.feature.compose.FullEditorRequestBus
import net.jejer.hipda.feature.compose.FullEditorViewModel
import net.jejer.hipda.feature.compose.LocalFullEditorReplyResults
import net.jejer.hipda.feature.compose.QuickReplyEmojiPanelHost
import net.jejer.hipda.feature.compose.QuickReplyHost
import net.jejer.hipda.feature.compose.QuickReplySheet
import net.jejer.hipda.feature.compose.QuickReplyTarget
import net.jejer.hipda.feature.compose.referenceRightPaneWidthDp
import net.jejer.hipda.feature.compose.rememberFullEditorHostController
import net.jejer.hipda.feature.forum.ForumPane
import net.jejer.hipda.feature.forum.ThreadPeekPreviewDialog
import net.jejer.hipda.feature.forum.ForumViewModel
import net.jejer.hipda.feature.forum.rememberForumTopBarScrollState
import net.jejer.hipda.feature.common.LocalResolvingSearchPostId
import net.jejer.hipda.feature.imageviewer.ImageViewerBottomBarHeight
import net.jejer.hipda.feature.imageviewer.ImageViewerSources
import net.jejer.hipda.feature.imageviewer.LocalImageViewerSources
import net.jejer.hipda.feature.imageviewer.LocalImageViewerVisible
import net.jejer.hipda.feature.routing.AndroidExternalLinkOpener
import net.jejer.hipda.feature.routing.AttachmentDownloadResult
import net.jejer.hipda.feature.routing.AttachmentDownloader
import net.jejer.hipda.feature.routing.DeepLinkTarget
import net.jejer.hipda.feature.routing.DefaultPostLinkDispatcher
import net.jejer.hipda.feature.routing.ExternalLinkOpener
import net.jejer.hipda.feature.routing.InAppWebOverlay
import net.jejer.hipda.feature.routing.requiresLegacyDownloadPermission
import net.jejer.hipda.feature.settings.AboutAssetDocument
import net.jejer.hipda.feature.settings.AboutAssetDocumentDialog
import net.jejer.hipda.feature.settings.FEEDBACK_THREAD_TID
import net.jejer.hipda.feature.settings.FeedbackActions
import net.jejer.hipda.feature.settings.LocalFeedbackActions
import net.jejer.hipda.feature.settings.NetworkSettingsSheet
import net.jejer.hipda.feature.threaddetail.ThreadDetailPane
import net.jejer.hipda.feature.threaddetail.media.LocalPostImageQuality
import net.jejer.hipda.feature.threaddetail.media.LocalVideoCardEnabled
import net.jejer.hipda.feature.update.UpdateDialogHost
import net.jejer.hipda.feature.threaddetail.chrome.ThreadBottomToolbarBottomGap
import net.jejer.hipda.feature.threaddetail.chrome.ThreadBottomToolbarHeight
import net.jejer.hipda.ui.designsystem.HiLocalFontStore
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.motion.HiWindowMotionScale
import net.jejer.hipda.ui.designsystem.LocalOnlineFontManager
import net.jejer.hipda.ui.designsystem.SyncHiEdgeToEdge
import net.jejer.hipda.ui.designsystem.resolveOnlineFontManager
import net.jejer.hipda.ui.designsystem.feedback.LocalDisabledHaptics
import net.jejer.hipda.ui.designsystem.feedback.performHapticLevelPreview
import net.jejer.hipda.ui.designsystem.feedback.rememberConfiguredHapticFeedback
import net.jejer.hipda.ui.designsystem.findComponentActivity
import net.jejer.hipda.ui.designsystem.hiTopSafeBar
import net.jejer.hipda.ui.designsystem.resolveSystemBarTintColor
import net.jejer.hipda.ui.designsystem.hasWhiteTextContrast
import net.jejer.hipda.ui.designsystem.glass.LocalHiGlassSuspended
import net.jejer.hipda.ui.designsystem.glass.hiGlassSource
import net.jejer.hipda.ui.designsystem.glass.rememberHiGlassState
import net.jejer.hipda.ui.designsystem.state.HiEmptyState
import net.jejer.hipda.ui.designsystem.state.HiStateAction
import net.jejer.hipda.ui.shell.HiAdaptiveShell
import net.jejer.hipda.ui.shell.HiSidebarAccount
import net.jejer.hipda.ui.shell.HiSidebarState
import net.jejer.hipda.feature.common.SmsConversationArgs
import net.jejer.hipda.ui.shell.LocalSidebarNetworkOpener
import net.jejer.hipda.ui.shell.LocalSidebarOrientationControl
import net.jejer.hipda.ui.shell.LocalSidebarPaletteOpener
import net.jejer.hipda.ui.shell.LocalSidebarQuickToggles
import net.jejer.hipda.ui.shell.LocalSidebarThemeToggle
import net.jejer.hipda.ui.shell.SidebarQuickTogglesState
import net.jejer.hipda.ui.shell.ShellDestination
import net.jejer.hipda.ui.shell.ShellPaneLayoutMode
import net.jejer.hipda.ui.shell.ShellSidebarEntry
import net.jejer.hipda.ui.shell.currentShellPaneLayout

private data class ThreadPeekTarget(
    val args: ThreadNavArgs,
    val authorId: String?,
    val avatarUrl: String?,
    val origin: List<DetailDrilldownEntry>,
    val isAuthorBlocked: Boolean = false,
)

/** M5/M6 新版应用根容器：驱动实时主题、单源设置持久化、宿主级槽位缓存、多栏阅读引擎、分区 Snackbar 与 M6 可选功能插槽。 */
@Composable
fun NextAppRoot(
    settingsFlow: Flow<AppSettings>,
    currentAccountFlow: StateFlow<SavedAccount?>,
    smsUnreadCountFlow: StateFlow<Int>,
    notifyUnreadCountFlow: StateFlow<Int>,
    modifier: Modifier = Modifier,
    imageLoader: ImageLoader? = null,
    loginOverlayRenderer: LoginOverlayRenderer? = null,
    messagesPaneRenderer: MessagesPaneRenderer? = null,
    searchMinePaneRenderer: SearchMinePaneRenderer? = null,
    settingsProfilePaneRenderer: SettingsProfilePaneRenderer? = null,
    imageViewerRenderer: ImageViewerRenderer? = null,
    attachmentDownloader: AttachmentDownloader? = null,
    externalLinkOpener: ExternalLinkOpener? = null,
    hostViewModel: NextAppHostViewModel = viewModel(),
    forumViewModel: ForumViewModel = viewModel(),
    onFallbackLoginClick: (() -> Unit)? = null,
    fullEditorViewModel: FullEditorViewModel? = null,
    fullEditorRequestBus: FullEditorRequestBus? = null,
    emojiPanelSlot: (@Composable (QuickReplyEmojiPanelHost) -> Unit)? = null,
) {
    // 同步读取 StateFlow 当前值；冷流（如 DataStore 进程重启首帧读盘）在首个真实值到达前不渲染默认分栏，杜绝首帧回跳闪烁（R-E3 B3）
    val initialSettings = remember(settingsFlow) { (settingsFlow as? StateFlow<AppSettings>)?.value }
    val loadedSettings by settingsFlow.collectAsStateWithLifecycle(initialValue = initialSettings)
    val account by currentAccountFlow.collectAsStateWithLifecycle()
    val smsUnread by smsUnreadCountFlow.collectAsStateWithLifecycle()
    val notifyUnread by notifyUnreadCountFlow.collectAsStateWithLifecycle()

    var savedAppState by rememberSaveable(stateSaver = NextAppStateSaver) { mutableStateOf(hostViewModel.state.value) }
    remember(hostViewModel) { hostViewModel.restoreSavedStateIfFresh(savedAppState); true }
    val appState by hostViewModel.state.collectAsStateWithLifecycle()
    val searchFocusRequest by hostViewModel.pendingSearchFocusRequest.collectAsStateWithLifecycle()
    val showReleaseNotesPrompt by hostViewModel.showReleaseNotesPrompt.collectAsStateWithLifecycle()
    val settingsIssue = hostViewModel.settingsIssue?.collectAsStateWithLifecycle()?.value
    val showPostUpdateRecommendPrompt by hostViewModel.showPostUpdateRecommendPrompt.collectAsStateWithLifecycle()
    val resetState by hostViewModel.resetState.collectAsStateWithLifecycle()
    SideEffect {
        if (savedAppState != appState) savedAppState = appState
        hostViewModel.syncAccountUid(account?.uid)
    }

    // 提升至 HiAdaptiveShell 的 AnimatedContent 之外，确保跨一级目的地切换保留全部 LazyListState 且同帖平滑移交（R-E3 B2）
    val slotHolder = rememberMultiPaneSlotHolder(hostViewModel)

    val settings = loadedSettings
    if (settings == null) {
        HiTheme {
            SyncHiEdgeToEdge(darkTheme = HiTheme.state.darkTheme)
            Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        }
        return
    }

    LaunchedEffect(settings.followedForums) { hostViewModel.syncDefaultForum(settings.followedForums) }

    val pendingIntents by hostViewModel.pendingIntents.collectAsStateWithLifecycle()
    LaunchedEffect(pendingIntents, settings.forumServer) {
        if (pendingIntents.isNotEmpty()) hostViewModel.consumePendingIntents(settings.forumServer)
    }

    val context = LocalContext.current
    val resources = LocalResources.current
    val coroutineScope = rememberCoroutineScope()
    val windowDpSize = LocalWindowInfo.current.containerDpSize
    val isLandscape = windowDpSize.width >= windowDpSize.height
    val persistedSplit = if (isLandscape) settings.paneSplitLandscape else settings.paneSplitPortrait
    val persistedMiddleWidthDp = if (isLandscape) settings.paneMiddleWidthLandscapeDp else settings.paneMiddleWidthPortraitDp
    val sidebarCollapsedPref = if (isLandscape) settings.sidebarCollapsedLandscape else settings.sidebarCollapsedPortrait

    val themeConfig = remember(settings) { HiThemeSettingsAdapter.toThemeConfig(settings) }
    val snackbarHostState = remember { SnackbarHostState() }
    val snackbarController = remember(snackbarHostState) { MultiPaneSnackbarController(snackbarHostState) }
    val resolvedExternalLinkOpener = remember(externalLinkOpener, context) {
        externalLinkOpener ?: AndroidExternalLinkOpener(context)
    }
    var activeInAppWebUrl by rememberSaveable { mutableStateOf<String?>(null) }
    val latestOpenLinksInApp by rememberUpdatedState(settings.openLinksInApp)
    val latestForumServer by rememberUpdatedState(settings.forumServer)
    val settingsLinkOpener = remember(resolvedExternalLinkOpener) {
        ExternalLinkOpener { rawUrl ->
            val safeHttp = SafeLinkPolicy.sanitizeHttpUrl(rawUrl)
            if (latestOpenLinksInApp && safeHttp != null) {
                activeInAppWebUrl = safeHttp
                true
            } else {
                resolvedExternalLinkOpener.open(rawUrl)
            }
        }
    }
    val selectForum: (ForumListSource) -> Unit = remember(forumViewModel, hostViewModel) {
        { target ->
            forumViewModel.bindSource(target)
            hostViewModel.selectForumSource(target)
        }
    }
    val openForum: (Int) -> Unit = { fid -> selectForum(ForumListSource.Forum(fid)) }
    val postLinkDispatcher = remember(hostViewModel, forumViewModel, resolvedExternalLinkOpener, snackbarController, resources) {
        DefaultPostLinkDispatcher(
            forumServerProvider = { latestForumServer },
            onOpenForum = openForum,
            onOpenThread = { tid, page -> hostViewModel.applyInDetailLink(DeepLinkTarget.Thread(tid, page)) },
            onOpenThreadLastPage = { tid -> hostViewModel.applyInDetailLink(DeepLinkTarget.ThreadLastPage(tid)) },
            onOpenPost = { tid, pid -> hostViewModel.applyInDetailLink(DeepLinkTarget.Post(tid, pid)) },
            onOpenUserProfile = { uid -> hostViewModel.pushUserProfile(uid, "") },
            externalLinkOpener = resolvedExternalLinkOpener,
            onExternalOpenFailed = {
                coroutineScope.launch {
                    snackbarController.show(resources.getString(R.string.routing_error_no_browser), PaneSnackbarTarget.DetailPane)
                }
            },
            inAppWebOpener = { safeUrl ->
                if (latestOpenLinksInApp) {
                    activeInAppWebUrl = safeUrl
                    true
                } else {
                    false
                }
            },
        )
    }

    var pendingDownloadAfterPermission by remember { mutableStateOf<Pair<String, String?>?>(null) }
    var activeAttachmentSnackbarJob by remember { mutableStateOf<Job?>(null) }
    val showAttachmentSnackbar: (String) -> Job = remember(coroutineScope, snackbarController) {
        { msg ->
            activeAttachmentSnackbarJob?.cancel()
            coroutineScope.launch { snackbarController.show(msg, PaneSnackbarTarget.DetailPane) }.also {
                activeAttachmentSnackbarJob = it
            }
        }
    }
    val executeAttachmentDownload: (String, String?) -> Unit = remember(attachmentDownloader, coroutineScope, showAttachmentSnackbar, resources) {
        { safeUrl, suggestedFileName ->
            val downloader = attachmentDownloader
            if (downloader != null) {
                val downloadingMsg = resources.getString(R.string.routing_attachment_downloading)
                val savedMsg = resources.getString(R.string.routing_attachment_saved)
                val failedMsg = resources.getString(R.string.routing_attachment_download_failed)
                coroutineScope.launch {
                    val progressJob = showAttachmentSnackbar(downloadingMsg)
                    val result = downloader.download(safeUrl, suggestedFileName)
                    progressJob.cancel()
                    showAttachmentSnackbar(if (result is AttachmentDownloadResult.Success) savedMsg else failedMsg)
                }
            }
        }
    }
    val attachmentPermLauncher = if (LocalActivityResultRegistryOwner.current != null) {
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val pending = pendingDownloadAfterPermission ?: return@rememberLauncherForActivityResult
            pendingDownloadAfterPermission = null
            if (granted) {
                executeAttachmentDownload(pending.first, pending.second)
            } else {
                showAttachmentSnackbar(resources.getString(R.string.routing_attachment_download_failed))
            }
        }
    } else {
        null
    }
    val attachmentDownloadHandler = remember(attachmentDownloader, context, attachmentPermLauncher, executeAttachmentDownload, showAttachmentSnackbar, resources) {
        if (attachmentDownloader == null) {
            null
        } else {
            AttachmentDownloadHandler { rawUrl, suggestedFileName ->
                val safeUrl = SafeLinkPolicy.sanitizeHttpUrl(rawUrl) ?: return@AttachmentDownloadHandler
                if (requiresLegacyDownloadPermission() &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                ) {
                    if (attachmentPermLauncher != null) {
                        pendingDownloadAfterPermission = safeUrl to suggestedFileName
                        attachmentPermLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    } else {
                        showAttachmentSnackbar(resources.getString(R.string.routing_attachment_download_failed))
                    }
                    return@AttachmentDownloadHandler
                }
                executeAttachmentDownload(safeUrl, suggestedFileName)
            }
        }
    }

    LaunchedEffect(hostViewModel, snackbarController, resources, resolvedExternalLinkOpener) {
        hostViewModel.deepLinkFeedback.collect { event ->
            when (event) {
                is DeepLinkFeedbackEvent.UnsupportedUrl -> {
                    snackbarController.show(
                        message = resources.getString(R.string.routing_deeplink_unsupported_url),
                        target = PaneSnackbarTarget.ContentArea,
                        actionLabel = resources.getString(R.string.routing_action_open_in_browser),
                        duration = SnackbarDuration.Long,
                    ) {
                        if (!resolvedExternalLinkOpener.open(event.url)) {
                            coroutineScope.launch {
                                snackbarController.show(
                                    message = resources.getString(R.string.routing_error_no_browser),
                                    target = PaneSnackbarTarget.ContentArea,
                                )
                            }
                        }
                    }
                }
                DeepLinkFeedbackEvent.PostResolveFailed -> {
                    snackbarController.show(
                        message = resources.getString(R.string.common_error_load_failed),
                        target = PaneSnackbarTarget.ContentArea,
                    )
                }
            }
        }
    }

    val openLoginOrAccount: (LoginOverlayMode) -> Unit = { mode ->
        if (loginOverlayRenderer != null) hostViewModel.openLoginOverlay(mode) else onFallbackLoginClick?.invoke()
    }
    val openLogin = { openLoginOrAccount(LoginOverlayMode.Login) }
    val accountAvatarResolver: (String) -> String? = remember(settings.forumServer) {
        { uid -> accountAvatarUrl(uid, settings.forumServer) }
    }
    val sidebarState = remember(
        appState.selectedSidebarEntry,
        settings.followedForums,
        settings.forumServer,
        smsUnread,
        notifyUnread,
        account,
        sidebarCollapsedPref,
        appState.isFullScreenReading,
    ) {
        HiSidebarState(
            selectedEntry = appState.selectedSidebarEntry,
            followedForumIds = settings.followedForums,
            unreadSmsCount = smsUnread,
            unreadNotifyCount = notifyUnread,
            account = resolveSidebarAccount(account, settings.forumServer),
            isCollapsedPref = sidebarCollapsedPref,
            isFullScreen = appState.isFullScreenReading,
        )
    }

    val currentPaneLayout = currentShellPaneLayout(
        leftCollapsedPref = sidebarCollapsedPref,
        hasDetailContent = appState.hasDetailContent,
        preferLandscapeCompactThreePane = settings.landscapeCompactThreePane,
        layoutPreference = settings.shellLayoutMode,
    )
    val isSidebarNav = currentPaneLayout.isSidebar ||
        (!currentPaneLayout.hasDetailPane && settings.forumSwitchStyle == ForumSwitchStyle.SIDEBAR)
    var latestMiddleWidthDp by remember {
        mutableStateOf(
            when {
                appState.isFullScreenReading -> 0.dp
                currentPaneLayout.isThreePane -> resolveEffectiveMiddlePaneWidthDp(currentPaneLayout, appState.hasDetailContent, persistedSplit, persistedMiddleWidthDp).dp
                else -> currentPaneLayout.middlePaneWidthDp.dp
            },
        )
    }
    var latestBottomPaddingDp by remember { mutableStateOf(0.dp) }
    var isModalDrawerVisible by remember { mutableStateOf(false) }
    var showUnreadQuickSheet by remember { mutableStateOf(false) }
    var showThemePaletteDialog by remember { mutableStateOf(false) }
    var showNetworkSheet by rememberSaveable { mutableStateOf(false) }
    var showEInkSwipeTipDialog by remember { mutableStateOf(false) }
    LaunchedEffect(account?.uid, smsUnread, notifyUnread, appState.selectedDestination) {
        if (account == null || (smsUnread <= 0 && notifyUnread <= 0) || appState.selectedDestination == ShellDestination.Messages) {
            showUnreadQuickSheet = false
        }
    }
    var activeImageViewerArgs by remember { mutableStateOf<ImageViewerLaunchArgs?>(null) }
    val forumSession by forumViewModel.authGeneration.collectAsStateWithLifecycle()
    var threadPeek by remember(forumSession, settings.forumServer, appState.activeForumSource, appState.selectedDestination, appState.selectedThread?.navSeq) {
        mutableStateOf<ThreadPeekTarget?>(null)
    }
    val peekVisible = threadPeek?.origin == appState.detailDrilldownStack
    // 离开速览来源（如宽屏下直接切换右栏）后不能在其他地方复活旧速览。
    LaunchedEffect(threadPeek, appState.detailDrilldownStack) {
        val origin = threadPeek?.origin ?: return@LaunchedEffect
        if (appState.detailDrilldownStack.take(origin.size) != origin) threadPeek = null
    }
    val openImageViewer: ((ImageViewerLaunchArgs) -> Unit)? = if (imageViewerRenderer == null) null else {
        { args -> activeImageViewerArgs = args }
    }
    val imageViewerBoundsRegistry = remember { ImageViewerBoundsRegistry() }
    val imageViewerSources = remember { ImageViewerSources() }
    val resolvingPostId by hostViewModel.resolvingPostId.collectAsStateWithLifecycle()
    val navBarsBottomDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val imageViewerArgs = activeImageViewerArgs
    val isImageViewerOpen = imageViewerArgs != null && imageViewerRenderer != null
    val detailInlineOverlayTids = remember { mutableStateMapOf<String, Boolean>() }
    val onDetailInlineOverlayChanged: (String, Boolean) -> Unit = remember {
        { tid, hasOverlay -> if (hasOverlay) detailInlineOverlayTids[tid] = true else detailInlineOverlayTids.remove(tid) }
    }
    val detailToolbarClearanceProviders = remember { mutableStateMapOf<String, () -> Dp>() }
    val onDetailToolbarClearanceProviderChanged: (String, (() -> Dp)?) -> Unit = remember {
        { tid, provider -> if (provider != null) detailToolbarClearanceProviders[tid] = provider else detailToolbarClearanceProviders.remove(tid) }
    }
    val effectiveMiddleForRef = if (appState.isFullScreenReading) 0.dp else latestMiddleWidthDp
    val constrainQuickReplySheet = currentPaneLayout.hasDetailPane &&
        (appState.isFullScreenReading || (currentPaneLayout.isThreePane && latestMiddleWidthDp <= 0.5.dp))
    val quickReplyMaxWidthDp = if (constrainQuickReplySheet) {
        referenceRightPaneWidthDp(currentPaneLayout, effectiveMiddleForRef, persistedSplit, persistedMiddleWidthDp)
    } else {
        Dp.Unspecified
    }
    val quickReplyAlignment = if (constrainQuickReplySheet && currentPaneLayout.layoutMode == ShellPaneLayoutMode.HingeTwoPane) {
        Alignment.BottomEnd
    } else {
        Alignment.BottomCenter
    }
    val currentQuickReplyMaxWidthDp = rememberUpdatedState(quickReplyMaxWidthDp)
    val currentQuickReplyAlignment = rememberUpdatedState(quickReplyAlignment)

    val isAboutVisible = appState.selectedSidebarEntry == ShellSidebarEntry.Settings &&
        appState.selectedSettingsGroup == SettingsGroup.About && !appState.hingeShowingMineMenu &&
        (appState.isSettingsDetailOpen || currentPaneLayout.hasDetailPane) &&
        appState.selectedThread == null && appState.selectedSmsConversation == null && appState.detailDrilldownStack.isEmpty()
    var feedbackOpen by rememberSaveable { mutableStateOf(false) }
    var updateAfterLogin by rememberSaveable(settings.forumServer) { mutableStateOf(false) }
    val openUpdateThread = remember(hostViewModel) {
        { hostViewModel.openThreadInDetail(ThreadNavArgs(FEEDBACK_THREAD_TID, openFirstFloor = true)) }
    }
    val editorHost = rememberFullEditorHostController(
        paneLayout = currentPaneLayout,
        windowHeightDp = windowDpSize.height.value,
        effectiveMiddleWidthDp = effectiveMiddleForRef,
        selectedThreadTid = appState.visibleThread?.tid,
        isAboutVisible = isAboutVisible,
        snackbarController = snackbarController,
        coroutineScope = coroutineScope,
        onRefreshForum = { forumViewModel.refresh() },
        onOpenThread = hostViewModel::openThread,
        onOpenLogin = openLogin,
        injectedViewModel = fullEditorViewModel,
        injectedRequestBus = fullEditorRequestBus,
        emojiPanelSlot = emojiPanelSlot,
        persistedSplit = persistedSplit,
        persistedMiddleWidthDp = persistedMiddleWidthDp,
    )

    val hostActivity = remember(context) { context.findComponentActivity() }
    LaunchedEffect(hostActivity, settings.screenOrientation) {
        val act = hostActivity ?: return@LaunchedEffect
        val target = when (settings.screenOrientation) {
            ScreenOrientationMode.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            ScreenOrientationMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            ScreenOrientationMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        if (act.requestedOrientation != target) {
            act.requestedOrientation = target
        }
    }

    val fontVersion by HiLocalFontStore.fontVersion.collectAsStateWithLifecycle()
    val readingFontId = settings.readingFontId
    val readingFontFamily = key(context, readingFontId, fontVersion) {
        val cached = remember { HiLocalFontStore.peekCachedFontFamily(context, readingFontId) }
        val family by produceState(initialValue = cached ?: FontFamily.Default) {
            if (cached == null) value = withContext(Dispatchers.IO) {
                HiLocalFontStore.resolveFontFamily(context, readingFontId)
            }
        }
        family
    }
    val isInAppWebOpen = activeInAppWebUrl != null
    val failedPage by hostViewModel.failedPage.collectAsStateWithLifecycle()
    val hasShellOtherOverlay = failedPage != null || peekVisible || feedbackOpen || isImageViewerOpen || isInAppWebOpen || editorHost.isVisible || appState.loginOverlayMode != null ||
        settingsIssue != null || resetState != NextAppHostViewModel.ResetState.Hidden || showReleaseNotesPrompt || showPostUpdateRecommendPrompt || showUnreadQuickSheet || showThemePaletteDialog || showNetworkSheet || showEInkSwipeTipDialog ||
        (appState.visibleThread?.tid?.let { detailInlineOverlayTids[it] } == true)
    val effectiveVolumeKeyPaging = settings.volumeKeyPagingEnabled && !hasShellOtherOverlay && !isModalDrawerVisible
    val floatingRefreshConfig = remember(
        settings.floatingRefreshEnabled,
        settings.floatingPagingEnabled,
        settings.swipePagingMode,
        effectiveVolumeKeyPaging,
        settings.floatingRefreshXRatio,
        settings.floatingRefreshYRatio,
        hostViewModel,
    ) {
        FloatingRefreshConfig(
            enabled = settings.floatingRefreshEnabled,
            pagingEnabled = settings.floatingPagingEnabled,
            volumeKeyPagingEnabled = effectiveVolumeKeyPaging,
            swipePagingMode = settings.swipePagingMode,
            xRatio = settings.floatingRefreshXRatio,
            yRatio = settings.floatingRefreshYRatio,
            onDockChanged = hostViewModel::persistFloatingRefreshDock,
        )
    }
    // 严格只传递 StateFlow 引用给 ForumPane 局部订阅，严禁在 NextAppRoot 收集 prefetchedTidsFlow / previewDigestsFlow 引发全局重组
    val threadPrefetchConfig = remember(
        settings.threadPrefetchEnabled,
        settings.threadLongPressAction,
        settings.forumListPreviewExpanded,
        hostViewModel,
    ) {
        ThreadPrefetchConfig(
            enabled = settings.threadPrefetchEnabled,
            prefetchedTidsFlow = hostViewModel.prefetchedTidsFlow,
            longPressAction = settings.threadLongPressAction,
            previewExpanded = settings.forumListPreviewExpanded,
            previewDigestsFlow = hostViewModel.previewDigestsFlow,
            onTogglePreviewExpanded = { hostViewModel.persistForumListPreviewExpanded(!settings.forumListPreviewExpanded) },
            onPrefetchThread = hostViewModel::prefetchThread,
            onSyncPrefetchTargets = hostViewModel::syncPrefetchTargets,
        )
    }
    val readingTypographyController = remember(
        settings.fontStep,
        settings.titleFontSizeSp,
        settings.bodyFontSizeSp,
        settings.floatingControlScalePercent, settings.floatingControlTransparencyPercent,
        settings.floatingRefreshEnabled, settings.floatingPagingEnabled,
        settings.linkTitleBodyFontSize,
        settings.lineSpacing,
        settings.lineHeightMultiplier,
        settings.readingFontId,
        hostViewModel,
    ) {
        ReadingTypographyController(
            fontStep = settings.fontStep,
            titleFontSizeSp = settings.titleFontSizeSp,
            bodyFontSizeSp = settings.bodyFontSizeSp,
            linkTitleBodyFontSize = settings.linkTitleBodyFontSize,
            lineSpacing = settings.lineSpacing,
            lineHeightMultiplier = settings.lineHeightMultiplier,
            readingFontId = settings.readingFontId,
            floatingStyle = ReaderButtons(settings.floatingControlScalePercent, settings.floatingControlTransparencyPercent),
            onSetFloatingControls = hostViewModel::persistFloatingControls,
            floatingRefreshEnabled = settings.floatingRefreshEnabled,
            floatingPagingEnabled = settings.floatingPagingEnabled,
            onToggleFloatingRefresh = hostViewModel::persistFloatingRefreshEnabled,
            onToggleFloatingPaging = hostViewModel::persistFloatingPagingEnabled,
            onSelectFontStep = hostViewModel::persistFontStep,
            onSetTitleFontSizeSp = hostViewModel::persistTitleFontSizeSp,
            onSetBodyFontSizeSp = hostViewModel::persistBodyFontSizeSp,
            onSetLinkTitleBodyFontSize = hostViewModel::persistLinkTitleBodyFontSize,
            onSelectLineSpacing = hostViewModel::persistLineSpacing,
            onSetLineHeightMultiplier = hostViewModel::persistLineHeightMultiplier,
            onSelectReadingFont = hostViewModel::persistReadingFontId,
            onResetDefaults = hostViewModel::persistResetTypographyDefaults,
        )
    }
    val onlineFontManager = remember(context) { resolveOnlineFontManager(context) }
    val rootView = LocalView.current
    val configuredHaptics = rememberConfiguredHapticFeedback(
        settings.hapticFeedbackLevel, longPressEnabled = HapticAction.LONG_PRESS !in settings.disabledHaptics,
    )
    var quickTipJob by remember { mutableStateOf<Job?>(null) }
    val showQuickToggleTip: (String) -> Unit = remember(snackbarController, coroutineScope) {
        { msg: String ->
            quickTipJob?.cancel()
            quickTipJob = coroutineScope.launch {
                snackbarController.showQuickTip(msg)
            }
        }
    }
    val sidebarOrientationControl = remember(settings.screenOrientation, hostViewModel, resources, showQuickToggleTip) {
        settings.screenOrientation to {
            val next = when (settings.screenOrientation) {
                ScreenOrientationMode.AUTO -> ScreenOrientationMode.PORTRAIT
                ScreenOrientationMode.PORTRAIT -> ScreenOrientationMode.LANDSCAPE
                ScreenOrientationMode.LANDSCAPE -> ScreenOrientationMode.AUTO
            }
            hostViewModel.persistScreenOrientation(next)
            val tipRes = when (next) {
                ScreenOrientationMode.AUTO -> R.string.shell_tip_orientation_auto
                ScreenOrientationMode.PORTRAIT -> R.string.shell_tip_orientation_portrait
                ScreenOrientationMode.LANDSCAPE -> R.string.shell_tip_orientation_landscape
            }
            showQuickToggleTip(resources.getString(tipRes))
        }
    }
    val sidebarQuickToggles = remember(
        settings.sidebarQuickTogglesExpanded,
        settings.floatingRefreshEnabled,
        settings.floatingPagingEnabled,
        settings.volumeKeyPagingEnabled,
        settings.hapticFeedbackLevel,
        settings.shellLayoutMode,
        settings.landscapeCompactThreePane,
        settings.forumSwitchStyle,
        hostViewModel,
        rootView,
        resources,
        showQuickToggleTip,
    ) {
        SidebarQuickTogglesState(
            expanded = settings.sidebarQuickTogglesExpanded,
            onExpandedChange = hostViewModel::persistSidebarQuickTogglesExpanded,
            floatingRefreshEnabled = settings.floatingRefreshEnabled,
            floatingPagingEnabled = settings.floatingPagingEnabled,
            volumeKeyPagingEnabled = settings.volumeKeyPagingEnabled,
            hapticFeedbackLevel = settings.hapticFeedbackLevel,
            showLandscapeToggle = settings.shellLayoutMode == ShellLayoutMode.AUTO,
            landscapeCompactThreePane = settings.landscapeCompactThreePane,
            forumSwitchStyle = settings.forumSwitchStyle,
            onToggleFloatingRefresh = {
                val next = !settings.floatingRefreshEnabled
                hostViewModel.persistFloatingRefreshEnabled(next)
                showQuickToggleTip(resources.getString(if (next) R.string.shell_tip_floating_refresh_on else R.string.shell_tip_floating_refresh_off))
            },
            onToggleFloatingPaging = {
                val next = !settings.floatingPagingEnabled
                hostViewModel.persistFloatingPagingEnabled(next)
                showQuickToggleTip(resources.getString(if (next) R.string.shell_tip_floating_paging_on else R.string.shell_tip_floating_paging_off))
            },
            onToggleVolumeKeyPaging = {
                val next = !settings.volumeKeyPagingEnabled
                hostViewModel.persistVolumeKeyPagingEnabled(next)
                showQuickToggleTip(resources.getString(if (next) R.string.shell_tip_volume_paging_on else R.string.shell_tip_volume_paging_off))
            },
            onEInkModeChange = { enabled ->
                hostViewModel.persistEInkModeEnabled(enabled)
                showQuickToggleTip(resources.getString(if (enabled) R.string.shell_tip_eink_on else R.string.shell_tip_eink_off))
            },
            onCycleHapticFeedback = {
                val next = when (settings.hapticFeedbackLevel) {
                    HapticFeedbackLevel.OFF -> HapticFeedbackLevel.LIGHT
                    HapticFeedbackLevel.LIGHT -> HapticFeedbackLevel.STANDARD
                    HapticFeedbackLevel.STANDARD -> HapticFeedbackLevel.OFF
                }
                performHapticLevelPreview(rootView, next)
                hostViewModel.persistHapticFeedbackLevel(next)
                val tipRes = when (next) {
                    HapticFeedbackLevel.OFF -> R.string.shell_tip_haptics_off
                    HapticFeedbackLevel.LIGHT -> R.string.shell_tip_haptics_light
                    HapticFeedbackLevel.STANDARD -> R.string.shell_tip_haptics_standard
                }
                showQuickToggleTip(resources.getString(tipRes))
            },
            onToggleLandscapeThreePane = {
                val next = !settings.landscapeCompactThreePane
                hostViewModel.persistLandscapeCompactThreePane(next)
                showQuickToggleTip(resources.getString(if (next) R.string.shell_tip_landscape_three_pane_on else R.string.shell_tip_landscape_three_pane_off))
            },
            onForumSwitchStyleChange = hostViewModel::persistForumSwitchStyle,
        )
    }

    HiTheme(
        themeConfig.themeMode,
        themeConfig.pureBlack,
        themeConfig.seed,
        themeConfig.fontSizeStep,
        themeConfig.lineHeightPreset,
        titleFontSizeSp = themeConfig.titleFontSizeSp,
        bodyFontSizeSp = themeConfig.bodyFontSizeSp,
        lineHeightMultiplier = themeConfig.lineHeightMultiplier,
        lightBackground = themeConfig.lightBackground,
        darkBackground = themeConfig.darkBackground,
        navBarTinted = themeConfig.navBarTinted,
        threadListLayout = themeConfig.threadListLayout,
        threadListOrder = themeConfig.threadListOrder,
        threadListZebra = themeConfig.threadListZebra,
        eInkMode = themeConfig.eInkMode,
        animationsEnabled = settings.animationsEnabled,
        showAvatars = themeConfig.showAvatars,
        fontFamily = readingFontFamily,
    ) {
        // Only the app window owns this scale. Leave other hosts and their test clocks alone.
        val windowScale = coroutineScope.coroutineContext[MotionDurationScale] as? HiWindowMotionScale
        if (windowScale != null) {
            val scale = HiTheme.motionDurationScale.scaleFactor
            SideEffect { windowScale.scaleFactor = scale }
        }
        val systemBarTintColor = resolveSystemBarTintColor(MaterialTheme.colorScheme, HiTheme.state)
        val useLightSystemBarIcons = isImageViewerOpen || if (systemBarTintColor != null) {
            systemBarTintColor.hasWhiteTextContrast()
        } else {
            HiTheme.state.darkTheme
        }
        SyncHiEdgeToEdge(darkTheme = useLightSystemBarIcons)
        val appContext = LocalContext.current
        val owner = account?.uid
        var laterReady by remember(appContext, owner) { mutableStateOf(false) }
        LaunchedEffect(appContext, owner) {
            ReadLaterStore.ensureInitialized(appContext, owner)
            laterReady = true
        }
        val readLater = if (laterReady) remember(owner, snackbarController, resources) {
            ReadLaterActions(coroutineScope, snackbarController, resources)
        } else null
        val remarks = hostViewModel.remarks?.let { rememberRemarks(it, snackbarController) }
        val seenFeatureTips by hostViewModel.seenFeatureTips.collectAsStateWithLifecycle()
        val attentionTids by hostViewModel.attentionTids.collectAsStateWithLifecycle()
        val relations = hostViewModel.threadRelations?.collectAsStateWithLifecycle()?.value
        LaunchedEffect(account?.uid) {
            val uid = account?.uid ?: return@LaunchedEffect
            androidx.compose.runtime.withFrameNanos { }
            hostViewModel.warmThreadRelations(uid)
        }
        val featureTipController = remember(seenFeatureTips, hostViewModel) {
            seenFeatureTips?.let { FeatureTipController(it, hostViewModel::markFeatureTipSeen) }
        }
        val forumTopBarScrollState = rememberForumTopBarScrollState(collapsible = settings.autoHideTopBarOnScroll)
        val isDarkThemeNow = HiTheme.state.darkTheme
        val onToggleSidebarTheme = remember(isDarkThemeNow, hostViewModel) {
            {
                hostViewModel.persistThemeMode(if (isDarkThemeNow) ThemeMode.LIGHT else ThemeMode.DARK)
            }
        }
        val onOpenSidebarPalette = remember { { showThemePaletteDialog = true } }
        val onOpenSidebarNetwork: (() -> Unit)? = remember(settingsProfilePaneRenderer) {
            if (settingsProfilePaneRenderer != null) ({ showNetworkSheet = true }) else null
        }
        CompositionLocalProvider(
            LocalHiImageLoader provides (imageLoader ?: LocalHiImageLoader.current),
            LocalHapticFeedback provides configuredHaptics,
            LocalDisabledHaptics provides settings.disabledHaptics,
            LocalPaneSnackbarController provides snackbarController,
            net.jejer.hipda.feature.common.LocalThreadRelations provides relations?.takeIf { it.ownerUid == account?.uid },
            net.jejer.hipda.feature.settings.LocalRequestSettingsReset provides hostViewModel::requestReset,
            LocalImageViewerBoundsRegistry provides imageViewerBoundsRegistry,
            LocalImageViewerSources provides imageViewerSources,
            LocalImageViewerVisible provides isImageViewerOpen,
            LocalResolvingSearchPostId provides resolvingPostId,
            LocalPostLinkDispatcher provides postLinkDispatcher,
            LocalAttachmentDownloadHandler provides attachmentDownloadHandler,
            LocalFullEditorReplyResults provides editorHost.replyResults,
            LocalFeedbackActions provides remember(hostViewModel) {
                FeedbackActions(
                    reply = { feedbackOpen = true },
                    viewThread = { hostViewModel.openThread(ThreadNavArgs(tid = FEEDBACK_THREAD_TID)) },
                )
            },
            LocalFloatingRefreshConfig provides floatingRefreshConfig,
            LocalAutoHideTopBarOnScroll provides settings.autoHideTopBarOnScroll,
            LocalPostImageQuality provides settings.postImageQuality,
            LocalVideoCardEnabled provides settings.videoCardEnabled,
            LocalThreadPrefetchConfig provides threadPrefetchConfig,
            LocalReadingTypographyController provides readingTypographyController,
            LocalOnlineFontManager provides onlineFontManager,
            LocalSidebarThemeToggle provides onToggleSidebarTheme,
            LocalSidebarPaletteOpener provides onOpenSidebarPalette,
            LocalSidebarNetworkOpener provides onOpenSidebarNetwork,
            LocalSidebarOrientationControl provides sidebarOrientationControl,
            LocalSidebarQuickToggles provides sidebarQuickToggles,
            LocalRemarks provides remarks,
            LocalReadLater provides readLater,
            LocalFeatureTipController provides featureTipController,
        ) {
            Box(modifier = modifier.fillMaxSize()) {
                val feedbackGlass = if (feedbackOpen) rememberHiGlassState() else null
                // 全屏看图、应用内网页或单栏全屏编辑器覆盖期间暂停底层液态玻璃与 GPU 离屏采样（V-E14 probeM4 / E6 §4.2）
                CompositionLocalProvider(LocalHiGlassSuspended provides (isImageViewerOpen || isInAppWebOpen || editorHost.isFullScreen)) {
                val isShellSecondaryPage = currentPaneLayout.layoutMode.isSinglePaneMode() &&
                    resolveMultiPaneBackAction(appState, currentPaneLayout.layoutMode, isSidebarNav).supportsSinglePanePredictiveBack()
                HiAdaptiveShell(
                    modifier = when {
                        peekVisible -> Modifier.clearAndSetSemantics { }
                        feedbackGlass != null -> Modifier.hiGlassSource(feedbackGlass)
                        else -> Modifier
                    },
                    selected = appState.selectedDestination,
                    onSelect = { destination ->
                        if (destination == ShellDestination.Messages) {
                            hostViewModel.openMessagesDestination(smsUnread, notifyUnread)
                        } else {
                            hostViewModel.selectDestination(destination, currentPaneLayout.layoutMode)
                        }
                    },
                    sidebarState = sidebarState,
                    onSelectSidebarEntry = { entry ->
                        entry.toForumListSourceOrNull()?.let(forumViewModel::bindSource)
                        hostViewModel.selectSidebarEntry(
                            entry = entry,
                            layoutMode = currentPaneLayout.layoutMode,
                            refreshOnReselect = settings.refreshOnForumSwitch,
                        )
                    },
                    onToggleSidebarCollapsed = { next -> hostViewModel.persistSidebarCollapsed(isLandscape, next) },
                    onAccountClick = { openLoginOrAccount(if (account != null) LoginOverlayMode.AccountMenu else LoginOverlayMode.Login) },
                    onManageForumsClick = hostViewModel::openManageForums,
                    hasDetailContent = appState.hasDetailContent,
                    hideBottomNavigation = appState.isSinglePaneSecondary(isSidebarNav),
                    allowNarrowModalSidebar = settings.forumSwitchStyle == ForumSwitchStyle.SIDEBAR,
                    preferLandscapeCompactThreePane = settings.landscapeCompactThreePane,
                    layoutPreference = settings.shellLayoutMode,
                    isSecondaryPage = isShellSecondaryPage,
                    hasOtherOverlay = hasShellOtherOverlay,
                    messagesUnreadCount = sidebarState.totalUnreadCount,
                    managesGlassSource = { true },
                ) { destination, contentPadding ->
                    if (destination == appState.selectedDestination) {
                        SideEffect {
                            latestBottomPaddingDp = contentPadding.calculateBottomPadding()
                            isModalDrawerVisible = isModalSidebarOpen
                        }
                    }
                    MultiPaneReadingContainer(
                        paneLayout = paneLayout,
                        appState = appState,
                        hostViewModel = hostViewModel,
                        contentPadding = rootContentPadding,
                        persistedPaneSplit = persistedSplit,
                        persistedMiddleWidthDp = persistedMiddleWidthDp,
                        onPaneSplitChange = { next -> hostViewModel.persistPaneSplit(isLandscape, next) },
                        onMiddleWidthChange = { widthDp -> hostViewModel.persistPaneMiddleWidth(isLandscape, widthDp) },
                        forumSwitchStyle = settings.forumSwitchStyle,
                        refreshOnForumSwitch = settings.refreshOnForumSwitch,
                        onOpenSidebarDrawer = onOpenSidebarDrawer,
                        sidebarUnreadCount = sidebarUnreadCount,
                        destination = destination,
                        slotHolder = slotHolder,
                        shellGlassState = shellGlassState,
                        onMiddlePaneWidthChanged = { latestMiddleWidthDp = it },
                        suppressDetailBottomGlass = editorHost.isInRightPane || isModalSidebarOpen,
                        swipeBackEnabled = settings.swipeBackEnabled,
                        hasSwipeBackOverlay = hasShellOtherOverlay || isModalSidebarOpen,
                        rightPaneOverlay = if (editorHost.isInRightPane) {
                            { editorHost.renderInPlacement(FullEditorPlacement.RightPane, windowDpSize.width.value) }
                        } else null,
                        forumContent = { chromeSpec, padding, listState ->
                            ForumPane(
                                source = appState.activeForumSource,
                                chromeSpec = chromeSpec,
                                allowListPrefetch = chromeSpec.allowListPrefetch && destination == appState.selectedDestination,
                                selectedTid = appState.selectedThread?.tid,
                                onSelectSource = selectForum,
                                onOpenThread = hostViewModel::openThread,
                                onOpenLogin = openLogin,
                                listState = listState,
                                contentPadding = padding,
                                shellContentScope = this,
                                onNewThreadClick = {
                                    editorHost.open(FullEditorRequest.NewThread(appState.activeForumSource.fid))
                                },
                                onManageForumsClick = hostViewModel::openManageForums,
                                onSearchClick = {
                                    hostViewModel.selectDestination(ShellDestination.Search, paneLayout.layoutMode)
                                },
                                onPreviewThread = { args, item ->
                                    threadPeek = ThreadPeekTarget(args, item.summary.authorId, item.summary.avatarUrl, appState.detailDrilldownStack, item.isAuthorBlocked)
                                },
                                viewModel = forumViewModel,
                                topBarScrollState = forumTopBarScrollState,
                                reselectCommands = if (destination == appState.selectedDestination) hostViewModel.forumReselectCommands else emptyFlow(),
                            )
                        },
                        detailContent = { args, chromeSpec, padding, listState, onBack ->
                            ThreadDetailPane(
                                args = args,
                                chromeSpec = chromeSpec,
                                onBack = onBack,
                                onOpenLogin = openLogin,
                                listState = listState,
                                contentPadding = padding,
                                onOpenImageViewer = openImageViewer ?: {},
                                onOpenUserProfile = hostViewModel::pushUserProfile,
                                onExpandToFullEditor = { handoff -> editorHost.open(FullEditorRequest.fromHandoff(handoff)) },
                                emojiPanelSlot = emojiPanelSlot,
                                quickReplyMaxWidthDp = currentQuickReplyMaxWidthDp.value,
                                quickReplyAlignment = currentQuickReplyAlignment.value,
                                onInlineOverlayStateChanged = onDetailInlineOverlayChanged,
                                onToolbarClearanceProviderChanged = onDetailToolbarClearanceProviderChanged,
                            )
                        },
                        secondaryListContent = { entry, showBack, onBack, padding, listState ->
                            when {
                                (entry == ShellSidebarEntry.Sms || entry == ShellSidebarEntry.Notify) && messagesPaneRenderer != null ->
                                    messagesPaneRenderer.ListContent(
                                        entry, paneLayout.isSidebar, showBack, onBack, appState.selectedSmsConversation?.uid?.takeIf { paneLayout.hasDetailPane },
                                        hostViewModel::selectSidebarEntry, hostViewModel::openSmsConversation,
                                        hostViewModel::openThread, hostViewModel::pushUserProfile, openLogin, padding, listState,
                                    )
                                entry == ShellSidebarEntry.Search && searchMinePaneRenderer != null ->
                                    searchMinePaneRenderer.SearchContent(
                                        showBack, onBack, hostViewModel::openThread,
                                        openForum,
                                        hostViewModel::pushUserProfile, openLogin, padding, listState,
                                        searchFocusRequest, hostViewModel::consumeSearchFocusRequest,
                                    )
                                entry.isMineGroupChild && searchMinePaneRenderer != null ->
                                    searchMinePaneRenderer.MineSubPageContent(
                                        entry, paneLayout.isSidebar, showBack, onBack,
                                        hostViewModel::selectSidebarEntry, hostViewModel::openThread, openLogin, padding, listState,
                                    )
                                entry == ShellSidebarEntry.Settings && settingsProfilePaneRenderer != null ->
                                    settingsProfilePaneRenderer.SettingsGroupsContent(
                                        appState.selectedSettingsGroup, paneLayout.isSidebar, showBack, onBack,
                                        { group -> hostViewModel.selectSettingsGroup(group, openDetailInSinglePane = !paneLayout.hasDetailPane) },
                                        padding, listState,
                                        account = account,
                                        onAccountClick = { openLoginOrAccount(if (account != null) LoginOverlayMode.AccountMenu else LoginOverlayMode.Login) },
                                        accountAvatarUrl = sidebarState.account.avatarUrl,
                                    )
                                else -> UnbuiltEntryPlaceholder(entryPlaceholderText(entry), showBack, onBack, padding)
                            }
                        },
                        mineMenuContent = { padding ->
                            val onAccountAction = { openLoginOrAccount(if (account != null) LoginOverlayMode.AccountMenu else LoginOverlayMode.Login) }
                            if (searchMinePaneRenderer != null) {
                                searchMinePaneRenderer.MineMenuContent(
                                    account, onAccountAction, hostViewModel::selectSidebarEntry, padding, sidebarState.account.avatarUrl,
                                )
                            } else {
                                UnbuiltEntryPlaceholder(
                                    message = account?.username ?: stringResource(R.string.shell_sidebar_mine),
                                    showBack = false,
                                    onBack = null,
                                    contentPadding = padding,
                                    action = HiStateAction(stringResource(if (account == null) R.string.common_action_login else R.string.shell_sidebar_account), onAccountAction),
                                )
                            }
                        },
                        manageForumsContent = { back, padding ->
                            if (settingsProfilePaneRenderer != null) {
                                settingsProfilePaneRenderer.ManageForumsContent(back, padding)
                            } else {
                                UnbuiltEntryPlaceholder(stringResource(R.string.settings_manage_forums_title), true, back, padding)
                            }
                        },
                        settingsDetailContent = { padding ->
                            val showBack = !paneLayout.hasDetailPane
                            val onBack = if (showBack) ({ hostViewModel.handleBack(paneLayout.layoutMode); Unit }) else null
                            if (settingsProfilePaneRenderer != null) {
                                settingsProfilePaneRenderer.SettingsDetailContent(
                                    appState.selectedSettingsGroup, showBack, onBack, settingsLinkOpener, openLogin, padding,
                                    onOpenUserProfile = { uid, username -> hostViewModel.pushUserProfile(uid, username) },
                                )
                            } else {
                                UnbuiltEntryPlaceholder(stringResource(R.string.shell_sidebar_settings), showBack, onBack, padding)
                            }
                        },
                        userProfileContent = { profile, showBack, onBack, padding ->
                            if (settingsProfilePaneRenderer != null) {
                                settingsProfilePaneRenderer.UserProfileContent(
                                    profile.uid, profile.username, profile.openThreadsTab, profile.navId, showBack, onBack,
                                    hostViewModel::openThreadInDetail, hostViewModel::pushSmsConversation, openLogin, padding,
                                )
                            } else {
                                UnbuiltEntryPlaceholder(profile.username.ifBlank { profile.uid }, showBack, onBack, padding)
                            }
                        },
                        smsConversationContent = { args, showBack, onBack, padding ->
                            if (messagesPaneRenderer != null) {
                                messagesPaneRenderer.ConversationContent(
                                    args, showBack, onBack, hostViewModel::pushUserProfile, openLogin, padding,
                                )
                            } else {
                                UnbuiltEntryPlaceholder(args.username.ifBlank { args.uid }, showBack, onBack, padding)
                            }
                        },
                    )
                }
                }

                val closeFeedback = { feedbackOpen = false }
                QuickReplyHost(
                    target = if (feedbackOpen) QuickReplyTarget(FEEDBACK_THREAD_TID, isFeedback = true) else null,
                    onClose = closeFeedback,
                ) { vm ->
                    QuickReplySheet(
                        viewModel = vm,
                        glassState = requireNotNull(feedbackGlass),
                        onDismissFinished = closeFeedback,
                        onOpenLogin = openLogin,
                        onExpandToFullEditor = { editorHost.open(FullEditorRequest.fromHandoff(it)) },
                        emojiPanelSlot = emojiPanelSlot,
                        maxSheetWidthDp = if (currentPaneLayout.hasDetailPane) {
                            referenceRightPaneWidthDp(currentPaneLayout, effectiveMiddleForRef, persistedSplit, persistedMiddleWidthDp)
                        } else 680.dp,
                        sheetAlignment = if (currentPaneLayout.hasDetailPane) Alignment.BottomEnd else Alignment.BottomCenter,
                    )
                }

                // 全屏/居中模态完整编辑器承载（BackHandler 随投放形态挂载：右栏态在壳层内低于抽屉，全屏/模态态高于壳层且低于看图与登录浮层）
                if (editorHost.isVisible && !editorHost.isInRightPane) {
                    editorHost.renderInPlacement(editorHost.placement, windowDpSize.width.value)
                }

                val onMineRootOnly = appState.selectedDestination == ShellDestination.Mine &&
                    !currentPaneLayout.isSidebar &&
                    appState.activeMineSubPage == null &&
                    appState.selectedThread == null
                val showReadLaterDock = readLater != null && !hasShellOtherOverlay && !isModalDrawerVisible &&
                    appState.selectedSidebarEntry != ShellSidebarEntry.Settings &&
                    appState.selectedDestination != ShellDestination.Messages &&
                    appState.selectedSmsConversation == null &&
                    !onMineRootOnly &&
                    (appState.detailDrilldownStack.isEmpty() || appState.detailDrilldownStack.lastOrNull() is DetailDrilldownEntry.Thread)
                if (showReadLaterDock) key(owner) {
                    ReadLaterDock(
                        actions = readLater,
                        host = hostViewModel,
                        buttons = readingTypographyController.floatingStyle,
                        activeThreadTid = appState.visibleThread?.tid,
                    )
                }

                if (remarks != null) RemarkDialog(remarks)
                // 速览与看图共用一个窗口。退场过程中始终由原卡片承接，不重建缩略图和滚动区域。
                threadPeek?.let { target ->
                    val args = target.args
                    ThreadPeekPreviewDialog(
                        navArgs = args,
                        coveredByProfile = !peekVisible,
                        viewerUid = account?.uid,
                        onMessage = { uid, author -> hostViewModel.pushSmsConversation(SmsConversationArgs(uid, author)) },
                        listAuthorId = target.authorId,
                        listAvatarUrl = target.avatarUrl,
                        isAuthorBlocked = target.isAuthorBlocked,
                        isAttention = args.tid in attentionTids,
                        onToggleAttention = {
                            if (account == null) {
                                coroutineScope.launch {
                                    snackbarController.show(
                                        message = resources.getString(R.string.thread_detail_login_to_operate),
                                        target = PaneSnackbarTarget.ContentArea,
                                        actionLabel = resources.getString(R.string.common_action_login),
                                        onAction = openLogin,
                                    )
                                }
                            } else {
                                val owner = account?.uid
                                coroutineScope.launch {
                                    if (owner == null || currentAccountFlow.value?.uid != owner) return@launch
                                    val (targetAdded, result) = hostViewModel.toggleThreadAttention(args.tid) ?: return@launch
                                    if (currentAccountFlow.value?.uid != owner) return@launch
                                    when (result) {
                                        is FavoriteMutationResult.Success -> if (!result.alreadyApplied) snackbarController.show(
                                            message = resources.getString(
                                                if (targetAdded) R.string.forum_peek_snackbar_attention_added
                                                else R.string.thread_detail_snackbar_attention_removed,
                                            ),
                                            target = PaneSnackbarTarget.ContentArea,
                                        )
                                        is FavoriteError.AuthRequired -> snackbarController.show(
                                            message = resources.getString(R.string.thread_detail_login_to_operate),
                                            target = PaneSnackbarTarget.ContentArea,
                                            actionLabel = resources.getString(R.string.common_action_login),
                                            onAction = openLogin,
                                        )
                                        is FavoriteError.SiteError -> snackbarController.show(
                                            message = result.message.ifBlank { resources.getString(R.string.common_error_load_failed) },
                                            target = PaneSnackbarTarget.ContentArea,
                                        )
                                        is FavoriteError -> snackbarController.show(
                                            message = resources.getString(R.string.common_error_load_failed),
                                            target = PaneSnackbarTarget.ContentArea,
                                        )
                                    }
                                }
                            }
                        },
                        onOpenUserProfile = hostViewModel::pushUserProfile,
                        initialCached = remember(target) { hostViewModel.peekCachedThreadPage1(args.tid, args.listFingerprint) },
                        loadPreview = hostViewModel::loadThreadPreview,
                        onDismiss = { threadPeek = null },
                        onOpenThread = hostViewModel::openThread,
                        onOpenImageViewer = openImageViewer,
                    )
                }

                // 看图全屏覆盖期间暂缓挂起登录浮层（保留 loginOverlayMode 待退出看图后恢复），确保任何触发顺序下均严格满足「看图 > 登录」
                val overlayMode = appState.loginOverlayMode
                if (overlayMode != null && loginOverlayRenderer != null && !isImageViewerOpen && !isInAppWebOpen) {
                    loginOverlayRenderer.Content(
                        overlayMode,
                        onDismiss = {
                            updateAfterLogin = false
                            hostViewModel.dismissLoginOverlay()
                        },
                        onLoginSuccess = {
                            hostViewModel.dismissLoginOverlay()
                            if (updateAfterLogin) {
                                updateAfterLogin = false
                                openUpdateThread()
                            }
                        },
                        resolveAvatarUrl = accountAvatarResolver,
                    )
                }

                val webUrl = activeInAppWebUrl
                if (webUrl != null) {
                    androidx.compose.runtime.key(webUrl) {
                        InAppWebOverlay(
                            initialUrl = webUrl,
                            externalLinkOpener = resolvedExternalLinkOpener,
                            onDismiss = { activeInAppWebUrl = null },
                        )
                    }
                }

                // 兜底拦截：位于登录浮层之后确保 LIFO 返回优先级严格满足「看图 > 登录 > 完整编辑器(全屏/模态) > 抽屉 > 表情 > 快速回复 > 多栏返回栈」；
                // 在看图浮层自持 BackHandler 之前注册，退场动画结束前全程吞掉重复返回（V-E14 probeM3b / R-E-slots S3）。
                BackHandler(enabled = isImageViewerOpen) { activeImageViewerArgs = null }
                if (imageViewerArgs != null && imageViewerRenderer != null) {
                    val liveBoundsResolver = remember(imageViewerArgs) {
                        imageViewerBoundsRegistry.createResolver(imageViewerArgs)
                    }
                    imageViewerRenderer.Overlay(
                        args = imageViewerArgs,
                        onDismiss = { activeImageViewerArgs = null },
                        resolveBoundsForIndex = liveBoundsResolver,
                    )
                }

                val canShowDelayedRecommend = showPostUpdateRecommendPrompt &&
                    !isImageViewerOpen &&
                    overlayMode == null &&
                    !isInAppWebOpen &&
                    !editorHost.isVisible &&
                    !feedbackOpen &&
                    threadPeek == null
                val issue = settingsIssue
                if (issue != null) {
                    val message = when (issue) {
                        SettingsIssue.ReadFailed -> R.string.settings_read_failed
                        SettingsIssue.Recovered -> R.string.settings_recovered
                        SettingsIssue.InvalidServer -> R.string.settings_invalid_forum
                    }
                    val action = when (issue) {
                        SettingsIssue.ReadFailed -> R.string.settings_retry
                        SettingsIssue.Recovered -> R.string.settings_action_close
                        SettingsIssue.InvalidServer -> R.string.settings_check_network
                    }
                    AlertDialog(
                        onDismissRequest = hostViewModel::handleSettingsIssue,
                        text = { Text(stringResource(message)) },
                        confirmButton = {
                            TextButton(onClick = {
                                hostViewModel.handleSettingsIssue()
                                if (issue == SettingsIssue.InvalidServer) showNetworkSheet = true
                            }) { Text(stringResource(action)) }
                        },
                    )
                } else if (resetState != NextAppHostViewModel.ResetState.Hidden) {
                    SettingsResetDialog(resetState, hostViewModel)
                } else if (showReleaseNotesPrompt && !showNetworkSheet) {
                    AboutAssetDocumentDialog(
                        document = AboutAssetDocument.ReleaseNotes,
                        onDismiss = hostViewModel::dismissReleaseNotesPrompt,
                        onRestoreDefaults = hostViewModel::requestReset,
                    )
                } else if (failedPage != null) {
                    failedPage?.let { failure ->
                        AlertDialog(
                            onDismissRequest = { hostViewModel.dismissFailedPage(failure) },
                            title = { Text(stringResource(R.string.thread_page_load_failed, failure.target.page)) },
                            text = { Text(stringResource(R.string.thread_page_load_options)) },
                            confirmButton = {
                                TextButton(onClick = { hostViewModel.openFailedPage(failure, retry = true) }) {
                                    Text(stringResource(R.string.common_action_retry))
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { hostViewModel.openFailedPage(failure, retry = false) }) {
                                    Text(stringResource(R.string.thread_page_open_normal))
                                }
                            },
                        )
                    }
                } else if (canShowDelayedRecommend) {
                    val recommendEInk = HiTheme.state.eInkMode
                    AlertDialog(
                        onDismissRequest = hostViewModel::dismissPostUpdateRecommendPrompt,
                        properties = DialogProperties(dismissOnClickOutside = false),
                        containerColor = if (recommendEInk) net.jejer.hipda.ui.designsystem.HiEInkTokens.PaperWhite else AlertDialogDefaults.containerColor,
                        tonalElevation = if (recommendEInk) 0.dp else AlertDialogDefaults.TonalElevation,
                        title = { Text(stringResource(R.string.post_update_recommend_title)) },
                        text = { Text(stringResource(R.string.post_update_recommend_body)) },
                        dismissButton = {
                            TextButton(onClick = {
                                hostViewModel.dismissPostUpdateRecommendPrompt()
                                threadPeek = null
                                if (account == null && loginOverlayRenderer != null) {
                                    updateAfterLogin = true
                                    openLogin()
                                } else openUpdateThread()
                            }) {
                                Text(stringResource(R.string.post_update_recommend_open_post))
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = hostViewModel::dismissPostUpdateRecommendPrompt) {
                                Text(stringResource(R.string.post_update_recommend_ack))
                            }
                        },
                    )
                } else {
                    hostViewModel.updateController?.let { updateController ->
                        UpdateDialogHost(
                            controller = updateController,
                            externalLinkOpener = resolvedExternalLinkOpener,
                            onOpenFeedback = {
                                threadPeek = null
                                if (account == null && loginOverlayRenderer != null) {
                                    updateAfterLogin = true
                                    openLogin()
                                } else openUpdateThread()
                            },
                        )
                    }
                }

                val bottomPillVisible = !currentPaneLayout.isSidebar && !appState.isFullScreenReading &&
                    (!appState.isSinglePaneSecondary(isSidebarNav) || currentPaneLayout.hasDetailPane) &&
                    (settings.forumSwitchStyle != ForumSwitchStyle.SIDEBAR || currentPaneLayout.hasDetailPane)
                val unreadBatches = messagesPaneRenderer?.unreadPillBatch
                val batch = unreadBatches?.collectAsStateWithLifecycle()?.value?.takeIf { it.accountUid == account?.uid }
                val unreadKey = batch?.id?.toString() ?: "$smsUnread/$notifyUnread"
                val showBottomUnreadPill = account != null && (unreadBatches == null || batch != null) &&
                    (smsUnread > 0 || notifyUnread > 0) &&
                    !currentPaneLayout.isSidebar &&
                    appState.selectedDestination != ShellDestination.Messages &&
                    !appState.hasDetailContent &&
                    !appState.isSinglePaneSecondary(isSidebarNav) &&
                    !isModalDrawerVisible &&
                    !hasShellOtherOverlay
                val unreadPillBottomPadding = if (bottomPillVisible) {
                    latestBottomPaddingDp + 12.dp
                } else {
                    navBarsBottomDp + 16.dp
                }
                val pill = rememberUnreadVisibility(
                    account?.uid, unreadKey, showBottomUnreadPill && snackbarHostState.currentSnackbarData == null,
                )
                val unreadAnchor = currentPaneLayout.pillAnchor
                HiUnreadPulsePill(
                    smsUnreadCount = batch?.smsUnreadCount ?: smsUnread,
                    notifyUnreadCount = batch?.notifyUnreadCount ?: notifyUnread,
                    batchId = batch?.id,
                    visible = pill.visible,
                    onClick = {
                        if (messagesPaneRenderer != null) {
                            showUnreadQuickSheet = true
                        } else {
                            hostViewModel.openMessagesDestination(smsUnread, notifyUnread)
                        }
                    },
                    onDismiss = pill.hide,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(
                            start = (unreadAnchor?.startDp ?: 0).dp,
                            end = (unreadAnchor?.let { currentPaneLayout.windowWidthDp - it.startDp - it.widthDp } ?: 0).dp,
                            bottom = unreadPillBottomPadding,
                        ),
                )

                if (showUnreadQuickSheet && messagesPaneRenderer != null) {
                    messagesPaneRenderer.UnreadQuickSheetContent(
                        onDismiss = { showUnreadQuickSheet = false },
                        onOpenConversation = { smsArgs ->
                            hostViewModel.openSmsConversation(smsArgs)
                        },
                        onOpenThread = hostViewModel::openThread,
                        onOpenUserProfile = hostViewModel::pushUserProfile,
                        onOpenAllMessages = {
                            hostViewModel.openMessagesDestination(smsUnread, notifyUnread)
                        },
                        onAllNotificationsMarkedRead = {
                            coroutineScope.launch {
                                snackbarController.show(
                                    resources.getString(R.string.messages_snackbar_all_read),
                                    PaneSnackbarTarget.ContentArea,
                                )
                            }
                        },
                    )
                }
                if (showNetworkSheet && settingsProfilePaneRenderer != null) {
                    NetworkSettingsSheet(onDismiss = { showNetworkSheet = false }) {
                        settingsProfilePaneRenderer.SettingsDetailContent(
                            SettingsGroup.NetworkAndDns, true, { showNetworkSheet = false },
                            settingsLinkOpener, openLogin, PaddingValues(0.dp),
                        )
                    }
                }
                val forumResponseState by forumResponses.changes.collectAsStateWithLifecycle(initialValue = forumResponses.current)
                val dohStatus by ForumDoh.status.collectAsStateWithLifecycle()
                val networkAdvisory by networkHealthAdvisor.advisory.collectAsStateWithLifecycle()
                LaunchedEffect(forumResponseState, dohStatus.paused) {
                    networkHealthAdvisor.observeResponseState(forumResponseState, dohStatus.paused)
                }
                val activeNetworkAdvice = networkAdvisory
                LaunchedEffect(activeNetworkAdvice?.id) {
                    val slow = activeNetworkAdvice as? NetworkAdvisory.SlowConnection ?: return@LaunchedEffect
                    val msg = if (slow.isFailed) {
                        resources.getString(R.string.network_advice_failed_msg)
                    } else {
                        resources.getString(R.string.network_advice_slow_msg, slow.medianMs)
                    }
                    snackbarController.show(
                        message = msg,
                        target = PaneSnackbarTarget.ContentArea,
                        actionLabel = if (settingsProfilePaneRenderer != null) resources.getString(R.string.network_advice_adjust_action) else null,
                        onAction = {
                            networkHealthAdvisor.dismissCurrent(muteSlowForDay = true)
                            showNetworkSheet = true
                        },
                    )
                    networkHealthAdvisor.dismissCurrent(muteSlowForDay = true)
                }
                if (activeNetworkAdvice is NetworkAdvisory.ExcessiveNetworkErrors && !hasShellOtherOverlay) {
                    val suggestion = remember(settings, dohStatus) { resolveNetworkSuggestion(settings, dohStatus) }
                    val eInkMode = HiTheme.state.eInkMode
                    AlertDialog(
                        onDismissRequest = { networkHealthAdvisor.dismissCurrent() },
                        containerColor = if (eInkMode) net.jejer.hipda.ui.designsystem.HiEInkTokens.PaperWhite else MaterialTheme.colorScheme.surfaceContainerHigh,
                        title = { Text(stringResource(R.string.network_advice_excessive_title)) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(stringResource(R.string.network_advice_excessive_body, activeNetworkAdvice.consecutiveCount))
                                Text(
                                    suggestion.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (eInkMode) net.jejer.hipda.ui.designsystem.HiEInkTokens.InkBlack else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { networkHealthAdvisor.dismissCurrent() }) {
                                Text(stringResource(R.string.network_advice_ignore))
                            }
                        },
                        confirmButton = {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (suggestion.action != NetworkQuickAction.OPEN_SETTINGS && settingsProfilePaneRenderer != null) {
                                    TextButton(onClick = {
                                        networkHealthAdvisor.dismissCurrent()
                                        showNetworkSheet = true
                                    }) { Text(stringResource(R.string.network_advice_open_settings)) }
                                }
                                TextButton(onClick = {
                                    networkHealthAdvisor.dismissCurrent()
                                    when (suggestion.action) {
                                        NetworkQuickAction.SWITCH_TO_IPV4 -> hostViewModel.persistDirectConnectMode(DirectConnectMode.IPV4_ONLY)
                                        NetworkQuickAction.SWITCH_TO_SYSTEM -> hostViewModel.persistDirectConnectMode(DirectConnectMode.SYSTEM)
                                        NetworkQuickAction.RESET_DOH -> hostViewModel.persistClearDohSelection(settings)
                                        NetworkQuickAction.OPEN_SETTINGS -> showNetworkSheet = true
                                    }
                                }) { Text(suggestion.actionLabel) }
                            }
                        },
                    )
                }
                if (activeNetworkAdvice is NetworkAdvisory.RepeatedAuthFailure && !hasShellOtherOverlay) {
                    AlertDialog(
                        onDismissRequest = { networkHealthAdvisor.dismissCurrent() },
                        containerColor = if (HiTheme.state.eInkMode) net.jejer.hipda.ui.designsystem.HiEInkTokens.PaperWhite else MaterialTheme.colorScheme.surfaceContainerHigh,
                        title = { Text(stringResource(R.string.network_advice_auth_title)) },
                        text = { Text(stringResource(R.string.network_advice_auth_body, activeNetworkAdvice.consecutiveCount)) },
                        dismissButton = {
                            if (settingsProfilePaneRenderer != null) {
                                TextButton(onClick = {
                                    networkHealthAdvisor.dismissCurrent()
                                    showNetworkSheet = true
                                }) { Text(stringResource(R.string.network_advice_open_settings)) }
                            } else {
                                TextButton(onClick = { networkHealthAdvisor.dismissCurrent() }) {
                                    Text(stringResource(R.string.network_advice_ignore))
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                networkHealthAdvisor.dismissCurrent()
                                openLogin()
                            }) { Text(stringResource(R.string.network_advice_relogin)) }
                        },
                    )
                }
                if (showThemePaletteDialog) {
                    SidebarThemePaletteDialog(
                        settings = settings,
                        onSelectThemeMode = hostViewModel::persistThemeMode,
                        onSelectDarkBackground = hostViewModel::persistDarkBackground,
                        onSelectLightBackground = hostViewModel::persistLightBackground,
                        onSelectThemeSeed = hostViewModel::persistThemeSeed,
                        onToggleNavBarTinted = hostViewModel::persistNavBarTinted,
                        onToggleEInkMode = hostViewModel::persistEInkModeEnabled,
                        onDismiss = { showThemePaletteDialog = false },
                    )
                }

                var previousEInkEnabled by remember { mutableStateOf<Boolean?>(null) }
                LaunchedEffect(settings.eInkModeEnabled, settings.swipePagingMode) {
                    val prev = previousEInkEnabled
                    previousEInkEnabled = settings.eInkModeEnabled
                    if (prev == false && settings.eInkModeEnabled && settings.swipePagingMode == net.jejer.hipda.data.settings.SwipePagingMode.OFF) {
                        showEInkSwipeTipDialog = true
                    }
                }
                if (showEInkSwipeTipDialog) {
                    AlertDialog(
                        onDismissRequest = { showEInkSwipeTipDialog = false },
                        properties = DialogProperties(dismissOnClickOutside = false),
                        containerColor = net.jejer.hipda.ui.designsystem.HiEInkTokens.PaperWhite,
                        tonalElevation = 0.dp,
                        title = { Text(stringResource(R.string.settings_eink_swipe_tip_title)) },
                        text = { Text(stringResource(R.string.settings_eink_swipe_tip_body)) },
                        confirmButton = {
                            TextButton(onClick = { showEInkSwipeTipDialog = false }) {
                                Text(stringResource(R.string.post_update_recommend_ack))
                            }
                        },
                    )
                }

                if (systemBarTintColor != null && !isImageViewerOpen && !isInAppWebOpen && overlayMode == null && !(editorHost.isVisible && !editorHost.isInRightPane)) {
                    // 导航栏着色：顶部状态栏与底部虚拟导航栏统一直接着所选主题色（实色，风格一致）
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .windowInsetsTopHeight(WindowInsets.hiTopSafeBar)
                            .background(systemBarTintColor),
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .windowInsetsBottomHeight(WindowInsets.navigationBars)
                            .background(systemBarTintColor),
                    )
                }

                val snackbarFullScreen = appState.isFullScreenReading || (isImageViewerOpen && currentPaneLayout.layoutMode != ShellPaneLayoutMode.HingeTwoPane)
                val detailTopHasBottomBar = when (appState.detailDrilldownStack.lastOrNull()) {
                    DetailDrilldownEntry.ManageForums, is DetailDrilldownEntry.UserProfile -> false
                    is DetailDrilldownEntry.SmsConversation,
                    is DetailDrilldownEntry.Thread,
                    -> true
                    null -> appState.selectedThread != null || appState.selectedSmsConversation != null
                }
                val detailToolbarClearanceDp = when {
                    isImageViewerOpen -> navBarsBottomDp + ImageViewerBottomBarHeight
                    detailTopHasBottomBar && !(editorHost.isVisible && (editorHost.isInRightPane || editorHost.isFullScreen)) ->
                        navBarsBottomDp + ThreadBottomToolbarHeight * readingTypographyController.floatingStyle.scale + ThreadBottomToolbarBottomGap
                    else -> 0.dp
                }
                val activeThreadClearanceTid = appState.visibleThread?.tid?.takeIf {
                    !isImageViewerOpen &&
                        !(editorHost.isVisible && (editorHost.isInRightPane || editorHost.isFullScreen))
                }
                MultiPaneSnackbarHost(
                    hostState = snackbarHostState,
                    paneLayout = currentPaneLayout,
                    effectiveMiddleWidthDp = latestMiddleWidthDp,
                    isFullScreen = snackbarFullScreen,
                    bottomPillVisible = bottomPillVisible,
                    bottomPillClearanceDp = latestBottomPaddingDp,
                    navBarsBottomDp = navBarsBottomDp,
                    detailBottomClearanceDp = detailToolbarClearanceDp,
                    detailDynamicClearanceProvider = remember(activeThreadClearanceTid) {
                        activeThreadClearanceTid?.let { tid -> { detailToolbarClearanceProviders[tid]?.invoke() } }
                    },
                )
            }
        }
    }
}

@Composable
private fun entryPlaceholderText(entry: ShellSidebarEntry): String = stringResource(
    when (entry) {
        ShellSidebarEntry.Sms -> R.string.common_empty_sms
        ShellSidebarEntry.Notify -> R.string.common_empty_notify
        ShellSidebarEntry.Search -> R.string.common_search_hint
        ShellSidebarEntry.FavoritesAndAttention -> R.string.shell_sidebar_favorites_and_attention
        ShellSidebarEntry.MyThreads -> R.string.shell_sidebar_my_threads
        ShellSidebarEntry.MyReplies -> R.string.shell_sidebar_my_replies
        ShellSidebarEntry.History -> R.string.shell_sidebar_history
        ShellSidebarEntry.Settings -> R.string.shell_sidebar_settings
        else -> R.string.common_empty_threads
    },
)

@Composable
private fun UnbuiltEntryPlaceholder(
    message: String,
    showBack: Boolean,
    onBack: (() -> Unit)?,
    contentPadding: PaddingValues,
    action: HiStateAction? = null,
) {
    val topInset = WindowInsets.hiTopSafeBar.asPaddingValues().calculateTopPadding()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(Modifier.fillMaxSize().padding(contentPadding)) {
            if (showBack && onBack != null) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.align(Alignment.TopStart).padding(top = topInset + 4.dp, start = 4.dp).defaultMinSize(48.dp, 48.dp),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.common_action_back))
                }
            }
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                HiEmptyState(message = message, action = action)
            }
        }
    }
}

internal fun resolveSidebarAccount(account: SavedAccount?, forumServer: String): HiSidebarAccount {
    val username = account?.username?.trim()?.takeIf { it.isNotEmpty() } ?: return HiSidebarAccount()
    return HiSidebarAccount(username = username, avatarUrl = accountAvatarUrl(account.uid, forumServer))
}
