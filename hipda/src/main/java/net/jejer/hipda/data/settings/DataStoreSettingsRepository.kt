package net.jejer.hipda.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import net.jejer.hipda.data.network.DirectConnectConfig
import net.jejer.hipda.ui.shell.SHELL_MIDDLE_PANE_DRAG_MIN_WIDTH_DP

internal val settingsJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

internal fun normalizeForumServer(raw: String?): String? =
    raw?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }

internal object SettingsPreferenceKeys {
    // 外观与阅读
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val PURE_BLACK = booleanPreferencesKey("pure_black")
    val DARK_BACKGROUND = stringPreferencesKey("dark_background")
    val LIGHT_BACKGROUND = stringPreferencesKey("light_background")
    val THEME_SEED = stringPreferencesKey("theme_seed")
    val NAV_BAR_TINTED = booleanPreferencesKey("nav_bar_tinted")
    val E_INK_MODE_ENABLED = booleanPreferencesKey("e_ink_mode_enabled")
    val E_INK_BOLD_TEXT = booleanPreferencesKey("e_ink_bold_text")
    val SCREEN_ORIENTATION = stringPreferencesKey("screen_orientation")
    val AUTO_ORIENTATION_RETURN = stringPreferencesKey("auto_orientation_return")
    val SHELL_LAYOUT = stringPreferencesKey("shell_layout_mode")
    val LANDSCAPE_COMPACT_THREE_PANE = booleanPreferencesKey("landscape_compact_three_pane")
    val THREAD_LIST_LAYOUT = stringPreferencesKey("thread_list_layout")
    val THREAD_LIST_ORDER = stringPreferencesKey("thread_list_order")
    val THREAD_LIST_TIME = stringPreferencesKey("thread_list_time")
    val SHOW_TODAY_IN_THREAD_LIST = booleanPreferencesKey("show_today_in_thread_list")
    val THREAD_LIST_ZEBRA = booleanPreferencesKey("thread_list_zebra")
    val SHOW_AVATARS = booleanPreferencesKey("show_avatars")
    val BLACKLIST_DISPLAY_MODE = stringPreferencesKey("blacklist_display_mode")
    val FONT_STEP = intPreferencesKey("font_step")
    val TITLE_FONT_SIZE_SP = intPreferencesKey("title_font_size_sp")
    val BODY_FONT_SIZE_SP = intPreferencesKey("body_font_size_sp")
    val LINK_TITLE_BODY_FONT_SIZE = booleanPreferencesKey("link_title_body_font_size")
    val LINE_SPACING = stringPreferencesKey("line_spacing")
    val LINE_HEIGHT_MULTIPLIER = floatPreferencesKey("line_height_multiplier")
    val READING_FONT_ID = stringPreferencesKey("reading_font_id")
    val FORUM_LIST_PREVIEW_EXPANDED = booleanPreferencesKey("forum_list_preview_expanded")
    val AUTO_HIDE_TOP_BAR_ON_SCROLL = booleanPreferencesKey("auto_hide_top_bar_on_scroll")
    val FLOATING_SCALE = intPreferencesKey("floating_control_scale")
    val READING_DIVIDER_STYLE = stringPreferencesKey("reading_divider_style")
    val THREAD_TOOLBAR_GAP = intPreferencesKey("thread_toolbar_gap_dp")
    val FLOATING_TRANSPARENCY = intPreferencesKey("floating_control_transparency")
    val FLOATING_PAGING_ENABLED = booleanPreferencesKey("floating_paging_enabled")
    val SWIPE_PAGING_MODE = stringPreferencesKey("swipe_paging_mode")
    val THREAD_TOP_BAR_PINNED_ACTIONS = stringPreferencesKey("thread_top_bar_pinned_actions")
    val VOLUME_KEY_PAGING_ENABLED = booleanPreferencesKey("volume_key_paging_enabled")
    val REVERSE_VOLUME_PAGING = booleanPreferencesKey("reverse_volume_paging")
    val E_INK_READING_GUIDE = booleanPreferencesKey("e_ink_reading_guide")
    val THREAD_LONG_PRESS_ACTION = stringPreferencesKey("thread_long_press_action")
    val HAPTIC_FEEDBACK_LEVEL = stringPreferencesKey("haptic_feedback_level")
    val DISABLED_HAPTICS = stringSetPreferencesKey("disabled_haptics")
    val ANIMATIONS_ENABLED = booleanPreferencesKey("animations_enabled")
    val SWIPE_BACK_ENABLED = booleanPreferencesKey("swipe_back_enabled")

    // 论坛与发帖
    val FOLLOWED_FORUMS = stringPreferencesKey("followed_forums")
    val RESTRICTED_FORUM_POSITIONS = stringPreferencesKey("restricted_forum_positions")
    val FORUM_SWITCH_STYLE = stringPreferencesKey("forum_switch_style")
    val REFRESH_ON_FORUM_SWITCH = booleanPreferencesKey("refresh_on_forum_switch")
    val FLOATING_REFRESH_ENABLED = booleanPreferencesKey("floating_refresh_enabled")
    val FLOATING_REFRESH_ON_RIGHT = booleanPreferencesKey("floating_refresh_on_right")
    val FLOATING_REFRESH_X_RATIO = floatPreferencesKey("floating_refresh_x_ratio")
    val FLOATING_REFRESH_Y_RATIO = floatPreferencesKey("floating_refresh_y_ratio")
    val SHOW_STICKY_THREADS = booleanPreferencesKey("show_sticky_threads")
    val SORT_BY_POST_TIME = stringPreferencesKey("sort_by_post_time")
    val TAIL_ENABLED = booleanPreferencesKey("tail_enabled")
    val TAIL_TEXT = stringPreferencesKey("tail_text")
    val TAIL_URL = stringPreferencesKey("tail_url")

    // 通知与免打扰
    val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
    val NOTIFICATION_POLL_INTERVAL_MINUTES = intPreferencesKey("notification_poll_interval_minutes")
    val NOTIFICATION_PERMISSION_PROMPTED = booleanPreferencesKey("notification_permission_prompted")
    val SILENT_MODE_ENABLED = booleanPreferencesKey("silent_mode_enabled")
    val SILENT_BEGIN_MINUTES = intPreferencesKey("silent_begin_minutes")
    val SILENT_END_MINUTES = intPreferencesKey("silent_end_minutes")

