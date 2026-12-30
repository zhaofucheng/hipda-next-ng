package net.jejer.hipda.data.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.io.IOException
import java.lang.ref.WeakReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import net.jejer.hipda.data.network.DirectConnectConfig

@Serializable
private data class PersistedStartupSnapshot(
    val themeMode: String = ThemeMode.SYSTEM.name,
    val darkBackground: String = DarkBackground.PURE_BLACK.name,
    val lightBackground: String = LightBackground.NG_CLASSIC.name,
    val themeSeed: String = AppSettings.THEME_SEED_HIPDA,
    val navBarTinted: Boolean = false,
    val eInkModeEnabled: Boolean = false,
    val eInkBoldText: Boolean = true,
    val screenOrientation: String = ScreenOrientationMode.AUTO.name,
    val autoOrientationReturnTarget: String? = null,
    val shellLayoutMode: String = ShellLayoutMode.AUTO.name,
    val landscapeCompactThreePane: Boolean = true,
    val threadListLayout: String = ThreadListLayout.AVATAR.name,
    val threadListOrder: String = ThreadListOrder.AUTHOR_TOP.name,
    val threadListTime: String = ThreadListTime.LAST_REPLY.name,
    val showTodayInThreadList: Boolean = true,
    val threadListZebra: Boolean = false,
    val showAvatars: Boolean = true,
    val blacklistDisplayMode: String = BlacklistDisplayMode.MARK.name,
    val fontStep: Int = AppSettings.DEFAULT_FONT_STEP,
    val titleFontSizeSp: Int? = null,
    val bodyFontSizeSp: Int? = null,
    val linkTitleBodyFontSize: Boolean = true,
    val lineSpacing: String = LineSpacing.STANDARD.name,
    val lineHeightMultiplier: Float? = null,
    val readingFontId: String = AppSettings.READING_FONT_SYSTEM_DEFAULT,
    val forumListPreviewExpanded: Boolean = false,
    val autoHideTopBarOnScroll: Boolean = true,
    val floatingControlScalePercent: Int = 100,
    val floatingControlTransparencyPercent: Int = 50,
    val readingDividerStyle: String = ReadingDividerStyle.STANDARD.name,
    val threadToolbarGapDp: Int = DefaultThreadToolbarGapDp,
    val floatingPagingEnabled: Boolean = false,
    val swipePagingMode: String = SwipePagingMode.OFF.name,
    val volumeKeyPagingEnabled: Boolean = false,
    val reverseVolumePaging: Boolean = false,
    val eInkReadingGuide: Boolean = DefaultEInkReadingGuide,
    val threadTopBarPinnedActions: String? = null,
    val threadLongPressAction: String = ThreadLongPressAction.PREVIEW.name,
    val hapticFeedbackLevel: String = HapticFeedbackLevel.STANDARD.name,
    val disabledHaptics: Set<String> = emptySet(),
    val animationsEnabled: Boolean = true,
    val swipeBackEnabled: Boolean = true,
    val followedForums: List<Int>? = null,
    val restrictedForumPositions: Map<String, Map<Int, Int>> = emptyMap(),
    val forumSwitchStyle: String = ForumSwitchStyle.SIDEBAR.name,
    val refreshOnForumSwitch: Boolean = true,
    val floatingRefreshEnabled: Boolean = false,
    val floatingRefreshOnRight: Boolean = true,
    val floatingRefreshXRatio: Float? = null,
    val floatingRefreshYRatio: Float = AppSettings.DEFAULT_FLOATING_REFRESH_Y_RATIO,
    val showStickyThreads: Boolean = true,
    val sortByPostTime: Map<Int, Boolean> = emptyMap(),
    val tailEnabled: Boolean = false,
    val tailText: String = "",
    val tailUrl: String = "",
    val notificationsEnabled: Boolean = true,
    val notificationPollIntervalMinutes: Int = AppSettings.DEFAULT_NOTIFICATION_POLL_INTERVAL_MINUTES,
    val notificationPermissionPrompted: Boolean = false,
    val silentModeEnabled: Boolean = false,
    val silentBeginMinutes: Int = AppSettings.DEFAULT_SILENT_BEGIN_MINUTES,
    val silentEndMinutes: Int = AppSettings.DEFAULT_SILENT_END_MINUTES,
    val forumServer: String = AppSettings.DEFAULT_FORUM_SERVER,
    val autoDirectConnectEnabled: Boolean? = null, // v1.6.1 and older
    val directConnectMode: String = "",
    val postImageQuality: String = PostImageQuality.HIGH_PROGRESSIVE.name,
    val threadPrefetchEnabled: Boolean = true,
    val openLinksInApp: Boolean = true,
    val videoCardEnabled: Boolean = true,
    val imageCacheLimitMb: Int = AppSettings.DEFAULT_IMAGE_CACHE_LIMIT_MB,
    val paneSplitPortrait: String = PaneSplit.DEFAULT.name,
    val paneSplitLandscape: String = PaneSplit.DEFAULT.name,
    val paneMiddleWidthPortraitDp: Int? = null,
    val paneMiddleWidthLandscapeDp: Int? = null,
    val sidebarCollapsedPortrait: Boolean = false,
    val sidebarCollapsedLandscape: Boolean = false,
    val sidebarQuickTogglesExpanded: Boolean = true,
)

