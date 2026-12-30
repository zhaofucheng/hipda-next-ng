package net.jejer.hipda.data.settings

internal const val DefaultThreadToolbarGapDp = 10
internal const val DefaultEInkReadingGuide = true
internal val ThreadToolbarGapRange = 4..40

enum class ReadingDividerStyle { LIGHT, STANDARD, STRONG }

/**
 * Light/dark theme mode preference.
 */
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

/**
 * Light-mode eye-care background surface preset.
 */
enum class LightBackground {
    NG_CLASSIC,
    STANDARD,
    PURE_WHITE,
    WARM_PAPER,
    PALE_GREEN,
}

/**
 * Dark-mode background surface depth preset (Gray / Dark / Pure Black OLED).
 */
enum class DarkBackground {
    GRAY,
    DARK,
    PURE_BLACK,
}

/**
 * Thread list row element order (NG classic author-first vs title-first).
 */
enum class ThreadListOrder {
    AUTHOR_TOP,
    TITLE_TOP,
}

/** 列表时间仅控制显示，与各版块的排序偏好相互独立。 */
enum class ThreadListTime { LAST_REPLY, CREATED }

/**
 * Blacklist display behavior for threads and post floors.
 */
enum class BlacklistDisplayMode {
    HIDE,
    MARK,
}

/**
 * Thread list row layout mode.
 */
enum class ThreadListLayout {
    STANDARD,
    AVATAR,
}

/**
 * Reading body line spacing presets.
 */
enum class LineSpacing(val multiplier: Float) {
    COMPACT(1.45f),
    STANDARD(1.60f),
    LOOSE(1.85f),
}

enum class ShellLayoutMode { AUTO, SINGLE, SIDEBAR_SINGLE, THREE_PANE }

/** 窄屏版块切换方式，独立于页面布局偏好。 */
enum class ForumSwitchStyle {
    TABS,
    SIDEBAR,
}

enum class DirectConnectMode {
    SMART, IPV4_ONLY, SYSTEM;

    companion object {
        val Default = SYSTEM

        fun fromLegacy(enabled: Boolean?): DirectConnectMode = when (enabled) {
            true -> SMART
            false -> SYSTEM
            null -> Default
        }
    }
}

/** 滑动翻屏默认关闭。生效时，单指翻一屏，双指跟手滚动。 */
enum class SwipePagingMode {
    OFF,
    EINK_ONLY,
    ALWAYS,
}

enum class PostImageQuality {
    HIGH_PROGRESSIVE,
    WIFI_ONLY_HIGH,
    THUMB_ONLY,
    CLICK_TO_LOAD,
}

/**
 * App-wide screen orientation lock preference.
 */
enum class ScreenOrientationMode {
    AUTO,
    PORTRAIT,
    LANDSCAPE,
}

internal fun AppSettings.withShellLayout(mode: ShellLayoutMode, canRotateToThreePane: Boolean): AppSettings {
    if (mode != ShellLayoutMode.THREE_PANE) {
        return copy(
            shellLayoutMode = mode,
            screenOrientation = autoOrientationReturnTarget ?: screenOrientation,
            autoOrientationReturnTarget = null,
        )
    }
    if (!canRotateToThreePane || screenOrientation == ScreenOrientationMode.LANDSCAPE) return copy(shellLayoutMode = mode)
    return copy(
        shellLayoutMode = mode,
        screenOrientation = ScreenOrientationMode.LANDSCAPE,
        autoOrientationReturnTarget = screenOrientation,
    )
}

/**
 * Thread list item long-press behavior preference.
 */
enum class ThreadLongPressAction {
    PREVIEW,
    LAST_PAGE,
}

/**
 * App-wide haptic feedback intensity level.
 */
enum class HapticFeedbackLevel {
    OFF,
    LIGHT,
    STANDARD,
}

enum class HapticAction {
    OPEN_THREAD, SWITCH_FORUM, SWITCH_TAB, READING, LONG_PRESS, CONTROLS;

    companion object {
        fun fromNames(names: Set<*>): Set<HapticAction> = entries.filterTo(mutableSetOf()) { it.name in names }
    }
}

/**
 * Remembered list/detail split snap position per orientation.
 */
enum class PaneSplit {
    COLLAPSED,
    DEFAULT,
    BALANCED,
}

/**
 * Immutable snapshot of all user settings and persisted pane split states.
 */
