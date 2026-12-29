package net.jejer.hipda.data.settings

import android.content.Context
import androidx.core.content.edit
import java.io.File
import net.jejer.hipda.BuildConfig
import net.jejer.hipda.data.network.DirectConnectConfig
import net.jejer.hipda.di.SettingsModule
import net.jejer.hipda.feature.app.SharedPrefsReleaseNotesPromptStore

/**
 * v1.9（1090）一次性设置初始化迁移：
 * - 仅针对旧版本升级执行一次：清空设置 DataStore、冷启动镜像与待读 UI 偏好，恢复推荐默认值；
 * - 绝不触碰账号密码、Cookies、用户备注、稍后待读队列（`entries_*`）、浏览记录、草稿与已下载字体；
 * - 全新安装静默打标，不弹出初始化提示。
 */
object SettingsResetMigration {
    const val SETTINGS_RESET_TARGET_VERSION_CODE: Int = 1090
    internal const val MIGRATION_PREFS_NAME: String = "hi_settings_migration"
    internal const val KEY_LAST_RESET_VERSION: String = "last_reset_version"
    internal const val KEY_PENDING_RESET_NOTICE: String = "pending_reset_notice"

    private const val STARTUP_SNAPSHOT_PREFS_NAME: String = "hi_startup_settings_snapshot"
    private const val STARTUP_SNAPSHOT_KEY: String = "snapshot_v15"
    private const val READ_LATER_PREFS_NAME: String = "hipda_read_later"
    private val READ_LATER_UI_KEYS = listOf("right", "x_ratio", "ratio", "auto_remove_on_open", "icon_color")

    @Synchronized
    fun runIfNeeded(
        context: Context,
        currentVersionCode: Int = BuildConfig.VERSION_CODE,
    ): Boolean {
        if (currentVersionCode < SETTINGS_RESET_TARGET_VERSION_CODE) return false
        val appContext = context.applicationContext ?: context
        val migrationPrefs = appContext.getSharedPreferences(MIGRATION_PREFS_NAME, Context.MODE_PRIVATE)
        if (migrationPrefs.getInt(KEY_LAST_RESET_VERSION, 0) >= SETTINGS_RESET_TARGET_VERSION_CODE) {
            return false
        }

        val dataStoreFile = SettingsModule.settingsDataStoreFile(appContext)
        val snapshotPrefs = appContext.getSharedPreferences(STARTUP_SNAPSHOT_PREFS_NAME, Context.MODE_PRIVATE)
        val releasePrefs = appContext.getSharedPreferences(
            SharedPrefsReleaseNotesPromptStore.PREFS_NAME,
            Context.MODE_PRIVATE,
        )
        val lastSeenVersion = releasePrefs.getInt(SharedPrefsReleaseNotesPromptStore.KEY_LAST_SEEN_VERSION_CODE, 0)
        val isUpgradeFromOlderVersion = dataStoreFile.exists() ||
            snapshotPrefs.contains(STARTUP_SNAPSHOT_KEY) ||
            lastSeenVersion in 1 until SETTINGS_RESET_TARGET_VERSION_CODE

        if (isUpgradeFromOlderVersion) {
            deleteDataStoreFiles(dataStoreFile)
            snapshotPrefs.edit(commit = true) { clear() }
            StartupSettingsSnapshotStore.peekActiveOrNull()?.invalidateCache()
            DirectConnectConfig.mode = DirectConnectMode.Default

            val readLaterPrefs = appContext.getSharedPreferences(READ_LATER_PREFS_NAME, Context.MODE_PRIVATE)
            readLaterPrefs.edit(commit = true) {
                READ_LATER_UI_KEYS.forEach(::remove)
            }
        }

        migrationPrefs.edit(commit = true) {
            putInt(KEY_LAST_RESET_VERSION, SETTINGS_RESET_TARGET_VERSION_CODE)
            putBoolean(KEY_PENDING_RESET_NOTICE, isUpgradeFromOlderVersion)
        }
        return isUpgradeFromOlderVersion
    }

    fun hasPendingNotice(context: Context): Boolean {
        val appContext = context.applicationContext ?: context
        return appContext.getSharedPreferences(MIGRATION_PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_PENDING_RESET_NOTICE, false)
    }

    fun clearPendingNotice(context: Context) {
        val appContext = context.applicationContext ?: context
        appContext.getSharedPreferences(MIGRATION_PREFS_NAME, Context.MODE_PRIVATE)
            .edit(commit = true) {
                putBoolean(KEY_PENDING_RESET_NOTICE, false)
            }
    }

    private fun deleteDataStoreFiles(primary: File) {
        runCatching { if (primary.exists()) primary.delete() }
        val parent = primary.parentFile ?: return
        val baseName = primary.name
        listOf("$baseName.bak", "$baseName.tmp").forEach { extra ->
            runCatching {
                val f = File(parent, extra)
                if (f.exists()) f.delete()
            }
        }
    }
}
