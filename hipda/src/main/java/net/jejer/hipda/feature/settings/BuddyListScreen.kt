package net.jejer.hipda.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import net.jejer.hipda.R
import net.jejer.hipda.data.auth.AuthRepository
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.user.BuddyListResult
import net.jejer.hipda.data.user.BuddyListType
import net.jejer.hipda.data.user.UserError
import net.jejer.hipda.data.user.UserRepository
import net.jejer.hipda.feature.common.*
import net.jejer.hipda.parser.user.BuddyItem
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.state.*

@Immutable
data class BuddyListUiState(
    val isLoggedIn: Boolean = false,
    val isSyncing: Boolean = false,
    val hasSynced: Boolean = false,
    val items: List<BuddyItem> = emptyList(),
    val error: UiError? = null,
    val syncedAt: Long? = null,
    val manualCount: Int? = null,
)

/** 只读好友/关注列表 ViewModel：按 [BuddyListType] 参数化，切号或退出自动清空。 */
class BuddyListViewModel(
    private val type: BuddyListType,
    private val authRepository: AuthRepository,
    private val userRepository: UserRepository,
) : ViewModel() {

    private var activeUid: String? = authRepository.currentAccount.value?.uid

    private val _uiState = MutableStateFlow(
        BuddyListUiState(isLoggedIn = authRepository.currentAccount.value != null),
    )
    val uiState: StateFlow<BuddyListUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            authRepository.currentAccount
                .map { it?.uid }
                .distinctUntilChanged()
                .collect { uid ->
                    val loggedIn = uid != null
                    val uidChanged = uid != activeUid
                    activeUid = uid
                    _uiState.update {
                        if (!loggedIn) {
                            BuddyListUiState(isLoggedIn = false)
                        } else if (uidChanged) {
                            BuddyListUiState(isLoggedIn = true)
                        } else {
                            it.copy(isLoggedIn = true, error = null)
                        }
                    }
                    if (loggedIn && (!_uiState.value.hasSynced || uidChanged)) {
                        sync(AccessPriority.UserBlocking)
                    }
                }
        }
    }

    fun sync(priority: AccessPriority = AccessPriority.UserBlocking) {
        if (!_uiState.value.isLoggedIn || _uiState.value.isSyncing) return
        val uid = activeUid
        val manual = priority == AccessPriority.UserExplicit
        _uiState.update { it.copy(isSyncing = true, error = null, manualCount = null) }
        viewModelScope.launch {
            val res = try {
                userRepository.getBuddyList(type, priority)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                UserError.NetworkError("")
            }
            if (uid != authRepository.currentAccount.value?.uid) return@launch
            when (res) {
                is BuddyListResult.Success -> _uiState.update {
                    it.copy(
                        isSyncing = false,
                        hasSynced = true,
                        items = res.items,
                        syncedAt = res.lastSyncedAtMs,
                        manualCount = res.items.size.takeIf { manual },
                        error = null,
                    )
                }
                is UserError -> _uiState.update {
                    it.copy(isSyncing = false, hasSynced = true, error = mapUserErrorToUiError(res))
                }
            }
        }
    }
}

