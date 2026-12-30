package net.jejer.hipda.feature.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import coil3.ImageLoader
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import java.util.Optional
import javax.inject.Inject
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.compositionContext
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import net.jejer.hipda.data.auth.AuthRepository
import net.jejer.hipda.ui.designsystem.motion.HiWindowMotionScale
import net.jejer.hipda.data.message.ForegroundUnreadPoller
import net.jejer.hipda.data.message.NotifyRepository
import net.jejer.hipda.data.message.UnreadSnapshot
import net.jejer.hipda.parser.message.SmsConversationItem
import net.jejer.hipda.data.settings.SettingsRepository
import net.jejer.hipda.feature.common.AppIntentConstants
import net.jejer.hipda.feature.common.ImageViewerRenderer
import net.jejer.hipda.feature.common.LoginOverlayRenderer
import net.jejer.hipda.feature.common.MessagesPaneRenderer
import net.jejer.hipda.feature.common.SearchMinePaneRenderer
import net.jejer.hipda.feature.common.SettingsProfilePaneRenderer
import net.jejer.hipda.feature.forum.ForumViewModel
import net.jejer.hipda.feature.routing.AttachmentDownloader
import net.jejer.hipda.feature.routing.EXTRA_DEEP_LINK_URL
import net.jejer.hipda.service.NotificationPoster
import net.jejer.hipda.service.NotificationScheduler
import net.jejer.hipda.service.hasNotificationPermission
import net.jejer.hipda.service.canPostNotifications
import net.jejer.hipda.ui.designsystem.applyHiEdgeToEdge
import net.jejer.hipda.ui.designsystem.glass.ProvideGlassEnvironment
import net.jejer.hipda.ui.designsystem.isSystemNightModeActive

/** 窗口脱离后 Compose 会关闭原重组器。重新挂载时让内容从视图树取得新的父上下文。 */
internal fun ComponentActivity.setHiWindowContent(
    motion: HiWindowMotionScale = HiWindowMotionScale(),
    content: @Composable () -> Unit,
) {
    val root = checkNotNull(window.decorView.findViewById<View>(android.R.id.content))
    val listener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) {
            view.compositionContext = view.createLifecycleAwareWindowRecomposer(motion, lifecycle)
        }

        override fun onViewDetachedFromWindow(view: View) {
            view.compositionContext = null
        }
    }
    root.addOnAttachStateChangeListener(listener)
    if (root.isAttachedToWindow) listener.onViewAttachedToWindow(root)
    setContent(content = content)
}

