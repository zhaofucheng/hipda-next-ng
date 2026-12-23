package net.jejer.hipda.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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

internal object SettingsPreferenceKeys {
    // 外观与阅读
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val PURE_BLACK = booleanPreferencesKey("pure_black")
    val DARK_BACKGROUND = stringPreferencesKey("dark_background")
    val LIGHT_BACKGROUND = stringPreferencesKey("light_background")
    val THEME_SEED = stringPreferencesKey("theme_seed")
    val NAV_BAR_TINTED = booleanPreferencesKey("nav_bar_tinted")
    val THREAD_LIST_LAYOUT = stringPreferencesKey("thread_list_layout")
    val THREAD_LIST_ORDER = stringPreferencesKey("thread_list_order")
    val THREAD_LIST_ZEBRA = booleanPreferencesKey("thread_list_zebra")
    val BLACKLIST_DISPLAY_MODE = stringPreferencesKey("blacklist_display_mode")
    val FONT_STEP = intPreferencesKey("font_step")
    val LINE_SPACING = stringPreferencesKey("line_spacing")
    val READING_FONT_ID = stringPreferencesKey("reading_font_id")
    val SWIPE_BACK_ENABLED = booleanPreferencesKey("swipe_back_enabled")

    // 论坛与发帖
    val FOLLOWED_FORUMS = stringPreferencesKey("followed_forums")
    val FORUM_SWITCH_STYLE = stringPreferencesKey("forum_switch_style")
    val REFRESH_ON_FORUM_SWITCH = booleanPreferencesKey("refresh_on_forum_switch")
    val FLOATING_REFRESH_ENABLED = booleanPreferencesKey("floating_refresh_enabled")
    val FLOATING_REFRESH_ON_RIGHT = booleanPreferencesKey("floating_refresh_on_right")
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
    val AUTO_DIRECT_CONNECT_ENABLED = booleanPreferencesKey("auto_direct_connect_enabled")
    val POST_IMAGE_QUALITY = stringPreferencesKey("post_image_quality")
    val THREAD_PREFETCH_ENABLED = booleanPreferencesKey("thread_prefetch_enabled")
    val IMAGE_CACHE_LIMIT_MB = intPreferencesKey("image_cache_limit_mb")

    // 界面状态
    val PANE_SPLIT_PORTRAIT = stringPreferencesKey("pane_split_portrait")
    val PANE_SPLIT_LANDSCAPE = stringPreferencesKey("pane_split_landscape")
    val PANE_MIDDLE_WIDTH_PORTRAIT_DP = intPreferencesKey("pane_middle_width_portrait_dp")
    val PANE_MIDDLE_WIDTH_LANDSCAPE_DP = intPreferencesKey("pane_middle_width_landscape_dp")
    val SIDEBAR_COLLAPSED_PORTRAIT = booleanPreferencesKey("sidebar_collapsed_portrait")
    val SIDEBAR_COLLAPSED_LANDSCAPE = booleanPreferencesKey("sidebar_collapsed_landscape")
}