/** 只读「我的好友 / 我的关注」管理页：复用黑名单视觉结构与个人资料跳转。 */
@Composable
fun BuddyListScreen(
    type: BuddyListType,
    viewModel: BuddyListViewModel,
    onBack: () -> Unit,
    onOpenLogin: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    forumServer: String = AppSettings.DEFAULT_FORUM_SERVER,
    onOpenUserProfile: ((uid: String, username: String) -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    BuddyListScreenContent(
        type = type,
        uiState = uiState,
        onBack = onBack,
        onOpenLogin = onOpenLogin,
        onRetry = viewModel::sync,
        contentPadding = contentPadding,
        modifier = modifier,
        forumServer = forumServer,
        onOpenUserProfile = onOpenUserProfile,
    )
}

@Composable
fun BuddyListScreenContent(
    type: BuddyListType,
    uiState: BuddyListUiState,
    onBack: () -> Unit,
    onOpenLogin: () -> Unit,
    onRetry: (AccessPriority) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    forumServer: String = AppSettings.DEFAULT_FORUM_SERVER,
    onOpenUserProfile: ((uid: String, username: String) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val eInkMode = themeState.eInkMode
    val showAvatars = themeState.showAvatars
    val listState = rememberLazyListState()
    val scrolled by remember(listState) { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 } }
    val titleRes = if (type == BuddyListType.FRIENDS) R.string.settings_friends_title else R.string.settings_following_title
    val emptyRes = if (type == BuddyListType.FRIENDS) R.string.settings_buddy_empty_friends else R.string.settings_buddy_empty_following

    Column(modifier.fillMaxSize().background(cs.surface)) {
        SettingsSolidTopBar(stringResource(titleRes), scrolled, showBack = true, onBack = onBack) {
            if (uiState.isLoggedIn) {
                TextButton(enabled = !uiState.isSyncing, onClick = { onRetry(AccessPriority.UserExplicit) }) {
                    if (uiState.isSyncing) HiLoadingSpinner(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Text(stringResource(R.string.settings_buddy_sync))
                }
            }
        }
        Surface(
            shape = HiShapeTokens.Medium,
            color = if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerLow,
            border = BorderStroke(
                if (eInkMode) 1.dp else 0.5.dp,
                if (eInkMode) HiEInkTokens.WireframeBorder else cs.outlineVariant.copy(alpha = 0.5f),
            ),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_buddy_readonly_notice),
                style = MaterialTheme.typography.bodySmall,
                color = if (eInkMode) HiEInkTokens.InkBlack else cs.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }
        if (uiState.isLoggedIn) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                uiState.syncedAt?.let { time ->
                    val formatted = remember(time) {
                        java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(time))
                    }
                    Text(stringResource(R.string.settings_buddy_last_sync, formatted), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
                uiState.manualCount?.let {
                    Text(stringResource(R.string.settings_buddy_sync_done, it), style = MaterialTheme.typography.bodySmall, color = cs.primary)
                }
                if (uiState.error != null && uiState.items.isNotEmpty()) {
                    Text(stringResource(uiState.error.messageRes), style = MaterialTheme.typography.bodySmall, color = cs.error)
                }
            }
        }
        if (!uiState.isLoggedIn) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(contentPadding), Alignment.Center) {
                HiEmptyState(
                    stringResource(R.string.common_error_login_required),
                    action = HiStateAction(stringResource(R.string.common_action_login), onOpenLogin),
                )
            }
            return
        }
        val loadState: HiLoadState<List<BuddyItem>> = when {
            uiState.items.isNotEmpty() -> HiLoadState.Content(uiState.items)
            uiState.error != null -> HiLoadState.Error(stringResource(uiState.error.messageRes), uiState.error.details)
            uiState.isSyncing && !uiState.hasSynced -> HiLoadState.Loading
            else -> HiLoadState.Empty
        }
        HiContentState(
            state = loadState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            skeleton = {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    repeat(4) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            HiSkeletonBlock(40.dp, 40.dp, HiShapeTokens.Full)
                            HiSkeletonBlock(140.dp, 18.dp)
                        }
                    }
                }
            },
            empty = {
                HiEmptyState(
                    stringResource(emptyRes),
                    action = HiStateAction(stringResource(R.string.common_action_refresh)) { onRetry(AccessPriority.UserExplicit) },
                )
            },
            error = { err ->
                HiErrorState(err.message, action = uiState.error?.toStateAction(onRetry, onOpenLogin), details = err.details)
            },
        ) { items ->
            val openProfileLabel = stringResource(R.string.thread_detail_open_profile)
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(top = 8.dp, bottom = contentPadding.calculateBottomPadding() + 24.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(items, key = { it.uid }, contentType = { "buddy_row" }) { item ->
                    val clickModifier = if (onOpenUserProfile != null) {
                        Modifier.clickable(role = Role.Button, onClickLabel = openProfileLabel) {
                            onOpenUserProfile(item.uid, item.username)
                        }
                    } else Modifier
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 64.dp)
                                .then(clickModifier)
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (showAvatars) {
                                UserAvatarCircle(
                                    avatarUrl = item.avatarUrl ?: accountAvatarUrl(item.uid, forumServer),
                                    displayName = item.username,
                                    size = 40.dp,
                                )
                            }
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = item.username,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    RemarkBadge(item.uid, item.username, 80.dp)
                                }
                                if (item.comment.isNotBlank()) {
                                    Text(
                                        text = stringResource(R.string.settings_buddy_forum_note, item.comment),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (eInkMode) HiEInkTokens.InkSecondary else cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        if (item.uid != items.last().uid) {
                            HorizontalDivider(
                                Modifier.padding(start = if (showAvatars) 68.dp else 16.dp, end = 16.dp),
                                thickness = 0.5.dp,
                                color = cs.outlineVariant.copy(alpha = 0.5f),
                            )
                        }
                    }
                }
            }
        }
    }
}
