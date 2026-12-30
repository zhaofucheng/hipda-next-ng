package net.jejer.hipda.feature.settings

import net.jejer.hipda.feature.common.ReaderButtonPanel
import net.jejer.hipda.feature.threaddetail.chrome.ReadingTypographySheet
import net.jejer.hipda.feature.threaddetail.drawReadingGuide
import net.jejer.hipda.feature.common.ReaderButtons
import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import net.jejer.hipda.BuildConfig
import net.jejer.hipda.R
import net.jejer.hipda.ui.designsystem.feedback.ForumResponseIndicator
import net.jejer.hipda.data.account.SavedAccount
import net.jejer.hipda.data.readlater.ReadLaterStore
import net.jejer.hipda.data.settings.*
import net.jejer.hipda.data.update.UpdateFailure
import net.jejer.hipda.data.update.UpdateState
import net.jejer.hipda.data.update.busy
import net.jejer.hipda.data.update.preparingPackage
import net.jejer.hipda.feature.common.*
import net.jejer.hipda.feature.routing.ExternalLinkOpener
import net.jejer.hipda.feature.update.GITHUB_RELEASES_LATEST_URL
import net.jejer.hipda.service.hasNotificationPermission
import net.jejer.hipda.service.canPostNotifications
import net.jejer.hipda.ui.designsystem.*
import net.jejer.hipda.ui.designsystem.feedback.hiListItemPressIndication
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale
import net.jejer.hipda.ui.designsystem.feedback.performHapticLevelPreview
import net.jejer.hipda.ui.designsystem.feedback.rememberHiHaptics
import net.jejer.hipda.ui.designsystem.motion.*
import net.jejer.hipda.ui.designsystem.state.HiLoadingSpinner
import net.jejer.hipda.ui.designsystem.topbar.HiSolidTopBar
import net.jejer.hipda.ui.shell.ForumMetadata
import net.jejer.hipda.ui.shell.ForumMetadataRegistry
import net.jejer.hipda.ui.shell.ForumVectorIcons

internal const val FEEDBACK_THREAD_TID = "3482118"
internal const val GITHUB_GUIDES_URL = "https://github.com/zhaofucheng/hipda-next-ng/blob/main/docs/guides/README.md"
internal class FeedbackActions(val reply: () -> Unit, val viewThread: () -> Unit)
internal val LocalFeedbackActions = staticCompositionLocalOf<FeedbackActions?> { null }
private val LocalSettingsInBottomSheet = staticCompositionLocalOf { false }

private enum class SettingsSubPage { ManageForums, Blacklist, Remarks, Friends, Following }
private enum class SettingsDialogKind { TailText, TailUrl, ForumServer, CacheLimit, QuietBegin, QuietEnd, Support, ErrorLogs }

/** 设置页共用 [HiSolidTopBar] 的背景、底线与回顶行为。 */
@Composable
internal fun SettingsSolidTopBar(
    title: String,
    scrolled: Boolean,
    showBack: Boolean,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    trailingAction: (@Composable RowScope.() -> Unit)? = null,
) {
    val sidebarMenu = LocalRootSidebarMenuSpec.current
    val showSidebarMenu = !showBack && sidebarMenu != null
    HiSolidTopBar(
        title = title,
        isScrolled = scrolled,
        modifier = modifier,
        showBack = showBack,
        onBack = onBack,
        includeTopInset = !LocalSettingsInBottomSheet.current,
        leadingAction = if (showSidebarMenu) {
            { RootSidebarMenuButton(onClick = sidebarMenu.onOpenSidebar, unreadCount = sidebarMenu.unreadCount) }
        } else null,
        titleHorizontalPadding = if ((showBack && onBack != null) || showSidebarMenu) 4.dp else 0.dp,
        endPadding = if (trailingAction != null || (showBack && onBack != null)) 4.dp else 16.dp,
        trailingAction = trailingAction,
    )
}

@Composable
internal fun HiExpandableSection(visible: Boolean, content: @Composable () -> Unit) {
    val instant = HiTheme.isReducedMotion
    AnimatedVisibility(
        visible = visible,
        enter = if (instant) EnterTransition.None else hiExpandVertically(HiMotion.spatialDefault(), expandFrom = Alignment.Top) + hiFadeIn(),
        exit = if (instant) ExitTransition.None else hiShrinkVertically(HiMotion.exit(HiMotion.spatialDefault()), shrinkTowards = Alignment.Top) + hiFadeOut(),
    ) { content() }
}