class DataStoreSettingsRepository(
    private val dataStore: DataStore<Preferences>,
) : SettingsRepository {

    override val settings: Flow<AppSettings> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map(::mapPreferences)
        .distinctUntilChanged()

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

    override suspend fun setThreadListLayout(layout: ThreadListLayout) =
        setPreference(SettingsPreferenceKeys.THREAD_LIST_LAYOUT, layout.name)

    override suspend fun setThreadListOrder(order: ThreadListOrder) =
        setPreference(SettingsPreferenceKeys.THREAD_LIST_ORDER, order.name)

    override suspend fun setThreadListZebra(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.THREAD_LIST_ZEBRA, enabled)

    override suspend fun setBlacklistDisplayMode(mode: BlacklistDisplayMode) =
        setPreference(SettingsPreferenceKeys.BLACKLIST_DISPLAY_MODE, mode.name)

    override suspend fun setFontStep(step: Int) =
        setPreference(SettingsPreferenceKeys.FONT_STEP, clampFontStep(step))

    override suspend fun setLineSpacing(lineSpacing: LineSpacing) =
        setPreference(SettingsPreferenceKeys.LINE_SPACING, lineSpacing.name)

    override suspend fun setReadingFontId(fontId: String) =
        setPreference(SettingsPreferenceKeys.READING_FONT_ID, sanitizeReadingFontId(fontId))

    override suspend fun setSwipeBackEnabled(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.SWIPE_BACK_ENABLED, enabled)

    override suspend fun setFollowedForums(forumIds: List<Int>) =
        setPreference(SettingsPreferenceKeys.FOLLOWED_FORUMS, encodeFollowedForums(forumIds))

    override suspend fun setForumSwitchStyle(style: ForumSwitchStyle) =
        setPreference(SettingsPreferenceKeys.FORUM_SWITCH_STYLE, style.name)

    override suspend fun setRefreshOnForumSwitch(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.REFRESH_ON_FORUM_SWITCH, enabled)

    override suspend fun setFloatingRefreshEnabled(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.FLOATING_REFRESH_ENABLED, enabled)

    override suspend fun setFloatingRefreshDock(onRight: Boolean, yRatio: Float) {
        val clampedY = yRatio.takeIf { it.isFinite() }?.coerceIn(0.05f, 1f)
            ?: AppSettings.DEFAULT_FLOATING_REFRESH_Y_RATIO
        dataStore.edit { prefs ->
            prefs[SettingsPreferenceKeys.FLOATING_REFRESH_ON_RIGHT] = onRight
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

    override suspend fun setForumServer(server: String) =
        setPreference(SettingsPreferenceKeys.FORUM_SERVER, sanitizeForumServer(server))

    override suspend fun setAutoDirectConnectEnabled(enabled: Boolean) {
        DirectConnectConfig.enabled = enabled
        setPreference(SettingsPreferenceKeys.AUTO_DIRECT_CONNECT_ENABLED, enabled)
    }

    override suspend fun setPostImageQuality(quality: PostImageQuality) =
        setPreference(SettingsPreferenceKeys.POST_IMAGE_QUALITY, quality.name)

    override suspend fun setThreadPrefetchEnabled(enabled: Boolean) =
        setPreference(SettingsPreferenceKeys.THREAD_PREFETCH_ENABLED, enabled)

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
            threadListLayout = parseEnumOrDefault(
                raw = prefs.safeString(SettingsPreferenceKeys.THREAD_LIST_LAYOUT),
                entries = ThreadListLayout.entries,
                default = ThreadListLayout.AVATAR,
            ),
            threadListOrder = parseEnumOrDefault(
                raw = prefs.safeString(SettingsPreferenceKeys.THREAD_LIST_ORDER),
                entries = ThreadListOrder.entries,
                default = ThreadListOrder.AUTHOR_TOP,
            ),
            threadListZebra = prefs.safeBoolean(SettingsPreferenceKeys.THREAD_LIST_ZEBRA) ?: false,
            blacklistDisplayMode = parseEnumOrDefault(
                raw = prefs.safeString(SettingsPreferenceKeys.BLACKLIST_DISPLAY_MODE),
                entries = BlacklistDisplayMode.entries,
                default = BlacklistDisplayMode.HIDE,
            ),
        fontStep = clampFontStep(
            prefs.safeInt(SettingsPreferenceKeys.FONT_STEP) ?: AppSettings.DEFAULT_FONT_STEP,
        ),
        lineSpacing = parseEnumOrDefault(
            raw = prefs.safeString(SettingsPreferenceKeys.LINE_SPACING),
            entries = LineSpacing.entries,
            default = LineSpacing.STANDARD,
        ),
        readingFontId = sanitizeReadingFontId(prefs.safeString(SettingsPreferenceKeys.READING_FONT_ID)),
        swipeBackEnabled = prefs.safeBoolean(SettingsPreferenceKeys.SWIPE_BACK_ENABLED) ?: true,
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
        forumServer = sanitizeForumServer(prefs.safeString(SettingsPreferenceKeys.FORUM_SERVER)),
        autoDirectConnectEnabled = (prefs.safeBoolean(SettingsPreferenceKeys.AUTO_DIRECT_CONNECT_ENABLED) ?: true).also {
            DirectConnectConfig.enabled = it
        },
        postImageQuality = parseEnumOrDefault(
            raw = prefs.safeString(SettingsPreferenceKeys.POST_IMAGE_QUALITY),
            entries = PostImageQuality.entries,
            default = PostImageQuality.HIGH_PROGRESSIVE,
        ),
        threadPrefetchEnabled = prefs.safeBoolean(SettingsPreferenceKeys.THREAD_PREFETCH_ENABLED) ?: true,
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

    private fun sanitizeForumServer(raw: String?): String =
        raw?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: AppSettings.DEFAULT_FORUM_SERVER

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
