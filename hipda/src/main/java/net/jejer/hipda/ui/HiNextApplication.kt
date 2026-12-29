package net.jejer.hipda.ui

import android.app.Activity
import android.app.Application
import android.content.ComponentCallbacks2
import android.os.Bundle
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import net.jejer.hipda.data.network.ImageTransfers
import net.jejer.hipda.data.network.cookie.SiteCookieStore
import net.jejer.hipda.di.ApplicationScope
import kotlinx.coroutines.launch
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.SettingsResetMigration
import net.jejer.hipda.data.settings.StartupSettingsSnapshotStore
import net.jejer.hipda.data.threaddetail.ThreadDetailRepository
import net.jejer.hipda.ui.designsystem.HiLocalFontStore

@HiltAndroidApp
class HiNextApplication : Application(), Configuration.Provider, Application.ActivityLifecycleCallbacks {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var threadDetailRepository: dagger.Lazy<ThreadDetailRepository>

    @Inject
    lateinit var threadListRepository: dagger.Lazy<net.jejer.hipda.data.threadlist.DefaultThreadListRepository>

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    @Inject @ApplicationScope
    lateinit var appPrewarmScope: CoroutineScope

    @Inject
    lateinit var siteCookieStore: SiteCookieStore

    override fun onCreate() {
        super.onCreate()
        visibleActivityCount.set(0)
        registerActivityLifecycleCallbacks(this)
        CrashLogExceptionHandler.install(this)
        // v1.9 一次性设置初始化必须在预热冷启动镜像和打开 DataStore 前执行
        runCatching { SettingsResetMigration.runIfNeeded(this) }
        // 并行预热冷启动设置镜像与自定义字体缓存，消除首帧磁盘 IO 等待
        appPrewarmScope.launch { siteCookieStore.prewarm() }
        val snapshotStore = StartupSettingsSnapshotStore.forContext(this)
        appPrewarmScope.launch {
            val snapshot = runCatching { snapshotStore.prewarm() }.getOrNull()
            val fontId = snapshot?.readingFontId?.trim().orEmpty()
            if (fontId.isNotEmpty() &&
                fontId != AppSettings.READING_FONT_SYSTEM_DEFAULT &&
                fontId != AppSettings.READING_FONT_SYSTEM_SERIF
            ) {
                runCatching { HiLocalFontStore.resolveFontFamily(this@HiNextApplication, fontId) }
            }
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

    override fun onActivityStarted(activity: Activity) {
        visibleActivityCount.incrementAndGet()
    }

    override fun onActivityResumed(activity: Activity) = Unit

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivityStopped(activity: Activity) {
        visibleActivityCount.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
    }

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    override fun onActivityDestroyed(activity: Activity) = Unit

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        ) {
            ImageTransfers.clearPartialImages()
            if (::threadDetailRepository.isInitialized) {
                threadDetailRepository.get().invalidatePrefetchCache(null)
            }
            if (::threadListRepository.isInitialized) {
                threadListRepository.get().trimMemory()
            }
        }
    }

    companion object {
        private val visibleActivityCount = AtomicInteger(0)

        fun isAppVisible(): Boolean = visibleActivityCount.get() > 0
    }
}