/** 设置主目录页（首行独立账号入口，单栏点进二级详情，宽屏/铰链作为分组栏常显并高亮当前组，零毛玻璃）。 */
@Composable
fun SettingsGroupsPane(
    selectedGroup: SettingsGroup,
    isSidebar: Boolean,
    showBack: Boolean,
    onBack: (() -> Unit)?,
    onSelectGroup: (SettingsGroup) -> Unit,
    contentPadding: PaddingValues,
    listState: LazyListState = rememberLazyListState(),
    highlightSelected: Boolean = isSidebar,
    account: SavedAccount? = null,
    accountAvatarUrl: String? = null,
    onAccountClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    var showHelp by rememberSaveable { mutableStateOf(false) }
    val bgColor = if (HiTheme.isReducedMotion) cs.surface else animateColorAsState(cs.surface, HiMotion.effectsSlow(), label = "SettingsGroupsBg").value
    val scrolled by remember(listState) { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 } }

    Column(modifier.fillMaxSize().background(bgColor)) {
        SettingsSolidTopBar(stringResource(R.string.settings_title), scrolled, showBack, onBack) {
            TextButton(onClick = { showHelp = true }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text(stringResource(R.string.settings_help_action), color = cs.contentAccentOn(cs.surface))
            }
        }
        LazyColumn(state = listState, contentPadding = PaddingValues(top = 8.dp, bottom = contentPadding.calculateBottomPadding() + 16.dp), modifier = Modifier.weight(1f).fillMaxWidth()) {
            item(key = "settings_account_entry") {
                SettingsAccountEntryRow(
                    account = account,
                    avatarUrl = accountAvatarUrl,
                    highlightSelected = highlightSelected,
                    onClick = onAccountClick,
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    color = cs.outlineVariant.copy(alpha = 0.5f),
                    thickness = 0.5.dp,
                )
            }
            items(SettingsGroup.entries, key = { it.name }) { group ->
                val selected = highlightSelected && group == selectedGroup
                val eInkMode = HiTheme.state.eInkMode
                val itemShape = if (highlightSelected) HiShapeTokens.Medium else HiShapeTokens.Small
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = if (highlightSelected) 8.dp else 0.dp, vertical = 2.dp)
                        .clip(itemShape)
                        .background(if (selected && !eInkMode) cs.secondaryContainer else Color.Transparent)
                        .then(
                            if (selected && eInkMode) Modifier.border(1.25.dp, HiEInkTokens.InkBlack, itemShape)
                            else Modifier,
                        )
                        .defaultMinSize(minHeight = 56.dp)
                        .clickable(remember { MutableInteractionSource() }, hiListItemPressIndication()) { onSelectGroup(group) }
                        .semantics { if (highlightSelected) this.selected = selected }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Icon(
                        settingsGroupIcon(group), null,
                        tint = if (selected) cs.identityAccentOn(cs.secondaryContainer, icon = true) else cs.onSurfaceVariant,
                        modifier = Modifier.size(22.dp).accentBacking(selected, cs.secondaryContainer),
                    )
                    Text(
                        settingsGroupTitle(group),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else MaterialTheme.typography.titleMedium.fontWeight,
                        ),
                        color = if (selected) cs.identityAccentOn(cs.secondaryContainer) else cs.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    if (!highlightSelected) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
    if (showHelp) {
        AboutAssetDocumentDialog(AboutAssetDocument.Help, onDismiss = { showHelp = false })
    }
}

@Composable
internal fun UserAvatarCircle(
    avatarUrl: String?,
    displayName: String,
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp = 32.dp,
    fallbackIcon: ImageVector = Icons.Rounded.Person,
) {
    val cs = MaterialTheme.colorScheme
    val trimmed = displayName.trim().takeIf { it.isNotEmpty() }
    val initial = trimmed?.take(1)?.uppercase()
    Box(
        modifier = modifier
            .size(size)
            .clip(HiShapeTokens.Full)
            .background(if (trimmed != null) cs.primaryContainer else cs.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.fillMaxSize().clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            if (!initial.isNullOrEmpty()) {
                Text(
                    text = initial,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onPrimaryContainer,
                    maxLines = 1,
                    softWrap = false,
                )
            } else {
                Icon(fallbackIcon, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(size * 0.6f))
            }
            AccountAvatarImage(avatarUrl = if (trimmed != null) avatarUrl else null, size = size)
        }
    }
}

@Composable
private fun SettingsAccountEntryRow(
    account: SavedAccount?,
    avatarUrl: String?,
    highlightSelected: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val username = account?.username?.trim()?.takeIf { it.isNotEmpty() }
    val displayName = username ?: stringResource(R.string.shell_sidebar_login)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = if (highlightSelected) 8.dp else 0.dp, vertical = 2.dp)
            .clip(if (highlightSelected) HiShapeTokens.Medium else HiShapeTokens.Small)
            .defaultMinSize(minHeight = 56.dp)
            .clickable(remember { MutableInteractionSource() }, hiListItemPressIndication(), role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        UserAvatarCircle(
            avatarUrl = if (username != null) avatarUrl else null,
            displayName = username.orEmpty(),
            size = 32.dp,
        )
        Text(
            text = displayName,
            style = MaterialTheme.typography.titleMedium,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}

/** 设置详情页（含管理版块、黑名单下钻子页，主题切换与旋转均保留滚动位置与未提交文本）。 */
@Composable
fun SettingsDetailPane(
    group: SettingsGroup,
    viewModel: SettingsViewModel,
    onOpenSystemNotificationSettings: () -> Boolean,
    showBack: Boolean,
    onBack: (() -> Unit)?,
    externalLinkOpener: ExternalLinkOpener,
    blacklistContent: @Composable (onBack: () -> Unit, contentPadding: PaddingValues) -> Unit,
    contentPadding: PaddingValues,
    isDynamicColorSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
    appVersionName: String = BuildConfig.VERSION_NAME,
    updateState: UpdateState = UpdateState.Idle,
    onCheckForUpdates: () -> Unit = {},
    onOpenUserProfile: ((uid: String, username: String) -> Unit)? = null,
    friendsContent: (@Composable (onBack: () -> Unit, contentPadding: PaddingValues) -> Unit)? = null,
    followingContent: (@Composable (onBack: () -> Unit, contentPadding: PaddingValues) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var subPage by rememberSaveable(group) { mutableStateOf<SettingsSubPage?>(null) }
    BackHandler(enabled = subPage != null) { subPage = null }
    when (subPage) {
        SettingsSubPage.ManageForums -> { ManageForumsScreen(uiState.settings.followedForums, viewModel::addFollowedForum, viewModel::removeFollowedForum, viewModel::moveFollowedForum, { subPage = null }, contentPadding, modifier, uiState.forumAccess); return }
        SettingsSubPage.Remarks -> {
            RemarksScreen(
                back = { subPage = null },
                padding = contentPadding,
                modifier = modifier,
                forumServer = uiState.settings.forumServer,
                onOpenUserProfile = onOpenUserProfile,
            )
            return
        }
        SettingsSubPage.Blacklist -> { blacklistContent({ subPage = null }, contentPadding); return }
        SettingsSubPage.Friends -> { friendsContent?.invoke({ subPage = null }, contentPadding); return }
        SettingsSubPage.Following -> { followingContent?.invoke({ subPage = null }, contentPadding); return }
        null -> Unit
    }

    val cs = MaterialTheme.colorScheme
    val bgColor = if (HiTheme.isReducedMotion) cs.surface else animateColorAsState(cs.surface, HiMotion.effectsSlow(), label = "SettingsDetailBg").value
    val snackbar = LocalPaneSnackbarController.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resources = LocalResources.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestViewModel by rememberUpdatedState(viewModel)
    val latestSettings by rememberUpdatedState(uiState.settings)
    var hasSystemNotificationPermission by remember(context) { mutableStateOf(canPostNotifications(context)) }
    var notificationPermissionDenied by rememberSaveable { mutableStateOf(false) }
    var pendingEnableNotificationsAfterSettings by rememberSaveable { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val hasNow = canPostNotifications(context)
                hasSystemNotificationPermission = hasNow
                if (hasNow) {
                    notificationPermissionDenied = false
                    if (pendingEnableNotificationsAfterSettings) {
                        pendingEnableNotificationsAfterSettings = false
                        latestViewModel.setNotificationsEnabled(true)
                    }
                } else if (pendingEnableNotificationsAfterSettings || latestSettings.notificationsEnabled) {
                    pendingEnableNotificationsAfterSettings = false
                    notificationPermissionDenied = true
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val notificationPermissionLauncher = if (LocalActivityResultRegistryOwner.current != null) {
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            hasSystemNotificationPermission = canPostNotifications(context)
            if (hasSystemNotificationPermission) {
                notificationPermissionDenied = false
                pendingEnableNotificationsAfterSettings = false
                latestViewModel.setNotificationsEnabled(true)
            } else {
                notificationPermissionDenied = true
                pendingEnableNotificationsAfterSettings = false
                latestViewModel.setNotificationsEnabled(false)
            }
        }
    } else {
        null
    }
    val effectiveNotificationsChecked = uiState.settings.notificationsEnabled && hasSystemNotificationPermission
    val onToggleNotifications: (Boolean) -> Unit = { enabled ->
        if (!enabled) {
            notificationPermissionDenied = false
            pendingEnableNotificationsAfterSettings = false
            viewModel.setNotificationsEnabled(false)
        } else {
            val hasNow = canPostNotifications(context)
            hasSystemNotificationPermission = hasNow
            when {
                hasNow -> {
                    notificationPermissionDenied = false
                    pendingEnableNotificationsAfterSettings = false
                    viewModel.setNotificationsEnabled(true)
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    !hasNotificationPermission(context) && notificationPermissionLauncher != null -> {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                else -> {
                    notificationPermissionDenied = true
                    pendingEnableNotificationsAfterSettings = false
                    viewModel.setNotificationsEnabled(false)
                }
            }
        }
    }
    var activeDialog by rememberSaveable(group) { mutableStateOf<SettingsDialogKind?>(null) }
    var activeAboutDocument by rememberSaveable(group) { mutableStateOf<AboutAssetDocument?>(null) }
    val groupListStates = SettingsGroup.entries.associateWith { g -> key(g) { rememberLazyListState() } }
    val activeListState = groupListStates.getValue(group)
    val scrolled by remember(activeListState) { derivedStateOf { activeListState.firstVisibleItemIndex > 0 || activeListState.firstVisibleItemScrollOffset > 0 } }

    val clearedFmt = stringResource(R.string.settings_cache_cleared)
    val logsEmptyMsg = stringResource(R.string.settings_error_logs_empty)
    val releasePageNoBrowserMsg = stringResource(R.string.routing_error_no_browser)
    val logsTitle = stringResource(R.string.settings_error_logs_title)
    fun showContentSnackbar(msg: String) { scope.launch { snackbar.show(msg, PaneSnackbarTarget.ContentArea) } }
    fun openNotificationSettings(enableOnReturn: Boolean) {
        if (onOpenSystemNotificationSettings()) {
            pendingEnableNotificationsAfterSettings = enableOnReturn
        } else {
            showContentSnackbar(resources.getString(R.string.settings_notification_settings_failed))
        }
    }
    fun withLogs(onNonEmpty: (String) -> Unit) = viewModel.loadErrorLogs { safe -> if (safe.isBlank()) showContentSnackbar(logsEmptyMsg) else onNonEmpty(safe) }

    Column(modifier.fillMaxSize().background(bgColor), horizontalAlignment = Alignment.CenterHorizontally) {
        SettingsSolidTopBar(settingsGroupTitle(group), scrolled, showBack, onBack)
        HiAnimatedContent(
            targetState = group,
            transitionSpec = { (hiFadeIn() togetherWith hiFadeOut()).using(null) },
            label = "SettingsGroupDetail",
            modifier = Modifier.weight(1f).widthIn(max = 680.dp).fillMaxWidth(),
        ) { targetGroup ->
            LazyColumn(
                state = groupListStates.getValue(targetGroup),
                contentPadding = PaddingValues(top = 8.dp, bottom = contentPadding.calculateBottomPadding() + 24.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                when (targetGroup) {
                    SettingsGroup.Appearance -> appearanceItems(
                        settings = uiState.settings,
                        isDynamicColorSupported = isDynamicColorSupported,
                        vm = viewModel,
                    )
                    SettingsGroup.PageLayout -> pageLayoutItems(
                        settings = uiState.settings,
                        vm = viewModel,
                        autoSwitchedLandscapeForThreePane = uiState.autoSwitchedLandscapeForThreePane,
                    )
                    SettingsGroup.Typography -> typographyItems(
                        settings = uiState.settings,
                        vm = viewModel,
                    )
                    SettingsGroup.EInk -> item("eink") {
                        EInkSettings(uiState.settings, viewModel)
                    }
                    SettingsGroup.ReadingAndInteraction -> readingAndInteractionItems(
                        settings = uiState.settings,
                        vm = viewModel,
                    )
                    SettingsGroup.ForumAndPost -> forumAndPostItems(
                        uiState.settings, viewModel,
                        onOpenManageForums = { subPage = SettingsSubPage.ManageForums },
                        onEditTailText = { activeDialog = SettingsDialogKind.TailText },
                        onEditTailUrl = { activeDialog = SettingsDialogKind.TailUrl },
                    )
                    SettingsGroup.UsersAndFilter -> usersAndFilterItems(
                        settings = uiState.settings,
                        vm = viewModel,
                        onOpenBlacklist = { subPage = SettingsSubPage.Blacklist },
                        onOpenRemarks = { subPage = SettingsSubPage.Remarks },
                        onOpenFriends = if (friendsContent != null) ({ subPage = SettingsSubPage.Friends }) else null,
                        onOpenFollowing = if (followingContent != null) ({ subPage = SettingsSubPage.Following }) else null,
                    )
                    SettingsGroup.Notification -> notificationItems(
                        settings = uiState.settings,
                        notificationsChecked = effectiveNotificationsChecked,
                        vm = viewModel,
                        onToggleNotifications = onToggleNotifications,
                        notificationPermissionDenied = notificationPermissionDenied,
                        onOpenPermissionSettings = { openNotificationSettings(enableOnReturn = true) },
                        onOpenSystemNotificationSettings = { openNotificationSettings(enableOnReturn = false) },
                        onPickBegin = { activeDialog = SettingsDialogKind.QuietBegin },
                        onPickEnd = { activeDialog = SettingsDialogKind.QuietEnd },
                    )
                    SettingsGroup.NetworkAndDns -> item("network") {
                        val settings = uiState.settings
                        Column {
                            ForumResponseIndicator()
                            SettingsSectionHeader(stringResource(R.string.settings_section_connection), showTopDivider = false)
                            ConnectionSettings(settings, viewModel)
                            SettingsSectionHeader(stringResource(R.string.settings_doh_title), showTopDivider = true)
                            val saveError = stringResource(R.string.settings_doh_write_failed)
                            DohSettingsBlock(settings, onChange = { value ->
                                viewModel.setDoh(value, settings.forumServer) { showContentSnackbar(saveError) }
                            })
                            SettingsSectionHeader(stringResource(R.string.settings_section_site_address), showTopDivider = true)
                            ClickableSettingRow(
                                stringResource(R.string.settings_forum_server_title), settings.forumServer,
                                summaryMaxLines = 2, showChevron = true,
                            ) { activeDialog = SettingsDialogKind.ForumServer }
                        }
                    }
                    SettingsGroup.NetworkAndCache -> imageAndStorageItems(
                        uiState, viewModel, { activeDialog = SettingsDialogKind.CacheLimit },
                        onClearImageCache = { viewModel.clearImageCache { showContentSnackbar(String.format(clearedFmt, it)) } },
                        onClearWebCache = { viewModel.clearWebCache { showContentSnackbar(String.format(clearedFmt, it)) } },
                    )
                    SettingsGroup.About -> aboutItems(
                        appVersionName = appVersionName,
                        updateState = updateState,
                        onCheckForUpdates = onCheckForUpdates,
                        onOpenGuides = {
                            if (!externalLinkOpener.open(GITHUB_GUIDES_URL)) showContentSnackbar(releasePageNoBrowserMsg)
                        },
                        onOpenReleasePage = {
                            if (!externalLinkOpener.open(GITHUB_RELEASES_LATEST_URL)) showContentSnackbar(releasePageNoBrowserMsg)
                        },
                        onOpenDocument = { activeAboutDocument = it },
                        onSupport = { activeDialog = SettingsDialogKind.Support },
                        onViewLogs = { activeDialog = SettingsDialogKind.ErrorLogs; viewModel.loadErrorLogs(null) },
                        onCopyLogs = {
                            withLogs { logs ->
                                val copied = copyPlainTextToClipboard(context, logsTitle, logs)
                                showContentSnackbar(resources.getString(if (copied) R.string.settings_copied_content else R.string.settings_copy_failed))
                            }
                        },
                        onShareLogs = {
                            withLogs { logs ->
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, logsTitle)
                                    putExtra(Intent.EXTRA_TEXT, logs)
                                }
                                runCatching {
                                    context.startActivity(Intent.createChooser(send, logsTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                }.onFailure { showContentSnackbar(resources.getString(R.string.settings_share_failed)) }
                            }
                        },
                    )
                }
            }
        }
    }
    SettingsActiveDialogHost(activeDialog, uiState, viewModel) { activeDialog = null }
    activeAboutDocument?.let { doc ->
        AboutAssetDocumentDialog(document = doc, onDismiss = { activeAboutDocument = null })
    }
}

private fun LazyListScope.appearanceItems(
    settings: AppSettings,
    isDynamicColorSupported: Boolean,
    vm: SettingsViewModel,
) {
    item("appearance_content") {
        Column(Modifier.fillMaxWidth()) {
            val eInkMode = HiTheme.state.eInkMode
            SettingsSectionHeader(stringResource(R.string.settings_section_theme_colors), showTopDivider = false)
            if (eInkMode) {
                Surface(
                    shape = HiShapeTokens.Medium,
                    color = HiEInkTokens.PaperWhite,
                    border = BorderStroke(1.dp, HiEInkTokens.WireframeBorder),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.settings_eink_color_override_notice),
                        style = MaterialTheme.typography.bodySmall,
                        color = HiEInkTokens.InkBlack,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            } else {
                ThemeModeSelectorBlock(settings.themeMode, vm::setThemeMode)
                SegmentedSettingBlock(
                    stringResource(R.string.settings_dark_background_title),
                    darkBackgroundOptions.map { (bg, label) -> bg to stringResource(label) },
                    settings.darkBackground, vm::setDarkBackground,
                )
                SegmentedSettingBlock(
                    stringResource(R.string.settings_light_background_title),
                    lightBackgroundOptions.map { (bg, label) ->
                        bg to stringResource(if (bg == LightBackground.NG_CLASSIC) R.string.settings_light_background_classic_short else label)
                    },
                    settings.lightBackground, vm::setLightBackground,
                )
                ThemeSeedSelectorBlock(settings.themeSeed, isDynamicColorSupported, vm::setThemeSeed)
                SwitchSettingRow(
                    stringResource(R.string.settings_nav_bar_tinted_title),
                    stringResource(R.string.settings_nav_bar_tinted_summary),
                    settings.navBarTinted,
                    vm::setNavBarTinted,
                )
            }
            AppIconSelectorBlock()

            SettingsSectionHeader(stringResource(R.string.settings_section_list_interaction), showTopDivider = true)
            SegmentedSettingBlock(
                stringResource(R.string.settings_thread_list_order_title),
                listOf(
                    ThreadListOrder.AUTHOR_TOP to stringResource(R.string.settings_thread_list_order_author_top),
                    ThreadListOrder.TITLE_TOP to stringResource(R.string.settings_thread_list_order_title_top),
                ),
                settings.threadListOrder, vm::setThreadListOrder,
            )
            SegmentedSettingBlock(
                stringResource(R.string.settings_thread_list_time_title),
                listOf(
                    ThreadListTime.LAST_REPLY to stringResource(R.string.settings_thread_list_time_last_reply),
                    ThreadListTime.CREATED to stringResource(R.string.settings_thread_list_time_created),
                ),
                settings.threadListTime, vm::setThreadListTime,
                summary = stringResource(R.string.settings_thread_list_time_summary),
            )
            SwitchSettingRow(
                stringResource(R.string.settings_show_today_title),
                stringResource(R.string.settings_show_today_summary),
                settings.showTodayInThreadList, vm::setShowTodayInThreadList,
            )
            SegmentedSettingBlock(
                stringResource(R.string.settings_thread_list_layout_title),
                listOf(
                    ThreadListLayout.STANDARD to stringResource(R.string.settings_thread_list_layout_standard),
                    ThreadListLayout.AVATAR to stringResource(R.string.settings_thread_list_layout_avatar),
                ),
                settings.threadListLayout, vm::setThreadListLayout,
                summary = stringResource(R.string.settings_thread_list_layout_summary),
            )
            if (!HiTheme.state.pureBlack && !eInkMode) {
                SwitchSettingRow(
                    stringResource(R.string.settings_thread_list_zebra_title),
                    stringResource(R.string.settings_thread_list_zebra_summary),
                    settings.threadListZebra,
                    vm::setThreadListZebra,
                )
            }
            SwitchSettingRow(
                stringResource(R.string.settings_show_avatars_title),
                stringResource(R.string.settings_show_avatars_summary),
                settings.showAvatars,
                vm::setShowAvatars,
            )
        }
    }
}

@Composable
private fun EInkSettings(settings: AppSettings, vm: SettingsViewModel) {
    Column(Modifier.fillMaxWidth()) {
        SwitchSettingRow(
            stringResource(R.string.settings_eink_mode_title),
            stringResource(R.string.settings_eink_mode_summary),
            settings.eInkModeEnabled,
            vm::setEInkModeEnabled,
        )
        SwitchSettingRow(
            stringResource(R.string.settings_eink_bold_title),
            stringResource(R.string.settings_eink_bold_summary),
            settings.eInkBoldText,
            vm::setEInkBoldText,
        )
        SettingsSectionHeader(stringResource(R.string.settings_eink_paging), showTopDivider = true)
        PagingSettings(settings, vm)
        val hasPaging = settings.swipePagingMode != SwipePagingMode.OFF ||
            settings.volumeKeyPagingEnabled || settings.floatingPagingEnabled
        SwitchSettingRow(
            stringResource(R.string.settings_eink_guide_title),
            stringResource(if (hasPaging) R.string.settings_eink_guide_summary else R.string.settings_eink_guide_inactive),
            settings.eInkReadingGuide,
            vm::setEInkReadingGuide,
            leading = {
                val ink = MaterialTheme.colorScheme.onSurface
                Canvas(Modifier.size(40.dp)) {
                    val inset = 9.dp.toPx()
                    for (row in 0..4) {
                        val y = (5 + row * 7).dp.toPx()
                        drawLine(ink, Offset(inset, y), Offset(size.width - inset, y), 1.6.dp.toPx())
                    }
                    drawReadingGuide(15.5.dp.toPx(), ink, scale = 0.68f)
                }
            },
        )
        PostImageQualitySetting(settings.postImageQuality, vm, fromInkSettings = true)
        if (settings.eInkModeEnabled) {
            Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { LiveTypographyPreviewCanvas() }
        }
    }
}

@Composable
private fun PagingSettings(settings: AppSettings, vm: SettingsViewModel) {
    SegmentedSettingBlock(
        title = stringResource(R.string.settings_swipe_paging_title),
        options = listOf(
            SwipePagingMode.OFF to stringResource(R.string.settings_swipe_paging_off),
            SwipePagingMode.EINK_ONLY to stringResource(R.string.settings_swipe_paging_eink),
            SwipePagingMode.ALWAYS to stringResource(R.string.settings_swipe_paging_always),
        ),
        selected = settings.swipePagingMode,
        onSelect = { if (it != settings.swipePagingMode) vm.setSwipePagingMode(it) },
        summary = stringResource(R.string.settings_swipe_paging_summary),
    )
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PagingGesture(R.drawable.ic_paging_one, R.string.settings_swipe_single, R.string.settings_swipe_single_hint)
        PagingGesture(R.drawable.ic_paging_two, R.string.settings_swipe_pair, R.string.settings_swipe_pair_hint)
    }
    SwitchSettingRow(
        stringResource(R.string.settings_volume_key_paging_title),
        stringResource(
            if (settings.reverseVolumePaging) R.string.settings_volume_reverse_summary
            else R.string.settings_volume_key_paging_summary,
        ),
        settings.volumeKeyPagingEnabled,
        vm::setVolumeKeyPagingEnabled,
    )
    if (settings.volumeKeyPagingEnabled) {
        SwitchSettingRow(
            stringResource(R.string.settings_volume_reverse),
            null,
            settings.reverseVolumePaging,
            vm::setReverseVolumePaging,
        )
    }
    SwitchSettingRow(
        stringResource(R.string.settings_floating_paging_title),
        stringResource(R.string.settings_floating_paging_summary),
        settings.floatingPagingEnabled,
        vm::setFloatingPagingEnabled,
    )
}

@Composable
private fun PagingGesture(icon: Int, title: Int, hint: Int) {
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val cs = MaterialTheme.colorScheme
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(40.dp), tint = cs.onSurface)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
            Text(stringResource(hint), style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
        }
    }
}

private fun LazyListScope.readingAndInteractionItems(
    settings: AppSettings,
    vm: SettingsViewModel,
) {
    item("reading_and_interaction_content") {
        Column(Modifier.fillMaxWidth()) {
            SettingsSectionHeader(stringResource(R.string.settings_section_paging_feedback), showTopDivider = false)
            SwitchSettingRow(
                stringResource(R.string.settings_floating_refresh_title),
                stringResource(R.string.settings_floating_refresh_summary),
                settings.floatingRefreshEnabled,
                vm::setFloatingRefreshEnabled,
            )
            PagingSettings(settings, vm)
            var showButtons by remember { mutableStateOf(false) }
            ClickableSettingRow(
                stringResource(R.string.settings_floating_buttons_style_title),
                if (HiTheme.state.eInkMode) {
                    stringResource(R.string.reader_button_summary_ink, settings.floatingControlScalePercent, settings.threadToolbarGapDp)
                } else {
                    stringResource(
                        R.string.reader_button_summary, settings.floatingControlScalePercent,
                        settings.floatingControlTransparencyPercent, settings.threadToolbarGapDp,
                    )
                },
                showChevron = true, onClick = { showButtons = true },
            )
            if (showButtons) {
                val controller = LocalReadingTypographyController.current ?: rememberSettingsTypographyController(settings, vm)
                ReadingTypographySheet(controller, onDismiss = { showButtons = false }, startWithButtons = true)
            }
            val context = LocalContext.current
            val autoRemoveReadLater by ReadLaterStore.autoRemoveOnOpen.collectAsStateWithLifecycle()
            SwitchSettingRow(
                stringResource(R.string.settings_later_auto_remove_title),
                stringResource(R.string.settings_later_auto_remove_summary),
                autoRemoveReadLater,
                onCheckedChange = { ReadLaterStore.setAutoRemoveOnOpen(context, it) },
            )

            SettingsSectionHeader(stringResource(R.string.settings_section_nav_gestures), showTopDivider = true)
            SwitchSettingRow(
                stringResource(R.string.settings_auto_hide_top_bar_title),
                stringResource(R.string.settings_auto_hide_top_bar_summary),
                settings.autoHideTopBarOnScroll,
                vm::setAutoHideTopBarOnScroll,
            )
            SwitchSettingRow(
                stringResource(R.string.settings_refresh_on_forum_switch_title),
                stringResource(R.string.settings_refresh_on_forum_switch_summary),
                settings.refreshOnForumSwitch,
                vm::setRefreshOnForumSwitch,
            )
            SegmentedSettingBlock(
                stringResource(R.string.settings_thread_long_press_title),
                listOf(
                    ThreadLongPressAction.PREVIEW to stringResource(R.string.forum_peek_preview_action),
                    ThreadLongPressAction.LAST_PAGE to stringResource(R.string.forum_peek_open_last_page),
                ),
                settings.threadLongPressAction,
                vm::setThreadLongPressAction,
                summary = stringResource(R.string.settings_thread_long_press_summary),
            )
            SwitchSettingRow(stringResource(R.string.settings_swipe_back_title), stringResource(R.string.settings_swipe_back_summary), settings.swipeBackEnabled, vm::setSwipeBackEnabled)

            SettingsSectionHeader(stringResource(R.string.settings_section_feedback), showTopDivider = true)
            FeedbackSettings(settings, vm)

            SettingsSectionHeader(stringResource(R.string.settings_section_media_links), showTopDivider = true)
            SwitchSettingRow(
                stringResource(R.string.settings_open_links_in_app_title),
                stringResource(R.string.settings_open_links_in_app_summary),
                settings.openLinksInApp,
                vm::setOpenLinksInApp,
            )
            SwitchSettingRow(
                stringResource(R.string.settings_video_card_title),
                stringResource(R.string.settings_video_card_summary),
                settings.videoCardEnabled,
                vm::setVideoCardEnabled,
            )
        }
    }
}

@Composable
private fun FeedbackSettings(settings: AppSettings, vm: SettingsViewModel) {
    val hapticsView = LocalView.current
    SegmentedSettingBlock(
        stringResource(R.string.settings_haptics_title),
        listOf(
            HapticFeedbackLevel.OFF to stringResource(R.string.settings_haptics_off),
            HapticFeedbackLevel.LIGHT to stringResource(R.string.settings_haptics_light),
            HapticFeedbackLevel.STANDARD to stringResource(R.string.settings_haptics_standard),
        ),
        settings.hapticFeedbackLevel,
        onSelect = { level ->
            performHapticLevelPreview(hapticsView, level)
            vm.setHapticFeedbackLevel(level)
        },
        hapticOnSelect = false,
    )
    var expanded by rememberSaveable { mutableStateOf(false) }
    val total = HapticAction.entries.size
    val summary = if (settings.hapticFeedbackLevel == HapticFeedbackLevel.OFF) {
        stringResource(R.string.settings_haptics_paused)
    } else {
        stringResource(R.string.settings_haptics_count, total - settings.disabledHaptics.size, total)
    }
    ClickableSettingRow(
        stringResource(R.string.settings_haptics_scenarios), summary,
        trailing = {
            Icon(
                if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                stringResource(if (expanded) R.string.settings_haptics_collapse else R.string.settings_haptics_expand),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    ) { expanded = !expanded }
    HiExpandableSection(expanded) {
        Column(Modifier.padding(start = 12.dp)) {
            HapticAction.entries.forEach { action ->
                val title = when (action) {
                    HapticAction.OPEN_THREAD -> R.string.settings_haptics_open_thread
                    HapticAction.SWITCH_FORUM -> R.string.settings_haptics_switch_forum
                    HapticAction.SWITCH_TAB -> R.string.settings_haptics_switch_tab
                    HapticAction.READING -> R.string.settings_haptics_reading
                    HapticAction.LONG_PRESS -> R.string.settings_haptics_long_press
                    HapticAction.CONTROLS -> R.string.settings_haptics_controls
                }
                SwitchSettingRow(stringResource(title), null, action !in settings.disabledHaptics, { enabled ->
                    vm.setHapticActionEnabled(action, enabled)
                }, vibrate = false)
            }
        }
    }
    SwitchSettingRow(
        stringResource(R.string.settings_animations_title), stringResource(R.string.settings_animations_summary),
        settings.animationsEnabled, vm::setAnimationsEnabled,
    )
}

private fun LazyListScope.forumAndPostItems(
    settings: AppSettings,
    vm: SettingsViewModel,
    onOpenManageForums: () -> Unit,
    onEditTailText: () -> Unit,
    onEditTailUrl: () -> Unit,
) {
    item("section_forums_posting") {
        SettingsSectionHeader(stringResource(R.string.settings_section_forums_posting), showTopDivider = false)
    }
    item("manage_forums") {
        val summary = remember(settings.followedForums) { ForumMetadataRegistry.resolveAll(settings.followedForums).joinToString("、") { it.fullName } }
        ClickableSettingRow(stringResource(R.string.settings_manage_forums_title), summary.ifBlank { null }, summaryMaxLines = 2, showChevron = true, onClick = onOpenManageForums)
    }
    item("show_sticky") {
        SwitchSettingRow(
            stringResource(R.string.settings_show_sticky_title),
            stringResource(R.string.settings_show_sticky_summary),
            settings.showStickyThreads,
            vm::setShowStickyThreads,
        )
    }
    item("tail") {
        Column(Modifier.fillMaxWidth()) {
            SwitchSettingRow(stringResource(R.string.settings_tail_title), stringResource(R.string.settings_tail_summary), settings.tailEnabled, vm::setTailEnabled)
            HiExpandableSection(settings.tailEnabled) {
                Column(Modifier.fillMaxWidth().padding(start = 16.dp)) {
                    val needsText = settings.tailText.isBlank()
                    ClickableSettingRow(
                        stringResource(R.string.settings_tail_text_title),
                        if (needsText) stringResource(R.string.settings_tail_text_required) else settings.tailText,
                        summaryMaxLines = if (needsText) Int.MAX_VALUE else 2,
                        onClick = onEditTailText,
                    )
                    ClickableSettingRow(stringResource(R.string.settings_tail_url_title), settings.tailUrl, summaryMaxLines = 2, onClick = onEditTailUrl)
                }
            }
        }
    }
}

private fun LazyListScope.usersAndFilterItems(
    settings: AppSettings,
    vm: SettingsViewModel,
    onOpenBlacklist: () -> Unit,
    onOpenRemarks: () -> Unit,
    onOpenFriends: (() -> Unit)? = null,
    onOpenFollowing: (() -> Unit)? = null,
) {
    item("section_users_filtering") {
        SettingsSectionHeader(stringResource(R.string.settings_section_users_filtering), showTopDivider = false)
    }
    item("remarks") {
        LocalRemarks.current?.let { remarks ->
            ClickableSettingRow(
                stringResource(R.string.remark_title),
                stringResource(R.string.remark_row_summary, remarks.items.size),
                showChevron = true,
                onClick = onOpenRemarks,
            )
        }
    }
    item("blacklist") {
        Column(Modifier.fillMaxWidth()) {
            ClickableSettingRow(
                stringResource(R.string.settings_blacklist_title),
                stringResource(R.string.settings_blacklist_summary),
                showChevron = true,
                onClick = onOpenBlacklist,
            )
            BlacklistModeSetting(settings.blacklistDisplayMode, vm::setBlacklistDisplayMode)
        }
    }
    if (onOpenFriends != null) {
        item("friends") {
            ClickableSettingRow(
                stringResource(R.string.settings_friends_title),
                stringResource(R.string.settings_friends_summary),
                showChevron = true,
                onClick = onOpenFriends,
            )
        }
    }
    if (onOpenFollowing != null) {
        item("following") {
            ClickableSettingRow(
                stringResource(R.string.settings_following_title),
                stringResource(R.string.settings_following_summary),
                showChevron = true,
                onClick = onOpenFollowing,
            )
        }
    }
}

@Composable
internal fun BlacklistModeSetting(mode: BlacklistDisplayMode, onSelect: (BlacklistDisplayMode) -> Unit) {
    SegmentedSettingBlock(
        stringResource(R.string.settings_blacklist_mode_title),
        listOf(
            BlacklistDisplayMode.HIDE to stringResource(R.string.settings_blacklist_mode_hide),
            BlacklistDisplayMode.MARK to stringResource(R.string.settings_blacklist_mode_mark),
        ),
        mode,
        onSelect,
        summary = stringResource(
            when (mode) {
                BlacklistDisplayMode.HIDE -> R.string.settings_blacklist_mode_hide_summary
                BlacklistDisplayMode.MARK -> R.string.settings_blacklist_mode_mark_summary
            },
        ),
    )
}

private fun LazyListScope.notificationItems(
    settings: AppSettings,
    notificationsChecked: Boolean,
    vm: SettingsViewModel,
    onToggleNotifications: (Boolean) -> Unit,
    notificationPermissionDenied: Boolean,
    onOpenPermissionSettings: () -> Unit,
    onOpenSystemNotificationSettings: () -> Unit,
    onPickBegin: () -> Unit,
    onPickEnd: () -> Unit,
) {
    item("notifications_enabled") {
        Column(Modifier.fillMaxWidth()) {
            SwitchSettingRow(stringResource(R.string.settings_notifications_title), stringResource(R.string.settings_notifications_summary), notificationsChecked, onToggleNotifications)
            HiExpandableSection(notificationPermissionDenied) {
                NotificationPermissionDeniedBanner(onOpenSettings = onOpenPermissionSettings)
            }
            HiExpandableSection(notificationsChecked) {
                SegmentedSettingBlock(
                    stringResource(R.string.settings_notification_poll_interval_title),
                    listOf(
                        15 to stringResource(R.string.settings_notification_poll_interval_15),
                        30 to stringResource(R.string.settings_notification_poll_interval_30),
                        60 to stringResource(R.string.settings_notification_poll_interval_60),
                    ),
                    settings.notificationPollIntervalMinutes,
                    vm::setNotificationPollIntervalMinutes,
                )
            }
        }
    }
    item("notification_sound") { ClickableSettingRow(stringResource(R.string.settings_notification_sound_title), stringResource(R.string.settings_notification_sound_summary), showChevron = true, onClick = onOpenSystemNotificationSettings) }
    item("quiet_hours") {
        Column(Modifier.fillMaxWidth()) {
            val sameTime = settings.silentBeginMinutes == settings.silentEndMinutes
            SwitchSettingRow(
                stringResource(R.string.settings_quiet_hours_title),
                stringResource(if (settings.silentModeEnabled && sameTime) R.string.settings_quiet_hours_inactive else R.string.settings_quiet_hours_summary),
                settings.silentModeEnabled,
                vm::setSilentModeEnabled,
            )
            HiExpandableSection(settings.silentModeEnabled) {
                Column(Modifier.fillMaxWidth().padding(start = 16.dp)) {
                    ClickableSettingRow(stringResource(R.string.settings_quiet_hours_begin), formatMinutesOfDay(settings.silentBeginMinutes), onClick = onPickBegin)
                    ClickableSettingRow(stringResource(R.string.settings_quiet_hours_end), formatMinutesOfDay(settings.silentEndMinutes), onClick = onPickEnd)
                }
            }
        }
    }
}

@Composable
private fun NotificationPermissionDeniedBanner(onOpenSettings: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    Surface(
        shape = HiShapeTokens.Medium,
        color = cs.surfaceContainerLow,
        border = hiTonalButtonBorder(HiTheme.state.eInkMode),
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_notification_permission_denied),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onOpenSettings,
                interactionSource = interaction,
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).hiPressScale(interaction),
            ) {
                Text(stringResource(R.string.settings_action_open_system_settings))
            }
        }
    }
}

@Composable
private fun PostImageQualitySetting(quality: PostImageQuality, vm: SettingsViewModel, fromInkSettings: Boolean = false) {
    val summary = stringResource(
        when (quality) {
            PostImageQuality.HIGH_PROGRESSIVE -> R.string.settings_post_image_high_summary
            PostImageQuality.WIFI_ONLY_HIGH -> R.string.settings_post_image_legacy_summary
            PostImageQuality.THUMB_ONLY -> R.string.settings_post_image_thumb_summary
            PostImageQuality.CLICK_TO_LOAD -> R.string.settings_post_image_click_summary
        },
    )
    SegmentedSettingBlock(
        stringResource(if (fromInkSettings) R.string.settings_eink_images else R.string.settings_post_image_quality_title),
        listOfNotNull(
            PostImageQuality.HIGH_PROGRESSIVE to stringResource(R.string.settings_post_image_quality_high),
            PostImageQuality.THUMB_ONLY to stringResource(R.string.settings_post_image_quality_thumb),
            PostImageQuality.CLICK_TO_LOAD to stringResource(R.string.settings_post_image_quality_click),
            // 仅在升级后仍沿用旧策略时显示，避免误选「自动高清」。
            if (quality == PostImageQuality.WIFI_ONLY_HIGH) {
                quality to stringResource(R.string.settings_post_image_quality_legacy)
            } else null,
        ),
        quality,
        vm::setPostImageQuality,
        summary = when {
            fromInkSettings -> stringResource(R.string.settings_eink_images_hint)
            quality == PostImageQuality.CLICK_TO_LOAD -> summary
            else -> stringResource(R.string.settings_data_saver_summary, summary)
        },
    )
}

private fun LazyListScope.imageAndStorageItems(
    uiState: SettingsUiState,
    vm: SettingsViewModel,
    onPickCacheLimit: () -> Unit,
    onClearImageCache: () -> Unit,
    onClearWebCache: () -> Unit,
) {
    item("section_loading_saver") {
        SettingsSectionHeader(stringResource(R.string.settings_section_loading_saver), showTopDivider = false)
    }
    item("post_image_quality") {
        PostImageQualitySetting(uiState.settings.postImageQuality, vm)
    }
    item("thread_prefetch") {
        val clickToLoad = uiState.settings.postImageQuality == PostImageQuality.CLICK_TO_LOAD
        SwitchSettingRow(
            stringResource(R.string.settings_thread_prefetch_title),
            stringResource(if (clickToLoad) R.string.settings_thread_prefetch_limited else R.string.settings_thread_prefetch_summary),
            uiState.settings.threadPrefetchEnabled,
            vm::setThreadPrefetchEnabled,
        )
    }
    item("section_cache_storage") {
        SettingsSectionHeader(stringResource(R.string.settings_section_cache_storage), showTopDivider = true)
    }
    item("image_cache_limit") { ClickableSettingRow(stringResource(R.string.settings_image_cache_limit_title), formatCacheLimitMb(uiState.settings.imageCacheLimitMb), onClick = onPickCacheLimit) }
    cacheClearRow("clear_image_cache", R.string.settings_clear_image_cache_title, uiState.isClearingImageCache, { stringResource(R.string.settings_cache_used, formatCacheSizeBytes(uiState.imageCacheSizeBytes)) }, onClearImageCache)
    cacheClearRow("clear_web_cache", R.string.settings_clear_web_cache_title, uiState.isClearingWebCache, { stringResource(R.string.settings_clear_web_cache_summary) }, onClearWebCache)
    item("restore_defaults") {
        val request = LocalRequestSettingsReset.current
        ClickableSettingRow(stringResource(R.string.settings_reset_all), null, onClick = request)
    }
}

internal val LocalRequestSettingsReset = androidx.compose.runtime.staticCompositionLocalOf<() -> Unit> { {} }

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun NetworkSettingsSheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        modifier = Modifier.hiSheetBorder(),
        shape = HiShapeTokens.Sheet,
        scrimColor = if (HiTheme.state.eInkMode) Color.Transparent else BottomSheetDefaults.ScrimColor,
        containerColor = MaterialTheme.colorScheme.surface,
        sheetMaxWidth = 600.dp,
    ) {
        CompositionLocalProvider(LocalSettingsInBottomSheet provides true) {
            Box(Modifier.fillMaxWidth().fillMaxHeight(0.88f)) { content() }
        }
    }
}

