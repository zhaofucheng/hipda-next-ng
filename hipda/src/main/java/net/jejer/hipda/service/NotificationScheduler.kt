package net.jejer.hipda.service

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.SettingsRepository

/**
 * Schedules and cancels the periodic background notification polling worker.
 */
interface NotificationScheduler {

    /**
     * Enqueues or cancels periodic background polling according to [notificationsEnabled].
     */
    fun syncSchedule(notificationsEnabled: Boolean)

    /**
     * Enqueues or cancels periodic background polling with a custom [pollIntervalMinutes]
     * (`15 / 30 / 60`), updating the existing WorkManager schedule when [replaceExisting] is true.
     */
    fun syncSchedule(
        notificationsEnabled: Boolean,
        pollIntervalMinutes: Int,
        replaceExisting: Boolean = false,
    ) {
        syncSchedule(notificationsEnabled)
    }

    /**
     * Reads [net.jejer.hipda.data.settings.AppSettings.notificationsEnabled] and
     * [net.jejer.hipda.data.settings.AppSettings.notificationPollIntervalMinutes] and reconciles
     * the periodic WorkManager schedule accordingly (for app startup or settings sync).
     */
    suspend fun syncFromSettings()

    /**
     * Enqueues the unique periodic polling work with [ExistingPeriodicWorkPolicy.KEEP]
     * and [NetworkType.CONNECTED].
     */
    fun schedule()

    /**
     * Cancels the unique periodic polling work.
     */
    fun cancel()
}

@Singleton
class WorkManagerNotificationScheduler internal constructor(
    private val settingsRepository: SettingsRepository,
    private val workManagerProvider: () -> WorkManager,
    private val hasNotificationPermissionProvider: () -> Boolean = { true },
) : NotificationScheduler {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        settingsRepository: SettingsRepository,
    ) : this(
        settingsRepository = settingsRepository,
        workManagerProvider = { WorkManager.getInstance(context) },
        hasNotificationPermissionProvider = { canPostNotifications(context) },
    )

    override fun syncSchedule(notificationsEnabled: Boolean) {
        syncSchedule(
            notificationsEnabled = notificationsEnabled,
            pollIntervalMinutes = AppSettings.DEFAULT_NOTIFICATION_POLL_INTERVAL_MINUTES,
            replaceExisting = false,
        )
    }

    override fun syncSchedule(
        notificationsEnabled: Boolean,
        pollIntervalMinutes: Int,
        replaceExisting: Boolean,
    ) {
        if (notificationsEnabled && hasNotificationPermissionProvider()) {
            scheduleWithInterval(pollIntervalMinutes, replaceExisting)
        } else {
            cancel()
        }
    }

    override suspend fun syncFromSettings() {
        val current = settingsRepository.confirmedSettings.first()
        if (!current.notificationsEnabled || !hasNotificationPermissionProvider()) {
            cancel()
            return
        }
        val minutes = current.notificationPollIntervalMinutes
        val existing = workManagerProvider().getWorkInfosForUniqueWorkFlow(WORK_NAME)
            .first().firstOrNull { !it.state.isFinished }
        val previous = existing?.periodicityInfo?.repeatIntervalMillis
        scheduleWithInterval(minutes, replaceExisting = previous != null && previous != TimeUnit.MINUTES.toMillis(minutes.toLong()))
    }

    override fun schedule() {
        scheduleWithInterval(AppSettings.DEFAULT_NOTIFICATION_POLL_INTERVAL_MINUTES, replaceExisting = false)
    }

    private fun scheduleWithInterval(pollIntervalMinutes: Int, replaceExisting: Boolean) {
        cancelLegacyWork()
        val request = buildPeriodicWorkRequest(pollIntervalMinutes)
        val policy = if (replaceExisting) {
            ExistingPeriodicWorkPolicy.UPDATE
        } else {
            ExistingPeriodicWorkPolicy.KEEP
        }
        workManagerProvider().enqueueUniquePeriodicWork(
            WORK_NAME,
            policy,
            request,
        )
    }

    override fun cancel() {
        cancelLegacyWork()
        workManagerProvider().cancelUniqueWork(WORK_NAME)
    }

    /**
     * 收口 R-D9 S3：删除旧 `NotiWorker` 后，在初始化与同步路径取消旧版遗留的 `"noti_work"` 唯一周期任务，
     * 防止旧版升级用户的 WorkManager 反复尝试反射实例化已删除的 `NotiWorker`。
     */
    private fun cancelLegacyWork() {
        workManagerProvider().cancelUniqueWork(LEGACY_WORK_NAME)
    }

    companion object {
        const val LEGACY_WORK_NAME: String = "noti_work"
        const val WORK_NAME: String = "hipda_next_notification_polling"
        const val WORK_TAG: String = "hipda_next_notification_polling_tag"
        const val POLL_INTERVAL_MINUTES: Long = 15L

        internal fun buildPeriodicWorkRequest(
            pollIntervalMinutes: Int = POLL_INTERVAL_MINUTES.toInt(),
        ): PeriodicWorkRequest {
            val safeMinutes = pollIntervalMinutes
                .takeIf { it in AppSettings.ALLOWED_NOTIFICATION_POLL_INTERVALS }
                ?.toLong()
                ?: POLL_INTERVAL_MINUTES
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            return PeriodicWorkRequestBuilder<NotificationPollingWorker>(
                repeatInterval = safeMinutes,
                repeatIntervalTimeUnit = TimeUnit.MINUTES,
            )
                .setConstraints(constraints)
                .addTag(WORK_TAG)
                .build()
        }
    }
}
