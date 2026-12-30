package net.jejer.hipda.feature.settings

import net.jejer.hipda.data.threadlist.ThreadListRepository
import android.content.Context
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import coil3.ImageLoader
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import net.jejer.hipda.data.account.SavedAccount
import net.jejer.hipda.data.auth.AuthRepository
import net.jejer.hipda.data.settings.SettingsRepository
import net.jejer.hipda.data.update.UpdateController
import net.jejer.hipda.data.update.UpdateState
import kotlinx.coroutines.flow.distinctUntilChangedBy
import net.jejer.hipda.data.user.BlacklistRepository
import net.jejer.hipda.data.user.BuddyListType
import net.jejer.hipda.data.user.UserRepository
import net.jejer.hipda.feature.common.*
import net.jejer.hipda.feature.profile.UserProfileScreen
import net.jejer.hipda.feature.profile.UserProfileTab
import net.jejer.hipda.feature.profile.UserProfileViewModel
import net.jejer.hipda.feature.routing.ExternalLinkOpener
import net.jejer.hipda.service.NotificationPoster
import net.jejer.hipda.service.NotificationScheduler
import okhttp3.OkHttpClient

/** [SettingsProfilePaneRenderer] 生产实现：由 `SettingsProfileUiModule` `@Binds @Singleton` 零耦合接入外壳。 */
@Singleton
class SettingsProfilePaneRendererImpl @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
    private val settingsRepository: SettingsRepository,
    private val notificationScheduler: NotificationScheduler,
    private val notificationPoster: NotificationPoster,
    private val imageLoader: ImageLoader,
    private val authRepository: AuthRepository,
    private val blacklistRepository: BlacklistRepository,
    private val userRepository: UserRepository,
    private val updateController: UpdateController,
    private val forumClient: OkHttpClient? = null,
    private val threadLists: ThreadListRepository? = null,
) : SettingsProfilePaneRenderer {

    constructor(
        appContext: Context,
        settingsRepository: SettingsRepository,
        notificationScheduler: NotificationScheduler,
        imageLoader: ImageLoader,
        authRepository: AuthRepository,
        blacklistRepository: BlacklistRepository,
        userRepository: UserRepository,
        updateController: UpdateController,
    ) : this(
        appContext = appContext,
        settingsRepository = settingsRepository,
        notificationScheduler = notificationScheduler,
        notificationPoster = NoOpNotificationPoster,
        imageLoader = imageLoader,
        authRepository = authRepository,
        blacklistRepository = blacklistRepository,
        userRepository = userRepository,
        updateController = updateController,
    )

    private object NoOpNotificationPoster : NotificationPoster {
        override fun postUnread(snapshot: net.jejer.hipda.data.message.UnreadSnapshot) = Unit
        override fun cancel() = Unit
    }

    @Composable
    override fun SettingsGroupsContent(
        selectedGroup: SettingsGroup,
        isSidebar: Boolean,
        showBack: Boolean,
        onBack: (() -> Unit)?,
        onSelectGroup: (SettingsGroup) -> Unit,
        contentPadding: PaddingValues,
        listState: LazyListState,
    ) = SettingsGroupsPane(selectedGroup, isSidebar, showBack, onBack, onSelectGroup, contentPadding, listState)

    @Composable
    override fun SettingsGroupsContent(
        selectedGroup: SettingsGroup, isSidebar: Boolean, showBack: Boolean, onBack: (() -> Unit)?,
        onSelectGroup: (SettingsGroup) -> Unit, contentPadding: PaddingValues, listState: LazyListState,
        account: SavedAccount?, onAccountClick: () -> Unit,
    ) = SettingsGroupsContent(selectedGroup, isSidebar, showBack, onBack, onSelectGroup, contentPadding, listState, account, onAccountClick, accountAvatarUrl = null)

    @Composable
    override fun SettingsGroupsContent(
        selectedGroup: SettingsGroup, isSidebar: Boolean, showBack: Boolean, onBack: (() -> Unit)?,
        onSelectGroup: (SettingsGroup) -> Unit, contentPadding: PaddingValues, listState: LazyListState,
        account: SavedAccount?, onAccountClick: () -> Unit, accountAvatarUrl: String?,
    ) = SettingsGroupsPane(selectedGroup, isSidebar, showBack, onBack, onSelectGroup, contentPadding, listState, account = account, accountAvatarUrl = accountAvatarUrl, onAccountClick = onAccountClick)

    @Composable
    private fun settingsViewModel(): SettingsViewModel {
        val settingsFactory = remember(appContext, settingsRepository, notificationScheduler, notificationPoster, imageLoader, forumClient) {
            viewModelFactory {
                initializer {
                    SettingsViewModel(
                        settingsRepository, notificationScheduler,
                        AndroidSettingsCacheManager(appContext, imageLoader, forumClient?.cache),
                        AndroidSettingsErrorLogStore(appContext), notificationPoster, authRepository, threadLists,
                    )
                }
            }
        }
        return viewModel(factory = settingsFactory)
    }

    @Composable
    override fun ManageForumsContent(onBack: () -> Unit, contentPadding: PaddingValues) {
        val vm = settingsViewModel()
        val ui by vm.uiState.collectAsStateWithLifecycle()
        ManageForumsScreen(ui.settings.followedForums, vm::addFollowedForum, vm::removeFollowedForum, vm::moveFollowedForum, onBack, contentPadding, access = ui.forumAccess)
    }

    @Composable
    override fun SettingsDetailContent(
        group: SettingsGroup,
        showBack: Boolean,
        onBack: (() -> Unit)?,
        externalLinkOpener: ExternalLinkOpener,
        onOpenLogin: () -> Unit,
        contentPadding: PaddingValues,
    ) = SettingsDetailContent(
        group = group,
        showBack = showBack,
        onBack = onBack,
        externalLinkOpener = externalLinkOpener,
        onOpenLogin = onOpenLogin,
        contentPadding = contentPadding,
        onOpenUserProfile = null,
    )

    @Composable
    override fun SettingsDetailContent(
        group: SettingsGroup,
        showBack: Boolean,
        onBack: (() -> Unit)?,
        externalLinkOpener: ExternalLinkOpener,
        onOpenLogin: () -> Unit,
        contentPadding: PaddingValues,
        onOpenUserProfile: ((uid: String, username: String) -> Unit)?,
    ) {
        val settingsVm = settingsViewModel()
        val blacklistFactory = remember(authRepository, blacklistRepository) {
            viewModelFactory { initializer { BlacklistViewModel(authRepository, blacklistRepository) } }
        }
        val friendsFactory = remember(authRepository, userRepository) {
            viewModelFactory { initializer { BuddyListViewModel(BuddyListType.FRIENDS, authRepository, userRepository) } }
        }
        val followingFactory = remember(authRepository, userRepository) {
            viewModelFactory { initializer { BuddyListViewModel(BuddyListType.FOLLOWING, authRepository, userRepository) } }
        }
        val settingsState by settingsVm.uiState.collectAsStateWithLifecycle()
        val opener = remember(appContext) { AndroidSystemNotificationSettingsOpener(appContext) }
        val updateState = if (group == SettingsGroup.About) {
            remember(updateController) {
                updateController.state.distinctUntilChangedBy { state ->
                    if (state is UpdateState.Downloading) state.preparing else state
                }
            }.collectAsStateWithLifecycle(initialValue = updateController.state.value).value
        } else UpdateState.Idle

        SettingsDetailPane(
            group = group,
            viewModel = settingsVm,
            onOpenSystemNotificationSettings = opener::open,
            showBack = showBack,
            onBack = onBack,
            externalLinkOpener = externalLinkOpener,
            blacklistContent = { onBlacklistBack, padding ->
                BlacklistScreen(
                    viewModel = viewModel(factory = blacklistFactory),
                    onBack = onBlacklistBack,
                    onOpenLogin = onOpenLogin,
                    contentPadding = padding,
                    blacklistDisplayMode = settingsState.settings.blacklistDisplayMode,
                    onSelectBlacklistDisplayMode = settingsVm::setBlacklistDisplayMode,
                    forumServer = settingsState.settings.forumServer,
                    onOpenUserProfile = onOpenUserProfile,
                )
            },
            friendsContent = { onFriendsBack, padding ->
                BuddyListScreen(
                    type = BuddyListType.FRIENDS,
                    viewModel = viewModel(key = "buddy_friends", factory = friendsFactory),
                    onBack = onFriendsBack,
                    onOpenLogin = onOpenLogin,
                    contentPadding = padding,
                    forumServer = settingsState.settings.forumServer,
                    onOpenUserProfile = onOpenUserProfile,
                )
            },
            followingContent = { onFollowingBack, padding ->
                BuddyListScreen(
                    type = BuddyListType.FOLLOWING,
                    viewModel = viewModel(key = "buddy_following", factory = followingFactory),
                    onBack = onFollowingBack,
                    onOpenLogin = onOpenLogin,
                    contentPadding = padding,
                    forumServer = settingsState.settings.forumServer,
                    onOpenUserProfile = onOpenUserProfile,
                )
            },
            contentPadding = contentPadding,
            updateState = updateState,
            onCheckForUpdates = updateController::checkNow,
            onOpenUserProfile = onOpenUserProfile,
        )
    }

    @Composable
    override fun UserProfileContent(
        uid: String,
        username: String,
        openThreadsTab: Boolean,
        navId: Long,
        showBack: Boolean,
        onBack: () -> Unit,
        onOpenThread: (ThreadNavArgs) -> Unit,
        onOpenSmsConversation: (SmsConversationArgs) -> Unit,
        onOpenLogin: () -> Unit,
        contentPadding: PaddingValues,
    ) {
        var savedTabCode by rememberSaveable(uid, navId) { mutableStateOf(if (openThreadsTab) "t" else "i") }
        val initialTab = if (savedTabCode == "t") UserProfileTab.Threads else UserProfileTab.Info
        val factory = remember(uid, username, initialTab, userRepository, blacklistRepository) {
            viewModelFactory { initializer { UserProfileViewModel(uid, username, userRepository, blacklistRepository, initialTab) } }
        }
        val vm: UserProfileViewModel = viewModel(key = "user_profile:$uid:$navId", factory = factory)
        LaunchedEffect(vm) {
            vm.uiState.collect { state -> savedTabCode = if (state.selectedTab == UserProfileTab.Threads) "t" else "i" }
        }
        UserProfileScreen(vm, showBack, onBack, onOpenThread, onOpenSmsConversation, onOpenLogin, contentPadding)
    }
}