@Composable
private fun ConnectionSettings(settings: AppSettings, vm: SettingsViewModel) {
    SegmentedSettingBlock(
        stringResource(R.string.settings_auto_direct_connect_title),
        listOf(
            DirectConnectMode.SMART to stringResource(R.string.settings_connection_smart),
            DirectConnectMode.IPV4_ONLY to stringResource(R.string.settings_connection_ipv4),
            DirectConnectMode.SYSTEM to stringResource(R.string.settings_connection_system),
        ),
        settings.directConnectMode,
        vm::setDirectConnectMode,
        summary = stringResource(
            when (settings.directConnectMode) {
                DirectConnectMode.SMART -> R.string.settings_connection_smart_summary
                DirectConnectMode.IPV4_ONLY -> R.string.settings_connection_ipv4_summary
                DirectConnectMode.SYSTEM -> R.string.settings_connection_system_summary
            },
        ),
    )
}

private fun LazyListScope.cacheClearRow(key: String, titleRes: Int, clearing: Boolean, idleSummary: @Composable () -> String?, onClick: () -> Unit) {
    item(key) {
        ClickableSettingRow(
            title = stringResource(titleRes),
            summary = if (clearing) stringResource(R.string.settings_cache_clearing) else idleSummary(),
            enabled = !clearing,
            trailing = if (clearing) ({ HiLoadingSpinner(Modifier.size(20.dp), strokeWidth = 2.dp) }) else null,
            onClick = onClick,
        )
    }
}

