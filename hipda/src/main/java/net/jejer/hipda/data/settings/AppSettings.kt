package net.jejer.hipda.data.settings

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
    COMPACT(1.5f),
    STANDARD(1.65f),
    LOOSE(1.8f),
}

/**
 * Narrow-screen forum switching style preference.
 */
enum class ForumSwitchStyle {
    TABS,
    SIDEBAR,
}

/**
 * Post inline image quality preference.
 */
enum class PostImageQuality {
    HIGH_PROGRESSIVE,
    WIFI_ONLY_HIGH,
    THUMB_ONLY,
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
    val threadListLayout: ThreadListLayout = ThreadListLayout.AVATAR,
    val threadListOrder: ThreadListOrder = ThreadListOrder.AUTHOR_TOP,
    val threadListZebra: Boolean = false,
    val blacklistDisplayMode: BlacklistDisplayMode = BlacklistDisplayMode.HIDE,
    val fontStep: Int = DEFAULT_FONT_STEP,
    val lineSpacing: LineSpacing = LineSpacing.STANDARD,
    val readingFontId: String = READING_FONT_SYSTEM_DEFAULT,
    val swipeBackEnabled: Boolean = true,
    // 论坛与发帖
    val followedForums: List<Int> = DEFAULT_FOLLOWED_FORUMS,
    val forumSwitchStyle: ForumSwitchStyle = ForumSwitchStyle.SIDEBAR,
    val refreshOnForumSwitch: Boolean = true,
    val floatingRefreshEnabled: Boolean = false,
    val floatingRefreshOnRight: Boolean = true,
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
    val autoDirectConnectEnabled: Boolean = true,
    val postImageQuality: PostImageQuality = PostImageQuality.HIGH_PROGRESSIVE,
    val threadPrefetchEnabled: Boolean = true,
    val imageCacheLimitMb: Int = DEFAULT_IMAGE_CACHE_LIMIT_MB,
    // 界面状态
    val paneSplitPortrait: PaneSplit = PaneSplit.DEFAULT,
    val paneSplitLandscape: PaneSplit = PaneSplit.DEFAULT,
    val paneMiddleWidthPortraitDp: Int? = null,
    val paneMiddleWidthLandscapeDp: Int? = null,
    val sidebarCollapsedPortrait: Boolean = false,
    val sidebarCollapsedLandscape: Boolean = false,
) {
    fun isSortByPostTime(fid: Int): Boolean = sortByPostTime[fid] == true

    companion object {
        const val THEME_SEED_WALLPAPER: String = "WALLPAPER"
        const val THEME_SEED_HIPDA: String = "hipda"

        const val MIN_FONT_STEP: Int = 0
        const val MAX_FONT_STEP: Int = 9
        const val DEFAULT_FONT_STEP: Int = 2
        const val READING_FONT_SYSTEM_DEFAULT: String = "system_default"
        const val READING_FONT_SYSTEM_SERIF: String = "system_serif"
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
