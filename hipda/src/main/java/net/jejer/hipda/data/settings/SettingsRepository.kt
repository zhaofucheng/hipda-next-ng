package net.jejer.hipda.data.settings

import kotlinx.coroutines.flow.Flow

/**
 * Reactive store for [AppSettings] backed by Preferences DataStore.
 */
interface SettingsRepository {

    /**
     * Cold [Flow] emitting the current [AppSettings] whenever any setting changes.
     * Unrecognized enum names or corrupted preference values safely fall back to defaults.
     */
    val settings: Flow<AppSettings>

    // 外观与阅读
    suspend fun setThemeMode(themeMode: ThemeMode)
    suspend fun setPureBlack(enabled: Boolean)
    suspend fun setDarkBackground(background: DarkBackground) {
        setPureBlack(background == DarkBackground.PURE_BLACK)
    }
    suspend fun setLightBackground(background: LightBackground)
    suspend fun setThemeSeed(themeSeed: String)
    suspend fun setNavBarTinted(enabled: Boolean) {}
    suspend fun setThreadListLayout(layout: ThreadListLayout)
    suspend fun setThreadListOrder(order: ThreadListOrder) {}
    suspend fun setThreadListZebra(enabled: Boolean)
    suspend fun setBlacklistDisplayMode(mode: BlacklistDisplayMode) {}
    suspend fun setFontStep(step: Int)
    suspend fun setLineSpacing(lineSpacing: LineSpacing)
    suspend fun setReadingFontId(fontId: String) {}
    suspend fun setSwipeBackEnabled(enabled: Boolean)

    // 论坛与发帖
    suspend fun setFollowedForums(forumIds: List<Int>)
    suspend fun setForumSwitchStyle(style: ForumSwitchStyle)
    suspend fun setRefreshOnForumSwitch(enabled: Boolean)
    suspend fun setFloatingRefreshEnabled(enabled: Boolean) {}
    suspend fun setFloatingRefreshDock(onRight: Boolean, yRatio: Float) {}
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
    suspend fun setAutoDirectConnectEnabled(enabled: Boolean)
    suspend fun setPostImageQuality(quality: PostImageQuality) {}
    suspend fun setThreadPrefetchEnabled(enabled: Boolean) {}
    suspend fun setImageCacheLimitMb(limitMb: Int)

    // 界面状态
    suspend fun setPaneSplitPortrait(split: PaneSplit)
    suspend fun setPaneSplitLandscape(split: PaneSplit)
    suspend fun setPaneMiddleWidthPortraitDp(widthDp: Int?)
    suspend fun setPaneMiddleWidthLandscapeDp(widthDp: Int?)
    suspend fun setSidebarCollapsedPortrait(collapsed: Boolean)
    suspend fun setSidebarCollapsedLandscape(collapsed: Boolean)
}