private fun LazyListScope.aboutItems(
    appVersionName: String,
    updateState: UpdateState,
    onCheckForUpdates: () -> Unit,
    onOpenGuides: () -> Unit,
    onOpenReleasePage: () -> Unit,
    onOpenDocument: (AboutAssetDocument) -> Unit,
    onSupport: () -> Unit,
    onViewLogs: () -> Unit,
    onCopyLogs: () -> Unit,
    onShareLogs: () -> Unit,
) {
    item("version") { ClickableSettingRow(stringResource(R.string.settings_version_title), appVersionName, enabled = false, onClick = {}) }
    item("check_update") {
        val summary = when {
            updateState.preparingPackage -> stringResource(R.string.update_preparing)
            updateState is UpdateState.Checking -> stringResource(R.string.update_settings_checking)
            updateState is UpdateState.Downloading -> stringResource(R.string.update_dialog_downloading_title)
            updateState is UpdateState.NeedsInstallPermission -> stringResource(R.string.update_waiting_permission)
            updateState is UpdateState.ConfirmInstall -> stringResource(R.string.update_waiting_confirmation)
            updateState is UpdateState.Installing -> stringResource(R.string.update_installing)
            updateState is UpdateState.Incompatible -> stringResource(R.string.update_settings_incompatible)
            updateState is UpdateState.UpToDate -> stringResource(R.string.update_settings_up_to_date)
            updateState is UpdateState.Available -> stringResource(R.string.update_settings_available, updateState.manifest.versionName)
            updateState is UpdateState.Failed && updateState.failure == UpdateFailure.Check ->
                stringResource(R.string.update_settings_check_failed)
            else -> null
        }
        ClickableSettingRow(
            title = stringResource(R.string.update_settings_check_title),
            summary = summary,
            enabled = !updateState.busy,
            trailing = if (updateState is UpdateState.Checking) ({ HiLoadingSpinner(Modifier.size(20.dp), strokeWidth = 2.dp) }) else null,
            onClick = onCheckForUpdates,
        )
    }
    item("guides") {
        ClickableSettingRow(
            title = stringResource(R.string.settings_about_guides),
            summary = stringResource(R.string.settings_about_guides_summary),
            showChevron = true,
            onClick = onOpenGuides,
        )
    }
    item("release_page") { ClickableSettingRow(stringResource(R.string.settings_about_release_page), stringResource(R.string.settings_about_release_page_summary), showChevron = true, onClick = onOpenReleasePage) }
    item("release_notes") { ClickableSettingRow(stringResource(R.string.settings_about_release_notes), null, showChevron = true) { onOpenDocument(AboutAssetDocument.ReleaseNotes) } }
    item("feedback") {
        val actions = LocalFeedbackActions.current
        val colors = MaterialTheme.colorScheme
        ClickableSettingRow(
            title = stringResource(R.string.settings_about_feedback),
            summary = stringResource(R.string.settings_about_feedback_summary),
            enabled = actions != null,
            role = Role.Button,
            trailing = {
                HiCappedFontScale {
                    TextButton(
                        onClick = { actions?.viewThread?.invoke() },
                        enabled = actions != null,
                        colors = ButtonDefaults.textButtonColors(contentColor = colors.contentAccentOn(colors.surface)),
                    ) { Text(stringResource(R.string.settings_about_view_feedback)) }
                }
            },
            onClick = { actions?.reply?.invoke() },
        )
    }
    item("license") { ClickableSettingRow(stringResource(R.string.settings_about_license), null, showChevron = true) { onOpenDocument(AboutAssetDocument.License) } }
    item("support") {
        ClickableSettingRow(stringResource(R.string.settings_support), null, showChevron = true, onClick = onSupport)
    }
    item("error_logs") {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.settings_error_logs_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(R.string.settings_error_logs_view to onViewLogs, R.string.settings_error_logs_copy to onCopyLogs, R.string.settings_error_logs_share to onShareLogs).forEach { (resId, action) ->
                    val interaction = remember { MutableInteractionSource() }
                    TextButton(action, Modifier.defaultMinSize(64.dp, 48.dp).hiPressScale(interaction), interactionSource = interaction) { Text(stringResource(resId)) }
                }
            }
        }
    }
}