    // 网络与缓存
    val FORUM_SERVER = stringPreferencesKey("forum_server")
    val DIRECT_CONNECT_MODE = stringPreferencesKey("direct_connect_mode")
    val AUTO_DIRECT_CONNECT_ENABLED = booleanPreferencesKey("auto_direct_connect_enabled")
    val DOH = stringPreferencesKey("doh")
    val DOH_FORUM_SERVER = stringPreferencesKey("doh_forum_server")
    val POST_IMAGE_QUALITY = stringPreferencesKey("post_image_quality")
    val THREAD_PREFETCH_ENABLED = booleanPreferencesKey("thread_prefetch_enabled")
    val OPEN_LINKS_IN_APP = booleanPreferencesKey("open_links_in_app")
    val VIDEO_CARD_ENABLED = booleanPreferencesKey("video_card_enabled")
    val IMAGE_CACHE_LIMIT_MB = intPreferencesKey("image_cache_limit_mb")

    // 界面状态
    val PANE_SPLIT_PORTRAIT = stringPreferencesKey("pane_split_portrait")
    val PANE_SPLIT_LANDSCAPE = stringPreferencesKey("pane_split_landscape")
    val PANE_MIDDLE_WIDTH_PORTRAIT_DP = intPreferencesKey("pane_middle_width_portrait_dp")
    val PANE_MIDDLE_WIDTH_LANDSCAPE_DP = intPreferencesKey("pane_middle_width_landscape_dp")
    val SIDEBAR_COLLAPSED_PORTRAIT = booleanPreferencesKey("sidebar_collapsed_portrait")
    val SIDEBAR_COLLAPSED_LANDSCAPE = booleanPreferencesKey("sidebar_collapsed_landscape")
    val SIDEBAR_QUICK_TOGGLES_EXPANDED = booleanPreferencesKey("sidebar_quick_toggles_expanded")
}

