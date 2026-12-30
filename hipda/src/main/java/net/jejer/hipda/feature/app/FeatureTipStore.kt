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

/** 可在用户学会对应操作或手动关闭后永久隐藏的轻量实用提示。 */
enum class FeatureTip(val prefKey: String) {
    FORUM_LIST("forum_list_done"),
    THREAD_DETAIL("thread_detail_done"),
    READ_LATER_SWIPE("read_later_swipe_done"),
}

interface FeatureTipStore {
    suspend fun loadSeenTips(): Set<FeatureTip>
    suspend fun markSeen(tip: FeatureTip)
}

@Singleton
class SharedPrefsFeatureTipStore internal constructor(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher,
) : FeatureTipStore {

    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(context = context, ioDispatcher = Dispatchers.IO)

    override suspend fun loadSeenTips(): Set<FeatureTip> = withContext(ioDispatcher) {
        val storage = prefs()
        FeatureTip.entries.filterTo(mutableSetOf()) { storage.getBoolean(it.prefKey, false) }
    }

    override suspend fun markSeen(tip: FeatureTip) {
        withContext(ioDispatcher) {
            prefs().edit { putBoolean(tip.prefKey, true) }
        }
    }

    private fun prefs() = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    companion object {
        internal const val PREFS_NAME: String = "hi_feature_tips"
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class FeatureTipBindingModule {
    @Binds
    @Singleton
    abstract fun bindFeatureTipStore(
        impl: SharedPrefsFeatureTipStore,
    ): FeatureTipStore
}