@Composable
internal fun <T> SegmentedSettingBlock(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    hapticOnSelect: Boolean = true,
    summary: String? = null,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        HiCappedFontScale {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // 与 HiSegmentedControl 的外边距和标签内边距一致，放不下时改用可换行的单选项。
                val labelWidth = with(LocalDensity.current) { ((maxWidth - 6.dp) / options.size - 8.dp).toPx() }
                val measurer = rememberTextMeasurer()
                val style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium)
                if (options.any { measurer.measure(it.second, style).size.width > labelWidth }) {
                    val haptics = rememberHiHaptics()
                    Column(Modifier.selectableGroup()) {
                        options.forEach { (value, label) ->
                            SettingChoiceRow(label, value == selected) {
                                if (hapticOnSelect && value != selected) haptics.tap()
                                onSelect(value)
                            }
                        }
                    }
                } else {
                    HiSegmentedControl(
                        labels = options.map { it.second },
                        selectedIndex = options.indexOfFirst { it.first == selected },
                        hapticOnSelect = hapticOnSelect,
                    ) { onSelect(options[it].first) }
                }
            }
        }
        if (summary != null) SettingSummary(summary)
    }
}

@Composable
internal fun SettingChoiceRow(label: String, selected: Boolean, summary: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected, onClick = null)
        Column(Modifier.padding(vertical = if (summary == null) 0.dp else 10.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (summary != null) SettingSummary(summary)
        }
    }
}