/**
 * 极轻量冷启动设置同步镜像：
 * - 在 `Application.onCreate` 提前触发 `SharedPreferences` 异步预加载；
 * - 首帧直接使用镜像渲染。网络请求通过 [SettingsRepository.awaitNetworkSettings] 取得解析配置。
 */
class StartupSettingsSnapshotStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val stateLock = Any()

    @Volatile
    private var cached: AppSettings? = null

    @Volatile internal var recovering = false

    fun prewarm(): AppSettings = read()

    fun read(): AppSettings {
        cached?.let { return it }
        synchronized(stateLock) {
            cached?.let { return it }
            val raw = runCatching { prefs.getString(KEY_SNAPSHOT_JSON, null) }.getOrNull()
            val decoded = if (!raw.isNullOrBlank()) {
                runCatching { settingsJson.decodeFromString<PersistedStartupSnapshot>(raw).toAppSettings() }.getOrNull()
            } else {
                null
            }
            // 单独保存等待标记，镜像 JSON 损坏时也不会把已选服务误判为关闭。
            val pending = runCatching { prefs.getBoolean(KEY_DOH_PENDING, false) }.getOrDefault(true)
            val resolved = (decoded ?: AppSettings()).copy(dohPending = pending).also {
                DirectConnectConfig.mode = it.directConnectMode
            }
            cached = resolved
            return resolved
        }
    }

    // 启用前先落盘标记。若进程在两次写入之间退出，下次启动仍会先核对 DataStore。
    internal suspend fun markDohPending() = withContext(Dispatchers.IO) {
        synchronized(stateLock) {
            // KTX edit(commit = true) 不返回写入结果，无法在落盘失败时中止启用。
            val saved = prefs.edit().putBoolean(KEY_DOH_PENDING, true).commit()
            if (!saved) throw IOException("Failed to persist DoH startup marker")
            cached = cached?.copy(dohPending = true)
        }
    }

    fun write(settings: AppSettings) {
        synchronized(stateLock) {
            // 同一进程重建仓库也必须等 DataStore 确认 DoH，内存镜像和磁盘镜像保持一致。
            val snapshot = settings.copy(
                doh = DohSettings(),
                dohPending = settings.dohPending || settings.doh.selected != null,
            )
            cached = snapshot
            val encoded = runCatching { settingsJson.encodeToString(snapshot.toPersistedSnapshot()) }.getOrNull()
            prefs.edit {
                putBoolean(KEY_DOH_PENDING, snapshot.dohPending)
                if (encoded != null) putString(KEY_SNAPSHOT_JSON, encoded)
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "hi_startup_settings_snapshot"
        private const val KEY_SNAPSHOT_JSON = "snapshot_v15"
        private const val KEY_DOH_PENDING = "doh_pending"

        private val lock = Any()
        private var activeRef: Pair<WeakReference<Context>, StartupSettingsSnapshotStore>? = null

        fun forContext(context: Context): StartupSettingsSnapshotStore = synchronized(lock) {
            val appContext = context.applicationContext
            val current = activeRef
            if (current != null && current.first.get() === appContext) {
                return current.second
            }
            StartupSettingsSnapshotStore(appContext).also { store ->
                activeRef = WeakReference(appContext) to store
            }
        }

        fun peekActiveOrNull(): StartupSettingsSnapshotStore? = synchronized(lock) {
            val current = activeRef ?: return null
            if (current.first.get() != null) current.second else null
        }
    }
}

/**
 * 包装 [DataStoreSettingsRepository]，对外暴露热 [StateFlow] 以实现首帧 0ms 直出，
 * 所有写操作委托底层 DataStore 单一权威并在返回前同步刷新热流与启动镜像。
 */
class WarmSettingsRepository(
    private val delegate: SettingsRepository,
    private val snapshotStore: StartupSettingsSnapshotStore,
    scope: CoroutineScope,
) : SettingsRepository {

    private val state = MutableStateFlow(snapshotStore.read())
    private val refreshMutex = Mutex()
    private var hasLocalWrite = false
    override val settings: StateFlow<AppSettings> = state.asStateFlow()
    private val confirmed = MutableStateFlow<AppSettings?>(null)
    override val confirmedSettings = confirmed.filterNotNull()
    private val issue = MutableStateFlow<SettingsIssue?>(null)
    override val readIssue = issue.asStateFlow()
    private val retry = Channel<Unit>(Channel.CONFLATED)
    private var invalidServerReported = false

    override fun acknowledgeIssue() {
        if (issue.value == SettingsIssue.ReadFailed) retry.trySend(Unit) else issue.value = null
    }

    init {
        scope.launch {
            delegate.confirmedSettings.onEach { observed ->
                refreshMutex.withLock {
                    val latest = if (hasLocalWrite && observed != state.value) delegate.confirmedSettings.first() else observed
                    if (latest != state.value) publish(latest) else confirmed.value = latest
                    if (snapshotStore.recovering) {
                        snapshotStore.recovering = false
                        issue.value = SettingsIssue.Recovered
                    } else if (delegate is DataStoreSettingsRepository && delegate.invalidForumServer) {
                        if (!invalidServerReported || issue.value == SettingsIssue.ReadFailed) {
                            issue.value = SettingsIssue.InvalidServer
                        }
                        invalidServerReported = true
                    } else {
                        invalidServerReported = false
                        if (issue.value == SettingsIssue.ReadFailed) issue.value = null
                    }
                }
            }.retryWhen { cause, _ ->
                if (cause !is IOException) return@retryWhen false
                issue.value = SettingsIssue.ReadFailed
                retry.receive()
                true
            }.collect {}
        }
    }

    private suspend inline fun mutate(block: SettingsRepository.() -> Unit) {
        refreshMutex.withLock {
            hasLocalWrite = true
            delegate.block()
            publish(delegate.confirmedSettings.first())
        }
    }

    private fun publish(latest: AppSettings) {
        state.value = latest
        confirmed.value = latest
        snapshotStore.write(latest)
    }

    override suspend fun restoreDefaults(): AppSettings = refreshMutex.withLock {
        hasLocalWrite = true
        delegate.restoreDefaults().also(::publish)
    }

    override suspend fun setThemeMode(themeMode: ThemeMode) = mutate { setThemeMode(themeMode) }
    override suspend fun setPureBlack(enabled: Boolean) = mutate { setPureBlack(enabled) }
    override suspend fun setDarkBackground(background: DarkBackground) = mutate { setDarkBackground(background) }
    override suspend fun setLightBackground(background: LightBackground) = mutate { setLightBackground(background) }
    override suspend fun setThemeSeed(themeSeed: String) = mutate { setThemeSeed(themeSeed) }
    override suspend fun setNavBarTinted(enabled: Boolean) = mutate { setNavBarTinted(enabled) }
    override suspend fun setEInkModeEnabled(enabled: Boolean) = mutate { setEInkModeEnabled(enabled) }
    override suspend fun setEInkBoldText(enabled: Boolean) = mutate { setEInkBoldText(enabled) }
    override suspend fun setScreenOrientation(mode: ScreenOrientationMode) = mutate { setScreenOrientation(mode) }
    override suspend fun setShellLayoutMode(mode: ShellLayoutMode, canRotateToThreePane: Boolean) =
        mutate { setShellLayoutMode(mode, canRotateToThreePane) }
    override suspend fun setLandscapeCompactThreePane(enabled: Boolean) = mutate { setLandscapeCompactThreePane(enabled) }
    override suspend fun setThreadListLayout(layout: ThreadListLayout) = mutate { setThreadListLayout(layout) }
    override suspend fun setThreadListOrder(order: ThreadListOrder) = mutate { setThreadListOrder(order) }
    override suspend fun setThreadListTime(time: ThreadListTime) = mutate { setThreadListTime(time) }
    override suspend fun setShowTodayInThreadList(show: Boolean) = mutate { setShowTodayInThreadList(show) }
    override suspend fun setThreadListZebra(enabled: Boolean) = mutate { setThreadListZebra(enabled) }
    override suspend fun setShowAvatars(enabled: Boolean) = mutate { setShowAvatars(enabled) }
    override suspend fun setBlacklistDisplayMode(mode: BlacklistDisplayMode) = mutate { setBlacklistDisplayMode(mode) }
    override suspend fun setFontStep(step: Int) = mutate { setFontStep(step) }
    override suspend fun setTitleFontSizeSp(sizeSp: Int) = mutate { setTitleFontSizeSp(sizeSp) }
    override suspend fun setBodyFontSizeSp(sizeSp: Int) = mutate { setBodyFontSizeSp(sizeSp) }
    override suspend fun setLinkedFontSizeSp(sizeSp: Int) = mutate { setLinkedFontSizeSp(sizeSp) }
    override suspend fun setLinkTitleBodyFontSize(linked: Boolean) = mutate { setLinkTitleBodyFontSize(linked) }
    override suspend fun setLineSpacing(lineSpacing: LineSpacing) = mutate { setLineSpacing(lineSpacing) }
    override suspend fun setLineHeightMultiplier(multiplier: Float) = mutate { setLineHeightMultiplier(multiplier) }
    override suspend fun setReadingDividerStyle(style: ReadingDividerStyle) = mutate { setReadingDividerStyle(style) }
    override suspend fun resetTypographyDefaults() = mutate { resetTypographyDefaults() }
    override suspend fun setReadingFontId(fontId: String) = mutate { setReadingFontId(fontId) }
    override suspend fun setForumListPreviewExpanded(expanded: Boolean) = mutate { setForumListPreviewExpanded(expanded) }
    override suspend fun setAutoHideTopBarOnScroll(enabled: Boolean) = mutate { setAutoHideTopBarOnScroll(enabled) }
    override suspend fun setFloatingControls(scale: Int, transparency: Int, toolbarGapDp: Int) = mutate { setFloatingControls(scale, transparency, toolbarGapDp) }
    override suspend fun setFloatingPagingEnabled(enabled: Boolean) = mutate { setFloatingPagingEnabled(enabled) }
    override suspend fun setSwipePagingMode(mode: SwipePagingMode) = mutate { setSwipePagingMode(mode) }
    override suspend fun setVolumeKeyPagingEnabled(enabled: Boolean) = mutate { setVolumeKeyPagingEnabled(enabled) }
    override suspend fun setReverseVolumePaging(enabled: Boolean) = mutate { setReverseVolumePaging(enabled) }
    override suspend fun setEInkReadingGuide(enabled: Boolean) = mutate { setEInkReadingGuide(enabled) }
    override suspend fun setThreadTopBarPinnedActions(actions: List<ThreadTopBarAction>) = mutate { setThreadTopBarPinnedActions(actions) }
    override suspend fun setThreadLongPressAction(action: ThreadLongPressAction) = mutate { setThreadLongPressAction(action) }
    override suspend fun setHapticFeedbackLevel(level: HapticFeedbackLevel) = mutate { setHapticFeedbackLevel(level) }
    override suspend fun setHapticActionEnabled(action: HapticAction, enabled: Boolean) = mutate { setHapticActionEnabled(action, enabled) }
    override suspend fun setAnimationsEnabled(enabled: Boolean) = mutate { setAnimationsEnabled(enabled) }
    override suspend fun setSwipeBackEnabled(enabled: Boolean) = mutate { setSwipeBackEnabled(enabled) }

    override suspend fun setForumOrder(forumIds: List<Int>, uid: String, positions: Map<Int, Int>) =
        mutate { setForumOrder(forumIds, uid, positions) }
    override suspend fun setFollowedForums(forumIds: List<Int>) = mutate { setFollowedForums(forumIds) }
    override suspend fun setForumSwitchStyle(style: ForumSwitchStyle) = mutate { setForumSwitchStyle(style) }
    override suspend fun setRefreshOnForumSwitch(enabled: Boolean) = mutate { setRefreshOnForumSwitch(enabled) }
    override suspend fun setFloatingRefreshEnabled(enabled: Boolean) = mutate { setFloatingRefreshEnabled(enabled) }
    override suspend fun setFloatingRefreshDock(xRatio: Float, yRatio: Float) = mutate { setFloatingRefreshDock(xRatio, yRatio) }
    override suspend fun setShowStickyThreads(show: Boolean) = mutate { setShowStickyThreads(show) }
    override suspend fun setSortByPostTime(fid: Int, sortByPostTime: Boolean) = mutate { setSortByPostTime(fid, sortByPostTime) }
    override suspend fun setTailEnabled(enabled: Boolean) = mutate { setTailEnabled(enabled) }
    override suspend fun setTailText(text: String) = mutate { setTailText(text) }
    override suspend fun setTailUrl(url: String) = mutate { setTailUrl(url) }

    override suspend fun setNotificationsEnabled(enabled: Boolean) = mutate { setNotificationsEnabled(enabled) }
    override suspend fun setNotificationPollIntervalMinutes(intervalMinutes: Int) = mutate { setNotificationPollIntervalMinutes(intervalMinutes) }
    override suspend fun setNotificationPermissionPrompted(prompted: Boolean) = mutate { setNotificationPermissionPrompted(prompted) }
    override suspend fun setSilentModeEnabled(enabled: Boolean) = mutate { setSilentModeEnabled(enabled) }
    override suspend fun setSilentBeginMinutes(minutes: Int) = mutate { setSilentBeginMinutes(minutes) }
    override suspend fun setSilentEndMinutes(minutes: Int) = mutate { setSilentEndMinutes(minutes) }

    override suspend fun setForumServer(server: String) = mutate { setForumServer(server) }
    override suspend fun setDirectConnectMode(mode: DirectConnectMode) = mutate { setDirectConnectMode(mode) }
    override suspend fun setDoh(value: DohSettings, forumServer: String) = mutate {
        if (value.selectedUrl != null && !snapshotStore.read().dohPending) snapshotStore.markDohPending()
        setDoh(value, forumServer)
    }
    override suspend fun setPostImageQuality(quality: PostImageQuality) = mutate { setPostImageQuality(quality) }
    override suspend fun setThreadPrefetchEnabled(enabled: Boolean) = mutate { setThreadPrefetchEnabled(enabled) }
    override suspend fun setOpenLinksInApp(enabled: Boolean) = mutate { setOpenLinksInApp(enabled) }
    override suspend fun setVideoCardEnabled(enabled: Boolean) = mutate { setVideoCardEnabled(enabled) }
    override suspend fun setImageCacheLimitMb(limitMb: Int) = mutate { setImageCacheLimitMb(limitMb) }

    override suspend fun setPaneSplitPortrait(split: PaneSplit) = mutate { setPaneSplitPortrait(split) }
    override suspend fun setPaneSplitLandscape(split: PaneSplit) = mutate { setPaneSplitLandscape(split) }
    override suspend fun setPaneMiddleWidthPortraitDp(widthDp: Int?) = mutate { setPaneMiddleWidthPortraitDp(widthDp) }
    override suspend fun setPaneMiddleWidthLandscapeDp(widthDp: Int?) = mutate { setPaneMiddleWidthLandscapeDp(widthDp) }
    override suspend fun setSidebarCollapsedPortrait(collapsed: Boolean) = mutate { setSidebarCollapsedPortrait(collapsed) }
    override suspend fun setSidebarCollapsedLandscape(collapsed: Boolean) = mutate { setSidebarCollapsedLandscape(collapsed) }
    override suspend fun setSidebarQuickTogglesExpanded(expanded: Boolean) = mutate { setSidebarQuickTogglesExpanded(expanded) }
}

private fun <T : Enum<T>> enumOrDefault(raw: String, entries: List<T>, default: T): T =
    entries.firstOrNull { it.name == raw } ?: default

private fun PersistedStartupSnapshot.toAppSettings(): AppSettings {
    val darkBg = enumOrDefault(darkBackground, DarkBackground.entries, DarkBackground.PURE_BLACK)
        val resolvedFontStep = fontStep.coerceIn(AppSettings.MIN_FONT_STEP, AppSettings.MAX_FONT_STEP)
        val migratedSp = AppSettings.migrateLegacyFontStepToSp(resolvedFontStep)
        val resolvedLineSpacing = enumOrDefault(lineSpacing, LineSpacing.entries, LineSpacing.STANDARD)
        return AppSettings(
        themeMode = enumOrDefault(themeMode, ThemeMode.entries, ThemeMode.SYSTEM),
        pureBlack = darkBg == DarkBackground.PURE_BLACK,
        darkBackground = darkBg,
        lightBackground = enumOrDefault(lightBackground, LightBackground.entries, LightBackground.NG_CLASSIC),
        themeSeed = themeSeed.ifBlank { AppSettings.THEME_SEED_HIPDA },
        navBarTinted = navBarTinted,
        eInkModeEnabled = eInkModeEnabled,
        eInkBoldText = eInkBoldText,
        screenOrientation = enumOrDefault(screenOrientation, ScreenOrientationMode.entries, ScreenOrientationMode.AUTO),
        autoOrientationReturnTarget = ScreenOrientationMode.entries.firstOrNull { it.name == autoOrientationReturnTarget },
        shellLayoutMode = enumOrDefault(shellLayoutMode, ShellLayoutMode.entries, ShellLayoutMode.AUTO),
        landscapeCompactThreePane = landscapeCompactThreePane,
        threadListLayout = enumOrDefault(threadListLayout, ThreadListLayout.entries, ThreadListLayout.AVATAR),
        readingDividerStyle = enumOrDefault(readingDividerStyle, ReadingDividerStyle.entries, ReadingDividerStyle.STANDARD),
        threadListOrder = enumOrDefault(threadListOrder, ThreadListOrder.entries, ThreadListOrder.AUTHOR_TOP),
        threadListTime = enumOrDefault(threadListTime, ThreadListTime.entries, ThreadListTime.LAST_REPLY),
        showTodayInThreadList = showTodayInThreadList,
        threadListZebra = threadListZebra,
        showAvatars = showAvatars,
        blacklistDisplayMode = enumOrDefault(blacklistDisplayMode, BlacklistDisplayMode.entries, BlacklistDisplayMode.MARK),
        fontStep = resolvedFontStep,
        titleFontSizeSp = (titleFontSizeSp ?: migratedSp)
            .coerceIn(AppSettings.MIN_TITLE_FONT_SIZE_SP, AppSettings.MAX_TITLE_FONT_SIZE_SP),
        bodyFontSizeSp = (bodyFontSizeSp ?: migratedSp)
            .coerceIn(AppSettings.MIN_BODY_FONT_SIZE_SP, AppSettings.MAX_BODY_FONT_SIZE_SP),
        linkTitleBodyFontSize = linkTitleBodyFontSize,
        lineSpacing = resolvedLineSpacing,
        lineHeightMultiplier = lineHeightMultiplier?.let(AppSettings::snapLineHeightMultiplier)
            ?: AppSettings.migrateLegacyLineSpacing(resolvedLineSpacing),
        readingFontId = readingFontId.ifBlank { AppSettings.READING_FONT_SYSTEM_DEFAULT },
        forumListPreviewExpanded = forumListPreviewExpanded,
        autoHideTopBarOnScroll = autoHideTopBarOnScroll,
        floatingControlScalePercent = floatingControlScalePercent.coerceIn(80, 120),
        floatingControlTransparencyPercent = floatingControlTransparencyPercent.coerceIn(0, 80),
        threadToolbarGapDp = threadToolbarGapDp.coerceIn(ThreadToolbarGapRange),
        floatingPagingEnabled = floatingPagingEnabled,
        swipePagingMode = enumOrDefault(swipePagingMode, SwipePagingMode.entries, SwipePagingMode.OFF),
        volumeKeyPagingEnabled = volumeKeyPagingEnabled,
        reverseVolumePaging = reverseVolumePaging,
        eInkReadingGuide = eInkReadingGuide,
        threadTopBarPinnedActions = ThreadTopBarAction.decode(threadTopBarPinnedActions),
        threadLongPressAction = enumOrDefault(threadLongPressAction, ThreadLongPressAction.entries, ThreadLongPressAction.PREVIEW),
        hapticFeedbackLevel = enumOrDefault(hapticFeedbackLevel, HapticFeedbackLevel.entries, HapticFeedbackLevel.STANDARD),
        disabledHaptics = HapticAction.fromNames(disabledHaptics),
        animationsEnabled = animationsEnabled,
        swipeBackEnabled = swipeBackEnabled,
        restrictedForumPositions = restrictedForumPositions,
        followedForums = followedForums ?: AppSettings.DEFAULT_FOLLOWED_FORUMS,
        forumSwitchStyle = enumOrDefault(forumSwitchStyle, ForumSwitchStyle.entries, ForumSwitchStyle.SIDEBAR),
        refreshOnForumSwitch = refreshOnForumSwitch,
        floatingRefreshEnabled = floatingRefreshEnabled,
        floatingRefreshOnRight = floatingRefreshOnRight,
        floatingRefreshXRatio = (floatingRefreshXRatio?.takeIf { it.isFinite() } ?: if (floatingRefreshOnRight) 1f else 0f).coerceIn(0f, 1f),
        floatingRefreshYRatio = floatingRefreshYRatio.takeIf { it.isFinite() }?.coerceIn(0.05f, 1f)
            ?: AppSettings.DEFAULT_FLOATING_REFRESH_Y_RATIO,
        showStickyThreads = showStickyThreads,
        sortByPostTime = sortByPostTime,
        tailEnabled = tailEnabled,
        tailText = tailText,
        tailUrl = tailUrl,
        notificationsEnabled = notificationsEnabled,
        notificationPollIntervalMinutes = notificationPollIntervalMinutes.takeIf { it in AppSettings.ALLOWED_NOTIFICATION_POLL_INTERVALS }
            ?: AppSettings.DEFAULT_NOTIFICATION_POLL_INTERVAL_MINUTES,
        notificationPermissionPrompted = notificationPermissionPrompted,
        silentModeEnabled = silentModeEnabled,
        silentBeginMinutes = silentBeginMinutes.coerceIn(0, 1439),
        silentEndMinutes = silentEndMinutes.coerceIn(0, 1439),
        forumServer = forumServer.ifBlank { AppSettings.DEFAULT_FORUM_SERVER },
        directConnectMode = enumOrDefault(directConnectMode, DirectConnectMode.entries, DirectConnectMode.fromLegacy(autoDirectConnectEnabled)),
        postImageQuality = enumOrDefault(postImageQuality, PostImageQuality.entries, PostImageQuality.HIGH_PROGRESSIVE),
        threadPrefetchEnabled = threadPrefetchEnabled,
        openLinksInApp = openLinksInApp,
        videoCardEnabled = videoCardEnabled,
        imageCacheLimitMb = imageCacheLimitMb.takeIf { it > 0 } ?: AppSettings.DEFAULT_IMAGE_CACHE_LIMIT_MB,
        paneSplitPortrait = enumOrDefault(paneSplitPortrait, PaneSplit.entries, PaneSplit.DEFAULT),
        paneSplitLandscape = enumOrDefault(paneSplitLandscape, PaneSplit.entries, PaneSplit.DEFAULT),
        paneMiddleWidthPortraitDp = paneMiddleWidthPortraitDp?.coerceAtLeast(0),
        paneMiddleWidthLandscapeDp = paneMiddleWidthLandscapeDp?.coerceAtLeast(0),
        sidebarCollapsedPortrait = sidebarCollapsedPortrait,
        sidebarCollapsedLandscape = sidebarCollapsedLandscape,
        sidebarQuickTogglesExpanded = sidebarQuickTogglesExpanded,
    )
}

private fun AppSettings.toPersistedSnapshot(): PersistedStartupSnapshot = PersistedStartupSnapshot(
    themeMode = themeMode.name,
    darkBackground = darkBackground.name,
    lightBackground = lightBackground.name,
    themeSeed = themeSeed,
    navBarTinted = navBarTinted,
    eInkModeEnabled = eInkModeEnabled,
    eInkBoldText = eInkBoldText,
    screenOrientation = screenOrientation.name,
    autoOrientationReturnTarget = autoOrientationReturnTarget?.name,
    shellLayoutMode = shellLayoutMode.name,
    landscapeCompactThreePane = landscapeCompactThreePane,
    threadListLayout = threadListLayout.name,
    readingDividerStyle = readingDividerStyle.name,
    threadListOrder = threadListOrder.name,
    threadListTime = threadListTime.name,
    showTodayInThreadList = showTodayInThreadList,
    threadListZebra = threadListZebra,
    showAvatars = showAvatars,
    blacklistDisplayMode = blacklistDisplayMode.name,
    fontStep = fontStep,
    titleFontSizeSp = titleFontSizeSp,
    bodyFontSizeSp = bodyFontSizeSp,
    linkTitleBodyFontSize = linkTitleBodyFontSize,
    lineSpacing = lineSpacing.name,
    lineHeightMultiplier = lineHeightMultiplier,
    readingFontId = readingFontId,
    forumListPreviewExpanded = forumListPreviewExpanded,
    autoHideTopBarOnScroll = autoHideTopBarOnScroll,
    floatingControlScalePercent = floatingControlScalePercent.coerceIn(80, 120),
    floatingControlTransparencyPercent = floatingControlTransparencyPercent.coerceIn(0, 80),
    threadToolbarGapDp = threadToolbarGapDp.coerceIn(ThreadToolbarGapRange),
    floatingPagingEnabled = floatingPagingEnabled,
    swipePagingMode = swipePagingMode.name,
    volumeKeyPagingEnabled = volumeKeyPagingEnabled,
    reverseVolumePaging = reverseVolumePaging,
    eInkReadingGuide = eInkReadingGuide,
    threadTopBarPinnedActions = ThreadTopBarAction.encode(threadTopBarPinnedActions),
    threadLongPressAction = threadLongPressAction.name,
    hapticFeedbackLevel = hapticFeedbackLevel.name,
    disabledHaptics = disabledHaptics.mapTo(mutableSetOf()) { it.name },
    animationsEnabled = animationsEnabled,
    swipeBackEnabled = swipeBackEnabled,
    restrictedForumPositions = restrictedForumPositions,
    followedForums = followedForums,
    forumSwitchStyle = forumSwitchStyle.name,
    refreshOnForumSwitch = refreshOnForumSwitch,
    floatingRefreshEnabled = floatingRefreshEnabled,
    floatingRefreshOnRight = floatingRefreshOnRight,
    floatingRefreshXRatio = floatingRefreshXRatio,
    floatingRefreshYRatio = floatingRefreshYRatio,
    showStickyThreads = showStickyThreads,
    sortByPostTime = sortByPostTime,
    tailEnabled = tailEnabled,
    tailText = tailText,
    tailUrl = tailUrl,
    notificationsEnabled = notificationsEnabled,
    notificationPollIntervalMinutes = notificationPollIntervalMinutes,
    notificationPermissionPrompted = notificationPermissionPrompted,
    silentModeEnabled = silentModeEnabled,
    silentBeginMinutes = silentBeginMinutes,
    silentEndMinutes = silentEndMinutes,
    forumServer = forumServer,
    autoDirectConnectEnabled = directConnectMode != DirectConnectMode.SYSTEM,
    directConnectMode = directConnectMode.name,
    postImageQuality = postImageQuality.name,
    threadPrefetchEnabled = threadPrefetchEnabled,
    openLinksInApp = openLinksInApp,
    videoCardEnabled = videoCardEnabled,
    imageCacheLimitMb = imageCacheLimitMb,
    paneSplitPortrait = paneSplitPortrait.name,
    paneSplitLandscape = paneSplitLandscape.name,
    paneMiddleWidthPortraitDp = paneMiddleWidthPortraitDp,
    paneMiddleWidthLandscapeDp = paneMiddleWidthLandscapeDp,
    sidebarCollapsedPortrait = sidebarCollapsedPortrait,
    sidebarCollapsedLandscape = sidebarCollapsedLandscape,
    sidebarQuickTogglesExpanded = sidebarQuickTogglesExpanded,
)