data class AppSettings(
    // 外观与阅读
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val pureBlack: Boolean = true,
    val darkBackground: DarkBackground = if (pureBlack) DarkBackground.PURE_BLACK else DarkBackground.DARK,
    val lightBackground: LightBackground = LightBackground.NG_CLASSIC,
    val themeSeed: String = THEME_SEED_HIPDA,
    val navBarTinted: Boolean = false,
    val eInkModeEnabled: Boolean = false,
    val eInkBoldText: Boolean = true,
    val screenOrientation: ScreenOrientationMode = ScreenOrientationMode.AUTO,
    val autoOrientationReturnTarget: ScreenOrientationMode? = null,
    val shellLayoutMode: ShellLayoutMode = ShellLayoutMode.AUTO,
    val landscapeCompactThreePane: Boolean = true,
    val threadListLayout: ThreadListLayout = ThreadListLayout.AVATAR,
    val threadListOrder: ThreadListOrder = ThreadListOrder.AUTHOR_TOP,
    val threadListTime: ThreadListTime = ThreadListTime.LAST_REPLY,
    val showTodayInThreadList: Boolean = true,
    val threadListZebra: Boolean = false,
    val showAvatars: Boolean = true,
    val blacklistDisplayMode: BlacklistDisplayMode = BlacklistDisplayMode.MARK,
    val fontStep: Int = DEFAULT_FONT_STEP,
    val titleFontSizeSp: Int = DEFAULT_TITLE_FONT_SIZE_SP,
    val bodyFontSizeSp: Int = DEFAULT_BODY_FONT_SIZE_SP,
    val linkTitleBodyFontSize: Boolean = true,
    val lineSpacing: LineSpacing = LineSpacing.STANDARD,
    val lineHeightMultiplier: Float = DEFAULT_LINE_HEIGHT_MULTIPLIER,
    val readingFontId: String = READING_FONT_SYSTEM_DEFAULT,
    val forumListPreviewExpanded: Boolean = false,
    val autoHideTopBarOnScroll: Boolean = true,
    val floatingControlScalePercent: Int = 100,
    val floatingControlTransparencyPercent: Int = 50,
    val readingDividerStyle: ReadingDividerStyle = ReadingDividerStyle.STANDARD,
    val threadToolbarGapDp: Int = DefaultThreadToolbarGapDp,
    val floatingPagingEnabled: Boolean = false,
    val swipePagingMode: SwipePagingMode = SwipePagingMode.OFF,
    val volumeKeyPagingEnabled: Boolean = false,
    val reverseVolumePaging: Boolean = false,
    val eInkReadingGuide: Boolean = DefaultEInkReadingGuide,
    val threadTopBarPinnedActions: List<ThreadTopBarAction> = ThreadTopBarAction.DEFAULT_PINNED,
    val threadLongPressAction: ThreadLongPressAction = ThreadLongPressAction.PREVIEW,
    val hapticFeedbackLevel: HapticFeedbackLevel = HapticFeedbackLevel.STANDARD,
    val disabledHaptics: Set<HapticAction> = emptySet(),
    val animationsEnabled: Boolean = true,
    val swipeBackEnabled: Boolean = true,
    // 论坛与发帖
    val followedForums: List<Int> = DEFAULT_FOLLOWED_FORUMS,
    val restrictedForumPositions: Map<String, Map<Int, Int>> = emptyMap(),
    val forumSwitchStyle: ForumSwitchStyle = ForumSwitchStyle.SIDEBAR,
    val refreshOnForumSwitch: Boolean = true,
    val floatingRefreshEnabled: Boolean = false,
    val floatingRefreshOnRight: Boolean = true,
    val floatingRefreshXRatio: Float = if (floatingRefreshOnRight) 1f else 0f,
    val floatingRefreshYRatio: Float = DEFAULT_FLOATING_REFRESH_Y_RATIO,
    val showStickyThreads: Boolean = true,
    val sortByPostTime: Map<Int, Boolean> = emptyMap(),
    val tailEnabled: Boolean = false,
    val tailText: String = "",
    val tailUrl: String = "",
    // 通知与免打扰
    val notificationsEnabled: Boolean = true,
    val notificationPollIntervalMinutes: Int = DEFAULT_NOTIFICATION_POLL_INTERVAL_MINUTES,
    val notificationPermissionPrompted: Boolean = false,
    val silentModeEnabled: Boolean = false,
    val silentBeginMinutes: Int = DEFAULT_SILENT_BEGIN_MINUTES,
    val silentEndMinutes: Int = DEFAULT_SILENT_END_MINUTES,
    // 网络与缓存
    val forumServer: String = DEFAULT_FORUM_SERVER,
    val directConnectMode: DirectConnectMode = DirectConnectMode.Default,
    val doh: DohSettings = DohSettings(),
    // 仅启动镜像可能为 true，此时空的 doh 不代表用户关闭了解析服务。
    val dohPending: Boolean = false,
    val postImageQuality: PostImageQuality = PostImageQuality.HIGH_PROGRESSIVE,
    val threadPrefetchEnabled: Boolean = true,
    val openLinksInApp: Boolean = true,
    val videoCardEnabled: Boolean = true,
    val imageCacheLimitMb: Int = DEFAULT_IMAGE_CACHE_LIMIT_MB,
    // 界面状态
    val paneSplitPortrait: PaneSplit = PaneSplit.DEFAULT,
    val paneSplitLandscape: PaneSplit = PaneSplit.DEFAULT,
    val paneMiddleWidthPortraitDp: Int? = null,
    val paneMiddleWidthLandscapeDp: Int? = null,
    val sidebarCollapsedPortrait: Boolean = false,
    val sidebarCollapsedLandscape: Boolean = false,
    val sidebarQuickTogglesExpanded: Boolean = true,
) {
    fun isSortByPostTime(fid: Int): Boolean = sortByPostTime[fid] == true

    companion object {
        const val THEME_SEED_WALLPAPER: String = "WALLPAPER"
        const val THEME_SEED_HIPDA: String = "hipda"

        const val MIN_FONT_STEP: Int = 0
        const val MAX_FONT_STEP: Int = 9
        const val DEFAULT_FONT_STEP: Int = 2
        const val MIN_TITLE_FONT_SIZE_SP: Int = 13
        const val MAX_TITLE_FONT_SIZE_SP: Int = 28
        const val DEFAULT_TITLE_FONT_SIZE_SP: Int = 16
        const val MIN_BODY_FONT_SIZE_SP: Int = 12
        const val MAX_BODY_FONT_SIZE_SP: Int = 28
        const val DEFAULT_BODY_FONT_SIZE_SP: Int = 16
        const val MIN_LINE_HEIGHT_MULTIPLIER: Float = 1.10f
        const val MAX_LINE_HEIGHT_MULTIPLIER: Float = 2.20f
        const val DEFAULT_LINE_HEIGHT_MULTIPLIER: Float = 1.60f
        const val LINE_HEIGHT_STEP: Float = 0.05f
        const val READING_FONT_SYSTEM_DEFAULT: String = "system_default"
        const val READING_FONT_SYSTEM_SERIF: String = "system_serif"

        private val LEGACY_STEP_TO_SP = intArrayOf(14, 15, 16, 17, 18, 20, 22, 24, 27, 30)

        fun migrateLegacyFontStepToSp(fontStep: Int): Int {
            val idx = fontStep.coerceIn(MIN_FONT_STEP, MAX_FONT_STEP)
            return LEGACY_STEP_TO_SP[idx].coerceIn(MIN_TITLE_FONT_SIZE_SP, MAX_TITLE_FONT_SIZE_SP)
        }

        fun migrateLegacyLineSpacing(spacing: LineSpacing): Float = when (spacing) {
            LineSpacing.COMPACT -> 1.45f
            LineSpacing.STANDARD -> 1.60f
            LineSpacing.LOOSE -> 1.85f
        }

        fun snapLineHeightMultiplier(raw: Float): Float {
            if (!raw.isFinite()) return DEFAULT_LINE_HEIGHT_MULTIPLIER
            val clamped = raw.coerceIn(MIN_LINE_HEIGHT_MULTIPLIER, MAX_LINE_HEIGHT_MULTIPLIER)
            val snapped = kotlin.math.round(clamped / LINE_HEIGHT_STEP) * LINE_HEIGHT_STEP
            return (kotlin.math.round(snapped * 100f) / 100f)
                .coerceIn(MIN_LINE_HEIGHT_MULTIPLIER, MAX_LINE_HEIGHT_MULTIPLIER)
        }
        const val DEFAULT_FLOATING_REFRESH_X_RATIO: Float = 1f
        const val DEFAULT_FLOATING_REFRESH_Y_RATIO: Float = 0.88f
        const val DEFAULT_NOTIFICATION_POLL_INTERVAL_MINUTES: Int = 15
        val ALLOWED_NOTIFICATION_POLL_INTERVALS: List<Int> = listOf(15, 30, 60)

        /**
         * Default followed forums: Discovery (2), Buy & Sell (6).
         * Geek Talks (7) remains available in "Manage Forums".
         */
        val DEFAULT_FOLLOWED_FORUMS: List<Int> = listOf(2, 6)

        const val MIN_MINUTES_OF_DAY: Int = 0
        const val MAX_MINUTES_OF_DAY: Int = 24 * 60 - 1

        /**
         * Default quiet hours window: 22:00 - 08:00.
         * Matches legacy `NotiHelper.java:49-50`.
         */
        const val DEFAULT_SILENT_BEGIN_MINUTES: Int = 22 * 60
        const val DEFAULT_SILENT_END_MINUTES: Int = 8 * 60

        /**
         * Legacy default forum server URL.
         * Source: `HiUtils.java:20` (`ForumServer`) and `HiSettingsHelper.java:1003`.
         */
        const val DEFAULT_FORUM_SERVER: String = "https://www.4d4y.com"

        /**
         * Legacy default image disk cache limit in MB.
         * Source: `MyGlideModule.java:46,52` (`DEFAULT_CACHE_SIZE`) and `pref_network.xml:29`.
         */
        const val DEFAULT_IMAGE_CACHE_LIMIT_MB: Int = 500
    }
}