@Composable
internal fun SettingSummary(text: String, maxLines: Int = Int.MAX_VALUE) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun ThemeModeSelectorBlock(selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    SegmentedSettingBlock(
        stringResource(R.string.settings_theme_title),
        listOf(
            ThemeMode.SYSTEM to stringResource(R.string.settings_theme_system),
            ThemeMode.LIGHT to stringResource(R.string.settings_theme_light),
            ThemeMode.DARK to stringResource(R.string.settings_theme_dark),
        ),
        selected,
        { if (it != selected) onSelect(it) },
    )
}

internal val darkBackgroundOptions = listOf(
    DarkBackground.GRAY to R.string.settings_dark_background_gray,
    DarkBackground.DARK to R.string.settings_dark_background_dark,
    DarkBackground.PURE_BLACK to R.string.settings_dark_background_pure_black,
)

internal val lightBackgroundOptions = listOf(
    LightBackground.NG_CLASSIC to R.string.settings_light_background_ng_classic,
    LightBackground.STANDARD to R.string.settings_light_background_standard,
    LightBackground.PURE_WHITE to R.string.settings_light_background_pure_white,
    LightBackground.WARM_PAPER to R.string.settings_light_background_warm_paper,
    LightBackground.PALE_GREEN to R.string.settings_light_background_pale_green,
)

