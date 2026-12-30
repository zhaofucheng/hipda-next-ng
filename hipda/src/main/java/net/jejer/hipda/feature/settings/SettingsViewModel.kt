package net.jejer.hipda.feature.settings

import net.jejer.hipda.data.auth.AuthRepository
import net.jejer.hipda.data.threadlist.ThreadListRepository
import net.jejer.hipda.data.threadlist.ThreadListBatchResult
import net.jejer.hipda.data.threadlist.ThreadListQuery
import net.jejer.hipda.data.threadlist.ThreadListError
import net.jejer.hipda.ui.shell.ForumMetadataRegistry
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import net.jejer.hipda.R
import net.jejer.hipda.data.settings.ShellLayoutMode
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.ReadingDividerStyle
import net.jejer.hipda.data.settings.BlacklistDisplayMode
import net.jejer.hipda.data.settings.DarkBackground
import net.jejer.hipda.data.settings.DirectConnectMode
import net.jejer.hipda.data.settings.DohSettings
import net.jejer.hipda.data.settings.ForumSwitchStyle
import net.jejer.hipda.data.settings.HapticFeedbackLevel
import net.jejer.hipda.data.settings.HapticAction
import net.jejer.hipda.data.settings.LightBackground
import net.jejer.hipda.data.settings.PostImageQuality
import net.jejer.hipda.data.settings.ScreenOrientationMode
import net.jejer.hipda.data.settings.SettingsRepository
import net.jejer.hipda.data.settings.SwipePagingMode
import net.jejer.hipda.data.settings.ThemeMode
import net.jejer.hipda.data.settings.ThreadListLayout
import net.jejer.hipda.data.settings.ThreadListOrder
import net.jejer.hipda.data.settings.ThreadListTime
import net.jejer.hipda.data.settings.ThreadLongPressAction
import net.jejer.hipda.service.NotificationPoster
import net.jejer.hipda.service.NotificationScheduler

@Immutable
data class ForumAccess(val fid: Int, val message: Int? = null)

@Immutable
data class SettingsUiState(
    val forumAccess: ForumAccess? = null,
    val settings: AppSettings = AppSettings(),
    val imageCacheSizeBytes: Long = 0L,
    val isClearingImageCache: Boolean = false,
    val isClearingWebCache: Boolean = false,
    val errorLogsText: String? = null,
    val isLoadingLogs: Boolean = false,
) {
    val autoSwitchedLandscapeForThreePane: Boolean get() = settings.autoOrientationReturnTarget != null
}