class DataStoreSettingsRepository(
    private val dataStore: DataStore<Preferences>,
) : SettingsRepository {

    @Volatile internal var invalidForumServer = false
        private set

    override val settings: Flow<AppSettings> = dataStore.data
        .map { prefs ->
            val raw = prefs.safeString(SettingsPreferenceKeys.FORUM_SERVER)
            invalidForumServer = !raw.isNullOrBlank() && normalizeForumServer(raw) == null
            mapPreferences(prefs)
        }
        .distinctUntilChanged()

    override suspend fun restoreDefaults(): AppSettings = mapPreferences(dataStore.edit { prefs ->
        val key = SettingsPreferenceKeys.NOTIFICATION_PERMISSION_PROMPTED
        val prompted = prefs.safeBoolean(key)
        prefs.clear()
        if (prompted != null) prefs[key] = prompted
    })

    override suspend fun setThemeMode(themeMode: ThemeMode) =
        setPreference(SettingsPreferenceKeys.THEME_MODE, themeMode.name)

    override suspend fun setPureBlack(enabled: Boolean) =
        setDarkBackground(if (enabled) DarkBackground.PURE_BLACK else DarkBackground.DARK)

    override suspend fun setDarkBackground(background: DarkBackground) {
        dataStore.edit { prefs ->
            prefs[SettingsPreferenceKeys.DARK_BACKGROUND] = background.name
            prefs[SettingsPreferenceKeys.PURE_BLACK] = (background == DarkBackground.PURE_BLACK)
        }
    }

    override suspend fun setLightBackground(background: LightBackground) =
        setPreference(SettingsPreferenceKeys.LIGHT_BACKGROUND, background.name)

    override suspend fun setThemeSeed(themeSeed: String) =
        setPreference(SettingsPreferenceKeys.THEME_SEED, sanitizeThemeSeed(themeSeed))

    override suspend fun setNavBarTinted(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.NAV_BAR_TINTED, enabled)

    override suspend fun setEInkModeEnabled(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.E_INK_MODE_ENABLED, enabled)

    override suspend fun setEInkBoldText(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.E_INK_BOLD_TEXT, enabled)

    override suspend fun setScreenOrientation(mode: ScreenOrientationMode) {
        dataStore.edit { prefs ->
            prefs[SettingsPreferenceKeys.SCREEN_ORIENTATION] = mode.name
            prefs.remove(SettingsPreferenceKeys.AUTO_ORIENTATION_RETURN)
        }
    }

    override suspend fun setShellLayoutMode(mode: ShellLayoutMode, canRotateToThreePane: Boolean) {
        dataStore.edit { prefs ->
            val next = mapPreferences(prefs).withShellLayout(mode, canRotateToThreePane)
            prefs[SettingsPreferenceKeys.SHELL_LAYOUT] = mode.name
            prefs[SettingsPreferenceKeys.SCREEN_ORIENTATION] = next.screenOrientation.name
            val restore = next.autoOrientationReturnTarget
            if (restore == null) prefs.remove(SettingsPreferenceKeys.AUTO_ORIENTATION_RETURN)
            else prefs[SettingsPreferenceKeys.AUTO_ORIENTATION_RETURN] = restore.name
        }
    }

    override suspend fun setLandscapeCompactThreePane(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.LANDSCAPE_COMPACT_THREE_PANE, enabled)

    override suspend fun setThreadListLayout(layout: ThreadListLayout) =
        setPreference(SettingsPreferenceKeys.THREAD_LIST_LAYOUT, layout.name)

    override suspend fun setThreadListOrder(order: ThreadListOrder) =
        setPreference(SettingsPreferenceKeys.THREAD_LIST_ORDER, order.name)

    override suspend fun setThreadListTime(time: ThreadListTime) =
        setPreference(SettingsPreferenceKeys.THREAD_LIST_TIME, time.name)

    override suspend fun setShowTodayInThreadList(show: Boolean) =
        setPreference(SettingsPreferenceKeys.SHOW_TODAY_IN_THREAD_LIST, show)

    override suspend fun setThreadListZebra(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.THREAD_LIST_ZEBRA, enabled)

    override suspend fun setShowAvatars(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.SHOW_AVATARS, enabled)

    override suspend fun setBlacklistDisplayMode(mode: BlacklistDisplayMode) =
        setPreference(SettingsPreferenceKeys.BLACKLIST_DISPLAY_MODE, mode.name)

    override suspend fun setFontStep(step: Int) {
        val clamped = clampFontStep(step)
        val sp = AppSettings.migrateLegacyFontStepToSp(clamped)
        dataStore.edit { prefs ->
            prefs[SettingsPreferenceKeys.FONT_STEP] = clamped
            prefs[SettingsPreferenceKeys.TITLE_FONT_SIZE_SP] = sp
            prefs[SettingsPreferenceKeys.BODY_FONT_SIZE_SP] = sp
        }
    }

    override suspend fun setTitleFontSizeSp(sizeSp: Int) =
        setPreference(
            SettingsPreferenceKeys.TITLE_FONT_SIZE_SP,
            sizeSp.coerceIn(AppSettings.MIN_TITLE_FONT_SIZE_SP, AppSettings.MAX_TITLE_FONT_SIZE_SP),
        )

    override suspend fun setBodyFontSizeSp(sizeSp: Int) =
        setPreference(
            SettingsPreferenceKeys.BODY_FONT_SIZE_SP,
            sizeSp.coerceIn(AppSettings.MIN_BODY_FONT_SIZE_SP, AppSettings.MAX_BODY_FONT_SIZE_SP),
        )

    override suspend fun setLinkedFontSizeSp(sizeSp: Int) {
        val size = sizeSp.coerceIn(AppSettings.MIN_TITLE_FONT_SIZE_SP, AppSettings.MAX_TITLE_FONT_SIZE_SP)
        dataStore.edit { prefs ->
            prefs[SettingsPreferenceKeys.LINK_TITLE_BODY_FONT_SIZE] = true
            prefs[SettingsPreferenceKeys.TITLE_FONT_SIZE_SP] = size
            prefs[SettingsPreferenceKeys.BODY_FONT_SIZE_SP] = size
        }
    }

    override suspend fun setLinkTitleBodyFontSize(linked: Boolean) =
        setPreference(SettingsPreferenceKeys.LINK_TITLE_BODY_FONT_SIZE, linked)

    override suspend fun setLineSpacing(lineSpacing: LineSpacing) {
        val mult = AppSettings.migrateLegacyLineSpacing(lineSpacing)
        dataStore.edit { prefs ->
            prefs[SettingsPreferenceKeys.LINE_SPACING] = lineSpacing.name
            prefs[SettingsPreferenceKeys.LINE_HEIGHT_MULTIPLIER] = mult
        }
    }

    override suspend fun setLineHeightMultiplier(multiplier: Float) =
        setPreference(
            SettingsPreferenceKeys.LINE_HEIGHT_MULTIPLIER,
            AppSettings.snapLineHeightMultiplier(multiplier),
        )

    override suspend fun setReadingDividerStyle(style: ReadingDividerStyle) =
        setPreference(SettingsPreferenceKeys.READING_DIVIDER_STYLE, style.name)

    override suspend fun resetTypographyDefaults() {
        dataStore.edit { prefs ->
            prefs[SettingsPreferenceKeys.FONT_STEP] = AppSettings.DEFAULT_FONT_STEP
            prefs[SettingsPreferenceKeys.TITLE_FONT_SIZE_SP] = AppSettings.DEFAULT_TITLE_FONT_SIZE_SP
            prefs[SettingsPreferenceKeys.BODY_FONT_SIZE_SP] = AppSettings.DEFAULT_BODY_FONT_SIZE_SP
            prefs[SettingsPreferenceKeys.LINK_TITLE_BODY_FONT_SIZE] = true
            prefs[SettingsPreferenceKeys.LINE_SPACING] = LineSpacing.STANDARD.name
            prefs.remove(SettingsPreferenceKeys.READING_DIVIDER_STYLE)
            prefs[SettingsPreferenceKeys.LINE_HEIGHT_MULTIPLIER] = AppSettings.DEFAULT_LINE_HEIGHT_MULTIPLIER
            prefs[SettingsPreferenceKeys.READING_FONT_ID] = AppSettings.READING_FONT_SYSTEM_DEFAULT
        }
    }

    override suspend fun setReadingFontId(fontId: String) =
        setPreference(SettingsPreferenceKeys.READING_FONT_ID, sanitizeReadingFontId(fontId))

    override suspend fun setForumListPreviewExpanded(expanded: Boolean) =
        setPreference(SettingsPreferenceKeys.FORUM_LIST_PREVIEW_EXPANDED, expanded)

    override suspend fun setAutoHideTopBarOnScroll(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.AUTO_HIDE_TOP_BAR_ON_SCROLL, enabled)

    override suspend fun setFloatingControls(scale: Int, transparency: Int, toolbarGapDp: Int) {
        dataStore.edit {
            it[SettingsPreferenceKeys.FLOATING_SCALE] = scale.coerceIn(80, 120)
            it[SettingsPreferenceKeys.THREAD_TOOLBAR_GAP] = toolbarGapDp.coerceIn(ThreadToolbarGapRange)
            it[SettingsPreferenceKeys.FLOATING_TRANSPARENCY] = transparency.coerceIn(0, 80)
        }
    }

    override suspend fun setFloatingPagingEnabled(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.FLOATING_PAGING_ENABLED, enabled)

    override suspend fun setSwipePagingMode(mode: SwipePagingMode) =
        setPreference(SettingsPreferenceKeys.SWIPE_PAGING_MODE, mode.name)

    override suspend fun setVolumeKeyPagingEnabled(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.VOLUME_KEY_PAGING_ENABLED, enabled)

    override suspend fun setReverseVolumePaging(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.REVERSE_VOLUME_PAGING, enabled)

    override suspend fun setEInkReadingGuide(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.E_INK_READING_GUIDE, enabled)

    override suspend fun setThreadTopBarPinnedActions(actions: List<ThreadTopBarAction>) =
        setPreference(SettingsPreferenceKeys.THREAD_TOP_BAR_PINNED_ACTIONS, ThreadTopBarAction.encode(actions))

    override suspend fun setThreadLongPressAction(action: ThreadLongPressAction) =
        setPreference(SettingsPreferenceKeys.THREAD_LONG_PRESS_ACTION, action.name)

    override suspend fun setHapticFeedbackLevel(level: HapticFeedbackLevel) =
        setPreference(SettingsPreferenceKeys.HAPTIC_FEEDBACK_LEVEL, level.name)

    override suspend fun setHapticActionEnabled(action: HapticAction, enabled: Boolean) {
        dataStore.edit { prefs ->
            val key = SettingsPreferenceKeys.DISABLED_HAPTICS
            val disabled = prefs[key].orEmpty()
            prefs[key] = if (enabled) disabled - action.name else disabled + action.name
        }
    }

    override suspend fun setAnimationsEnabled(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.ANIMATIONS_ENABLED, enabled)

    override suspend fun setSwipeBackEnabled(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.SWIPE_BACK_ENABLED, enabled)

    override suspend fun setFollowedForums(forumIds: List<Int>) =
        setPreference(SettingsPreferenceKeys.FOLLOWED_FORUMS, encodeFollowedForums(forumIds))

    override suspend fun setForumOrder(forumIds: List<Int>, uid: String, positions: Map<Int, Int>) {
        dataStore.edit { prefs ->
            prefs[SettingsPreferenceKeys.FOLLOWED_FORUMS] = encodeFollowedForums(forumIds)
            val key = SettingsPreferenceKeys.RESTRICTED_FORUM_POSITIONS
            val previous = prefs.restrictedForumPositions()
            val updated = if (positions.isEmpty()) previous - uid else previous + (uid to positions)
            if (updated.isEmpty()) prefs.remove(key) else prefs[key] = Json.encodeToString(updated)
        }
    }

    private fun Preferences.restrictedForumPositions(): Map<String, Map<Int, Int>> {
        val raw = safeString(SettingsPreferenceKeys.RESTRICTED_FORUM_POSITIONS) ?: return emptyMap()
        return runCatching { Json.decodeFromString<Map<String, Map<Int, Int>>>(raw) }.getOrDefault(emptyMap())
    }

    override suspend fun setForumSwitchStyle(style: ForumSwitchStyle) =
        setPreference(SettingsPreferenceKeys.FORUM_SWITCH_STYLE, style.name)

    override suspend fun setRefreshOnForumSwitch(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.REFRESH_ON_FORUM_SWITCH, enabled)

    override suspend fun setFloatingRefreshEnabled(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.FLOATING_REFRESH_ENABLED, enabled)

    override suspend fun setFloatingRefreshDock(xRatio: Float, yRatio: Float) {
        val clampedX = xRatio.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
            ?: AppSettings.DEFAULT_FLOATING_REFRESH_X_RATIO
        val clampedY = yRatio.takeIf { it.isFinite() }?.coerceIn(0.05f, 1f)
            ?: AppSettings.DEFAULT_FLOATING_REFRESH_Y_RATIO
        dataStore.edit { prefs ->
            prefs[SettingsPreferenceKeys.FLOATING_REFRESH_X_RATIO] = clampedX
            prefs[SettingsPreferenceKeys.FLOATING_REFRESH_ON_RIGHT] = clampedX >= 0.5f
            prefs[SettingsPreferenceKeys.FLOATING_REFRESH_Y_RATIO] = clampedY
        }
    }

    override suspend fun setShowStickyThreads(show: Boolean) =
        setPreference(SettingsPreferenceKeys.SHOW_STICKY_THREADS, show)

    override suspend fun setSortByPostTime(fid: Int, sortByPostTime: Boolean) {
        dataStore.edit { prefs ->
            val updated = decodeSortByPostTime(
                prefs.safeString(SettingsPreferenceKeys.SORT_BY_POST_TIME),
            ).toMutableMap()
            updated[fid] = sortByPostTime
            prefs[SettingsPreferenceKeys.SORT_BY_POST_TIME] = encodeSortByPostTime(updated)
        }
    }

    override suspend fun setTailEnabled(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.TAIL_ENABLED, enabled)

    override suspend fun setTailText(text: String) =
        setPreference(SettingsPreferenceKeys.TAIL_TEXT, text)

    override suspend fun setTailUrl(url: String) =
        setPreference(SettingsPreferenceKeys.TAIL_URL, url)

    override suspend fun setNotificationsEnabled(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.NOTIFICATIONS_ENABLED, enabled)

    override suspend fun setNotificationPollIntervalMinutes(intervalMinutes: Int) =
        setPreference(
            SettingsPreferenceKeys.NOTIFICATION_POLL_INTERVAL_MINUTES,
            sanitizeNotificationPollIntervalMinutes(intervalMinutes),
        )

    override suspend fun setNotificationPermissionPrompted(prompted: Boolean) =
        setPreference(SettingsPreferenceKeys.NOTIFICATION_PERMISSION_PROMPTED, prompted)

    override suspend fun setSilentModeEnabled(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.SILENT_MODE_ENABLED, enabled)

    override suspend fun setSilentBeginMinutes(minutes: Int) =
        setPreference(SettingsPreferenceKeys.SILENT_BEGIN_MINUTES, clampMinutesOfDay(minutes))

    override suspend fun setSilentEndMinutes(minutes: Int) =
        setPreference(SettingsPreferenceKeys.SILENT_END_MINUTES, clampMinutesOfDay(minutes))

    override suspend fun setForumServer(server: String) {
        val next = normalizeForumServer(server) ?: AppSettings.DEFAULT_FORUM_SERVER
        dataStore.edit { prefs ->
            if (prefs.forumServer() != next) {
                prefs.writeDoh(prefs.readDoh().select(null), next)
            }
            prefs[SettingsPreferenceKeys.FORUM_SERVER] = next
        }
    }

    override suspend fun setDirectConnectMode(mode: DirectConnectMode) {
        setPreference(SettingsPreferenceKeys.DIRECT_CONNECT_MODE, mode.name)
        DirectConnectConfig.mode = mode
    }

    override suspend fun setDoh(value: DohSettings, forumServer: String) {
        val expected = normalizeForumServer(forumServer) ?: return
        dataStore.edit { prefs ->
            if (prefs.forumServer() == expected) {
                prefs.writeDoh(value.normalized(), expected)
            }
        }
    }

    override suspend fun setPostImageQuality(quality: PostImageQuality) =
        setPreference(SettingsPreferenceKeys.POST_IMAGE_QUALITY, quality.name)

    override suspend fun setThreadPrefetchEnabled(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.THREAD_PREFETCH_ENABLED, enabled)

    override suspend fun setOpenLinksInApp(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.OPEN_LINKS_IN_APP, enabled)

    override suspend fun setVideoCardEnabled(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.VIDEO_CARD_ENABLED, enabled)

    override suspend fun setImageCacheLimitMb(limitMb: Int) =
        setPreference(SettingsPreferenceKeys.IMAGE_CACHE_LIMIT_MB, sanitizeImageCacheLimitMb(limitMb))

    override suspend fun setPaneSplitPortrait(split: PaneSplit) =
        setPaneSplit(SettingsPreferenceKeys.PANE_SPLIT_PORTRAIT, SettingsPreferenceKeys.PANE_MIDDLE_WIDTH_PORTRAIT_DP, split)

    override suspend fun setPaneSplitLandscape(split: PaneSplit) =
        setPaneSplit(SettingsPreferenceKeys.PANE_SPLIT_LANDSCAPE, SettingsPreferenceKeys.PANE_MIDDLE_WIDTH_LANDSCAPE_DP, split)

    override suspend fun setPaneMiddleWidthPortraitDp(widthDp: Int?) =
        setPaneMiddleWidthDp(SettingsPreferenceKeys.PANE_MIDDLE_WIDTH_PORTRAIT_DP, SettingsPreferenceKeys.PANE_SPLIT_PORTRAIT, widthDp)

    override suspend fun setPaneMiddleWidthLandscapeDp(widthDp: Int?) =
        setPaneMiddleWidthDp(SettingsPreferenceKeys.PANE_MIDDLE_WIDTH_LANDSCAPE_DP, SettingsPreferenceKeys.PANE_SPLIT_LANDSCAPE, widthDp)

    override suspend fun setSidebarCollapsedPortrait(collapsed: Boolean) =
        setPreference(SettingsPreferenceKeys.SIDEBAR_COLLAPSED_PORTRAIT, collapsed)

    override suspend fun setSidebarCollapsedLandscape(collapsed: Boolean) =
        setPreference(SettingsPreferenceKeys.SIDEBAR_COLLAPSED_LANDSCAPE, collapsed)

    override suspend fun setSidebarQuickTogglesExpanded(expanded: Boolean) =
        setPreference(SettingsPreferenceKeys.SIDEBAR_QUICK_TOGGLES_EXPANDED, expanded)

    private suspend fun setPaneSplit(splitKey: Preferences.Key<String>, widthKey: Preferences.Key<Int>, split: PaneSplit) {
        dataStore.edit { prefs ->
            prefs[splitKey] = split.name
            prefs.remove(widthKey)
        }
    }

    private suspend fun setPaneMiddleWidthDp(widthKey: Preferences.Key<Int>, splitKey: Preferences.Key<String>, widthDp: Int?) {
        val sanitized = sanitizePaneMiddleWidthDp(widthDp)
        dataStore.edit { prefs ->
            if (sanitized != null) {
                prefs[widthKey] = sanitized
                prefs[splitKey] = PaneSplit.DEFAULT.name
            } else {
                prefs.remove(widthKey)
            }
        }
    }

    private suspend fun <T> setPreference(key: Preferences.Key<T>, value: T) {
        dataStore.edit { prefs -> prefs[key] = value }
    }

    private fun mapPreferences(prefs: Preferences): AppSettings {
        val rawDarkBg = prefs.safeString(SettingsPreferenceKeys.DARK_BACKGROUND)
        val legacyPureBlack = prefs.safeBoolean(SettingsPreferenceKeys.PURE_BLACK)
        val resolvedDarkBg = if (rawDarkBg != null) {
            parseEnumOrDefault(rawDarkBg, DarkBackground.entries, DarkBackground.PURE_BLACK)
        } else {
            if (legacyPureBlack == false) DarkBackground.DARK else DarkBackground.PURE_BLACK
        }
        val resolvedFontStep = clampFontStep(
            prefs.safeInt(SettingsPreferenceKeys.FONT_STEP) ?: AppSettings.DEFAULT_FONT_STEP,
        )
        val legacyMigratedSp = AppSettings.migrateLegacyFontStepToSp(resolvedFontStep)
        val resolvedTitleSp = (prefs.safeInt(SettingsPreferenceKeys.TITLE_FONT_SIZE_SP) ?: legacyMigratedSp)
            .coerceIn(AppSettings.MIN_TITLE_FONT_SIZE_SP, AppSettings.MAX_TITLE_FONT_SIZE_SP)
        val resolvedBodySp = (prefs.safeInt(SettingsPreferenceKeys.BODY_FONT_SIZE_SP) ?: legacyMigratedSp)
            .coerceIn(AppSettings.MIN_BODY_FONT_SIZE_SP, AppSettings.MAX_BODY_FONT_SIZE_SP)
        val resolvedLineSpacing = parseEnumOrDefault(
            raw = prefs.safeString(SettingsPreferenceKeys.LINE_SPACING),
            entries = LineSpacing.entries,
            default = LineSpacing.STANDARD,
        )
        val resolvedLineHeightMultiplier = prefs.safeFloat(SettingsPreferenceKeys.LINE_HEIGHT_MULTIPLIER)
            ?.let(AppSettings::snapLineHeightMultiplier)
            ?: AppSettings.migrateLegacyLineSpacing(resolvedLineSpacing)
        return AppSettings(
            themeMode = parseEnumOrDefault(
                raw = prefs.safeString(SettingsPreferenceKeys.THEME_MODE),
                entries = ThemeMode.entries,
                default = ThemeMode.SYSTEM,
            ),
            pureBlack = resolvedDarkBg == DarkBackground.PURE_BLACK,
            darkBackground = resolvedDarkBg,
            lightBackground = parseEnumOrDefault(
                raw = prefs.safeString(SettingsPreferenceKeys.LIGHT_BACKGROUND),
                entries = LightBackground.entries,
                default = LightBackground.NG_CLASSIC,
            ),
            themeSeed = sanitizeThemeSeed(prefs.safeString(SettingsPreferenceKeys.THEME_SEED)),
            navBarTinted = prefs.safeBoolean(SettingsPreferenceKeys.NAV_BAR_TINTED) ?: false,
            eInkModeEnabled = prefs.safeBoolean(SettingsPreferenceKeys.E_INK_MODE_ENABLED) ?: false,
            eInkBoldText = prefs.safeBoolean(SettingsPreferenceKeys.E_INK_BOLD_TEXT) ?: true,
            autoOrientationReturnTarget = prefs.safeString(SettingsPreferenceKeys.AUTO_ORIENTATION_RETURN)?.let { raw ->
                ScreenOrientationMode.entries.firstOrNull { it.name == raw }
            },
            screenOrientation = parseEnumOrDefault(
                raw = prefs.safeString(SettingsPreferenceKeys.SCREEN_ORIENTATION),
                entries = ScreenOrientationMode.entries,
                default = ScreenOrientationMode.AUTO,
            ),
            shellLayoutMode = parseEnumOrDefault(prefs.safeString(SettingsPreferenceKeys.SHELL_LAYOUT), ShellLayoutMode.entries, ShellLayoutMode.AUTO),
            landscapeCompactThreePane = prefs.safeBoolean(SettingsPreferenceKeys.LANDSCAPE_COMPACT_THREE_PANE) ?: true,
            threadListLayout = parseEnumOrDefault(
                raw = prefs.safeString(SettingsPreferenceKeys.THREAD_LIST_LAYOUT),
                entries = ThreadListLayout.entries,
                default = ThreadListLayout.AVATAR,
            ),
            readingDividerStyle = parseEnumOrDefault(
                raw = prefs.safeString(SettingsPreferenceKeys.READING_DIVIDER_STYLE),
                entries = ReadingDividerStyle.entries,
                default = ReadingDividerStyle.STANDARD,
            ),
            threadListOrder = parseEnumOrDefault(
                raw = prefs.safeString(SettingsPreferenceKeys.THREAD_LIST_ORDER),
                entries = ThreadListOrder.entries,
                default = ThreadListOrder.AUTHOR_TOP,
            ),
            threadListTime = parseEnumOrDefault(
                raw = prefs.safeString(SettingsPreferenceKeys.THREAD_LIST_TIME),
                entries = ThreadListTime.entries,
                default = ThreadListTime.LAST_REPLY,
            ),
            showTodayInThreadList = prefs.safeBoolean(SettingsPreferenceKeys.SHOW_TODAY_IN_THREAD_LIST) ?: true,
            threadListZebra = prefs.safeBoolean(SettingsPreferenceKeys.THREAD_LIST_ZEBRA) ?: false,
            showAvatars = prefs.safeBoolean(SettingsPreferenceKeys.SHOW_AVATARS) ?: true,
            blacklistDisplayMode = parseEnumOrDefault(
                raw = prefs.safeString(SettingsPreferenceKeys.BLACKLIST_DISPLAY_MODE),
                entries = BlacklistDisplayMode.entries,
                default = BlacklistDisplayMode.MARK,
            ),
        fontStep = resolvedFontStep,
        titleFontSizeSp = resolvedTitleSp,
        bodyFontSizeSp = resolvedBodySp,
        linkTitleBodyFontSize = prefs.safeBoolean(SettingsPreferenceKeys.LINK_TITLE_BODY_FONT_SIZE) ?: true,
        lineSpacing = resolvedLineSpacing,
        lineHeightMultiplier = resolvedLineHeightMultiplier,
        readingFontId = sanitizeReadingFontId(prefs.safeString(SettingsPreferenceKeys.READING_FONT_ID)),
        forumListPreviewExpanded = prefs.safeBoolean(SettingsPreferenceKeys.FORUM_LIST_PREVIEW_EXPANDED) ?: false,
        autoHideTopBarOnScroll = prefs.safeBoolean(SettingsPreferenceKeys.AUTO_HIDE_TOP_BAR_ON_SCROLL) ?: true,
        floatingControlScalePercent = (prefs.safeInt(SettingsPreferenceKeys.FLOATING_SCALE) ?: 100).coerceIn(80, 120),
        threadToolbarGapDp = (prefs.safeInt(SettingsPreferenceKeys.THREAD_TOOLBAR_GAP) ?: DefaultThreadToolbarGapDp).coerceIn(ThreadToolbarGapRange),
        floatingControlTransparencyPercent = (prefs.safeInt(SettingsPreferenceKeys.FLOATING_TRANSPARENCY) ?: 50).coerceIn(0, 80),
        floatingPagingEnabled = prefs.safeBoolean(SettingsPreferenceKeys.FLOATING_PAGING_ENABLED) ?: false,
        swipePagingMode = parseEnumOrDefault(
            raw = prefs.safeString(SettingsPreferenceKeys.SWIPE_PAGING_MODE),
            entries = SwipePagingMode.entries,
            default = SwipePagingMode.OFF,
        ),
        volumeKeyPagingEnabled = prefs.safeBoolean(SettingsPreferenceKeys.VOLUME_KEY_PAGING_ENABLED) ?: false,
        reverseVolumePaging = prefs.safeBoolean(SettingsPreferenceKeys.REVERSE_VOLUME_PAGING) ?: false,
        eInkReadingGuide = prefs.safeBoolean(SettingsPreferenceKeys.E_INK_READING_GUIDE) ?: DefaultEInkReadingGuide,
        threadTopBarPinnedActions = ThreadTopBarAction.decode(
            prefs.safeString(SettingsPreferenceKeys.THREAD_TOP_BAR_PINNED_ACTIONS),
        ),
        threadLongPressAction = parseEnumOrDefault(
            raw = prefs.safeString(SettingsPreferenceKeys.THREAD_LONG_PRESS_ACTION),
            entries = ThreadLongPressAction.entries,
            default = ThreadLongPressAction.PREVIEW,
        ),
        hapticFeedbackLevel = parseEnumOrDefault(
            raw = prefs.safeString(SettingsPreferenceKeys.HAPTIC_FEEDBACK_LEVEL),
            entries = HapticFeedbackLevel.entries,
            default = HapticFeedbackLevel.STANDARD,
        ),
        disabledHaptics = HapticAction.fromNames((prefs.asMap()[SettingsPreferenceKeys.DISABLED_HAPTICS] as? Set<*>).orEmpty()),
        animationsEnabled = prefs.safeBoolean(SettingsPreferenceKeys.ANIMATIONS_ENABLED) ?: true,
        swipeBackEnabled = prefs.safeBoolean(SettingsPreferenceKeys.SWIPE_BACK_ENABLED) ?: true,
        restrictedForumPositions = prefs.restrictedForumPositions(),
        followedForums = decodeFollowedForums(
            prefs.safeString(SettingsPreferenceKeys.FOLLOWED_FORUMS),
        ),
        forumSwitchStyle = parseEnumOrDefault(
            raw = prefs.safeString(SettingsPreferenceKeys.FORUM_SWITCH_STYLE),
            entries = ForumSwitchStyle.entries,
            default = ForumSwitchStyle.SIDEBAR,
        ),
        refreshOnForumSwitch = prefs.safeBoolean(SettingsPreferenceKeys.REFRESH_ON_FORUM_SWITCH) ?: true,
        floatingRefreshEnabled = prefs.safeBoolean(SettingsPreferenceKeys.FLOATING_REFRESH_ENABLED) ?: false,
        floatingRefreshOnRight = prefs.safeBoolean(SettingsPreferenceKeys.FLOATING_REFRESH_ON_RIGHT) ?: true,
        floatingRefreshXRatio = prefs.safeFloat(SettingsPreferenceKeys.FLOATING_REFRESH_X_RATIO)
            ?.takeIf { it.isFinite() }
            ?.coerceIn(0f, 1f)
            ?: if (prefs.safeBoolean(SettingsPreferenceKeys.FLOATING_REFRESH_ON_RIGHT) ?: true) 1f else 0f,
        floatingRefreshYRatio = prefs.safeFloat(SettingsPreferenceKeys.FLOATING_REFRESH_Y_RATIO)
            ?.takeIf { it.isFinite() }
            ?.coerceIn(0.05f, 1f)
            ?: AppSettings.DEFAULT_FLOATING_REFRESH_Y_RATIO,
        showStickyThreads = prefs.safeBoolean(SettingsPreferenceKeys.SHOW_STICKY_THREADS) ?: true,
        sortByPostTime = decodeSortByPostTime(
            prefs.safeString(SettingsPreferenceKeys.SORT_BY_POST_TIME),
        ),
        tailEnabled = prefs.safeBoolean(SettingsPreferenceKeys.TAIL_ENABLED) ?: false,
        tailText = prefs.safeString(SettingsPreferenceKeys.TAIL_TEXT) ?: "",
        tailUrl = prefs.safeString(SettingsPreferenceKeys.TAIL_URL) ?: "",
        notificationsEnabled =
            prefs.safeBoolean(SettingsPreferenceKeys.NOTIFICATIONS_ENABLED) ?: true,
        notificationPollIntervalMinutes = sanitizeNotificationPollIntervalMinutes(
            prefs.safeInt(SettingsPreferenceKeys.NOTIFICATION_POLL_INTERVAL_MINUTES),
        ),
        notificationPermissionPrompted =
            prefs.safeBoolean(SettingsPreferenceKeys.NOTIFICATION_PERMISSION_PROMPTED) ?: false,
        silentModeEnabled = prefs.safeBoolean(SettingsPreferenceKeys.SILENT_MODE_ENABLED) ?: false,
        silentBeginMinutes = readMinutesOrDefault(
            value = prefs.safeInt(SettingsPreferenceKeys.SILENT_BEGIN_MINUTES),
            default = AppSettings.DEFAULT_SILENT_BEGIN_MINUTES,
        ),
        silentEndMinutes = readMinutesOrDefault(
            value = prefs.safeInt(SettingsPreferenceKeys.SILENT_END_MINUTES),
            default = AppSettings.DEFAULT_SILENT_END_MINUTES,
        ),
        forumServer = prefs.forumServer(),
        directConnectMode = parseEnumOrDefault(
            raw = prefs.safeString(SettingsPreferenceKeys.DIRECT_CONNECT_MODE),
            entries = DirectConnectMode.entries,
            default = DirectConnectMode.fromLegacy(prefs.safeBoolean(SettingsPreferenceKeys.AUTO_DIRECT_CONNECT_ENABLED)),
        ).also { DirectConnectConfig.mode = it },
        doh = prefs.readDoh(),
        postImageQuality = parseEnumOrDefault(
            raw = prefs.safeString(SettingsPreferenceKeys.POST_IMAGE_QUALITY),
            entries = PostImageQuality.entries,
            default = PostImageQuality.HIGH_PROGRESSIVE,
        ),
        threadPrefetchEnabled = prefs.safeBoolean(SettingsPreferenceKeys.THREAD_PREFETCH_ENABLED) ?: true,
        openLinksInApp = prefs.safeBoolean(SettingsPreferenceKeys.OPEN_LINKS_IN_APP) ?: true,
        videoCardEnabled = prefs.safeBoolean(SettingsPreferenceKeys.VIDEO_CARD_ENABLED) ?: true,
        imageCacheLimitMb = sanitizeImageCacheLimitMb(
            prefs.safeInt(SettingsPreferenceKeys.IMAGE_CACHE_LIMIT_MB),
        ),
        paneSplitPortrait = parseEnumOrDefault(
            raw = prefs.safeString(SettingsPreferenceKeys.PANE_SPLIT_PORTRAIT),
            entries = PaneSplit.entries,
            default = PaneSplit.DEFAULT,
        ),
        paneSplitLandscape = parseEnumOrDefault(
            raw = prefs.safeString(SettingsPreferenceKeys.PANE_SPLIT_LANDSCAPE),
            entries = PaneSplit.entries,
            default = PaneSplit.DEFAULT,
        ),
        paneMiddleWidthPortraitDp = sanitizePaneMiddleWidthDp(prefs.safeInt(SettingsPreferenceKeys.PANE_MIDDLE_WIDTH_PORTRAIT_DP)),
        paneMiddleWidthLandscapeDp = sanitizePaneMiddleWidthDp(prefs.safeInt(SettingsPreferenceKeys.PANE_MIDDLE_WIDTH_LANDSCAPE_DP)),
        sidebarCollapsedPortrait =
            prefs.safeBoolean(SettingsPreferenceKeys.SIDEBAR_COLLAPSED_PORTRAIT) ?: false,
        sidebarCollapsedLandscape =
            prefs.safeBoolean(SettingsPreferenceKeys.SIDEBAR_COLLAPSED_LANDSCAPE) ?: false,
        sidebarQuickTogglesExpanded =
            prefs.safeBoolean(SettingsPreferenceKeys.SIDEBAR_QUICK_TOGGLES_EXPANDED) ?: true,
        )
    }

    private fun Preferences.safeInt(key: Preferences.Key<Int>): Int? = asMap()[key] as? Int

    private fun Preferences.safeFloat(key: Preferences.Key<Float>): Float? = asMap()[key] as? Float

    private fun Preferences.safeBoolean(key: Preferences.Key<Boolean>): Boolean? =
        asMap()[key] as? Boolean

    private fun Preferences.safeString(key: Preferences.Key<String>): String? =
        asMap()[key] as? String

    private fun <T : Enum<T>> parseEnumOrDefault(
        raw: String?,
        entries: List<T>,
        default: T,
    ): T = if (raw == null) default else entries.firstOrNull { it.name == raw } ?: default

    private fun clampFontStep(step: Int): Int =
        step.coerceIn(AppSettings.MIN_FONT_STEP, AppSettings.MAX_FONT_STEP)

    private fun clampMinutesOfDay(minutes: Int): Int =
        minutes.coerceIn(AppSettings.MIN_MINUTES_OF_DAY, AppSettings.MAX_MINUTES_OF_DAY)

    private fun readMinutesOrDefault(value: Int?, default: Int): Int =
        if (value != null && value in AppSettings.MIN_MINUTES_OF_DAY..AppSettings.MAX_MINUTES_OF_DAY) {
            value
        } else {
            default
        }

    private fun sanitizeThemeSeed(raw: String?): String =
        raw?.trim()?.takeIf { it.isNotEmpty() } ?: AppSettings.THEME_SEED_HIPDA

    private fun sanitizeReadingFontId(raw: String?): String =
        raw?.trim()?.takeIf { it.isNotEmpty() && !it.contains('/') && !it.contains('\\') && !it.contains("..") }
            ?: AppSettings.READING_FONT_SYSTEM_DEFAULT

    private fun sanitizeNotificationPollIntervalMinutes(minutes: Int?): Int =
        minutes?.takeIf { it in AppSettings.ALLOWED_NOTIFICATION_POLL_INTERVALS }
            ?: AppSettings.DEFAULT_NOTIFICATION_POLL_INTERVAL_MINUTES

    private fun Preferences.forumServer(): String =
        normalizeForumServer(safeString(SettingsPreferenceKeys.FORUM_SERVER)) ?: AppSettings.DEFAULT_FORUM_SERVER

    private fun Preferences.readDoh(): DohSettings {
        val raw = safeString(SettingsPreferenceKeys.DOH) ?: return DohSettings()
        val value = runCatching { settingsJson.decodeFromString<DohSettings>(raw).normalized() }
            .getOrNull() ?: return DohSettings()
        // 旧版本可能只改了论坛地址，不能沿用其他论坛的选择。
        return if (safeString(SettingsPreferenceKeys.DOH_FORUM_SERVER) == forumServer()) value else value.select(null)
    }

    private fun MutablePreferences.writeDoh(value: DohSettings, forumServer: String) {
        if (value == DohSettings()) {
            remove(SettingsPreferenceKeys.DOH)
        } else {
            this[SettingsPreferenceKeys.DOH] = settingsJson.encodeToString(value)
        }
        if (value.selectedUrl == null) {
            remove(SettingsPreferenceKeys.DOH_FORUM_SERVER)
        } else {
            this[SettingsPreferenceKeys.DOH_FORUM_SERVER] = forumServer
        }
    }

    private fun sanitizeImageCacheLimitMb(limitMb: Int?): Int =
        if (limitMb != null && limitMb > 0) limitMb else AppSettings.DEFAULT_IMAGE_CACHE_LIMIT_MB

    private fun sanitizePaneMiddleWidthDp(widthDp: Int?): Int? =
        widthDp?.takeIf { it >= SHELL_MIDDLE_PANE_DRAG_MIN_WIDTH_DP }

    private fun encodeFollowedForums(forumIds: List<Int>): String = buildJsonArray {
        forumIds.filter { it > 0 }.distinct().forEach { add(it) }
    }.toString()

    private fun decodeFollowedForums(raw: String?): List<Int> {
        if (raw == null) return AppSettings.DEFAULT_FOLLOWED_FORUMS
        val array = runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonArray
            ?: return AppSettings.DEFAULT_FOLLOWED_FORUMS
        val result = LinkedHashSet<Int>(array.size)
        for (element in array) {
            val primitive = element as? JsonPrimitive ?: return AppSettings.DEFAULT_FOLLOWED_FORUMS
            if (primitive.isString) return AppSettings.DEFAULT_FOLLOWED_FORUMS
            val fid = primitive.intOrNull ?: return AppSettings.DEFAULT_FOLLOWED_FORUMS
            if (fid <= 0) return AppSettings.DEFAULT_FOLLOWED_FORUMS
            result.add(fid)
        }
        return result.toList()
    }

    private fun encodeSortByPostTime(map: Map<Int, Boolean>): String = buildJsonObject {
        map.toSortedMap().forEach { (fid, value) ->
            put(fid.toString(), value)
        }
    }.toString()

    private fun decodeSortByPostTime(raw: String?): Map<Int, Boolean> {
        if (raw == null) return emptyMap()
        val obj = runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject
            ?: return emptyMap()
        val result = LinkedHashMap<Int, Boolean>(obj.size)
        for ((key, element) in obj) {
            val fid = key.toIntOrNull() ?: return emptyMap()
            val primitive = element as? JsonPrimitive ?: return emptyMap()
            if (primitive.isString) return emptyMap()
            val value = primitive.booleanOrNull ?: return emptyMap()
            result[fid] = value
        }
        return result
    }
}