@Composable
internal fun ThemeSeedSelectorBlock(
    selectedSeed: String,
    isDynamicColorSupported: Boolean,
    onSelectSeed: (String) -> Unit,
    compact: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberHiHaptics()
    val effectiveSelectedId = HiThemeSettingsAdapter.selectedPresetId(selectedSeed, isDynamicColorSupported)
    val isWallpaperActive = effectiveSelectedId == null
    Column(
        Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.settings_theme_color_title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
            if (isDynamicColorSupported) {
                Row(
                    Modifier.heightIn(min = 48.dp).clip(HiShapeTokens.Full)
                        .selectable(isWallpaperActive, role = Role.RadioButton) {
                            if (!isWallpaperActive) {
                                haptics.tap()
                                onSelectSeed(AppSettings.THEME_SEED_WALLPAPER)
                            }
                        }.padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    RadioButton(isWallpaperActive, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = cs.onSurface))
                    Text(stringResource(R.string.settings_theme_color_wallpaper), style = MaterialTheme.typography.labelLarge, color = cs.onSurface)
                }
            }
        }
        val swatchPanel = if (HiTheme.state.darkTheme) cs.surfaceContainerHighest else cs.surfaceContainerLow
        FlowRow(
            Modifier.fillMaxWidth()
                .background(swatchPanel, HiShapeTokens.Medium)
                .border(0.5.dp, cs.outlineVariant.copy(alpha = 0.65f), HiShapeTokens.Medium)
                .padding(4.dp),
            maxItemsInEachRow = if (compact) 5 else Int.MAX_VALUE,
            horizontalArrangement = if (compact) Arrangement.SpaceAround else Arrangement.spacedBy(6.dp),
        ) {
            HiColorPresets.ALL.forEach { preset ->
                val isSelected = effectiveSelectedId == preset.id
                val swatchColor = preset.color
                val interaction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier.size(48.dp).clip(HiShapeTokens.Full)
                        .selectable(isSelected, interaction, hiListItemPressIndication(), role = Role.RadioButton) {
                            if (!isSelected) {
                                haptics.tap()
                                onSelectSeed(preset.id)
                            }
                        }
                        .hiPressScale(interaction)
                        .semantics { contentDescription = preset.label },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(28.dp).background(swatchColor, HiShapeTokens.Full)
                            .border(0.75.dp, cs.onSurface.copy(alpha = 0.24f), HiShapeTokens.Full),
                    )
                    if (isSelected) {
                        Box(Modifier.size(36.dp).border(2.dp, swatchColor, HiShapeTokens.Full))
                        Icon(
                            Icons.Rounded.Check, null, tint = cs.surface,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp)
                                .size(14.dp).background(cs.onSurface, HiShapeTokens.Full).padding(1.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppIconSelectorBlock() {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val resources = LocalResources.current
    val haptics = rememberHiHaptics()
    val snackbar = LocalPaneSnackbarController.current
    val scope = rememberCoroutineScope()
    val switchedFmt = stringResource(R.string.settings_app_icon_switched)

    var activeIcon by remember(context) { mutableStateOf(AppIconManager.currentIcon(context)) }
    var pendingIcon by remember { mutableStateOf<AppLauncherIcon?>(null) }

    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.settings_app_icon_title),
            style = MaterialTheme.typography.titleMedium,
            color = cs.onSurface,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppLauncherIcon.entries.forEach { icon ->
                val isSelected = activeIcon == icon
                val interaction = remember { MutableInteractionSource() }
                Surface(
                    onClick = {
                        haptics.tap()
                        if (!isSelected) pendingIcon = icon
                    },
                    interactionSource = interaction,
                    shape = HiShapeTokens.Medium,
                    color = if (isSelected) cs.primaryContainer.copy(alpha = 0.42f) else cs.surfaceContainerLow,
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 0.5.dp,
                        color = if (isSelected) cs.primary else cs.outlineVariant.copy(alpha = 0.55f),
                    ),
                    modifier = Modifier.weight(1f).hiPressScale(interaction).semantics {
                        selected = isSelected
                        role = Role.RadioButton
                    },
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val previewBitmap = remember(context, icon.previewRes) {
                            runCatching {
                                ContextCompat.getDrawable(context, icon.previewRes)
                                    ?.toBitmap(width = 96, height = 96)
                                    ?.asImageBitmap()
                            }.getOrNull()
                        }
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            val preview = Modifier.size(40.dp).clip(HiShapeTokens.Small)
                            if (previewBitmap != null) {
                                Image(bitmap = previewBitmap, contentDescription = null, modifier = preview)
                            } else {
                                Box(preview.background(cs.primaryContainer))
                            }
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = cs.primary,
                                    modifier = Modifier.align(Alignment.TopEnd).size(18.dp),
                                )
                            }
                        }
                        Text(
                            text = stringResource(icon.labelRes),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (isSelected) cs.onPrimaryContainer else cs.onSurface,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }

    pendingIcon?.let { target ->
        val label = stringResource(target.labelRes)
        AlertDialog(
            onDismissRequest = { pendingIcon = null },
            shape = HiShapeTokens.Large,
            title = { Text(stringResource(R.string.settings_app_icon_confirm_title)) },
            text = { Text(stringResource(R.string.settings_app_icon_confirm_message, label)) },
            dismissButton = {
                TextButton(onClick = { pendingIcon = null }, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) {
                    Text(stringResource(R.string.settings_action_cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingIcon = null
                        val message = if (AppIconManager.applyIcon(context, target)) {
                            activeIcon = target
                            String.format(switchedFmt, label)
                        } else {
                            resources.getString(R.string.settings_app_icon_switch_failed)
                        }
                        scope.launch { snackbar.show(message, PaneSnackbarTarget.ContentArea) }
                    },
                    modifier = Modifier.defaultMinSize(48.dp, 48.dp),
                ) {
                    Text(stringResource(R.string.settings_action_confirm))
                }
            },
        )
    }
}

@Composable
internal fun SettingsSectionHeader(title: String, showTopDivider: Boolean) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        if (showTopDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                color = cs.outlineVariant.copy(alpha = 0.55f),
                thickness = 0.5.dp,
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = cs.contentAccentOn(cs.surface),
            modifier = Modifier
                .padding(start = 16.dp, end = 16.dp, top = if (showTopDivider) 8.dp else 4.dp, bottom = 4.dp)
                .semantics { heading() },
        )
    }
}

@Composable
private fun rememberSettingsTypographyController(
    settings: AppSettings,
    vm: SettingsViewModel,
): ReadingTypographyController = remember(
    settings.titleFontSizeSp,
    settings.bodyFontSizeSp,
    settings.floatingControlScalePercent,
    settings.floatingControlTransparencyPercent, settings.threadToolbarGapDp,
    settings.floatingRefreshEnabled,
    settings.floatingPagingEnabled,
    settings.linkTitleBodyFontSize,
    settings.lineHeightMultiplier,
    settings.readingDividerStyle,
    settings.readingFontId,
    vm,
) {
    ReadingTypographyController(
        titleFontSizeSp = settings.titleFontSizeSp,
        bodyFontSizeSp = settings.bodyFontSizeSp,
        linkTitleBodyFontSize = settings.linkTitleBodyFontSize,
        lineHeightMultiplier = settings.lineHeightMultiplier,
        readingDividerStyle = settings.readingDividerStyle,
        readingFontId = settings.readingFontId,
        floatingStyle = ReaderButtons(settings.floatingControlScalePercent, settings.floatingControlTransparencyPercent, settings.threadToolbarGapDp),
        onSetFloatingControls = vm::setFloatingControls,
        floatingRefreshEnabled = settings.floatingRefreshEnabled,
        floatingPagingEnabled = settings.floatingPagingEnabled,
        onToggleFloatingRefresh = vm::setFloatingRefreshEnabled,
        onToggleFloatingPaging = vm::setFloatingPagingEnabled,
        onSetTitleFontSizeSp = vm::setTitleFontSizeSp,
        onSetBodyFontSizeSp = vm::setBodyFontSizeSp,
        onSetLinkedFontSizeSp = vm::setLinkedFontSizeSp,
        onSetLinkTitleBodyFontSize = vm::setLinkTitleBodyFontSize,
        onSetLineHeightMultiplier = vm::setLineHeightMultiplier,
        onSetReadingDividerStyle = vm::setReadingDividerStyle,
        onSelectReadingFont = vm::setReadingFontId,
        onResetDefaults = vm::resetTypographyDefaults,
    )
}

private fun LazyListScope.typographyItems(
    settings: AppSettings,
    vm: SettingsViewModel,
) {
    item("typography_panel") {
        val controller = rememberSettingsTypographyController(settings, vm)
        TypographyControlsPanel(
            controller = controller,
            showPreviewCanvas = true,
        )
        ReaderButtonPanel(controller, compact = false)
    }
}

@Composable
internal fun SwitchSettingRow(
    title: String, summary: String?, checked: Boolean, onCheckedChange: (Boolean) -> Unit, vibrate: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
) {
    val haptics = rememberHiHaptics()
    ClickableSettingRow(title, summary, role = Role.Switch, toggleChecked = checked, leading = leading, trailing = {
        HiSwitch(checked = checked, onCheckedChange = null)
    }) {
        if (vibrate) haptics.tap()
        onCheckedChange(!checked)
    }
}

@Composable
internal fun ClickableSettingRow(
    title: String,
    summary: String?,
    summaryMaxLines: Int = Int.MAX_VALUE,
    showChevron: Boolean = false,
    enabled: Boolean = true,
    role: Role? = null,
    toggleChecked: Boolean? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp)
            .then(
                when {
                    !enabled -> if (role == null) Modifier else Modifier.semantics(mergeDescendants = true) { disabled(); this.role = role }
                    toggleChecked != null -> Modifier.toggleable(toggleChecked, remember { MutableInteractionSource() }, hiListItemPressIndication(), role = role) { onClick() }
                    else -> Modifier.clickable(remember { MutableInteractionSource() }, hiListItemPressIndication(), role = role, onClick = onClick)
                },
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
            if (!summary.isNullOrBlank()) SettingSummary(summary, summaryMaxLines)
        }
        when {
            trailing != null -> trailing()
            showChevron -> Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}