/**
 * 正式主入口 Activity：承载新版 Compose 外壳 [NextAppRoot]，统一接管桌面图标启动、
 * `.ng.IntentActivity` 外部深链、桌面快捷方式与系统通知点击，并在配置变更与历史重建时避免重放旧 Intent。
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    @Inject
    lateinit var authRepository: AuthRepository

    @Inject
    lateinit var notifyRepository: NotifyRepository

    @Inject
    lateinit var foregroundUnreadPoller: Lazy<ForegroundUnreadPoller>

    @Inject
    lateinit var notificationPoster: Lazy<NotificationPoster>

    @Inject
    lateinit var notificationScheduler: Lazy<NotificationScheduler>

    @Inject
    lateinit var imageLoader: ImageLoader

    @Inject
    lateinit var attachmentDownloader: Lazy<AttachmentDownloader>

    @Inject lateinit var loginOverlayRenderer: Lazy<Optional<LoginOverlayRenderer>>
    @Inject lateinit var messagesPaneRenderer: Lazy<Optional<MessagesPaneRenderer>>
    @Inject lateinit var searchMinePaneRenderer: Lazy<Optional<SearchMinePaneRenderer>>
    @Inject lateinit var settingsProfilePaneRenderer: Lazy<Optional<SettingsProfilePaneRenderer>>
    @Inject lateinit var imageViewerRenderer: Lazy<Optional<ImageViewerRenderer>>

    private class VolumeKeyHandlerEntry(
        val priority: Int,
        val order: Long,
        val handler: (pageDown: Boolean) -> Boolean,
    )

    private val volumeKeyHandlers = ArrayList<VolumeKeyHandlerEntry>()
    private var volumeKeyOrderSeq = 0L
    private val consumedVolumeKeys = mutableSetOf<Int>()

    internal fun registerVolumeKeyPageHandler(
        priority: Int,
        handler: (pageDown: Boolean) -> Boolean,
    ): Any {
        val entry = VolumeKeyHandlerEntry(priority = priority, order = ++volumeKeyOrderSeq, handler = handler)
        volumeKeyHandlers.add(entry)
        return entry
    }

    internal fun unregisterVolumeKeyPageHandler(token: Any) {
        volumeKeyHandlers.removeAll { it === token }
    }

    private fun resolveActiveVolumeKeyHandler(): ((Boolean) -> Boolean)? =
        volumeKeyHandlers.maxWithOrNull(compareBy<VolumeKeyHandlerEntry> { it.priority }.thenBy { it.order })?.handler

    private val hostViewModel: NextAppHostViewModel by lazy(LazyThreadSafetyMode.NONE) {
        ViewModelProvider(this)[NextAppHostViewModel::class.java]
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { syncNotificationPermission() }

    // 冷启动由宿主按已读取的设置调度。返回前台只处理系统权限变化。
    private var lastCanNotify: Boolean? = null

    private fun syncNotificationPermission() {
        val allowed = canPostNotifications(this)
        val previous = lastCanNotify
        lastCanNotify = allowed
        if (previous != null && previous != allowed) {
            lifecycleScope.launch { runCatching { notificationScheduler.get().syncFromSettings() } }
        }
    }

    override fun onResume() {
        super.onResume()
        syncNotificationPermission()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) consumedVolumeKeys.clear()
    }

    override fun onPause() {
        consumedVolumeKeys.clear()
        super.onPause()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            if (event.repeatCount == 0) {
                consumedVolumeKeys.remove(keyCode)
                val pageDown = keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
                if (resolveActiveVolumeKeyHandler()?.invoke(pageDown) == true) consumedVolumeKeys.add(keyCode)
            }
            if (keyCode in consumedVolumeKeys) return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        // 翻页后即使原页面已销毁，也要配对消费抬键，避免误调音量。
        return consumedVolumeKeys.remove(keyCode) || super.onKeyUp(keyCode, event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyHiEdgeToEdge(darkTheme = isSystemNightModeActive())
        if (savedInstanceState == null && !isLaunchedFromHistory(intent)) {
            sanitizeIncomingIntent(intent)?.let(hostViewModel::submitIncomingIntent)
        }
        bindForegroundUnreadPolling(authRepository, hostViewModel) { foregroundUnreadPoller.get() }
        bindSystemNotificationLifecycle()
        setHiWindowContent {
            // Share the existing system contrast and transparency observer across the whole window.
            ProvideGlassEnvironment {
                NextAppRoot(
                    settingsFlow = settingsRepository.settings,
                    currentAccountFlow = authRepository.currentAccount,
                    smsUnreadCountFlow = notifyRepository.smsUnreadCount,
                    notifyUnreadCountFlow = notifyRepository.notifyUnreadCount,
                    imageLoader = imageLoader,
                    loginOverlayRenderer = remember { loginOverlayRenderer.get().orElse(null) },
                    messagesPaneRenderer = remember { messagesPaneRenderer.get().orElse(null) },
                    searchMinePaneRenderer = remember { searchMinePaneRenderer.get().orElse(null) },
                    settingsProfilePaneRenderer = remember { settingsProfilePaneRenderer.get().orElse(null) },
                    imageViewerRenderer = remember { imageViewerRenderer.get().orElse(null) },
                    attachmentDownloader = remember { attachmentDownloader.get() },
                    hostViewModel = hostViewModel,
                    forumViewModel = hiltViewModel<ForumViewModel>(),
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        sanitizeIncomingIntent(intent)?.let(hostViewModel::submitIncomingIntent)
    }

    private fun bindSystemNotificationLifecycle() {
        // 1. 仅在明确退出登录/切号、或未读数由 >0 降为 0 时清理状态栏残留通知（避免冷启动尚未水合的 (null, 0, 0) 误清）
        lifecycleScope.launch {
            var signedInUid: String? = null
            var previousTotal = 0
            combine(
                authRepository.currentAccount.map { it?.uid }.distinctUntilChanged(),
                notifyRepository.smsUnreadCount,
                notifyRepository.notifyUnreadCount,
            ) { uid, sms, notify -> Triple(uid, sms, notify) }
                .distinctUntilChanged()
                .collect { (uid, sms, notify) ->
                    val switchedOrLoggedOut = signedInUid != null && uid != signedInUid
                    signedInUid = uid
                    val totalUnread = sms + notify
                    if (switchedOrLoggedOut || (previousTotal > 0 && totalUnread == 0)) {
                        notificationPoster.get().cancel()
                    } else if (uid != null && totalUnread in 1 until previousTotal && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                        val peer = notifyRepository.unreadSmsPeers?.value?.takeIf { it.ownerUid == uid && sms == 1 }
                            ?.summaries?.entries?.singleOrNull()
                        notificationPoster.get().updateExistingUnread(
                            UnreadSnapshot(sms, notify, peer?.let { SmsConversationItem(it.key, "", null, "", it.value, true) }),
                        )
                    }
                    previousTotal = totalUnread
                }
        }
        // 2. Android 13+ 登录后温和请求一次通知权限（仅首引一次，拒绝后不再重复打扰）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    combine(
                        authRepository.currentAccount.map { it?.uid }.distinctUntilChanged(),
                        settingsRepository.confirmedSettings
                            .map { it.notificationsEnabled to it.notificationPermissionPrompted }
                            .distinctUntilChanged(),
                    ) { uid, (enabled, prompted) -> Triple(uid, enabled, prompted) }
                        .distinctUntilChanged()
                        .collect { (uid, enabled, prompted) ->
                            if (uid != null && enabled && !prompted) {
                                settingsRepository.setNotificationPermissionPrompted(true)
                                if (!hasNotificationPermission(this@MainActivity)) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            }
                        }
                }
            }
        }
    }

    companion object {
        fun createNotificationIntent(
            context: Context,
            smsCount: Int = 0,
            threadCount: Int = 0,
            uid: String? = null,
        ): Intent = Intent(AppIntentConstants.INTENT_NOTIFICATION).setClass(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(AppIntentConstants.EXTRA_SMS_COUNT, smsCount)
            putExtra(AppIntentConstants.EXTRA_THREAD_COUNT, threadCount)
            if (!uid.isNullOrBlank()) putExtra(AppIntentConstants.EXTRA_UID, uid)
        }

        internal fun isLaunchedFromHistory(intent: Intent?): Boolean =
            intent != null && (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0

        /**
         * 导出入口安全边界：只提取已知字段构造干净 Intent，免疫不可反序列化 Extra 导致的 `BadParcelableException`，
         * 并显式丢弃 [AppIntentConstants.EXTRA_USERNAME] 等不信任字段。
         */
        internal fun sanitizeIncomingIntent(raw: Intent?): Intent? {
            if (raw == null) return null
            val action = raw.action
            val data = raw.data
            val explicitUrl = runCatching { raw.getStringExtra(EXTRA_DEEP_LINK_URL) }.getOrNull()
            val smsCount = runCatching { raw.getIntExtra(AppIntentConstants.EXTRA_SMS_COUNT, 0) }.getOrDefault(0)
            val threadCount = runCatching { raw.getIntExtra(AppIntentConstants.EXTRA_THREAD_COUNT, 0) }.getOrDefault(0)
            val uid = runCatching { raw.getStringExtra(AppIntentConstants.EXTRA_UID) }.getOrNull()
            return Intent(action).apply {
                if (data != null) this.data = data
                if (explicitUrl != null) putExtra(EXTRA_DEEP_LINK_URL, explicitUrl)
                if (action == AppIntentConstants.INTENT_NOTIFICATION) {
                    putExtra(AppIntentConstants.EXTRA_SMS_COUNT, smsCount)
                    putExtra(AppIntentConstants.EXTRA_THREAD_COUNT, threadCount)
                    if (!uid.isNullOrBlank()) putExtra(AppIntentConstants.EXTRA_UID, uid)
                }
            }
        }
    }
}

internal fun LifecycleOwner.bindForegroundUnreadPolling(
    authRepository: AuthRepository,
    hostViewModel: NextAppHostViewModel,
    foregroundUnreadPoller: ForegroundUnreadPoller,
) = bindForegroundUnreadPolling(authRepository, hostViewModel) { foregroundUnreadPoller }

internal fun LifecycleOwner.bindForegroundUnreadPolling(
    authRepository: AuthRepository,
    hostViewModel: NextAppHostViewModel,
    pollerProvider: () -> ForegroundUnreadPoller,
) {
    lifecycleScope.launch {
        repeatOnLifecycle(Lifecycle.State.RESUMED) {
            combine(
                authRepository.currentAccount.map { it?.uid }.distinctUntilChanged(),
                hostViewModel.state.map { it.selectedDestination to it.selectedSidebarEntry }.distinctUntilChanged(),
            ) { _, _ -> }.collect {
                launch {
                    try {
                        pollerProvider().pollIfDue()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Foreground unread poll is best-effort; ignore transient failures.
                    }
                }
            }
        }
    }
}
