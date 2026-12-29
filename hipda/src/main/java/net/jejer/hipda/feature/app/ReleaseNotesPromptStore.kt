package net.jejer.hipda.feature.app

import android.content.Context
import androidx.core.content.edit
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jejer.hipda.data.settings.SettingsResetMigration

/**
 * 按 `versionCode` 持久化记录最近已确认版本，对齐旧版 `UpdateHelper.java:166-167`：
 * 全新安装静默写入当前 `versionCode` 不弹窗；仅已记录过旧 `versionCode` 且与当前不同（升级）时弹一次更新记录。
 */
interface ReleaseNotesPromptStore {
    /** 返回最近已记录的 `versionCode`；全新安装尚未记录时返回 `0`。 */
    suspend fun getLastSeenVersionCode(): Int

    /** 持久化写入当前 `versionCode`，保证全新安装静默落盘且同版本后续冷启动不再弹出。 */
    suspend fun setLastSeenVersionCode(versionCode: Int)

    /** 是否存在待向用户展示的一次性设置初始化提示（v1.9 升级首启）。 */
    suspend fun hasPendingSettingsResetNotice(): Boolean = false

    /** 清除一次性设置初始化提示标记。 */
    suspend fun clearPendingSettingsResetNotice() = Unit

    /** 是否存在待展示的升级后推荐弹窗（仅升级关闭更新记录后弹一次）。 */
    suspend fun hasPendingPostUpdateRecommend(): Boolean = false

    /** 记录或清除升级后推荐弹窗待展示状态。 */
    suspend fun setPendingPostUpdateRecommend(pending: Boolean) = Unit
}

@Singleton
class SharedPrefsReleaseNotesPromptStore internal constructor(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher,
) : ReleaseNotesPromptStore {

    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(context = context, ioDispatcher = Dispatchers.IO)

    override suspend fun getLastSeenVersionCode(): Int = withContext(ioDispatcher) {
        prefs().getInt(KEY_LAST_SEEN_VERSION_CODE, 0)
    }

    override suspend fun setLastSeenVersionCode(versionCode: Int) {
        withContext(ioDispatcher) {
            prefs().edit(commit = true) { putInt(KEY_LAST_SEEN_VERSION_CODE, versionCode) }
        }
    }

    override suspend fun hasPendingSettingsResetNotice(): Boolean = withContext(ioDispatcher) {
        SettingsResetMigration.hasPendingNotice(context)
    }

    override suspend fun clearPendingSettingsResetNotice() {
        withContext(ioDispatcher) {
            SettingsResetMigration.clearPendingNotice(context)
        }
    }

    override suspend fun hasPendingPostUpdateRecommend(): Boolean = withContext(ioDispatcher) {
        prefs().getBoolean(KEY_PENDING_POST_UPDATE_RECOMMEND, false)
    }

    override suspend fun setPendingPostUpdateRecommend(pending: Boolean) {
        withContext(ioDispatcher) {
            prefs().edit(commit = true) { putBoolean(KEY_PENDING_POST_UPDATE_RECOMMEND, pending) }
        }
    }

    private fun prefs() = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    companion object {
        internal const val PREFS_NAME: String = "hipda_next_release_notes"
        internal const val KEY_LAST_SEEN_VERSION_CODE: String = "last_seen_version_code"
        internal const val KEY_PENDING_POST_UPDATE_RECOMMEND: String = "pending_post_update_recommend"
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ReleaseNotesPromptBindingModule {
    @Binds
    @Singleton
    abstract fun bindReleaseNotesPromptStore(
        impl: SharedPrefsReleaseNotesPromptStore,
    ): ReleaseNotesPromptStore
}