/** 管理版块页：增删与排序关注版块，实时写入 [SettingsRepository]（零毛玻璃）。 */
@Composable
fun ManageForumsScreen(
    followedForumIds: List<Int>,
    onAddForum: (Int) -> Unit,
    onRemoveForum: (Int) -> Unit,
    onMoveForum: (Int, Int) -> Unit,
    onBack: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    access: ForumAccess? = null,
) {
    val cs = MaterialTheme.colorScheme
    val listState = rememberLazyListState()
    val scrolled by remember(listState) { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 } }
    val followed = remember(followedForumIds) { ForumMetadataRegistry.resolveAll(followedForumIds) }
    val available = remember(followedForumIds) { followedForumIds.toSet().let { set -> ForumMetadataRegistry.AllForums.filterNot { it.fid in set } } }

    Column(modifier.fillMaxSize().background(cs.surface)) {
        SettingsSolidTopBar(stringResource(R.string.settings_manage_forums_title), scrolled, showBack = true, onBack = onBack)
        LazyColumn(state = listState, contentPadding = PaddingValues(top = 8.dp, bottom = contentPadding.calculateBottomPadding() + 24.dp), modifier = Modifier.weight(1f).fillMaxWidth()) {
            item("hdr_f") { Text(stringResource(R.string.settings_manage_forums_followed), style = MaterialTheme.typography.labelLarge, color = cs.contentAccentOn(cs.surface), modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() }) }
            itemsIndexed(followed, key = { _, f -> "f_${f.fid}" }) { idx, forum ->
                ForumRow(forum, Modifier.animateItem(HiMotion.effectsDefault(), HiMotion.spatialDefault(), HiMotion.exit(HiMotion.effectsDefault()))) {
                    IconButton({ onMoveForum(idx, idx - 1) }, Modifier.defaultMinSize(48.dp, 48.dp), enabled = idx > 0) { Icon(Icons.Rounded.KeyboardArrowUp, "${stringResource(R.string.settings_manage_forums_move_up)} ${forum.fullName}") }
                    IconButton({ onMoveForum(idx, idx + 1) }, Modifier.defaultMinSize(48.dp, 48.dp), enabled = idx < followed.lastIndex) { Icon(Icons.Rounded.KeyboardArrowDown, "${stringResource(R.string.settings_manage_forums_move_down)} ${forum.fullName}") }
                    IconButton({ onRemoveForum(forum.fid) }, Modifier.defaultMinSize(48.dp, 48.dp)) { Icon(Icons.Rounded.Close, "${stringResource(R.string.settings_manage_forums_remove)} ${forum.fullName}") }
                }
            }
            if (available.isNotEmpty()) {
                item("hdr_a") {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = cs.outlineVariant.copy(alpha = 0.6f))
                    Text(stringResource(R.string.settings_manage_forums_available), style = MaterialTheme.typography.labelLarge, color = cs.contentAccentOn(cs.surface), modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() })
                }
                items(available, key = { "a_${it.fid}" }) { forum ->
                    ForumRow(forum, Modifier.animateItem(HiMotion.effectsDefault(), HiMotion.spatialDefault(), HiMotion.exit(HiMotion.effectsDefault()))) {
                        val checking = access != null && access.message == null
                        IconButton({ onAddForum(forum.fid) }, Modifier.defaultMinSize(48.dp, 48.dp), enabled = !checking || !forum.restricted) {
                            if (checking && access.fid == forum.fid) {
                                HiLoadingSpinner(Modifier.size(20.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Rounded.Add, "${stringResource(R.string.settings_manage_forums_add)} ${forum.fullName}", tint = cs.primary)
                            }
                        }
                    }
                    if (forum.fid == access?.fid && access.message != null) {
                        Text(stringResource(access.message), Modifier.padding(start = 60.dp, end = 16.dp, bottom = 8.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun ForumRow(forum: ForumMetadata, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp).padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(32.dp).clip(HiShapeTokens.Small).background(cs.surfaceContainerHigh), Alignment.Center) {
            if (forum.icon != null) Icon(forum.icon, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
            else Text(forum.badgeMonogram, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
        }
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(forum.fullName, Modifier.padding(end = 4.dp), style = MaterialTheme.typography.bodyLarge, color = cs.onSurface)
            if (forum.restricted) {
                val description = stringResource(R.string.forum_access_description)
                Text(stringResource(R.string.forum_access_badge),
                    Modifier.border(1.dp, cs.outline, HiShapeTokens.Small).padding(horizontal = 6.dp, vertical = 1.dp)
                        .clearAndSetSemantics { contentDescription = description },
                    style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
        }
        Row(content = actions)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsActiveDialogHost(dialog: SettingsDialogKind?, uiState: SettingsUiState, vm: SettingsViewModel, onDismiss: () -> Unit) {
    val urlErr = stringResource(R.string.settings_url_invalid)
    when (dialog) {
        SettingsDialogKind.TailText -> TextInputDialog(stringResource(R.string.settings_tail_text_title), uiState.settings.tailText, { null }, onDismiss) { vm.setTailText(it); onDismiss() }
        SettingsDialogKind.TailUrl -> TextInputDialog(stringResource(R.string.settings_tail_url_title), uiState.settings.tailUrl, { if (SettingsUrlValidator.validateTailUrl(it) == null) urlErr else null }, onDismiss) { if (vm.setTailUrl(it)) onDismiss() }
        SettingsDialogKind.ForumServer -> TextInputDialog(
            stringResource(R.string.settings_forum_server_title),
            uiState.settings.forumServer,
            { if (SettingsUrlValidator.validateForumServer(it) == null) urlErr else null },
            onDismiss,
            hint = stringResource(R.string.settings_forum_server_hint),
        ) { if (vm.setForumServer(it)) onDismiss() }
        SettingsDialogKind.CacheLimit -> AlertDialog(
            onDismissRequest = onDismiss, shape = HiShapeTokens.Large,
            title = { Text(stringResource(R.string.settings_image_cache_limit_title)) },
            text = {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).selectableGroup()) {
                    SettingSummary(stringResource(R.string.settings_image_cache_limit_summary))
                    IMAGE_CACHE_LIMIT_OPTIONS_MB.forEach { mb ->
                        SettingChoiceRow(formatCacheLimitMb(mb), mb == uiState.settings.imageCacheLimitMb) {
                            vm.setImageCacheLimitMb(mb)
                            onDismiss()
                        }
                    }
                }
            },
            confirmButton = { TextButton(onDismiss, Modifier.defaultMinSize(48.dp, 48.dp)) { Text(stringResource(R.string.settings_action_close)) } },
        )
        SettingsDialogKind.QuietBegin, SettingsDialogKind.QuietEnd -> {
            val isBegin = dialog == SettingsDialogKind.QuietBegin
            val mins = Math.floorMod(if (isBegin) uiState.settings.silentBeginMinutes else uiState.settings.silentEndMinutes, 24 * 60)
            val state = rememberTimePickerState(mins / 60, mins % 60, is24Hour = true)
            AlertDialog(
                onDismissRequest = onDismiss, shape = HiShapeTokens.Large,
                properties = DialogProperties(usePlatformDefaultWidth = false),
                modifier = Modifier.padding(horizontal = 24.dp).widthIn(min = 280.dp, max = 480.dp),
                title = { Text(stringResource(if (isBegin) R.string.settings_quiet_hours_begin else R.string.settings_quiet_hours_end)) },
                text = { TimeInput(state) },
                dismissButton = { TextButton(onDismiss, Modifier.defaultMinSize(48.dp, 48.dp)) { Text(stringResource(R.string.settings_action_cancel)) } },
                confirmButton = { TextButton({ val m = state.hour * 60 + state.minute; if (isBegin) vm.setSilentBeginMinutes(m) else vm.setSilentEndMinutes(m); onDismiss() }, Modifier.defaultMinSize(48.dp, 48.dp)) { Text(stringResource(R.string.settings_action_confirm)) } },
            )
        }
        SettingsDialogKind.Support -> SupportDialog(onDismiss)
        SettingsDialogKind.ErrorLogs -> AlertDialog(
            onDismissRequest = onDismiss, shape = HiShapeTokens.Large,
            title = { Text(stringResource(R.string.settings_error_logs_title)) },
            text = {
                Box(Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 360.dp)) {
                    val logs = uiState.errorLogsText.orEmpty()
                    when {
                        uiState.isLoadingLogs -> HiLoadingSpinner(Modifier.align(Alignment.Center).size(24.dp))
                        logs.isBlank() -> Text(stringResource(R.string.settings_error_logs_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.Center))
                        else -> Text(logs, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()))
                    }
                }
            },
            confirmButton = { TextButton(onDismiss, Modifier.defaultMinSize(48.dp, 48.dp)) { Text(stringResource(R.string.settings_action_close)) } },
        )
        null -> Unit
    }
}

@Composable
private fun TextInputDialog(
    title: String,
    initialValue: String,
    validator: (String) -> String?,
    onDismiss: () -> Unit,
    hint: String? = null,
    onConfirm: (String) -> Unit,
) {
    var text by rememberSaveable(title, initialValue) { mutableStateOf(initialValue) }
    var err by rememberSaveable(title) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss, shape = HiShapeTokens.Large,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.padding(horizontal = 24.dp).widthIn(min = 280.dp, max = 480.dp),
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HiFilledTextField(
                    value = text, onValueChange = { text = it; err = null }, singleLine = true, inModal = true, errorText = err,
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = title },
                )
                if (hint != null) SettingSummary(hint)
            }
        },
        dismissButton = { TextButton(onDismiss, Modifier.defaultMinSize(48.dp, 48.dp)) { Text(stringResource(R.string.settings_action_cancel)) } },
        confirmButton = { TextButton({ val e = validator(text); if (e != null) err = e else onConfirm(text) }, Modifier.defaultMinSize(48.dp, 48.dp)) { Text(stringResource(R.string.settings_action_confirm)) } },
    )
}

@Composable
internal fun settingsGroupTitle(group: SettingsGroup): String = stringResource(
    when (group) {
        SettingsGroup.Appearance -> R.string.settings_group_appearance
        SettingsGroup.PageLayout -> R.string.settings_group_page_layout
        SettingsGroup.Typography -> R.string.settings_group_typography
        SettingsGroup.EInk -> R.string.settings_group_eink
        SettingsGroup.ReadingAndInteraction -> R.string.settings_group_reading_interaction
        SettingsGroup.ForumAndPost -> R.string.settings_group_forum_post
        SettingsGroup.UsersAndFilter -> R.string.settings_group_users_filter
        SettingsGroup.Notification -> R.string.settings_group_notification
        SettingsGroup.NetworkAndDns -> R.string.settings_group_network_dns
        SettingsGroup.NetworkAndCache -> R.string.settings_group_network_cache
        SettingsGroup.About -> R.string.settings_group_about
    },
)

private fun settingsGroupIcon(group: SettingsGroup): ImageVector = when (group) {
    SettingsGroup.Appearance -> Icons.Rounded.Settings
    SettingsGroup.PageLayout -> PageLayoutGroupIcon
    SettingsGroup.Typography -> HiTopBarIcons.TypographyAa
    SettingsGroup.EInk -> ForumVectorIcons.Book
    SettingsGroup.ReadingAndInteraction -> Icons.Rounded.Edit
    SettingsGroup.ForumAndPost -> Icons.AutoMirrored.Rounded.List
    SettingsGroup.UsersAndFilter -> Icons.Rounded.Person
    SettingsGroup.Notification -> Icons.Rounded.Notifications
    SettingsGroup.NetworkAndDns -> ForumVectorIcons.Globe
    SettingsGroup.NetworkAndCache -> Icons.Rounded.Build
    SettingsGroup.About -> Icons.Rounded.Info
}