/** 设置与版块管理 ViewModel：所有更改实时写入 [SettingsRepository]，通知开关联动 [NotificationScheduler]。 */
class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val notificationScheduler: NotificationScheduler,
    private val cacheManager: SettingsCacheManager,
    private val errorLogStore: SettingsErrorLogStore,
    private val notificationPoster: NotificationPoster? = null,
    private val auth: AuthRepository? = null,
    private val threadLists: ThreadListRepository? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    private var owner: String? = null

    init {
        viewModelScope.launch {
            combine(settingsRepository.settings, auth?.currentAccount ?: flowOf(null)) { settings, account ->
                settings to account?.uid
            }.collect { (settings, uid) ->
                val changed = uid != owner
                owner = uid
                val visible = ForumMetadataRegistry.followed(settings, uid)
                _uiState.update { it.copy(
                    settings = settings.copy(followedForums = visible),
                    forumAccess = it.forumAccess.takeUnless { changed },
                ) }
            }
        }
        refreshImageCacheSize()
    }

    fun setThemeMode(mode: ThemeMode) = persist { settingsRepository.setThemeMode(mode) }
    fun setDarkBackground(background: DarkBackground) = persist { settingsRepository.setDarkBackground(background) }
    fun setLightBackground(background: LightBackground) = persist { settingsRepository.setLightBackground(background) }
    fun setThemeSeed(seed: String) = persist { settingsRepository.setThemeSeed(seed) }
    fun setNavBarTinted(enabled: Boolean) = persist { settingsRepository.setNavBarTinted(enabled) }
    fun setEInkModeEnabled(enabled: Boolean) = persist { settingsRepository.setEInkModeEnabled(enabled) }
    fun setEInkBoldText(enabled: Boolean) = persist { settingsRepository.setEInkBoldText(enabled) }
    fun setScreenOrientation(mode: ScreenOrientationMode) = persist { settingsRepository.setScreenOrientation(mode) }

    fun applyShellLayoutMode(mode: ShellLayoutMode, canRotateToThreePane: Boolean) =
        persist { settingsRepository.setShellLayoutMode(mode, canRotateToThreePane) }

    fun setLandscapeCompactThreePane(enabled: Boolean) = persist { settingsRepository.setLandscapeCompactThreePane(enabled) }
    fun setThreadListLayout(layout: ThreadListLayout) = persist { settingsRepository.setThreadListLayout(layout) }
    fun setThreadListOrder(order: ThreadListOrder) = persist { settingsRepository.setThreadListOrder(order) }
    fun setThreadListTime(time: ThreadListTime) = persist { settingsRepository.setThreadListTime(time) }
    fun setShowTodayInThreadList(show: Boolean) = persist { settingsRepository.setShowTodayInThreadList(show) }
    fun setThreadListZebra(enabled: Boolean) = persist { settingsRepository.setThreadListZebra(enabled) }
    fun setShowAvatars(enabled: Boolean) = persist { settingsRepository.setShowAvatars(enabled) }
    fun setBlacklistDisplayMode(mode: BlacklistDisplayMode) = persist { settingsRepository.setBlacklistDisplayMode(mode) }
    fun setTitleFontSizeSp(sizeSp: Int) = persist { settingsRepository.setTitleFontSizeSp(sizeSp) }
    fun setBodyFontSizeSp(sizeSp: Int) = persist { settingsRepository.setBodyFontSizeSp(sizeSp) }
    fun setLinkedFontSizeSp(sizeSp: Int) = persist { settingsRepository.setLinkedFontSizeSp(sizeSp) }
    fun setLinkTitleBodyFontSize(linked: Boolean) = persist { settingsRepository.setLinkTitleBodyFontSize(linked) }
    fun setLineHeightMultiplier(multiplier: Float) = persist { settingsRepository.setLineHeightMultiplier(multiplier) }
    fun setReadingDividerStyle(style: ReadingDividerStyle) = persist { settingsRepository.setReadingDividerStyle(style) }
    fun resetTypographyDefaults() = persist { settingsRepository.resetTypographyDefaults() }
    fun setReadingFontId(fontId: String) = persist { settingsRepository.setReadingFontId(fontId) }
    fun setAutoHideTopBarOnScroll(enabled: Boolean) = persist { settingsRepository.setAutoHideTopBarOnScroll(enabled) }
    fun setFloatingControls(scale: Int, transparency: Int, toolbarGapDp: Int) = persist { settingsRepository.setFloatingControls(scale, transparency, toolbarGapDp) }
    fun setFloatingPagingEnabled(enabled: Boolean) = persist { settingsRepository.setFloatingPagingEnabled(enabled) }
    fun setSwipePagingMode(mode: SwipePagingMode) = persist { settingsRepository.setSwipePagingMode(mode) }
    fun setVolumeKeyPagingEnabled(enabled: Boolean) = persist { settingsRepository.setVolumeKeyPagingEnabled(enabled) }
    fun setReverseVolumePaging(enabled: Boolean) = persist { settingsRepository.setReverseVolumePaging(enabled) }
    fun setEInkReadingGuide(enabled: Boolean) = persist { settingsRepository.setEInkReadingGuide(enabled) }
    fun setThreadLongPressAction(action: ThreadLongPressAction) = persist { settingsRepository.setThreadLongPressAction(action) }
    fun setHapticFeedbackLevel(level: HapticFeedbackLevel) = persist { settingsRepository.setHapticFeedbackLevel(level) }
    fun setHapticActionEnabled(action: HapticAction, enabled: Boolean) = persist { settingsRepository.setHapticActionEnabled(action, enabled) }
    fun setAnimationsEnabled(enabled: Boolean) = persist { settingsRepository.setAnimationsEnabled(enabled) }
    fun setSwipeBackEnabled(enabled: Boolean) = persist { settingsRepository.setSwipeBackEnabled(enabled) }
    fun setForumSwitchStyle(style: ForumSwitchStyle) = persist { settingsRepository.setForumSwitchStyle(style) }
    fun setRefreshOnForumSwitch(enabled: Boolean) = persist { settingsRepository.setRefreshOnForumSwitch(enabled) }
    fun setFloatingRefreshEnabled(enabled: Boolean) = persist { settingsRepository.setFloatingRefreshEnabled(enabled) }
    fun setDirectConnectMode(mode: DirectConnectMode) = persist { settingsRepository.setDirectConnectMode(mode) }
    fun setDoh(value: DohSettings, forumServer: String, onFailure: () -> Unit = {}) =
        persist(onFailure) { settingsRepository.setDoh(value, forumServer) }
    fun setPostImageQuality(quality: PostImageQuality) = persist { settingsRepository.setPostImageQuality(quality) }
    fun setThreadPrefetchEnabled(enabled: Boolean) = persist { settingsRepository.setThreadPrefetchEnabled(enabled) }
    fun setOpenLinksInApp(enabled: Boolean) = persist { settingsRepository.setOpenLinksInApp(enabled) }
    fun setVideoCardEnabled(enabled: Boolean) = persist { settingsRepository.setVideoCardEnabled(enabled) }
    fun setShowStickyThreads(show: Boolean) = persist { settingsRepository.setShowStickyThreads(show) }
    fun setTailEnabled(enabled: Boolean) = persist { settingsRepository.setTailEnabled(enabled) }
    fun setTailText(text: String) = persist { settingsRepository.setTailText(text.trim()) }
    fun setTailUrl(rawUrl: String): Boolean = SettingsUrlValidator.validateTailUrl(rawUrl)?.let { valid ->
        persist { settingsRepository.setTailUrl(valid) }; true
    } ?: false

    private suspend fun saveForums(ids: List<Int>, uid: String?) {
        val restricted = ids.withIndex().filter { ForumMetadataRegistry.resolve(it.value).restricted }
            .associate { it.value to it.index }
        if (uid != null && (restricted.isNotEmpty() || uid in _uiState.value.settings.restrictedForumPositions)) {
            settingsRepository.setForumOrder(ids.filterNot(restricted::containsKey), uid, restricted)
        } else {
            settingsRepository.setFollowedForums(ids.filterNot(restricted::containsKey))
        }
    }

    fun addFollowedForum(fid: Int) {
        val cur = _uiState.value.settings.followedForums
        if (fid <= 0 || fid in cur) return
        val uid = owner
        if (!ForumMetadataRegistry.resolve(fid).restricted) {
            persist { saveForums(cur + fid, uid) }
            return
        }
        if (uid == null || auth?.currentAccount?.value?.uid != uid) {
            _uiState.update { it.copy(forumAccess = ForumAccess(fid, R.string.forum_access_login)) }
            return
        }
        if (_uiState.value.forumAccess?.let { it.message == null } == true) return
        val pending = ForumAccess(fid)
        _uiState.update { it.copy(forumAccess = pending) }
        fun finish(message: Int?) {
            _uiState.update { if (it.forumAccess !== pending) it else it.copy(forumAccess = message?.let { id -> ForumAccess(fid, id) }) }
        }
        persist(onFailure = { finish(R.string.forum_access_retry) }) {
            val result = threadLists?.loadPage(ThreadListQuery(fid), maxAutoBackfillPages = 1)
            if (auth.currentAccount.value?.uid != uid || _uiState.value.forumAccess !== pending) return@persist
            when {
                result is ThreadListBatchResult && result.verifiedForumId == fid &&
                    result.meta.session.isLoggedIn && result.meta.session.uid == uid -> {
                    saveForums((_uiState.value.settings.followedForums + fid).distinct(), uid)
                    finish(null)
                }
                result is ThreadListError.SiteError &&
                    listOf("权限", "管理员", "版主", "用户组", "无权").any(result.message::contains) -> finish(R.string.forum_access_denied)
                result is ThreadListError.AuthRequired -> finish(R.string.forum_access_login)
                else -> finish(R.string.forum_access_retry)
            }
        }
    }

    fun removeFollowedForum(fid: Int) {
        val cur = _uiState.value.settings.followedForums
        if (fid in cur) persist { saveForums(cur.filterNot { it == fid }, owner) }
    }

    fun moveFollowedForum(fromIndex: Int, toIndex: Int) {
        val cur = _uiState.value.settings.followedForums
        if (fromIndex in cur.indices && toIndex in cur.indices && fromIndex != toIndex) {
            persist { saveForums(cur.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }, owner) }
        }
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        val interval = _uiState.value.settings.notificationPollIntervalMinutes
        notificationScheduler.syncSchedule(enabled, interval, replaceExisting = false)
        if (!enabled) {
            notificationPoster?.cancel()
        }
        persist { settingsRepository.setNotificationsEnabled(enabled) }
    }

    fun setNotificationPollIntervalMinutes(intervalMinutes: Int) {
        val safe = intervalMinutes.takeIf { it in AppSettings.ALLOWED_NOTIFICATION_POLL_INTERVALS }
            ?: AppSettings.DEFAULT_NOTIFICATION_POLL_INTERVAL_MINUTES
        if (_uiState.value.settings.notificationsEnabled) {
            notificationScheduler.syncSchedule(
                notificationsEnabled = true,
                pollIntervalMinutes = safe,
                replaceExisting = true,
            )
        }
        persist { settingsRepository.setNotificationPollIntervalMinutes(safe) }
    }

    fun setSilentModeEnabled(enabled: Boolean) = persist { settingsRepository.setSilentModeEnabled(enabled) }
    fun setSilentBeginMinutes(minutes: Int) = persist { settingsRepository.setSilentBeginMinutes(minutes) }
    fun setSilentEndMinutes(minutes: Int) = persist { settingsRepository.setSilentEndMinutes(minutes) }
    fun setForumServer(rawServer: String): Boolean = SettingsUrlValidator.validateForumServer(rawServer)?.let { valid ->
        persist { settingsRepository.setForumServer(valid) }; true
    } ?: false

    fun setImageCacheLimitMb(limitMb: Int) = persist { settingsRepository.setImageCacheLimitMb(limitMb) }

    fun refreshImageCacheSize() {
        viewModelScope.launch {
            val size = runCatching { cacheManager.getImageCacheSizeBytes() }.getOrDefault(0L)
            _uiState.update { it.copy(imageCacheSizeBytes = size) }
        }
    }

    fun clearImageCache(onCleared: (formattedSize: String) -> Unit) {
        if (_uiState.value.isClearingImageCache) return
        _uiState.update { it.copy(isClearingImageCache = true) }
        viewModelScope.launch {
            val freed = try { cacheManager.clearImageCache() } catch (e: CancellationException) { throw e } catch (_: Exception) { 0L }
                .also {
                    val remaining = runCatching { cacheManager.getImageCacheSizeBytes() }.getOrDefault(0L)
                    _uiState.update { s -> s.copy(isClearingImageCache = false, imageCacheSizeBytes = remaining) }
                }
            onCleared(formatCacheSizeBytes(freed))
        }
    }

    fun clearWebCache(onCleared: (formattedSize: String) -> Unit) {
        if (_uiState.value.isClearingWebCache) return
        _uiState.update { it.copy(isClearingWebCache = true) }
        viewModelScope.launch {
            val freed = try { cacheManager.clearWebCache() } catch (e: CancellationException) { throw e } catch (_: Exception) { 0L }
                .also { _uiState.update { s -> s.copy(isClearingWebCache = false) } }
            onCleared(formatCacheSizeBytes(freed))
        }
    }

    fun loadErrorLogs(onLoaded: ((String) -> Unit)? = null) {
        _uiState.update { it.copy(isLoadingLogs = true) }
        viewModelScope.launch {
            val sanitized = try { ErrorLogSanitizer.sanitize(errorLogStore.readSanitizedLogs()) } catch (e: CancellationException) { throw e } catch (_: Exception) { "" }
            _uiState.update { it.copy(isLoadingLogs = false, errorLogsText = sanitized) }
            onLoaded?.invoke(sanitized)
        }
    }

    private fun persist(onFailure: () -> Unit = {}, block: suspend () -> Unit) {
        viewModelScope.launch { try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { onFailure() } }
    }
}
