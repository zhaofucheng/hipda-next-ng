package net.jejer.hipda.data.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import net.jejer.hipda.ui.shell.SHELL_MIDDLE_PANE_DRAG_MIN_WIDTH_DP

/**
 * 共享内存测试替身：基于 [MutableStateFlow] 完整实现 [SettingsRepository] 全部写方法。
 * 需要记录写入或自定义行为的单测直接继承本类并覆写对应方法即可。
 */
open class FakeSettingsRepository(
    val state: MutableStateFlow<AppSettings>,
) : SettingsRepository {

    constructor(initial: AppSettings = AppSettings()) : this(MutableStateFlow(initial))

    override val settings: StateFlow<AppSettings> = state.asStateFlow()

    override suspend fun setThemeMode(themeMode: ThemeMode) =
        state.update { it.copy(themeMode = themeMode) }

    override suspend fun setPureBlack(enabled: Boolean) =
        state.update {
            it.copy(
                pureBlack = enabled,
                darkBackground = if (enabled) DarkBackground.PURE_BLACK else DarkBackground.DARK,
            )
        }

    override suspend fun setDarkBackground(background: DarkBackground) =
        state.update {
            it.copy(
                darkBackground = background,
                pureBlack = background == DarkBackground.PURE_BLACK,
            )
        }

    override suspend fun setLightBackground(background: LightBackground) =
        state.update { it.copy(lightBackground = background) }

    override suspend fun setThemeSeed(themeSeed: String) =
        state.update { it.copy(themeSeed = themeSeed) }

    override suspend fun setNavBarTinted(enabled: Boolean) =
        state.update { it.copy(navBarTinted = enabled) }

    override suspend fun setEInkModeEnabled(enabled: Boolean) =
        state.update { it.copy(eInkModeEnabled = enabled) }

    override suspend fun setEInkBoldText(enabled: Boolean) =
        state.update { it.copy(eInkBoldText = enabled) }

    override suspend fun setScreenOrientation(mode: ScreenOrientationMode) =
        state.update { it.copy(screenOrientation = mode, autoOrientationReturnTarget = null) }

    override suspend fun setShellLayoutMode(mode: ShellLayoutMode, canRotateToThreePane: Boolean) =
        state.update { it.withShellLayout(mode, canRotateToThreePane) }

    override suspend fun setLandscapeCompactThreePane(enabled: Boolean) =
        state.update { it.copy(landscapeCompactThreePane = enabled) }

    override suspend fun setThreadListLayout(layout: ThreadListLayout) =
        state.update { it.copy(threadListLayout = layout) }

    override suspend fun setThreadListOrder(order: ThreadListOrder) =
        state.update { it.copy(threadListOrder = order) }

    override suspend fun setThreadListTime(time: ThreadListTime) =
        state.update { it.copy(threadListTime = time) }

    override suspend fun setShowTodayInThreadList(show: Boolean) =
        state.update { it.copy(showTodayInThreadList = show) }

    override suspend fun setThreadListZebra(enabled: Boolean) =
        state.update { it.copy(threadListZebra = enabled) }

    override suspend fun setShowAvatars(enabled: Boolean) =
        state.update { it.copy(showAvatars = enabled) }

    override suspend fun setBlacklistDisplayMode(mode: BlacklistDisplayMode) =
        state.update { it.copy(blacklistDisplayMode = mode) }

    override suspend fun setFontStep(step: Int) =
        state.update {
            val sp = AppSettings.migrateLegacyFontStepToSp(step)
            it.copy(fontStep = step, titleFontSizeSp = sp, bodyFontSizeSp = sp)
        }

    override suspend fun setTitleFontSizeSp(sizeSp: Int) =
        state.update {
            it.copy(titleFontSizeSp = sizeSp.coerceIn(AppSettings.MIN_TITLE_FONT_SIZE_SP, AppSettings.MAX_TITLE_FONT_SIZE_SP))
        }

    override suspend fun setBodyFontSizeSp(sizeSp: Int) =
        state.update {
            it.copy(bodyFontSizeSp = sizeSp.coerceIn(AppSettings.MIN_BODY_FONT_SIZE_SP, AppSettings.MAX_BODY_FONT_SIZE_SP))
        }

    override suspend fun setLinkedFontSizeSp(sizeSp: Int) = state.update {
        val size = sizeSp.coerceIn(AppSettings.MIN_TITLE_FONT_SIZE_SP, AppSettings.MAX_TITLE_FONT_SIZE_SP)
        it.copy(linkTitleBodyFontSize = true, titleFontSizeSp = size, bodyFontSizeSp = size)
    }

    override suspend fun setLinkTitleBodyFontSize(linked: Boolean) =
        state.update { it.copy(linkTitleBodyFontSize = linked) }

    override suspend fun setLineSpacing(lineSpacing: LineSpacing) =
        state.update {
            it.copy(
                lineSpacing = lineSpacing,
                lineHeightMultiplier = AppSettings.migrateLegacyLineSpacing(lineSpacing),
            )
        }

    override suspend fun setLineHeightMultiplier(multiplier: Float) =
        state.update { it.copy(lineHeightMultiplier = AppSettings.snapLineHeightMultiplier(multiplier)) }

    override suspend fun setReadingDividerStyle(style: ReadingDividerStyle) =
        state.update { it.copy(readingDividerStyle = style) }

    override suspend fun setFloatingControls(scale: Int, transparency: Int, toolbarGapDp: Int) =
        state.update { it.copy(floatingControlScalePercent = scale, floatingControlTransparencyPercent = transparency, threadToolbarGapDp = toolbarGapDp) }

    override suspend fun resetTypographyDefaults() =
        state.update {
            it.copy(
                fontStep = AppSettings.DEFAULT_FONT_STEP,
                titleFontSizeSp = AppSettings.DEFAULT_TITLE_FONT_SIZE_SP,
                bodyFontSizeSp = AppSettings.DEFAULT_BODY_FONT_SIZE_SP,
                linkTitleBodyFontSize = true,
                lineSpacing = LineSpacing.STANDARD,
                lineHeightMultiplier = AppSettings.DEFAULT_LINE_HEIGHT_MULTIPLIER,
                readingDividerStyle = ReadingDividerStyle.STANDARD,
                readingFontId = AppSettings.READING_FONT_SYSTEM_DEFAULT,
            )
        }

    override suspend fun setReadingFontId(fontId: String) =
        state.update { it.copy(readingFontId = fontId.trim().ifEmpty { AppSettings.READING_FONT_SYSTEM_DEFAULT }) }

    override suspend fun setForumListPreviewExpanded(expanded: Boolean) =
        state.update { it.copy(forumListPreviewExpanded = expanded) }

    override suspend fun setAutoHideTopBarOnScroll(enabled: Boolean) =
        state.update { it.copy(autoHideTopBarOnScroll = enabled) }

    override suspend fun setFloatingPagingEnabled(enabled: Boolean) =
        state.update { it.copy(floatingPagingEnabled = enabled) }

    override suspend fun setSwipePagingMode(mode: SwipePagingMode) =
        state.update { it.copy(swipePagingMode = mode) }

    override suspend fun setVolumeKeyPagingEnabled(enabled: Boolean) =
        state.update { it.copy(volumeKeyPagingEnabled = enabled) }

    override suspend fun setReverseVolumePaging(enabled: Boolean) =
        state.update { it.copy(reverseVolumePaging = enabled) }

    override suspend fun setEInkReadingGuide(enabled: Boolean) =
        state.update { it.copy(eInkReadingGuide = enabled) }

    override suspend fun setThreadLongPressAction(action: ThreadLongPressAction) =
        state.update { it.copy(threadLongPressAction = action) }

    override suspend fun setHapticFeedbackLevel(level: HapticFeedbackLevel) =
        state.update { it.copy(hapticFeedbackLevel = level) }

    override suspend fun setHapticActionEnabled(action: HapticAction, enabled: Boolean) = state.update {
        it.copy(disabledHaptics = if (enabled) it.disabledHaptics - action else it.disabledHaptics + action)
    }

    override suspend fun setAnimationsEnabled(enabled: Boolean) = state.update { it.copy(animationsEnabled = enabled) }

    override suspend fun setSwipeBackEnabled(enabled: Boolean) =
        state.update { it.copy(swipeBackEnabled = enabled) }

    override suspend fun setFollowedForums(forumIds: List<Int>) =
        state.update { it.copy(followedForums = forumIds) }

    override suspend fun setForumSwitchStyle(style: ForumSwitchStyle) =
        state.update { it.copy(forumSwitchStyle = style) }

    override suspend fun setRefreshOnForumSwitch(enabled: Boolean) =
        state.update { it.copy(refreshOnForumSwitch = enabled) }

    override suspend fun setFloatingRefreshEnabled(enabled: Boolean) =
        state.update { it.copy(floatingRefreshEnabled = enabled) }

    override suspend fun setFloatingRefreshDock(xRatio: Float, yRatio: Float) =
        state.update {
            val clampedX = xRatio.takeIf { v -> v.isFinite() }?.coerceIn(0f, 1f)
                ?: AppSettings.DEFAULT_FLOATING_REFRESH_X_RATIO
            val clampedY = yRatio.takeIf { v -> v.isFinite() }?.coerceIn(0.05f, 1f)
                ?: AppSettings.DEFAULT_FLOATING_REFRESH_Y_RATIO
            it.copy(
                floatingRefreshXRatio = clampedX,
                floatingRefreshOnRight = clampedX >= 0.5f,
                floatingRefreshYRatio = clampedY,
            )
        }

    override suspend fun setShowStickyThreads(show: Boolean) =
        state.update { it.copy(showStickyThreads = show) }

    override suspend fun setSortByPostTime(fid: Int, sortByPostTime: Boolean) =
        state.update { it.copy(sortByPostTime = it.sortByPostTime + (fid to sortByPostTime)) }

    override suspend fun setTailEnabled(enabled: Boolean) =
        state.update { it.copy(tailEnabled = enabled) }

    override suspend fun setTailText(text: String) =
        state.update { it.copy(tailText = text) }

    override suspend fun setTailUrl(url: String) =
        state.update { it.copy(tailUrl = url) }

    override suspend fun setNotificationsEnabled(enabled: Boolean) =
        state.update { it.copy(notificationsEnabled = enabled) }

    override suspend fun setNotificationPollIntervalMinutes(intervalMinutes: Int) =
        state.update {
            it.copy(
                notificationPollIntervalMinutes = intervalMinutes.takeIf { v -> v in AppSettings.ALLOWED_NOTIFICATION_POLL_INTERVALS }
                    ?: AppSettings.DEFAULT_NOTIFICATION_POLL_INTERVAL_MINUTES,
            )
        }

    override suspend fun setNotificationPermissionPrompted(prompted: Boolean) =
        state.update { it.copy(notificationPermissionPrompted = prompted) }

    override suspend fun setSilentModeEnabled(enabled: Boolean) =
        state.update { it.copy(silentModeEnabled = enabled) }

    override suspend fun setSilentBeginMinutes(minutes: Int) =
        state.update { it.copy(silentBeginMinutes = minutes) }

    override suspend fun setSilentEndMinutes(minutes: Int) =
        state.update { it.copy(silentEndMinutes = minutes) }

    override suspend fun setForumServer(server: String) {
        val next = normalizeForumServer(server) ?: AppSettings.DEFAULT_FORUM_SERVER
        state.update {
            if (it.forumServer == next) it else it.copy(forumServer = next, doh = it.doh.select(null))
        }
    }

    override suspend fun setDoh(value: DohSettings, forumServer: String) {
        val expected = normalizeForumServer(forumServer) ?: return
        state.update { if (it.forumServer == expected) it.copy(doh = value.normalized()) else it }
    }

    override suspend fun setDirectConnectMode(mode: DirectConnectMode) =
        state.update { it.copy(directConnectMode = mode) }

    override suspend fun setPostImageQuality(quality: PostImageQuality) =
        state.update { it.copy(postImageQuality = quality) }

    override suspend fun setThreadPrefetchEnabled(enabled: Boolean) =
        state.update { it.copy(threadPrefetchEnabled = enabled) }

    override suspend fun setOpenLinksInApp(enabled: Boolean) =
        state.update { it.copy(openLinksInApp = enabled) }

    override suspend fun setVideoCardEnabled(enabled: Boolean) =
        state.update { it.copy(videoCardEnabled = enabled) }

    override suspend fun setImageCacheLimitMb(limitMb: Int) =
        state.update { it.copy(imageCacheLimitMb = limitMb) }

    override suspend fun setPaneSplitPortrait(split: PaneSplit) =
        state.update { it.copy(paneSplitPortrait = split, paneMiddleWidthPortraitDp = null) }

    override suspend fun setPaneSplitLandscape(split: PaneSplit) =
        state.update { it.copy(paneSplitLandscape = split, paneMiddleWidthLandscapeDp = null) }

    override suspend fun setPaneMiddleWidthPortraitDp(widthDp: Int?) {
        val sanitized = widthDp?.takeIf { it >= SHELL_MIDDLE_PANE_DRAG_MIN_WIDTH_DP }
        state.update {
            if (sanitized != null) it.copy(paneMiddleWidthPortraitDp = sanitized, paneSplitPortrait = PaneSplit.DEFAULT)
            else it.copy(paneMiddleWidthPortraitDp = null)
        }
    }

    override suspend fun setPaneMiddleWidthLandscapeDp(widthDp: Int?) {
        val sanitized = widthDp?.takeIf { it >= SHELL_MIDDLE_PANE_DRAG_MIN_WIDTH_DP }
        state.update {
            if (sanitized != null) it.copy(paneMiddleWidthLandscapeDp = sanitized, paneSplitLandscape = PaneSplit.DEFAULT)
            else it.copy(paneMiddleWidthLandscapeDp = null)
        }
    }

    override suspend fun setSidebarCollapsedPortrait(collapsed: Boolean) =
        state.update { it.copy(sidebarCollapsedPortrait = collapsed) }

    override suspend fun setSidebarCollapsedLandscape(collapsed: Boolean) =
        state.update { it.copy(sidebarCollapsedLandscape = collapsed) }

    override suspend fun setSidebarQuickTogglesExpanded(expanded: Boolean) =
        state.update { it.copy(sidebarQuickTogglesExpanded = expanded) }
}
