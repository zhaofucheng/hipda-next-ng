package net.jejer.hipda.data.settings

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow

enum class SettingsIssue { ReadFailed, Recovered, InvalidServer }

/**
 * Reactive store for [AppSettings] backed by Preferences DataStore.
 */
interface SettingsRepository {
    /** Returns the settings committed by the reset without another disk read. */
    suspend fun restoreDefaults(): AppSettings = error("Settings reset unavailable")


    /**
     * Cold [Flow] emitting the current [AppSettings] whenever any setting changes.
     * Unrecognized enum names or corrupted preference values safely fall back to defaults.
     */
    val settings: Flow<AppSettings>

    /** Always waits for the durable settings, including when the first value matches the mirror. */
    val confirmedSettings: Flow<AppSettings> get() = settings
    val readIssue: StateFlow<SettingsIssue?>? get() = null
    fun acknowledgeIssue() = Unit

    /** 网络请求使用同一份论坛地址与解析配置。只有启动镜像提示已选 DoH 时才需等权威值。 */
    suspend fun awaitNetworkSettings(): AppSettings = settings.first { !it.dohPending }

    // 外观与阅读
    suspend fun setThemeMode(themeMode: ThemeMode)
    suspend fun setPureBlack(enabled: Boolean)
    suspend fun setDarkBackground(background: DarkBackground) {
        setPureBlack(background == DarkBackground.PURE_BLACK)
    }
    suspend fun setLightBackground(background: LightBackground)
    suspend fun setThemeSeed(themeSeed: String)
    suspend fun setNavBarTinted(enabled: Boolean) {}
    suspend fun setEInkModeEnabled(enabled: Boolean) {}
    suspend fun setEInkBoldText(enabled: Boolean) {}
    suspend fun setScreenOrientation(mode: ScreenOrientationMode) {}
    suspend fun setShellLayoutMode(mode: ShellLayoutMode, canRotateToThreePane: Boolean = false) {}
    suspend fun setLandscapeCompactThreePane(enabled: Boolean) {}
    suspend fun setThreadListLayout(layout: ThreadListLayout)
    suspend fun setThreadListOrder(order: ThreadListOrder) {}
    suspend fun setThreadListTime(time: ThreadListTime)
    suspend fun setShowTodayInThreadList(show: Boolean)
    suspend fun setThreadListZebra(enabled: Boolean)
    suspend fun setShowAvatars(enabled: Boolean) {}
    suspend fun setBlacklistDisplayMode(mode: BlacklistDisplayMode) {}
    suspend fun setFontStep(step: Int)
    suspend fun setTitleFontSizeSp(sizeSp: Int) {}
    suspend fun setBodyFontSizeSp(sizeSp: Int) {}
    suspend fun setLinkedFontSizeSp(sizeSp: Int) {}
    suspend fun setLinkTitleBodyFontSize(linked: Boolean) {}
    suspend fun setLineSpacing(lineSpacing: LineSpacing)
    suspend fun setLineHeightMultiplier(multiplier: Float) {}
    suspend fun setReadingDividerStyle(style: ReadingDividerStyle) {}
    suspend fun resetTypographyDefaults() {}
    suspend fun setReadingFontId(fontId: String) {}
    suspend fun setForumListPreviewExpanded(expanded: Boolean) {}
    suspend fun setAutoHideTopBarOnScroll(enabled: Boolean) {}
    suspend fun setFloatingControls(scale: Int, transparency: Int, toolbarGapDp: Int) {}
    suspend fun setFloatingPagingEnabled(enabled: Boolean) {}
    suspend fun setSwipePagingMode(mode: SwipePagingMode) {}
    suspend fun setVolumeKeyPagingEnabled(enabled: Boolean) {}
    suspend fun setReverseVolumePaging(enabled: Boolean) {}
    suspend fun setEInkReadingGuide(enabled: Boolean) {}
    suspend fun setThreadTopBarPinnedActions(actions: List<ThreadTopBarAction>) {}
    suspend fun setThreadLongPressAction(action: ThreadLongPressAction) {}
    suspend fun setHapticFeedbackLevel(level: HapticFeedbackLevel) {}
    suspend fun setHapticActionEnabled(action: HapticAction, enabled: Boolean) {}
    suspend fun setAnimationsEnabled(enabled: Boolean) {}
    suspend fun setSwipeBackEnabled(enabled: Boolean)

    // 论坛与发帖
    suspend fun setFollowedForums(forumIds: List<Int>)
    suspend fun setForumOrder(forumIds: List<Int>, uid: String, positions: Map<Int, Int>) = setFollowedForums(forumIds)
    suspend fun setForumSwitchStyle(style: ForumSwitchStyle)
    suspend fun setRefreshOnForumSwitch(enabled: Boolean)
    suspend fun setFloatingRefreshEnabled(enabled: Boolean) {}
    suspend fun setFloatingRefreshDock(xRatio: Float, yRatio: Float) {}
    suspend fun setShowStickyThreads(show: Boolean)
    suspend fun setSortByPostTime(fid: Int, sortByPostTime: Boolean)
    suspend fun setTailEnabled(enabled: Boolean)
    suspend fun setTailText(text: String)
    suspend fun setTailUrl(url: String)

    // 通知与免打扰
    suspend fun setNotificationsEnabled(enabled: Boolean)
    suspend fun setNotificationPollIntervalMinutes(intervalMinutes: Int) {}
    suspend fun setNotificationPermissionPrompted(prompted: Boolean) {}
    suspend fun setSilentModeEnabled(enabled: Boolean)
    suspend fun setSilentBeginMinutes(minutes: Int)
    suspend fun setSilentEndMinutes(minutes: Int)

    // 网络与缓存
    suspend fun setForumServer(server: String)
    suspend fun setDirectConnectMode(mode: DirectConnectMode)
    /** 仅在当前论坛仍为 [forumServer] 时写入，防止旧页面的选择应用到新论坛。 */
    suspend fun setDoh(value: DohSettings, forumServer: String)
    suspend fun setPostImageQuality(quality: PostImageQuality) {}
    suspend fun setThreadPrefetchEnabled(enabled: Boolean) {}
    suspend fun setOpenLinksInApp(enabled: Boolean) {}
    suspend fun setVideoCardEnabled(enabled: Boolean) {}
    suspend fun setImageCacheLimitMb(limitMb: Int)

    // 界面状态
    suspend fun setPaneSplitPortrait(split: PaneSplit)
    suspend fun setPaneSplitLandscape(split: PaneSplit)
    suspend fun setPaneMiddleWidthPortraitDp(widthDp: Int?)
    suspend fun setPaneMiddleWidthLandscapeDp(widthDp: Int?)
    suspend fun setSidebarCollapsedPortrait(collapsed: Boolean)
    suspend fun setSidebarCollapsedLandscape(collapsed: Boolean)
    suspend fun setSidebarQuickTogglesExpanded(expanded: Boolean)
}
